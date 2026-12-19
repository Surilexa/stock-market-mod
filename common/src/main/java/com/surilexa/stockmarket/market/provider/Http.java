package com.surilexa.stockmarket.market.provider;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.surilexa.stockmarket.StockMarket;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Shared HTTP client for market data requests.
 *
 * <p><b>Virtual money only.</b> This mod never places real orders or moves real money. Every
 * request goes through {@link #getJson}, which only sends GET requests and only to the read-only
 * market data endpoints listed in {@link #isReadOnlyMarketData}. Anything else is refused before
 * it leaves the server.
 */
public final class Http {
    public static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {}

    public static JsonElement getJson(String url, Map<String, String> headers) throws MarketDataProvider.ProviderException {
        URI uri = URI.create(url);
        if (!isReadOnlyMarketData(uri)) {
            throw new MarketDataProvider.ProviderException("Refused request to " + uri.getHost() + uri.getPath()
                    + ": only read-only market data requests are allowed");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .header("User-Agent", StockMarket.MOD_ID + "-minecraft-mod")
                .GET();
        headers.forEach(builder::header);
        HttpResponse<String> response;
        try {
            response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new MarketDataProvider.ProviderException("Network error: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MarketDataProvider.ProviderException("Interrupted", e);
        }
        int status = response.statusCode();
        if (status == 429) {
            throw new MarketDataProvider.ProviderException("Rate limited (HTTP 429)", true);
        }
        if (status == 401 || status == 403) {
            throw new MarketDataProvider.ProviderException("API key rejected (HTTP " + status + ")");
        }
        if (status / 100 != 2) {
            throw new MarketDataProvider.ProviderException("HTTP " + status);
        }
        try {
            return JsonParser.parseString(response.body());
        } catch (RuntimeException e) {
            throw new MarketDataProvider.ProviderException("Bad JSON from server", e);
        }
    }

    /**
     * True only for the endpoints this mod reads: prices, history, company numbers, dividends and
     * splits, news, movers, the symbol list, market status and the clock. Notably excludes Alpaca's
     * orders, positions and account endpoints, so real trades are impossible even if someone
     * configures live brokerage keys.
     */
    public static boolean isReadOnlyMarketData(URI uri) {
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null) return false;
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();
        return switch (host) {
            case "finnhub.io" -> path.equals("/api/v1/quote") || path.equals("/api/v1/stock/market-status")
                    || path.equals("/api/v1/stock/symbol") || path.equals("/api/v1/stock/metric")
                    || path.equals("/api/v1/news") || path.equals("/api/v1/company-news");
            case "data.alpaca.markets" -> path.equals("/v2/stocks/snapshots") || path.equals("/v2/stocks/bars")
                    || path.equals("/v1/corporate-actions") || path.equals("/v1beta1/news")
                    || path.equals("/v1beta1/screener/stocks/movers");
            // The asset list is public reference data (names and tickers); orders, positions and account stay refused.
            case "paper-api.alpaca.markets" -> path.equals("/v2/clock") || path.equals("/v2/assets");
            default -> false;
        };
    }
}
