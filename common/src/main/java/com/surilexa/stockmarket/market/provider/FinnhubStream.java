package com.surilexa.stockmarket.market.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.surilexa.stockmarket.StockMarket;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Live trades from Finnhub's websocket (wss://ws.finnhub.io). The free tier allows one connection
 * and 50 subscribed symbols. Reconnects with backoff if the connection drops.
 */
public final class FinnhubStream implements WebSocket.Listener {
    public interface TradeSink {
        void onTrade(String symbol, double price, long timestamp);
    }

    private final String apiKey;
    private final TradeSink sink;
    private final ScheduledExecutorService scheduler;
    private final Set<String> subscribed = ConcurrentHashMap.newKeySet();
    private final StringBuilder partial = new StringBuilder();
    private volatile WebSocket socket;
    private volatile boolean closed;
    private int failures;

    public FinnhubStream(String apiKey, TradeSink sink, ScheduledExecutorService scheduler) {
        this.apiKey = apiKey;
        this.sink = sink;
        this.scheduler = scheduler;
    }

    public void start() {
        connect();
    }

    public boolean isConnected() {
        WebSocket ws = socket;
        return ws != null && !ws.isOutputClosed() && !ws.isInputClosed();
    }

    private void connect() {
        if (closed) return;
        URI uri = URI.create("wss://ws.finnhub.io?token=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8));
        Http.CLIENT.newWebSocketBuilder()
                .buildAsync(uri, this)
                .whenComplete((ws, error) -> {
                    if (error != null) {
                        StockMarket.LOG.warn("Finnhub websocket connect failed: {}", error.getMessage());
                        scheduleReconnect();
                    }
                });
    }

    private void scheduleReconnect() {
        if (closed) return;
        socket = null;
        failures++;
        long delay = Math.min(300, 5L * (1L << Math.min(failures, 6)));
        scheduler.schedule(this::connect, delay, TimeUnit.SECONDS);
    }

    /** The symbols currently subscribed. */
    public Set<String> symbols() {
        return Set.copyOf(subscribed);
    }

    /** Makes the subscription set match {@code symbols}. */
    public synchronized void setSymbols(Collection<String> symbols) {
        WebSocket ws = socket;
        for (String s : Set.copyOf(subscribed)) {
            if (!symbols.contains(s)) {
                subscribed.remove(s);
                if (ws != null) send(ws, "unsubscribe", s);
            }
        }
        for (String s : symbols) {
            if (subscribed.add(s) && ws != null) {
                send(ws, "subscribe", s);
            }
        }
    }

    private static void send(WebSocket ws, String type, String symbol) {
        JsonObject msg = new JsonObject();
        msg.addProperty("type", type);
        msg.addProperty("symbol", symbol);
        ws.sendText(msg.toString(), true);
    }

    public void close() {
        closed = true;
        WebSocket ws = socket;
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "server stopping");
        }
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        socket = webSocket;
        failures = 0;
        StockMarket.LOG.info("Connected to Finnhub live trade stream");
        for (String s : subscribed) {
            send(webSocket, "subscribe", s);
        }
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            String text = partial.toString();
            partial.setLength(0);
            handle(text);
        }
        webSocket.request(1);
        return null;
    }

    private void handle(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            String type = o.has("type") ? o.get("type").getAsString() : "";
            if ("trade".equals(type) && o.has("data")) {
                JsonArray trades = o.getAsJsonArray("data");
                // Only the newest trade per symbol in this batch matters.
                java.util.Map<String, double[]> latest = new java.util.HashMap<>();
                for (JsonElement e : trades) {
                    JsonObject t = e.getAsJsonObject();
                    String symbol = t.get("s").getAsString();
                    double price = t.get("p").getAsDouble();
                    long time = t.get("t").getAsLong();
                    double[] prev = latest.get(symbol);
                    if (prev == null || time >= prev[1]) {
                        latest.put(symbol, new double[]{price, time});
                    }
                }
                latest.forEach((symbol, v) -> sink.onTrade(symbol, v[0], (long) v[1]));
            } else if ("error".equals(type)) {
                StockMarket.LOG.warn("Finnhub stream error: {}", o.has("msg") ? o.get("msg").getAsString() : text);
            }
        } catch (RuntimeException e) {
            StockMarket.LOG.debug("Ignoring unreadable Finnhub message: {}", text);
        }
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        if (!closed) {
            StockMarket.LOG.warn("Finnhub stream closed ({} {}), reconnecting", statusCode, reason);
            scheduleReconnect();
        }
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        if (!closed) {
            StockMarket.LOG.warn("Finnhub stream error: {}", error.getMessage());
            scheduleReconnect();
        }
    }
}
