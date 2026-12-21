package com.surilexa.stockmarket.market.provider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.CorporateAction;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Alpaca Market Data API v2 (https://docs.alpaca.markets/docs/about-market-data-api).
 * Fetches many symbols per request through the snapshots endpoint.
 */
public final class AlpacaProvider implements MarketDataProvider {
    private static final String DATA_BASE = "https://data.alpaca.markets/v2";
    private static final String TRADING_BASE = "https://paper-api.alpaca.markets/v2";
    private static final String ACTIONS_URL = "https://data.alpaca.markets/v1/corporate-actions";
    private static final int BATCH_SIZE = 50;

    @Override
    public String name() {
        return "Alpaca";
    }

    @Override
    public boolean isConfigured() {
        return StockConfig.get().hasAlpaca();
    }

    @Override
    public boolean supportsBatch() {
        return true;
    }

    @Override
    public Map<String, Quote> fetchQuotes(Collection<String> symbols) throws ProviderException {
        Map<String, Quote> result = new LinkedHashMap<>();
        List<String> list = List.copyOf(symbols);
        for (int i = 0; i < list.size(); i += BATCH_SIZE) {
            List<String> batch = list.subList(i, Math.min(list.size(), i + BATCH_SIZE));
            String url = DATA_BASE + "/stocks/snapshots?symbols=" + URLEncoder.encode(String.join(",", batch), StandardCharsets.UTF_8)
                    + "&feed=" + URLEncoder.encode(StockConfig.get().alpacaFeed, StandardCharsets.UTF_8);
            JsonElement json = Http.getJson(url, headers());
            if (!json.isJsonObject()) {
                throw new ProviderException("Unexpected snapshot response");
            }
            JsonObject root = json.getAsJsonObject();
            if (root.has("snapshots") && root.get("snapshots").isJsonObject()) {
                root = root.getAsJsonObject("snapshots");
            }
            long now = System.currentTimeMillis();
            for (String symbol : batch) {
                JsonElement e = root.get(symbol);
                if (e == null || !e.isJsonObject()) continue;
                Quote q = parseSnapshot(symbol, e.getAsJsonObject(), now);
                if (q != null) result.put(symbol, q);
            }
        }
        return result;
    }

    private Quote parseSnapshot(String symbol, JsonObject snap, long now) {
        JsonObject trade = obj(snap, "latestTrade");
        JsonObject daily = obj(snap, "dailyBar");
        JsonObject prev = obj(snap, "prevDailyBar");
        double price = trade != null ? FinnhubProvider.num(trade, "p") : 0;
        double prevClose = prev != null ? FinnhubProvider.num(prev, "c") : 0;
        if (price <= 0 && daily != null) price = FinnhubProvider.num(daily, "c");
        if (price <= 0) return null;
        long time = now;
        if (trade != null && trade.has("t")) {
            try {
                time = Instant.parse(trade.get("t").getAsString()).toEpochMilli();
            } catch (DateTimeParseException ignored) {
            }
        }
        double open = daily != null ? FinnhubProvider.num(daily, "o") : 0;
        double high = daily != null ? FinnhubProvider.num(daily, "h") : 0;
        double low = daily != null ? FinnhubProvider.num(daily, "l") : 0;
        return new Quote(symbol, price, prevClose, open, high, low, time, now, name());
    }

    @Override
    public MarketStatus fetchMarketStatus() throws ProviderException {
        JsonObject o = Http.getJson(TRADING_BASE + "/clock", headers()).getAsJsonObject();
        boolean open = o.has("is_open") && o.get("is_open").getAsBoolean();
        long now = System.currentTimeMillis();
        return new MarketStatus(open, open ? "regular" : closedSession(o, now), now);
    }

    static String closedSession(JsonObject clock, long now) {
        String session = MarketHours.session(now);
        if (session.equals("regular")) return "closed";
        if (session.equals("pre-market") && clock.has("next_open") && !clock.get("next_open").isJsonNull()
                && !clock.get("next_open").getAsString().startsWith(MarketHours.dateOf(now))) {
            return "closed";
        }
        return session;
    }

    public Map<String, Boolean> fetchBorrowStatus() throws ProviderException {
        JsonElement json = Http.getJson(TRADING_BASE + "/assets?status=active&asset_class=us_equity", headers());
        if (!json.isJsonArray()) throw new ProviderException("Unexpected asset list response");
        Map<String, Boolean> out = new java.util.HashMap<>();
        for (JsonElement e : json.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            JsonElement symbol = o.get("symbol");
            JsonElement status = o.get("borrow_status");
            if (symbol == null || symbol.isJsonNull() || status == null || status.isJsonNull()) continue;
            String s = status.getAsString();
            if (s.equals("easy_to_borrow") || s.equals("hard_to_borrow")) out.put(symbol.getAsString(), s.equals("hard_to_borrow"));
        }
        return out;
    }

    @Override
    public List<com.surilexa.stockmarket.market.search.SymbolInfo> fetchSymbols() throws ProviderException {
        JsonElement json = Http.getJson(TRADING_BASE + "/assets?status=active&asset_class=us_equity", headers());
        if (!json.isJsonArray()) throw new ProviderException("Unexpected asset list response");
        List<com.surilexa.stockmarket.market.search.SymbolInfo> out = new java.util.ArrayList<>();
        for (JsonElement e : json.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            JsonElement symbol = o.get("symbol");
            JsonElement name = o.get("name");
            if (symbol == null || symbol.isJsonNull() || name == null || name.isJsonNull()) continue;
            String s = symbol.getAsString().trim();
            if (s.isEmpty() || s.length() > 10) continue;
            out.add(new com.surilexa.stockmarket.market.search.SymbolInfo(s, name.getAsString().trim(), null, false));
        }
        return out;
    }

    public record Bar(long time, double close) {}

    public List<Bar> fetchBars(String symbol, String timeframe, Instant start) throws ProviderException {
        return fetchBars(List.of(symbol), timeframe, start).getOrDefault(symbol, List.of());
    }

    public Map<String, List<Bar>> fetchBars(Collection<String> symbols, String timeframe, Instant start) throws ProviderException {
        Map<String, List<Bar>> out = new LinkedHashMap<>();
        if (symbols.isEmpty()) return out;
        String pageToken = null;
        for (int page = 0; page < 10; page++) {
            String url = DATA_BASE + "/stocks/bars?symbols=" + URLEncoder.encode(String.join(",", symbols), StandardCharsets.UTF_8)
                    + "&timeframe=" + timeframe
                    + "&start=" + URLEncoder.encode(start.toString(), StandardCharsets.UTF_8)
                    + "&limit=10000&adjustment=split&sort=asc"
                    + "&feed=" + URLEncoder.encode(StockConfig.get().alpacaFeed, StandardCharsets.UTF_8)
                    + (pageToken != null ? "&page_token=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8) : "");
            JsonElement json = Http.getJson(url, headers());
            if (!json.isJsonObject()) throw new ProviderException("Unexpected bars response");
            JsonObject root = json.getAsJsonObject();
            JsonObject bars = obj(root, "bars");
            if (bars != null) parseBars(bars, out);
            JsonElement next = root.get("next_page_token");
            if (next == null || next.isJsonNull() || next.getAsString().isEmpty()) break;
            pageToken = next.getAsString();
        }
        return out;
    }

    static void parseBars(JsonObject bars, Map<String, List<Bar>> out) {
        for (Map.Entry<String, JsonElement> entry : bars.entrySet()) {
            if (!entry.getValue().isJsonArray()) continue;
            List<Bar> list = out.computeIfAbsent(entry.getKey(), k -> new java.util.ArrayList<>());
            for (JsonElement e : entry.getValue().getAsJsonArray()) {
                if (!e.isJsonObject()) continue;
                JsonObject b = e.getAsJsonObject();
                try {
                    long t = Instant.parse(b.get("t").getAsString()).getEpochSecond();
                    double c = FinnhubProvider.num(b, "c");
                    if (c > 0) list.add(new Bar(t, c));
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    public record DayBar(long time, double high, double low, double close, double volume) {}

    private volatile boolean wholeMarketRefused;

    public List<DayBar> fetchDailyBars(String symbol, Instant start) throws ProviderException {
        if (!wholeMarketRefused) {
            try {
                return dailyBars(symbol, start, "sip", true);
            } catch (ProviderException e) {
                if (e.isRateLimited()) throw e;
                wholeMarketRefused = true;
            }
        }
        return dailyBars(symbol, start, StockConfig.get().alpacaFeed, false);
    }

    private List<DayBar> dailyBars(String symbol, Instant start, String feed, boolean volume) throws ProviderException {
        Instant end = Instant.now().minusSeconds(16 * 60);
        JsonElement json = Http.getJson(DATA_BASE + "/stocks/bars?symbols=" + URLEncoder.encode(symbol, StandardCharsets.UTF_8)
                + "&timeframe=1Day&limit=10000&adjustment=split&sort=asc"
                + "&start=" + URLEncoder.encode(start.toString(), StandardCharsets.UTF_8)
                + "&end=" + URLEncoder.encode(end.toString(), StandardCharsets.UTF_8)
                + "&feed=" + URLEncoder.encode(feed, StandardCharsets.UTF_8), headers());
        JsonObject bars = json.isJsonObject() ? obj(json.getAsJsonObject(), "bars") : null;
        List<DayBar> out = new java.util.ArrayList<>();
        if (bars == null || !bars.has(symbol) || !bars.get(symbol).isJsonArray()) return out;
        for (JsonElement e : bars.getAsJsonArray(symbol)) {
            if (!e.isJsonObject()) continue;
            JsonObject b = e.getAsJsonObject();
            try {
                out.add(new DayBar(Instant.parse(b.get("t").getAsString()).getEpochSecond(), FinnhubProvider.num(b, "h"),
                        FinnhubProvider.num(b, "l"), FinnhubProvider.num(b, "c"), volume ? FinnhubProvider.num(b, "v") : 0));
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    public List<CorporateAction> fetchCorporateActions(Collection<String> symbols, LocalDate start, LocalDate end)
            throws ProviderException {
        Map<String, CorporateAction> out = new LinkedHashMap<>();
        String pageToken = null;
        for (int page = 0; page < 10; page++) {
            String url = ACTIONS_URL + "?symbols=" + URLEncoder.encode(String.join(",", symbols), StandardCharsets.UTF_8)
                    + "&types=cash_dividend,stock_dividend,forward_split,reverse_split&start=" + start + "&end=" + end + "&limit=1000"
                    + (pageToken != null ? "&page_token=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8) : "");
            JsonElement json = Http.getJson(url, headers());
            if (!json.isJsonObject()) throw new ProviderException("Unexpected corporate actions response");
            JsonObject root = json.getAsJsonObject();
            JsonObject groups = obj(root, "corporate_actions");
            if (groups != null) parseCorporateActions(groups, out);
            JsonElement next = root.get("next_page_token");
            if (next == null || next.isJsonNull() || next.getAsString().isEmpty()) break;
            pageToken = next.getAsString();
        }
        return List.copyOf(out.values());
    }

    static void parseCorporateActions(JsonObject groups, Map<String, CorporateAction> out) {
        for (String group : List.of("cash_dividends", "stock_dividends", "forward_splits", "reverse_splits")) {
            JsonElement list = groups.get(group);
            if (list == null || !list.isJsonArray()) continue;
            for (JsonElement e : list.getAsJsonArray()) {
                try {
                    JsonObject o = e.getAsJsonObject();
                    CorporateAction a;
                    if (group.equals("cash_dividends")) {
                        JsonElement currency = o.get("currency");
                        boolean dollars = currency == null || currency.isJsonNull() || currency.getAsString().isBlank()
                                || currency.getAsString().equalsIgnoreCase("USD");
                        if (!dollars) continue;
                        a = new CorporateAction(o.get("symbol").getAsString(), CorporateAction.Kind.DIVIDEND, o.get("ex_date").getAsString(),
                                o.get("rate").getAsBigDecimal(), o.has("special") && o.get("special").getAsBoolean());
                    } else {
                        BigDecimal rate = group.equals("stock_dividends") ? o.get("rate").getAsBigDecimal()
                                : o.get("new_rate").getAsBigDecimal().divide(o.get("old_rate").getAsBigDecimal(), MathContext.DECIMAL64);
                        a = new CorporateAction(o.get("symbol").getAsString(), CorporateAction.Kind.SPLIT, o.get("ex_date").getAsString(),
                                rate, false);
                    }
                    if (!a.valid()) continue;
                    out.merge(a.key(), a, (x, y) -> x.isSplit() || x.rate().compareTo(y.rate()) == 0 ? x
                            : new CorporateAction(x.symbol(), x.kind(), x.exDate(), x.rate().add(y.rate()), x.special()));
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    public static void check(String keyId, String secret) throws ProviderException {
        JsonElement json = Http.getJson(TRADING_BASE + "/clock", Map.of("APCA-API-KEY-ID", keyId, "APCA-API-SECRET-KEY", secret));
        if (!json.isJsonObject() || !json.getAsJsonObject().has("is_open")) throw new ProviderException("unexpected answer");
    }

    private static Map<String, String> headers() {
        StockConfig c = StockConfig.get();
        return Map.of("APCA-API-KEY-ID", c.alpacaApiKeyId.trim(), "APCA-API-SECRET-KEY", c.alpacaApiSecretKey.trim());
    }

    private static JsonObject obj(JsonObject parent, String field) {
        JsonElement e = parent.get(field);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }
}
