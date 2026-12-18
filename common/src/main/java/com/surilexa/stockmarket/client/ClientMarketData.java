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

    private ClientMarketData() {}

    public static void onSnapshot(Payloads.MarketSnapshot s) {
        snapshot = s;
        Map<String, Payloads.QuoteEntry> map = new HashMap<>();
        s.quotes().forEach(q -> map.put(q.symbol(), q));
        bySymbol = map;
    }

    public static void onHistory(Payloads.PriceHistory h) {
        history = h.points();
    }

    /** Today's sampled prices for {@code symbol}, oldest first, or an empty array. */
    public static float[] history(String symbol) {
        float[] points = history.get(symbol);
        return points == null ? new float[0] : points;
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
        if (!(mc.gui.screen() instanceof StockScreen) && mc.player != null) {
            mc.player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(f.message()));
        }
    }

    /** Clears everything on disconnect. */
    public static void clear() {
        snapshot = null;
        portfolio = null;
        bySymbol = Map.of();
        history = Map.of();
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
