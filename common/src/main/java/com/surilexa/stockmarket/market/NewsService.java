package com.surilexa.stockmarket.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.provider.Http;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;
import com.surilexa.stockmarket.market.search.SymbolDirectory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Headlines and the day's biggest movers for the News tab. Market headlines come from Finnhub
 * (or Alpaca's news feed without a Finnhub key). Movers come from Alpaca's market-wide screener
 * when the server has Alpaca keys, otherwise from the stocks this server tracks.
 */
public final class NewsService {
    private static final String NO_KEY = "News needs a Finnhub or Alpaca key. A server op can add one with /stock admin setkey.";

    public record Item(String headline, String source, String url, long time, String related, String summary) {}

    public record Mover(String symbol, String name, double price, double changePercent) {}

    public record News(String symbol, List<Mover> gainers, List<Mover> losers, String moversNote, List<Item> items,
                       String error) {}

    private record Cached<T>(T value, long at) {}

    private static final long MARKET_NEWS_TTL = 15 * 60_000L;
    private static final long COMPANY_NEWS_TTL = 30 * 60_000L;
    private static final long MOVERS_TTL = 5 * 60_000L;
    private static final int MAX_ITEMS = 30;
    private static final int MAX_MOVERS = 6;

    private final PriceService prices;
    private final Executor executor;
    private final Map<String, Cached<List<Item>>> newsCache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<List<Item>>> inFlight = new ConcurrentHashMap<>();
    private volatile Cached<List<Mover>[]> wideMovers;
    private volatile String lastError = "";

    NewsService(PriceService prices, Executor executor) {
        this.prices = prices;
        this.executor = executor;
    }

    /** News for one stock, or market news when {@code symbol} is empty, plus today's movers. */
    public CompletableFuture<News> news(String symbol) {
        String key = symbol == null ? "" : symbol;
        CompletableFuture<List<Item>> items = items(key);
        CompletableFuture<List<Mover>[]> movers = CompletableFuture.supplyAsync(this::movers, executor);
        return items.thenCombine(movers, (list, m) -> new News(key, m[0], m[1], moversNote, list, lastError));
    }

    // ------------------------------------------------------------------------------- headlines

    private CompletableFuture<List<Item>> items(String symbol) {
        Cached<List<Item>> c = newsCache.get(symbol);
        long ttl = symbol.isEmpty() ? MARKET_NEWS_TTL : COMPANY_NEWS_TTL;
        if (c != null && System.currentTimeMillis() - c.at() < ttl) return CompletableFuture.completedFuture(c.value());
        return inFlight.computeIfAbsent(symbol, k -> CompletableFuture.supplyAsync(() -> {
            try {
                List<Item> list = fetchItems(symbol);
                newsCache.put(symbol, new Cached<>(list, System.currentTimeMillis()));
                lastError = "";
                return list;
            } catch (MarketDataProvider.ProviderException e) {
                lastError = NO_KEY.equals(e.getMessage()) ? NO_KEY : "News unavailable: " + e.getMessage();
                StockMarket.LOG.debug("News for '{}' failed: {}", symbol, e.getMessage());
                return c != null ? c.value() : List.<Item>of();
            } finally {
                inFlight.remove(symbol);
            }
        }, executor));
    }

    private List<Item> fetchItems(String symbol) throws MarketDataProvider.ProviderException {
        StockConfig config = StockConfig.get();
        if (config.hasFinnhub()) {
            try {
                return symbol.isEmpty() ? finnhubMarketNews(config) : finnhubCompanyNews(config, symbol);
            } catch (MarketDataProvider.ProviderException e) {
                if (!config.hasAlpaca()) throw e;
            }
        }
        if (config.hasAlpaca()) return alpacaNews(config, symbol);
        throw new MarketDataProvider.ProviderException(NO_KEY);
    }

    private List<Item> finnhubMarketNews(StockConfig config) throws MarketDataProvider.ProviderException {
        JsonElement json = Http.getJson("https://finnhub.io/api/v1/news?category=general",
                Map.of("X-Finnhub-Token", config.finnhubApiKey.trim()));
        return parseFinnhub(json);
    }

    private List<Item> finnhubCompanyNews(StockConfig config, String symbol) throws MarketDataProvider.ProviderException {
        LocalDate to = LocalDate.now(ZoneId.of("America/New_York"));
        LocalDate from = to.minusDays(7);
        JsonElement json = Http.getJson("https://finnhub.io/api/v1/company-news?symbol=" + enc(symbol) + "&from=" + from + "&to=" + to,
                Map.of("X-Finnhub-Token", config.finnhubApiKey.trim()));
        return parseFinnhub(json);
    }

    private static List<Item> parseFinnhub(JsonElement json) throws MarketDataProvider.ProviderException {
        if (!json.isJsonArray()) throw new MarketDataProvider.ProviderException("unexpected news response");
        List<Item> out = new ArrayList<>();
        for (JsonElement e : json.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String headline = str(o, "headline");
            if (headline.isEmpty()) continue;
            out.add(new Item(clip(headline, 200), clip(str(o, "source"), 40), safeUrl(str(o, "url")),
                    (long) num(o, "datetime"), clip(str(o, "related"), 60), clip(str(o, "summary"), 400)));
        }
        out.sort(Comparator.comparingLong(Item::time).reversed());
        return out.size() > MAX_ITEMS ? List.copyOf(out.subList(0, MAX_ITEMS)) : List.copyOf(out);
    }

    private List<Item> alpacaNews(StockConfig config, String symbol) throws MarketDataProvider.ProviderException {
        String url = "https://data.alpaca.markets/v1beta1/news?limit=" + MAX_ITEMS + "&sort=desc"
                + (symbol.isEmpty() ? "" : "&symbols=" + enc(symbol));
        JsonElement json = Http.getJson(url, alpacaHeaders(config));
        if (!json.isJsonObject() || !json.getAsJsonObject().has("news")) throw new MarketDataProvider.ProviderException("unexpected news response");
        List<Item> out = new ArrayList<>();
        for (JsonElement e : json.getAsJsonObject().getAsJsonArray("news")) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String headline = str(o, "headline");
            if (headline.isEmpty()) continue;
            long time = 0;
            try {
                time = Instant.parse(str(o, "created_at")).getEpochSecond();
            } catch (RuntimeException ignored) {
                // leave 0
            }
            List<String> symbols = new ArrayList<>();
            if (o.has("symbols") && o.get("symbols").isJsonArray()) {
                for (JsonElement s : o.getAsJsonArray("symbols")) symbols.add(s.getAsString());
            }
            out.add(new Item(clip(headline, 200), clip(str(o, "source"), 40), safeUrl(str(o, "url")), time,
                    clip(String.join(",", symbols), 60), clip(stripHtml(str(o, "summary")), 400)));
        }
        return List.copyOf(out);
    }

    // ---------------------------------------------------------------------------------- movers

    private volatile String moversNote = "";

    @SuppressWarnings("unchecked")
    private List<Mover>[] movers() {
        StockConfig config = StockConfig.get();
        if (config.hasAlpaca()) {
            Cached<List<Mover>[]> c = wideMovers;
            if (c != null && System.currentTimeMillis() - c.at() < MOVERS_TTL) {
                moversNote = "Whole US market";
                return c.value();
            }
            try {
                JsonElement json = Http.getJson("https://data.alpaca.markets/v1beta1/screener/stocks/movers?top=20", alpacaHeaders(config));
                if (json.isJsonObject()) {
                    List<Mover>[] m = new List[]{parseMovers(json.getAsJsonObject(), "gainers"), parseMovers(json.getAsJsonObject(), "losers")};
                    if (!m[0].isEmpty() || !m[1].isEmpty()) {
                        wideMovers = new Cached<>(m, System.currentTimeMillis());
                        moversNote = "Whole US market";
                        return m;
                    }
                }
            } catch (MarketDataProvider.ProviderException e) {
                StockMarket.LOG.debug("Alpaca movers failed: {}", e.getMessage());
            }
        }
        // Stocks this server tracks, by today's change.
        List<Mover> all = new ArrayList<>();
        prices.snapshot().forEach((symbol, q) -> {
            if (q.previousClose() > 0 && q.price() > 0) {
                all.add(new Mover(symbol, SymbolDirectory.name(symbol).orElse(""), q.price(), q.changePercent()));
            }
        });
        all.sort(Comparator.comparingDouble(Mover::changePercent).reversed());
        List<Mover> gainers = new ArrayList<>();
        List<Mover> losers = new ArrayList<>();
        for (Mover m : all) if (m.changePercent() > 0 && gainers.size() < MAX_MOVERS) gainers.add(m);
        for (int i = all.size() - 1; i >= 0; i--) {
            Mover m = all.get(i);
            if (m.changePercent() < 0 && losers.size() < MAX_MOVERS) losers.add(m);
        }
        moversNote = "Stocks tracked on this server";
        return new List[]{gainers, losers};
    }

    private static List<Mover> parseMovers(JsonObject root, String field) {
        List<Mover> out = new ArrayList<>();
        if (!root.has(field) || !root.get(field).isJsonArray()) return out;
        for (JsonElement e : root.getAsJsonArray(field)) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String symbol = str(o, "symbol");
            double price = num(o, "price");
            // Skip penny stocks and odd listings so the list shows companies people know.
            if (symbol.isEmpty() || price < 2 || symbol.length() > 5) continue;
            out.add(new Mover(symbol, SymbolDirectory.name(symbol).orElse(""), price, num(o, "percent_change")));
            if (out.size() >= MAX_MOVERS) break;
        }
        return out;
    }

    // --------------------------------------------------------------------------------- helpers

    private static Map<String, String> alpacaHeaders(StockConfig c) {
        return Map.of("APCA-API-KEY-ID", c.alpacaApiKeyId.trim(), "APCA-API-SECRET-KEY", c.alpacaApiSecretKey.trim());
    }

    private static String str(JsonObject o, String field) {
        JsonElement e = o.get(field);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? "" : e.getAsString().trim();
    }

    private static double num(JsonObject o, String field) {
        JsonElement e = o.get(field);
        try {
            return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static String clip(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "\u2026" : s;
    }

    /** Only plain https links are passed to players; anything else is dropped. */
    static String safeUrl(String url) {
        return url.startsWith("https://") && url.length() <= 500 && !url.contains(" ") ? url : "";
    }

    private static String stripHtml(String s) {
        return s.replaceAll("<[^>]*>", "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").trim();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
