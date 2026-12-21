package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.TradingRules;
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

    public static void requestLeaderboard() {
        leaderboardRequestedAt = 0;
    }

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

    public static float[] history(String symbol) {
        float[] points = history.get(symbol);
        return points == null ? new float[0] : points;
    }

    public static void onChart(Payloads.ChartData c) {
        String key = c.symbol() + "|" + c.range();
        charts.put(key, c);
        chartReceivedAt.put(key, System.currentTimeMillis());
    }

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

    private static Payloads.SetupStatus setup;
    private static int setupVersion;

    public static void onSetup(Payloads.SetupStatus s) {
        setup = s;
        setupVersion++;
    }

    public static Payloads.SetupStatus setup() {
        return setup;
    }

    public static int setupVersion() {
        return setupVersion;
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
        if (w.account().equals(accountId())) worth = w;
    }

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

    public static Payloads.NewsData news(String symbol) {
        long now = System.currentTimeMillis();
        Long received = newsReceivedAt.get(symbol);
        Long requested = newsRequestedAt.get(symbol);
        long retry = received == null ? 1_500 : 10_000;
        if ((received == null || now - received > 300_000) && (requested == null || now - requested > retry)) {
            newsRequestedAt.put(symbol, now);
            com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(new Payloads.NewsRequest(symbol));
        }
        return news.get(symbol);
    }

    public static boolean dollarMode = true;

    public static void onSearchResults(Payloads.SearchResults r) {
        SearchResultsListener listener = ComputerScreen.searchListener();
        if (listener != null) listener.onSearchResults(r);
    }

    public interface SearchResultsListener {
        void onSearchResults(Payloads.SearchResults results);
    }

    public static List<Payloads.Activity> activity() {
        return portfolio == null ? List.of() : portfolio.history();
    }

    public static void onPortfolio(Payloads.Portfolio p) {
        if (!p.account().id().equals(accountId())) {
            worth = null;
            worthRequestedAt = 0;
        }
        portfolio = p;
    }

    private static PodPayloads.PodsData pods;
    private static long podsRequestedAt;

    private static List<String> knownPlayers = List.of();

    public static void onPodPlayers(PodPayloads.PodPlayers p) {
        knownPlayers = p.names();
    }

    static List<String> knownPlayers() {
        return knownPlayers;
    }

    public static void onPods(PodPayloads.PodsData p) {
        pods = p;
    }

    public static PodPayloads.PodsData pods() {
        return pods;
    }

    public static PodPayloads.PodsData livePods() {
        long now = System.currentTimeMillis();
        if (now - podsRequestedAt > 5_000) {
            podsRequestedAt = now;
            Services.NETWORK.sendToServer(PodPayloads.PodsRequest.INSTANCE);
        }
        return pods;
    }

    public static int podNews() {
        if (pods == null) return 0;
        return (int) pods.pods().stream().filter(PodPayloads.PodEntry::invited).count() + (pods.parcels().isEmpty() ? 0 : 1);
    }

    public static Payloads.AccountEntry account() {
        return portfolio == null ? null : portfolio.account();
    }

    public static String accountId() {
        return portfolio == null ? "" : portfolio.account().id();
    }

    private static final TradingRules NO_RULES = new TradingRules(TradingRules.Hours.REGULAR, 0, false, false);

    public static TradingRules rules() {
        return portfolio == null ? NO_RULES : portfolio.rules();
    }

    public static boolean tradingAllowed() {
        return snapshot != null && rules().canTrade(snapshot.marketOpen(), snapshot.extendedHours()) && !seasonOver();
    }

    public static boolean seasonOver() {
        return portfolio != null && !portfolio.account().isMain() && System.currentTimeMillis() >= portfolio.account().endsAt();
    }

    public static double shortSafety() {
        BigDecimal owed = shortValue();
        return owed.signum() <= 0 ? Double.POSITIVE_INFINITY
                : netWorth().multiply(BigDecimal.valueOf(100)).divide(owed, 2, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    public static void onFeedback(Payloads.TradeFeedback f) {
        feedback = f.message();
        feedbackSuccess = f.success();
        feedbackAt = System.currentTimeMillis();
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof StockScreen) && !(mc.gui.screen() instanceof PhoneScreen)
                && !(mc.gui.screen() instanceof CompetitionsScreen) && mc.player != null) {
            mc.player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(f.message()));
        }
    }

    public static void clear() {
        setup = null;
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
        pods = null;
        knownPlayers = List.of();
        podsRequestedAt = 0;
        CompetitionsScreen.forget();
        ComputerScreen.forget();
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
        for (Payloads.ShortEntry s : portfolio.shorts()) total = total.add(new BigDecimal(s.proceeds()));
        return total.subtract(shortValue());
    }

    public static Payloads.ShortEntry shortOf(String symbol) {
        if (portfolio == null) return null;
        for (Payloads.ShortEntry s : portfolio.shorts()) if (s.symbol().equals(symbol)) return s;
        return null;
    }

    public static BigDecimal shortValue() {
        BigDecimal total = BigDecimal.ZERO;
        if (portfolio == null) return total;
        for (Payloads.ShortEntry s : portfolio.shorts()) {
            Payloads.QuoteEntry q = bySymbol.get(s.symbol());
            total = total.add(q != null ? new BigDecimal(s.shares()).multiply(BigDecimal.valueOf(q.price())) : new BigDecimal(s.proceeds()));
        }
        return total;
    }

    public static BigDecimal shortRoom() {
        return netWorth().multiply(BigDecimal.valueOf(rules().shortPercent())).movePointLeft(2).subtract(shortValue())
                .setScale(2, java.math.RoundingMode.DOWN).max(BigDecimal.ZERO);
    }

    public static String feedback() {
        return System.currentTimeMillis() - feedbackAt < 8000 ? feedback : "";
    }

    public static long feedbackAt() {
        return feedbackAt;
    }

    public static boolean feedbackSuccess() {
        return feedbackSuccess;
    }
}
