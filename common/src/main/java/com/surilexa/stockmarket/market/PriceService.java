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
    private static final long MIN_FINNHUB_SPACING_MS = 1200; // free tier: 60 requests/minute, leave room for lookups and news
    /** How often a stock someone is looking at (or has an open order for) is refreshed when it isn't on the live stream. */
    private static final long HOT_REFRESH_MS = 15_000;
    /** How often the stock open in someone's ticket is refreshed when it isn't on the live stream. */
    private static final long SELECTED_REFRESH_MS = 5_000;
    /** With batch requests (Alpaca), how often the stocks players look at are refreshed together, in seconds. */
    private static final int HOT_BATCH_SECONDS = 5;
    /** How long a player's "looking at these stocks" lasts without being renewed. */
    private static final long FOCUS_TTL_MS = 90_000;
    /** Refresh interval while the market is closed, when prices barely move. */
    private static final long CLOSED_REFRESH_MS = 30 * 60_000;
    /** Finnhub's free websocket streams at most 50 symbols. */
    private static final int STREAM_LIMIT = 50;
    private static final long STATUS_INTERVAL_MS = 60_000;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static PriceService instance;

    private final Path cacheFile;
    private final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    private final List<String> watchlist = new CopyOnWriteArrayList<>();
    /** When each symbol last got a full quote over REST (the stream only updates the price). */
    private final Map<String, Long> restFetchedAt = new ConcurrentHashMap<>();
    /** What each player is looking at right now, so those prices refresh first. */
    private final Map<java.util.UUID, Focus> focus = new ConcurrentHashMap<>();
    private volatile java.util.Set<String> orderSymbols = java.util.Set.of();
    private final AtomicInteger slot = new AtomicInteger();

    /** What one player has on screen: the stock open in their ticket (or null) and the rows they can see. */
    private record Focus(String selected, List<String> symbols, long at) {}
    /** Stocks the batch source (Alpaca) didn't return, left for Finnhub's one-at-a-time loop. */
    private final java.util.Set<String> batchMissing = ConcurrentHashMap.newKeySet();
    private final AtomicLong version = new AtomicLong();
    private final ScheduledExecutorService scheduler;
    private final FinnhubProvider finnhub = new FinnhubProvider();
    private final AlpacaProvider alpaca = new AlpacaProvider();
    private final ChartService charts;
    private final NewsService news;
    private final StatsService stats;
    private final CorporateActionFeed corporateActions;
    private final BorrowList borrowList;
    /** Set while someone can trade outside regular hours, so prices keep their pace then. */
    private volatile boolean extendedTrading;
    /** One closing price per symbol per day (yyyy-MM-dd), for week, month and year charts without Alpaca. */
    private final Map<String, java.util.TreeMap<String, Float>> daily = new ConcurrentHashMap<>();
    private static final int MAX_DAILY = 400;
    private volatile MarketStatus status = MarketStatus.UNKNOWN;
    private volatile String lastError = "";
    private volatile long backoffUntil;
    private FinnhubStream stream;

    /** One price per symbol every {@link #SAMPLE_MINUTES} minutes during today's session, for the Computer's charts. */
    public static final int SAMPLE_MINUTES = 1;
    /** A whole session of one-minute samples (390), plus the previous close. */
    private static final int MAX_INTRADAY = 400;
    private final Map<String, List<Float>> intraday = new ConcurrentHashMap<>();
    /** When each symbol's quote that went into the last sample was fetched, to tell new prices from repeats. */
    private final Map<String, Long> sampledFetch = new ConcurrentHashMap<>();
    /** How many samples at the end of each symbol's list repeat an old price, waiting to be smoothed. */
    private final Map<String, Integer> staleSamples = new ConcurrentHashMap<>();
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
        this.stats = new StatsService(finnhub, alpaca, executor);
        this.corporateActions = new CorporateActionFeed(cacheFile.getParent(), alpaca);
        this.borrowList = new BorrowList(cacheFile.getParent(), alpaca);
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
        service.track(StockConfig.get().tickers);
        if (StockConfig.get().browseCatalog) service.track(Catalog.symbols());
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
            status = MarketHours.clockStatus(System.currentTimeMillis());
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
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                java.util.Set<String> symbols = new java.util.TreeSet<>(watchlist);
                symbols.addAll(quotes.keySet());
                corporateActions.refresh(symbols);
            } catch (RuntimeException e) {
                StockMarket.LOG.error("Unexpected error while fetching dividends and splits", e);
            }
        }, 10, 3600, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                borrowList.refreshIfStale();
            } catch (RuntimeException e) {
                StockMarket.LOG.error("Unexpected error while fetching hard-to-borrow stocks", e);
            }
        }, 25, 3600, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::sampleSafely, 30, SAMPLE_MINUTES * 60L, TimeUnit.SECONDS);
        // The small charts in the stock list come from Alpaca's bars when the server has Alpaca keys.
        scheduler.scheduleWithFixedDelay(this::refreshLinesSafely, 20, 30, TimeUnit.SECONDS);
        boolean batch = bulk().supportsBatch();
        if (batch) {
            // Alpaca: every stock in batches of 50, and what players are looking at every few seconds.
            scheduler.scheduleWithFixedDelay(this::pollAllSafely, 1, config.pollIntervalSeconds, TimeUnit.SECONDS);
            scheduler.scheduleWithFixedDelay(this::pollHotSafely, 5, HOT_BATCH_SECONDS, TimeUnit.SECONDS);
        }
        if (!batch || finnhub.isConfigured()) {
            // Finnhub, one stock per request: everything when it's the only source, otherwise just the
            // stocks the batch source doesn't have.
            scheduler.schedule(this::pollNextLoop, 1, TimeUnit.SECONDS);
        }
        if (config.hasFinnhub() && config.finnhubWebsocket) {
            stream = new FinnhubStream(config.finnhubApiKey.trim(), this::onStreamTrade, scheduler);
            stream.setSymbols(streamSymbols());
            stream.start();
            scheduler.scheduleWithFixedDelay(() -> {
                try {
                    if (stream != null) stream.setSymbols(streamSymbols());
                } catch (RuntimeException e) {
                    StockMarket.LOG.error("Unexpected error while updating the live stream", e);
                }
            }, 10, 10, TimeUnit.SECONDS);
        }
        StockMarket.LOG.info("Tracking {} symbols via {}{}{}", watchlist.size(), primary().name(),
                secondary().map(p -> " (fallback: " + p.name() + ")").orElse(""),
                bulk() != primary() ? "; " + bulk().name() + " refreshes them in batches" : "");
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

    /**
     * Who refreshes every tracked stock: Alpaca's batch snapshots (50 stocks a request) whenever the
     * server has Alpaca keys, even with Finnhub as the primary, since Finnhub's free plan only gets
     * one stock per request. Finnhub still streams live trades and fills in what Alpaca lacks.
     */
    private MarketDataProvider bulk() {
        return alpaca.isConfigured() ? alpaca : primary();
    }

    private Optional<MarketDataProvider> secondary() {
        MarketDataProvider p = primary();
        MarketDataProvider other = p == finnhub ? alpaca : finnhub;
        return other.isConfigured() ? Optional.of(other) : Optional.empty();
    }

    // ----------------------------------------------------------------------------------- polling

    /**
     * Finnhub: one symbol per request, at most one request every {@link #MIN_FINNHUB_SPACING_MS}.
     * Each request goes to the stock that most needs it (see {@link #nextToPoll}).
     */
    private void pollNextLoop() {
        long delay = MIN_FINNHUB_SPACING_MS;
        try {
            long now = System.currentTimeMillis();
            if (now >= backoffUntil) {
                String symbol = nextToPoll(now);
                if (symbol != null) {
                    fetchWithFallback(List.of(symbol));
                } else {
                    delay = 1000; // nothing due yet
                }
            }
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while polling prices", e);
        } finally {
            if (!scheduler.isShutdown()) {
                scheduler.schedule(this::pollNextLoop, delay, TimeUnit.MILLISECONDS);
            }
        }
    }

    /**
     * Picks the next stock to refresh. Two of every three requests go to stocks players are looking
     * at or have orders for (every {@link #HOT_REFRESH_MS} unless they're on the live stream); the
     * rest go round every tracked stock, most overdue first. Stocks on the live stream only need
     * their daily numbers refreshed now and then. With a few hundred stocks a full round takes a few
     * minutes on Finnhub's free plan.
     */
    String nextToPoll(long now) {
        boolean open = status.open() || extendedTrading && status.extended();
        long base = StockConfig.get().pollIntervalSeconds * 1000L;
        java.util.Set<String> hot = hotSymbols(now);
        java.util.Set<String> selected = selectedSymbols(now);
        java.util.Set<String> live = liveSymbols();
        // With a batch source the batches cover everything else; only fill in what they missed.
        boolean onlyMissing = bulk().supportsBatch() && bulk() != finnhub;
        String selectedPick = null;
        long selectedAge = -1;
        String hotPick = null;
        long hotAge = -1;
        String pick = null;
        double best = 1.0;
        for (String s : watchlist) {
            if (onlyMissing && !batchMissing.contains(s)) continue;
            long last = restFetchedAt.getOrDefault(s, 0L);
            long age = now - last;
            boolean isLive = live.contains(s);
            if (selected.contains(s) && !isLive) {
                // The stock open in a ticket comes first, every few seconds.
                if (age >= (open ? SELECTED_REFRESH_MS : 60_000L) && age > selectedAge) {
                    selectedPick = s;
                    selectedAge = age;
                }
                continue;
            }
            if (hot.contains(s) && !isLive) {
                if (age >= (open ? HOT_REFRESH_MS : 2 * 60_000L) && age > hotAge) {
                    hotPick = s;
                    hotAge = age;
                }
                continue;
            }
            long target = !open ? CLOSED_REFRESH_MS : isLive ? base * 5 : base;
            double score = last == 0 ? 1e12 : (double) age / target;
            if (score > best) {
                best = score;
                pick = s;
            }
        }
        if (selectedPick != null) return selectedPick;
        if (hotPick != null && (pick == null || slot.incrementAndGet() % 3 != 0)) return hotPick;
        return pick;
    }

    /** Alpaca: refreshes the stocks players are looking at between full passes. */
    private void pollHotSafely() {
        try {
            long now = System.currentTimeMillis();
            if (now < backoffUntil) return;
            List<String> hot = new ArrayList<>();
            for (String s : hotSymbols(now)) {
                if (now - restFetchedAt.getOrDefault(s, 0L) >= HOT_BATCH_SECONDS * 1000L - 500) hot.add(s);
            }
            if (!hot.isEmpty()) fetchBatch(hot);
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while polling prices", e);
        }
    }

    // ------------------------------------------------------------------------- what to refresh

    /**
     * Remembers which stocks a player is looking at: the one open in their ticket ({@code selected},
     * or null) and their screen's visible rows.
     */
    public void focus(java.util.UUID player, String selected, List<String> symbols) {
        if (symbols.isEmpty() && selected == null) {
            focus.remove(player);
        } else {
            List<String> all = new ArrayList<>();
            if (selected != null) all.add(selected);
            for (String s : symbols) if (!all.contains(s)) all.add(s);
            focus.put(player, new Focus(selected, List.copyOf(all), System.currentTimeMillis()));
        }
    }

    /** The stocks open in players' tickets right now. */
    java.util.Set<String> selectedSymbols(long now) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Focus f : focus.values()) {
            if (f.selected() != null && now - f.at() < FOCUS_TTL_MS) out.add(f.selected());
        }
        out.retainAll(java.util.Set.copyOf(watchlist));
        return out;
    }

    public void forget(java.util.UUID player) {
        focus.remove(player);
    }

    /** Stocks with open limit orders. They need fresh prices so orders fill on time. */
    public void setOrderSymbols(java.util.Set<String> symbols) {
        if (!symbols.equals(orderSymbols)) {
            orderSymbols = java.util.Set.copyOf(symbols);
            track(symbols);
        }
    }

    /** Order symbols, then what players looked at most recently. */
    java.util.Set<String> hotSymbols(long now) {
        java.util.Set<String> hot = new java.util.LinkedHashSet<>(orderSymbols);
        focus.values().removeIf(f -> now - f.at() >= FOCUS_TTL_MS);
        focus.values().stream()
                .filter(f -> now - f.at() < FOCUS_TTL_MS)
                .sorted(java.util.Comparator.comparingLong(Focus::at).reversed())
                .forEach(f -> hot.addAll(f.symbols()));
        hot.retainAll(java.util.Set.copyOf(watchlist));
        return hot;
    }

    private java.util.Set<String> liveSymbols() {
        FinnhubStream s = stream;
        return s != null && s.isConnected() ? s.symbols() : java.util.Set.of();
    }

    /** The 50 stocks on Finnhub's live stream: orders, what players are looking at, then the board's first rows. */
    private List<String> streamSymbols() {
        java.util.Set<String> want = new java.util.LinkedHashSet<>(hotSymbols(System.currentTimeMillis()));
        for (String s : watchlist) {
            if (want.size() >= STREAM_LIMIT) break;
            want.add(s);
        }
        return want.stream().limit(STREAM_LIMIT).toList();
    }

    private void pollAllSafely() {
        try {
            if (System.currentTimeMillis() >= backoffUntil) {
                fetchBatch(List.copyOf(watchlist));
            }
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while polling prices", e);
        }
    }

    /**
     * Fetches many stocks from the batch source. Stocks it doesn't have are left for Finnhub's
     * one-at-a-time loop instead of being asked for all at once, which would use up Finnhub's
     * per-minute limit in one go.
     */
    private Map<String, Quote> fetchBatch(Collection<String> symbols) {
        MarketDataProvider p = bulk();
        if (!p.supportsBatch()) return fetchWithFallback(symbols);
        if (symbols.isEmpty()) return Map.of();
        Map<String, Quote> got;
        try {
            got = new java.util.HashMap<>(p.fetchQuotes(symbols));
            lastError = "";
        } catch (MarketDataProvider.ProviderException e) {
            noteError(p, e);
            return Map.of();
        }
        long now = System.currentTimeMillis();
        for (String s : symbols) {
            if (got.containsKey(s)) {
                batchMissing.remove(s);
            } else if (finnhub.isConfigured() && p != finnhub) {
                batchMissing.add(s);
            } else {
                restFetchedAt.put(s, now); // nobody else will find it; don't ask again right away
            }
        }
        store(got, now);
        return got;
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
        for (String s : symbols) restFetchedAt.put(s, now); // also when not found, so it isn't retried right away
        store(got, now);
        return got;
    }

    /** Saves fetched quotes, keeping a newer streamed price but taking the daily numbers from REST. */
    private void store(Map<String, Quote> got, long now) {
        got.forEach((symbol, q) -> restFetchedAt.put(symbol, now));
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
            status = MarketHours.clockStatus(System.currentTimeMillis());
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
            corporateActions.adjustCloses(this);
            String today = MarketHours.today();
            if (!today.equals(intradayDay)) {
                intraday.clear();
                staleSamples.clear();
                intradayDay = today;
            }
            for (String symbol : watchlist) {
                Quote q = quotes.get(symbol);
                if (q == null) continue;
                List<Float> points = intraday.computeIfAbsent(symbol, k -> new CopyOnWriteArrayList<>());
                if (points.isEmpty() && q.previousClose() > 0) points.add((float) q.previousClose());
                Long before = sampledFetch.put(symbol, q.fetchedAt());
                boolean fresh = before == null || q.fetchedAt() != before;
                addSample(points, (float) q.price(), fresh, symbol);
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

    /**
     * Adds one minute's price. A stock that wasn't refreshed since the last sample repeats its old
     * price for now; when a new price comes in, those repeats are smoothed into a straight line from
     * the old price to the new one, so charts don't show stairs.
     */
    private void addSample(List<Float> points, float price, boolean fresh, String symbol) {
        int stale = staleSamples.getOrDefault(symbol, 0);
        if (fresh) {
            int from = points.size() - 1 - stale;
            if (stale > 0 && from >= 0) {
                float start = points.get(from);
                for (int i = 1; i <= stale; i++) points.set(from + i, start + (price - start) * i / (stale + 1));
            }
            points.add(price);
            staleSamples.put(symbol, 0);
        } else {
            points.add(points.isEmpty() ? price : points.get(points.size() - 1));
            staleSamples.put(symbol, stale + 1);
        }
        while (points.size() > MAX_INTRADAY) points.remove(0);
        staleSamples.put(symbol, Math.min(staleSamples.get(symbol), points.size() - 1));
    }

    /**
     * The latest session's sampled prices per symbol: today's, or the last trading day's until the
     * market opens again (so charts aren't empty at night and on weekends). The first point is the
     * previous close when known.
     */
    public Map<String, List<Float>> intraday() {
        Map<String, List<Float>> copy = new java.util.HashMap<>();
        intraday.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        return copy;
    }

    /** Small charts from Alpaca's bars (see {@link ChartService#lines()}); empty without Alpaca keys. */
    public Map<String, float[]> alpacaLines() {
        return charts.lines();
    }

    private void refreshLinesSafely() {
        try {
            if (charts.refreshLines(watchlist, status.open())) historyVersion.incrementAndGet();
        } catch (RuntimeException e) {
            StockMarket.LOG.error("Unexpected error while fetching the small charts", e);
        }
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

    /** Market cap, P/E, the year's high and low, and volume. */
    public CompletableFuture<StatsService.Stats> stats(String symbol) {
        return stats.stats(symbol);
    }

    /** What borrowing this stock's shares costs a year, in percent (see {@link BorrowRates}). */
    public double borrowRate(String symbol) {
        Quote q = quotes.get(symbol);
        return BorrowRates.yearlyPercent(borrowList.status(symbol), q == null ? 0 : q.price(), stats.marketCap(symbol));
    }

    public boolean easyToBorrow(String symbol) {
        Quote q = quotes.get(symbol);
        return BorrowRates.easy(borrowList.status(symbol), q == null ? 0 : q.price(), stats.marketCap(symbol));
    }

    /** Looks up how big a company is, in the background, for its borrow fee. */
    public CompletableFuture<Void> loadCompany(String symbol) {
        return stats.loadCompany(symbol);
    }

    /** Whether anyone can trade in extended hours now, so prices should stay as fresh as during the day. */
    public void setExtendedTrading(boolean on) {
        extendedTrading = on;
    }

    /** Known dividends and splits. */
    public CorporateActionFeed corporateActions() {
        return corporateActions;
    }

    /** Divides the recorded closes from before a split's date by its rate. */
    void scaleClosesBefore(String symbol, String date, double rate) {
        java.util.TreeMap<String, Float> closes = daily.get(symbol);
        if (closes == null) return;
        synchronized (closes) {
            closes.headMap(date, false).replaceAll((day, close) -> (float) (close / rate));
        }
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
        return fresh(symbol, 30_000);
    }

    /**
     * The cached quote if it is at most {@code maxAgeMs} old, otherwise a new one fetched in the
     * background (falling back to the cached one if the fetch fails). Unlisted symbols that are
     * found are added to the board when the config allows it and there is room.
     */
    public CompletableFuture<Optional<Quote>> fresh(String symbol, long maxAgeMs) {
        Quote cached = quotes.get(symbol);
        if (!hasAnyProvider()) {
            return CompletableFuture.completedFuture(Optional.ofNullable(cached));
        }
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt() <= maxAgeMs) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }
        return CompletableFuture.supplyAsync(() -> {
            Map<String, Quote> got = fetchWithFallback(List.of(symbol));
            Quote q = got.get(symbol);
            if (q != null && !watchlist.contains(symbol) && StockConfig.get().allowUnlistedSymbols) {
                track(List.of(symbol));
            }
            return Optional.ofNullable(q != null ? q : quotes.get(symbol));
        }, scheduler);
    }

    /** Most stocks {@link #freshAll} looks up one at a time, so it leaves most of Finnhub's limit per minute to the rest. */
    private static final int FRESH_ONE_BY_ONE = 20;

    /** Brings many prices up to date in the background: those older than {@code maxAgeMs}, the oldest first. */
    public CompletableFuture<Void> freshAll(Collection<String> symbols, long maxAgeMs) {
        long now = System.currentTimeMillis();
        java.util.function.ToLongFunction<String> fetched = s -> quotes.containsKey(s) ? quotes.get(s).fetchedAt() : 0;
        List<String> old = symbols.stream().distinct().filter(s -> now - fetched.applyAsLong(s) > maxAgeMs)
                .sorted(java.util.Comparator.comparingLong(fetched)).toList();
        if (old.isEmpty() || !hasAnyProvider()) return CompletableFuture.completedFuture(null);
        return CompletableFuture.runAsync(() -> {
            if (bulk().supportsBatch()) fetchBatch(old);
            else fetchWithFallback(old.subList(0, Math.min(old.size(), FRESH_ONE_BY_ONE)));
        }, scheduler);
    }

    /** Adds symbols to the board, in order, while there is room. Returns how many were added. */
    public int track(java.util.Collection<String> symbols) {
        int added = 0;
        synchronized (watchlist) {
            for (String symbol : symbols) {
                if (symbol == null || watchlist.contains(symbol) || watchlist.size() >= StockConfig.MAX_TRACKED) continue;
                watchlist.add(symbol);
                added++;
            }
        }
        return added;
    }

    public boolean addToWatchlist(String symbol) {
        if (track(List.of(symbol)) == 0) return false;
        lookup(symbol);
        return true;
    }

    public boolean removeFromWatchlist(String symbol) {
        return watchlist.remove(symbol);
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
