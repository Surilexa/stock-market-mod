package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import net.minecraft.client.Minecraft;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Latest prices and portfolio received from the server. Client thread only. */
public final class ClientMarketData {
    private static Payloads.MarketSnapshot snapshot;
    private static Payloads.Portfolio portfolio;
    private static Map<String, Payloads.QuoteEntry> bySymbol = Map.of();
    private static String feedback = "";
    private static boolean feedbackSuccess;
    private static long feedbackAt;
    private static Map<String, float[]> history = Map.of();
    private static final Map<String, Payloads.ChartData> charts = new HashMap<>();
    private static final Map<String, Long> chartReceivedAt = new HashMap<>();
    private static final Map<String, Long> chartRequestedAt = new HashMap<>();
    private static final long[] CHART_REFRESH_MS = {30_000, 300_000, 900_000, 3_600_000};

    private ClientMarketData() {}

    public static void onSnapshot(Payloads.MarketSnapshot s) {
        snapshot = s;
        Map<String, Payloads.QuoteEntry> map = new HashMap<>();
        s.quotes().forEach(q -> map.put(q.symbol(), q));
        bySymbol = map;
    }

    private static Payloads.Leaderboard leaderboard;
    private static long leaderboardRequestedAt;

    public static void onLeaderboard(Payloads.Leaderboard l) {
        leaderboard = l;
    }

    /** Makes the next {@link #leaderboard()} call ask the server right away. */
    public static void requestLeaderboard() {
        leaderboardRequestedAt = 0;
    }

    /**
     * The latest leaderboard, or null until it arrives. Asks the server for a new one every 10
     * seconds while something keeps calling this (the Leaderboard app does, every frame).
     */
    public static Payloads.Leaderboard leaderboard() {
        long now = System.currentTimeMillis();
        if (now - leaderboardRequestedAt > 10_000) {
            leaderboardRequestedAt = now;
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(Payloads.LeaderboardRequest.INSTANCE);
        }
        return leaderboard;
    }

    public static void onHistory(Payloads.PriceHistory h) {
        history = h.points();
    }

    /** Today's sampled prices for {@code symbol}, oldest first, or an empty array. */
    public static float[] history(String symbol) {
        float[] points = history.get(symbol);
        return points == null ? new float[0] : points;
    }

    public static void onChart(Payloads.ChartData c) {
        String key = c.symbol() + "|" + c.range();
        charts.put(key, c);
        chartReceivedAt.put(key, System.currentTimeMillis());
    }

    /**
     * The latest chart for the symbol and range, or null while it loads. Asks the server for it when
     * missing or old, at most every few seconds, so this can be called every frame.
     */
    public static Payloads.ChartData chart(String symbol, int range) {
        String key = symbol + "|" + range;
        long now = System.currentTimeMillis();
        Long received = chartReceivedAt.get(key);
        boolean stale = received == null || now - received > CHART_REFRESH_MS[Math.max(0, Math.min(3, range))];
        Long requested = chartRequestedAt.get(key);
        if (stale && (requested == null || now - requested > 5000)) {
            chartRequestedAt.put(key, now);
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(new Payloads.ChartRequest(symbol, range));
        }
        return charts.get(key);
    }

    private static final Map<String, Payloads.KeyStats> stats = new HashMap<>();
    private static final Map<String, Long> statsReceivedAt = new HashMap<>();
    private static final Map<String, Long> statsRequestedAt = new HashMap<>();
    private static Payloads.WorthData worth;
    private static long worthRequestedAt;

    public static void onStats(Payloads.KeyStats s) {
        stats.put(s.symbol(), s);
        statsReceivedAt.put(s.symbol(), System.currentTimeMillis());
    }

    /** A stock's key numbers, or null while they load. Asks the server when missing or older than 5 minutes. */
    public static Payloads.KeyStats stats(String symbol) {
        long now = System.currentTimeMillis();
        Long received = statsReceivedAt.get(symbol);
        Long requested = statsRequestedAt.get(symbol);
        if ((received == null || now - received > 300_000) && (requested == null || now - requested > 3_000)) {
            statsRequestedAt.put(symbol, now);
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(new Payloads.StatsRequest(symbol));
        }
        return stats.get(symbol);
    }

    public static void onWorth(Payloads.WorthData w) {
        worth = w;
    }

