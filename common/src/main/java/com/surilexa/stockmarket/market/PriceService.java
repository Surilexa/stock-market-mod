package com.surilexa.stockmarket.market;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.FinnhubProvider;
import com.surilexa.stockmarket.market.provider.FinnhubStream;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-only price cache. Fetches prices on background threads from the configured providers,
 * keeps the latest quote per symbol, and never blocks the server thread.
 */
public final class PriceService {
    private static final long MIN_FINNHUB_SPACING_MS = 1100; // free tier: 60 requests/minute
    private static final long STATUS_INTERVAL_MS = 60_000;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static PriceService instance;

    private final Path cacheFile;
    private final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    private final List<String> watchlist = new CopyOnWriteArrayList<>();
    private final AtomicLong version = new AtomicLong();
    private final AtomicInteger cursor = new AtomicInteger();
    private final ScheduledExecutorService scheduler;
    private final MarketDataProvider finnhub = new FinnhubProvider();
    private final AlpacaProvider alpaca = new AlpacaProvider();
    private final ChartService charts;
    private final NewsService news;
    /** One closing price per symbol per day (yyyy-MM-dd), for week, month and year charts without Alpaca. */
    private final Map<String, java.util.TreeMap<String, Float>> daily = new ConcurrentHashMap<>();
    private static final int MAX_DAILY = 400;
    private volatile MarketStatus status = MarketStatus.UNKNOWN;
    private volatile String lastError = "";
    private volatile long backoffUntil;
    private FinnhubStream stream;

    /** One price per symbol every {@link #SAMPLE_MINUTES} minutes during today's session, for the Computer's charts. */
    public static final int SAMPLE_MINUTES = 5;
    private final Map<String, List<Float>> intraday = new ConcurrentHashMap<>();
    private volatile String intradayDay = "";
    private final AtomicLong historyVersion = new AtomicLong();

    private PriceService(Path cacheFile) {
        this.cacheFile = cacheFile;
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(2, r -> {
            Thread t = new Thread(r, "StockMarket-Prices");
            t.setDaemon(true);
            return t;
        });
        executor.setRemoveOnCancelPolicy(true);
        this.scheduler = executor;
        this.charts = new ChartService(this, alpaca, executor);
        this.news = new NewsService(this, executor);
    }

    public static PriceService get() {
        if (instance == null) {
            throw new IllegalStateException("PriceService is only available while a server is running");
        }
        return instance;
    }

    public static Optional<PriceService> getIfRunning() {
        return Optional.ofNullable(instance);
    }

    public static synchronized void start(Path worldDataDir) {
        stop();
        PriceService service = new PriceService(worldDataDir.resolve("prices.json"));
        service.loadCache();
        service.watchlist.addAll(StockConfig.get().tickers);
        com.surilexa.stockmarket.market.search.SymbolDirectory.load(worldDataDir);
        instance = service;
        service.begin();
    }

    public static synchronized void stop() {
        if (instance != null) {
            instance.shutdown();
            instance = null;
        }
    }

    // --------------------------------------------------------------------------------- lifecycle

