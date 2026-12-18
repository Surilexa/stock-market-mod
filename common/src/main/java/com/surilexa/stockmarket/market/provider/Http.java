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

/** Shared HTTP client for market data requests. */
public final class Http {
    public static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {}

    public static JsonElement getJson(String url, Map<String, String> headers) throws MarketDataProvider.ProviderException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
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
}