    /** The player's net worth over time, or null until it arrives. Asks for it again every minute while it's shown. */
    public static Payloads.WorthData worth() {
        long now = System.currentTimeMillis();
        if (now - worthRequestedAt > (worth == null ? 3_000 : 60_000)) {
            worthRequestedAt = now;
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(Payloads.WorthRequest.INSTANCE);
        }
        return worth;
    }

    private static final Map<String, Payloads.NewsData> news = new HashMap<>();
    private static final Map<String, Long> newsReceivedAt = new HashMap<>();
    private static final Map<String, Long> newsRequestedAt = new HashMap<>();

    public static void onNews(Payloads.NewsData n) {
        news.put(n.symbol(), n);
        newsReceivedAt.put(n.symbol(), System.currentTimeMillis());
    }

    /** Headlines for a stock, or the market when {@code symbol} is empty. Asks the server when missing or older than 5 minutes. */
    public static Payloads.NewsData news(String symbol) {
        long now = System.currentTimeMillis();
        Long received = newsReceivedAt.get(symbol);
        Long requested = newsRequestedAt.get(symbol);
        // The server answers one news request a second per player, so a request sent right after
        // another can go unanswered: ask again soon while nothing has arrived yet.
        long retry = received == null ? 1_500 : 10_000;
        if ((received == null || now - received > 300_000) && (requested == null || now - requested > retry)) {
            newsRequestedAt.put(symbol, now);
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(new Payloads.NewsRequest(symbol));
        }
        return news.get(symbol);
    }

    /** Whether trade amounts are typed in dollars (true) or shares. Shared by the Phone and the Computer. */
    public static boolean dollarMode = true;

    public static void onSearchResults(Payloads.SearchResults r) {
        if (Minecraft.getInstance().gui.screen() instanceof SearchResultsListener listener) {
            listener.onSearchResults(r);
        }
    }

    /** A screen that shows search results. */
    public interface SearchResultsListener {
        void onSearchResults(Payloads.SearchResults results);
    }

    public static List<Payloads.Activity> activity() {
        return portfolio == null ? List.of() : portfolio.history();
    }

    public static void onPortfolio(Payloads.Portfolio p) {
        portfolio = p;
    }

    public static void onFeedback(Payloads.TradeFeedback f) {
        feedback = f.message();
        feedbackSuccess = f.success();
        feedbackAt = System.currentTimeMillis();
        // If the screen isn't open, show it above the hotbar instead.
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof StockScreen) && !(mc.gui.screen() instanceof PhoneScreen) && mc.player != null) {
            mc.player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(f.message()));
        }
    }

    /** Clears everything on disconnect. */
    public static void clear() {
        snapshot = null;
        portfolio = null;
        bySymbol = Map.of();
        history = Map.of();
        leaderboard = null;
        leaderboardRequestedAt = 0;
        charts.clear();
        chartReceivedAt.clear();
        chartRequestedAt.clear();
        stats.clear();
        statsReceivedAt.clear();
        statsRequestedAt.clear();
        worth = null;
        worthRequestedAt = 0;
        news.clear();
        newsReceivedAt.clear();
        newsRequestedAt.clear();
        feedback = "";
    }

    public static Payloads.MarketSnapshot snapshot() {
        return snapshot;
    }

    public static Payloads.Portfolio portfolio() {
        return portfolio;
    }

    public static List<Payloads.QuoteEntry> quotes() {
        return snapshot == null ? List.of() : snapshot.quotes();
    }

    public static Payloads.QuoteEntry quote(String symbol) {
        return bySymbol.get(symbol);
    }

    public static Payloads.Holding holding(String symbol) {
        if (portfolio == null) return null;
        for (Payloads.Holding h : portfolio.holdings()) {
            if (h.symbol().equals(symbol)) return h;
        }
        return null;
    }

    public static BigDecimal cash() {
        return portfolio == null ? BigDecimal.ZERO : new BigDecimal(portfolio.cash());
    }

    public static BigDecimal netWorth() {
        BigDecimal total = cash();
        if (portfolio == null) return total;
        for (Payloads.Holding h : portfolio.holdings()) {
            Payloads.QuoteEntry q = bySymbol.get(h.symbol());
            total = total.add(q != null ? new BigDecimal(h.shares()).multiply(BigDecimal.valueOf(q.price()))
                    : new BigDecimal(h.costBasis()));
        }
        return total;
    }

    public static String feedback() {
        return System.currentTimeMillis() - feedbackAt < 8000 ? feedback : "";
    }

    public static boolean feedbackSuccess() {
        return feedbackSuccess;
    }
}