    private void begin() {
        StockConfig config = StockConfig.get();
        if (!config.hasFinnhub() && !config.hasAlpaca()) {
            lastError = "No API key configured";
            status = new MarketStatus(MarketHours.isRegularSession(), MarketHours.isRegularSession() ? "regular" : "closed",
                    System.currentTimeMillis());
            StockMarket.LOG.warn("No market data API key set. Add a Finnhub or Alpaca key to config/stockmarket-server.json; prices will not update.");
            return;
        }
        scheduler.scheduleWithFixedDelay(this::refreshStatusSafely, 0, STATUS_INTERVAL_MS, TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                com.surilexa.stockmarket.market.search.SymbolDirectory.refreshIfStale(cacheFile.getParent(), List.of(finnhub, alpaca));
            } catch (RuntimeException e) {
                StockMarket.LOG.error("Unexpected error while downloading the stock list", e);
            }
        }, 15, 6 * 3600, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::sampleSafely, 30, SAMPLE_MINUTES * 60L, TimeUnit.SECONDS);
        if (primary().supportsBatch()) {
            scheduler.scheduleWithFixedDelay(this::pollAllSafely, 1, config.pollIntervalSeconds, TimeUnit.SECONDS);
        } else {
            scheduler.schedule(this::pollNextLoop, 1, TimeUnit.SECONDS);
        }
        if (config.hasFinnhub() && config.finnhubWebsocket) {
            stream = new FinnhubStream(config.finnhubApiKey.trim(), this::onStreamTrade, scheduler);
            stream.setSymbols(watchlist);
            stream.start();
        }
        StockMarket.LOG.info("Tracking {} symbols via {}{}", watchlist.size(), primary().name(),
                secondary().map(p -> " (fallback: " + p.name() + ")").orElse(""));
    }

    private void shutdown() {
        if (stream != null) stream.close();
        scheduler.shutdownNow();
        saveCache();
    }

    private MarketDataProvider primary() {
        StockConfig c = StockConfig.get();
        boolean wantAlpaca = "alpaca".equals(c.primaryProvider);
        if (wantAlpaca && alpaca.isConfigured()) return alpaca;
        if (finnhub.isConfigured()) return finnhub;
        return alpaca;
    }

    private Optional<MarketDataProvider> secondary() {
        MarketDataProvider p = primary();
        MarketDataProvider other = p == finnhub ? alpaca : finnhub;
        return other.isConfigured() ? Optional.of(other) : Optional.empty();
    }

    // ----------------------------------------------------------------------------------- polling

    /** Finnhub: one symbol per request, spaced so a full pass takes about pollIntervalSeconds. */
    private void pollNextLoop() {
        long delay = MIN_FINNHUB_SPACING_MS;
        try {
            List<String> symbols = List.copyOf(watchlist);
            if (!symbols.isEmpty() && System.currentTimeMillis() >= backoffUntil) {
                String symbol = symbols.get(Math.floorMod(cursor.getAndIncrement(), symbols.size()));
                fetchWithFallback(List.of(symbol));
                long interval = StockConfig.get().pollIntervalSeconds * 1000L;
                // With a live stream, REST polling only refreshes daily stats, so it can go slower.
                if (stream != null && stream.isConnected()) interval *= 5;
                delay = Math.max(MIN_FINNHUB_SPACING_MS, interval / symbols.size());
            }
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while polling prices", e);
        } finally {
            if (!scheduler.isShutdown()) {
                scheduler.schedule(this::pollNextLoop, delay, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void pollAllSafely() {
        try {
            if (System.currentTimeMillis() >= backoffUntil) {
                fetchWithFallback(List.copyOf(watchlist));
            }
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while polling prices", e);
        }
    }

    /** Fetches from the primary provider, then fills anything missing from the fallback. */
    private Map<String, Quote> fetchWithFallback(Collection<String> symbols) {
        if (symbols.isEmpty() || !hasAnyProvider()) return Map.of();
        Map<String, Quote> got = new java.util.HashMap<>();
        MarketDataProvider p = primary();
        try {
            got.putAll(p.fetchQuotes(symbols));
            lastError = "";
        } catch (MarketDataProvider.ProviderException e) {
            noteError(p, e);
        }
        List<String> missing = new ArrayList<>();
        for (String s : symbols) if (!got.containsKey(s)) missing.add(s);
        if (!missing.isEmpty()) {
            secondary().ifPresent(fb -> {
                try {
                    got.putAll(fb.fetchQuotes(missing));
                } catch (MarketDataProvider.ProviderException e) {
                    noteError(fb, e);
                }
            });
        }
        long now = System.currentTimeMillis();
        got.forEach((symbol, q) -> {
            Quote old = quotes.get(symbol);
            // Keep a newer streamed price, but take the daily stats from REST.
            if (old != null && old.timestamp() > q.timestamp() && old.fetchedAt() > now - 60_000) {
                q = new Quote(symbol, old.price(), q.previousClose(), q.open(), Math.max(q.high(), old.price()),
                        q.low() > 0 ? Math.min(q.low(), old.price()) : old.price(), old.timestamp(), now, old.source());
            }
            quotes.put(symbol, q);
        });
        if (!got.isEmpty()) version.incrementAndGet();
        return got;
    }

    private void noteError(MarketDataProvider p, MarketDataProvider.ProviderException e) {
        lastError = p.name() + ": " + e.getMessage();
        if (e.isRateLimited()) {
            backoffUntil = System.currentTimeMillis() + 15_000;
        }
        StockMarket.LOG.warn("Price fetch from {} failed: {}", p.name(), e.getMessage());
    }

    private void refreshStatusSafely() {
        MarketDataProvider p = primary();
        try {
            status = p.fetchMarketStatus();
        } catch (MarketDataProvider.ProviderException e) {
            Optional<MarketDataProvider> fb = secondary();
            if (fb.isPresent()) {
                try {
                    status = fb.get().fetchMarketStatus();
                    return;
                } catch (MarketDataProvider.ProviderException ignored) {
                    // fall through to the clock-based guess
                }
            }
            status = new MarketStatus(MarketHours.isRegularSession(), MarketHours.isRegularSession() ? "regular" : "closed",
                    System.currentTimeMillis());
            StockMarket.LOG.debug("Market status check failed, using clock: {}", e.getMessage());
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while checking market status", e);
        }
    }

    private void onStreamTrade(String symbol, double price, long time) {
        long now = System.currentTimeMillis();
        quotes.compute(symbol, (s, old) -> {
            if (old == null) return new Quote(s, price, 0, 0, price, price, time, now, "Finnhub live");
            if (time < old.timestamp()) return old;
            return old.withTrade(price, time, now, "Finnhub live");
        });
        version.incrementAndGet();
    }

    /** Records the current price of every tracked symbol while the market is open. */
    private void sampleSafely() {
        try {
            if (!status.open()) return;
            String today = MarketHours.today();
            if (!today.equals(intradayDay)) {
                intraday.clear();
                intradayDay = today;
            }
            for (String symbol : watchlist) {
                Quote q = quotes.get(symbol);
                if (q == null) continue;
                List<Float> points = intraday.computeIfAbsent(symbol, k -> new CopyOnWriteArrayList<>());
                if (points.isEmpty() && q.previousClose() > 0) points.add((float) q.previousClose());
                points.add((float) q.price());
                while (points.size() > 120) points.remove(0);
                java.util.TreeMap<String, Float> closes = daily.computeIfAbsent(symbol, k -> new java.util.TreeMap<>());
                synchronized (closes) {
                    closes.put(today, (float) q.price());
                    while (closes.size() > MAX_DAILY) closes.pollFirstEntry();
                }
            }
            historyVersion.incrementAndGet();
            saveCache(); // keep today's chart and daily closes if the server crashes
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while recording price history", e);
        }
    }

    /** Today's sampled prices per symbol. The first point is the previous close when known. */
    public Map<String, List<Float>> intraday() {
        Map<String, List<Float>> copy = new java.util.HashMap<>();
        if (!MarketHours.today().equals(intradayDay)) return copy;
        intraday.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        return copy;
    }

    /** Recorded daily closes for one symbol, oldest first. A copy. */
    public java.util.NavigableMap<String, Float> dailyCloses(String symbol) {
        java.util.TreeMap<String, Float> closes = daily.get(symbol);
        if (closes == null) return new java.util.TreeMap<>();
        synchronized (closes) {
            return new java.util.TreeMap<>(closes);
        }
    }

    /** A price chart for the range ({@link ChartService#DAY} to {@link ChartService#YEAR}). */
    public CompletableFuture<ChartService.Chart> chart(String symbol, int range) {
        return charts.chart(symbol, range);
    }

    /** Headlines for one stock, or market headlines when {@code symbol} is empty, plus today's movers. */
    public CompletableFuture<NewsService.News> news(String symbol) {
        return news.news(symbol);
    }

    public long historyVersion() {
        return historyVersion.get();
    }

    // ------------------------------------------------------------------------------------ queries

    public Optional<Quote> getQuote(String symbol) {
        return Optional.ofNullable(quotes.get(symbol));
    }

    public Map<String, Quote> snapshot() {
        return Collections.unmodifiableMap(new java.util.HashMap<>(quotes));
    }

    public List<String> watchlist() {
        return List.copyOf(watchlist);
    }

    public MarketStatus status() {
        return status;
    }

    public String lastError() {
        return lastError;
    }

    /** Changes every time any quote changes, so the sync code can skip sending identical data. */
    public long version() {
        return version.get();
    }

    /**
     * Returns the cached quote, or fetches it in the background. Unlisted symbols are added to the
     * watch list when the config allows it and there is room.
     */
    public CompletableFuture<Optional<Quote>> lookup(String symbol) {
        Quote cached = quotes.get(symbol);
        if (!hasAnyProvider()) {
            return CompletableFuture.completedFuture(Optional.ofNullable(cached));
        }
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt() < 30_000) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }
        return CompletableFuture.supplyAsync(() -> {
            Map<String, Quote> got = fetchWithFallback(List.of(symbol));
            Quote q = got.get(symbol);
            if (q != null && !watchlist.contains(symbol)) {
                maybeWatch(symbol);
            }
            return Optional.ofNullable(q != null ? q : quotes.get(symbol));
        }, scheduler);
    }

    private void maybeWatch(String symbol) {
        if (!StockConfig.get().allowUnlistedSymbols || watchlist.size() >= StockConfig.MAX_TICKERS) return;
        watchlist.add(symbol);
        if (stream != null) stream.setSymbols(watchlist);
    }

    public boolean addToWatchlist(String symbol) {
        if (watchlist.contains(symbol) || watchlist.size() >= StockConfig.MAX_TICKERS) return false;
        watchlist.add(symbol);
        if (stream != null) stream.setSymbols(watchlist);
        lookup(symbol);
        return true;
    }

    public boolean removeFromWatchlist(String symbol) {
        boolean removed = watchlist.remove(symbol);
        if (removed && stream != null) stream.setSymbols(watchlist);
        return removed;
    }

    public boolean isStreaming() {
        return stream != null && stream.isConnected();
    }

    public boolean hasAnyProvider() {
        return finnhub.isConfigured() || alpaca.isConfigured();
    }

    public String providerSummary() {
        if (!hasAnyProvider()) return "none (no API key)";
        return primary().name() + secondary().map(p -> " + " + p.name()).orElse("");
    }

    // -------------------------------------------------------------------------------- persistence

    private Path intradayFile() {
        return cacheFile.resolveSibling("prices-today.json");
    }

    private record SavedIntraday(String day, Map<String, List<Float>> points) {}

    private Path dailyFile() {
        return cacheFile.resolveSibling("prices-daily.json");
    }

    private void loadDaily() {
        Path file = dailyFile();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            Map<String, java.util.TreeMap<String, Float>> saved = GSON.fromJson(reader,
                    new TypeToken<Map<String, java.util.TreeMap<String, Float>>>() {}.getType());
            if (saved != null) saved.forEach((k, v) -> { if (k != null && v != null) daily.put(k, v); });
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read daily price history", e);
        }
    }

    private void saveDaily() {
        Map<String, java.util.TreeMap<String, Float>> copy = new java.util.TreeMap<>();
        daily.keySet().forEach(k -> copy.put(k, new java.util.TreeMap<>(dailyCloses(k))));
        try (Writer writer = Files.newBufferedWriter(dailyFile())) {
            GSON.toJson(copy, writer);
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save daily price history", e);
        }
    }

    private void loadIntraday() {
        Path file = intradayFile();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            SavedIntraday saved = GSON.fromJson(reader, SavedIntraday.class);
            if (saved != null && MarketHours.today().equals(saved.day()) && saved.points() != null) {
                intradayDay = saved.day();
                saved.points().forEach((k, v) -> intraday.put(k, new CopyOnWriteArrayList<>(v)));
            }
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read today's price history", e);
        }
    }

    private void saveIntraday() {
        try (Writer writer = Files.newBufferedWriter(intradayFile())) {
            GSON.toJson(new SavedIntraday(intradayDay, intraday()), writer);
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save today's price history", e);
        }
    }

    private void loadCache() {
        loadIntraday();
        loadDaily();
        if (!Files.exists(cacheFile)) return;
        try (Reader reader = Files.newBufferedReader(cacheFile)) {
            Map<String, Quote> saved = GSON.fromJson(reader, new TypeToken<Map<String, Quote>>() {}.getType());
            if (saved != null) {
                saved.forEach((k, v) -> {
                    if (v != null && v.symbol() != null) quotes.put(k, v);
                });
            }
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read cached prices", e);
        }
    }

    private void saveCache() {
        try {
            Files.createDirectories(cacheFile.getParent());
            try (Writer writer = Files.newBufferedWriter(cacheFile)) {
                GSON.toJson(new java.util.TreeMap<>(quotes), writer);
            }
            saveIntraday();
            saveDaily();
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save cached prices", e);
        }
    }
}
