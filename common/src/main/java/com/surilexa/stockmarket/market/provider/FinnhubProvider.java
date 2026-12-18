package com.surilexa.stockmarket.market.provider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.Quote;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Finnhub REST API (https://finnhub.io/docs/api). The free tier allows 60 requests a minute and
 * one quote per request, so {@link com.surilexa.stockmarket.market.PriceService} spreads requests out.
 */
public final class FinnhubProvider implements MarketDataProvider {
    private static final String BASE = "https://finnhub.io/api/v1";

    @Override
    public String name() {
        return "Finnhub";
    }

    @Override
    public boolean isConfigured() {
        return StockConfig.get().hasFinnhub();
    }

    @Override
    public boolean supportsBatch() {
        return false;
    }

    @Override
    public Map<String, Quote> fetchQuotes(Collection<String> symbols) throws ProviderException {
        Map<String, Quote> result = new LinkedHashMap<>();
        for (String symbol : symbols) {
            Quote quote = fetchQuote(symbol);
            if (quote != null) {
                result.put(symbol, quote);
            }
        }
        return result;
    }

    private Quote fetchQuote(String symbol) throws ProviderException {
        JsonElement json = Http.getJson(BASE + "/quote?symbol=" + encode(symbol), Map.of("X-Finnhub-Token", key()));
        if (!json.isJsonObject()) {
            throw new ProviderException("Unexpected quote response");
        }
        JsonObject o = json.getAsJsonObject();
        double price = num(o, "c");
        double prevClose = num(o, "pc");
        if (price <= 0 && prevClose <= 0) {
            return null; // Finnhub answers unknown symbols with all zeros.
        }
        long t = (long) num(o, "t") * 1000L;
        long now = System.currentTimeMillis();
        return new Quote(symbol, price > 0 ? price : prevClose, prevClose, num(o, "o"), num(o, "h"), num(o, "l"),
                t > 0 ? t : now, now, name());
    }

    @Override
    public MarketStatus fetchMarketStatus() throws ProviderException {
        JsonElement json = Http.getJson(BASE + "/stock/market-status?exchange=US", Map.of("X-Finnhub-Token", key()));
        JsonObject o = json.getAsJsonObject();
        boolean open = o.has("isOpen") && !o.get("isOpen").isJsonNull() && o.get("isOpen").getAsBoolean();
        String session = o.has("session") && !o.get("session").isJsonNull() ? o.get("session").getAsString() : (open ? "regular" : "closed");
        return new MarketStatus(open, session, System.currentTimeMillis());
    }

    private static String key() {
        return StockConfig.get().finnhubApiKey.trim();
    }

    static double num(JsonObject o, String field) {
        JsonElement e = o.get(field);
        return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
