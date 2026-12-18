package com.surilexa.stockmarket.market;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Price charts for 1 day, 1 week, 1 month and 1 year. Uses Alpaca's free historical bars when the
 * server has Alpaca keys (Finnhub's free plan has no history). Without them, charts are built from
 * prices this server recorded itself, so they fill in over time.
 */
public final class ChartService {
    public static final int DAY = 0;
    public static final int WEEK = 1;
    public static final int MONTH = 2;
    public static final int YEAR = 3;
    public static final String[] LABELS = {"1D", "1W", "1M", "1Y"};

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final long[] TTL_MS = {120_000, 600_000, 1_800_000, 10_800_000};
    private static final int MAX_POINTS = 400;

    /**
     * One chart. {@code times} are epoch seconds and may be empty when only the order of points is known.
     * {@code baseline} is what change is measured against: the previous close for 1D, the first point otherwise.
     */
    public record Chart(String symbol, int range, double baseline, long[] times, float[] values, String note) {}

    private record Cached(Chart chart, long at) {}

    private final PriceService prices;
    private final AlpacaProvider alpaca;
    private final Executor executor;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Chart>> inFlight = new ConcurrentHashMap<>();

    ChartService(PriceService prices, AlpacaProvider alpaca, Executor executor) {
        this.prices = prices;
        this.alpaca = alpaca;
        this.executor = executor;
    }

    public CompletableFuture<Chart> chart(String symbol, int range) {
        int r = Math.max(DAY, Math.min(YEAR, range));
        String key = symbol + "|" + r;
        Cached c = cache.get(key);
        if (c != null && System.currentTimeMillis() - c.at() < TTL_MS[r]) {
            return CompletableFuture.completedFuture(c.chart());
        }
        return inFlight.computeIfAbsent(key, k -> CompletableFuture.supplyAsync(() -> {
            try {
                Chart chart = build(symbol, r);
                cache.put(key, new Cached(chart, System.currentTimeMillis()));
                return chart;
            } finally {
                inFlight.remove(key);
            }
        }, executor));
    }

    private Chart build(String symbol, int range) {
        if (alpaca.isConfigured()) {
            try {
                Chart chart = fromAlpaca(symbol, range);
                if (chart.values().length >= 2) return chart;
            } catch (MarketDataProvider.ProviderException e) {
                StockMarket.LOG.debug("Alpaca history for {} failed: {}", symbol, e.getMessage());
            }
        }
        return range == DAY ? localDay(symbol) : localDaily(symbol, range);
    }

    private Chart fromAlpaca(String symbol, int range) throws MarketDataProvider.ProviderException {
        Instant now = Instant.now();
        String timeframe;
        Instant start;
        int firstMinute;
        switch (range) {
            case DAY -> { timeframe = "5Min"; start = now.minus(Duration.ofDays(5)); firstMinute = 570; }
            case WEEK -> { timeframe = "30Min"; start = now.minus(Duration.ofDays(7)); firstMinute = 570; }
            case MONTH -> { timeframe = "1Hour"; start = now.minus(Duration.ofDays(31)); firstMinute = 540; }
            default -> { timeframe = "1Day"; start = now.minus(Duration.ofDays(366)); firstMinute = -1; }
        }
        List<AlpacaProvider.Bar> bars = alpaca.fetchBars(symbol, timeframe, start);
        List<AlpacaProvider.Bar> kept = new ArrayList<>();
        for (AlpacaProvider.Bar b : bars) {
            if (firstMinute >= 0) {
                ZonedDateTime t = Instant.ofEpochSecond(b.time()).atZone(NEW_YORK);
                int minute = t.getHour() * 60 + t.getMinute();
                if (minute < firstMinute || minute >= 960) continue; // regular session only
            }
            kept.add(b);
        }
        if (range == DAY && !kept.isEmpty()) {
            // Only the most recent session (yesterday's on a weekend or before the open).
            LocalDate last = Instant.ofEpochSecond(kept.get(kept.size() - 1).time()).atZone(NEW_YORK).toLocalDate();
            kept.removeIf(b -> !Instant.ofEpochSecond(b.time()).atZone(NEW_YORK).toLocalDate().equals(last));
        }
        kept = downsample(kept);
        long[] times = new long[kept.size()];
        float[] values = new float[kept.size()];
        for (int i = 0; i < kept.size(); i++) {
            times[i] = kept.get(i).time();
            values[i] = (float) kept.get(i).close();
        }
        double baseline = values.length > 0 ? values[0] : 0;
        if (range == DAY) {
            Quote q = prices.getQuote(symbol).orElse(null);
            if (q != null && q.previousClose() > 0) baseline = q.previousClose();
        }
        return new Chart(symbol, range, baseline, times, values, "");
    }

    private Chart localDay(String symbol) {
        List<Float> points = prices.intraday().getOrDefault(symbol, List.of());
        float[] values = new float[points.size()];
        for (int i = 0; i < values.length; i++) values[i] = points.get(i);
        double baseline = values.length > 0 ? values[0] : 0;
        Quote q = prices.getQuote(symbol).orElse(null);
        if (q != null && q.previousClose() > 0) baseline = q.previousClose();
        String note = values.length < 2 ? "Today's chart fills in every 5 minutes while the market is open." : "";
        return new Chart(symbol, DAY, baseline, new long[0], values, note);
    }

    private Chart localDaily(String symbol, int range) {
        NavigableMap<String, Float> closes = prices.dailyCloses(symbol);
        LocalDate from = LocalDate.now(NEW_YORK).minusDays(range == WEEK ? 7 : range == MONTH ? 31 : 366);
        List<Long> times = new ArrayList<>();
        List<Float> values = new ArrayList<>();
        for (Map.Entry<String, Float> e : closes.tailMap(from.toString(), true).entrySet()) {
            times.add(LocalDate.parse(e.getKey()).atTime(16, 0).atZone(NEW_YORK).toEpochSecond());
            values.add(e.getValue());
        }
        Quote q = prices.getQuote(symbol).orElse(null);
        String today = MarketHours.today();
        if (q != null && !closes.containsKey(today) && q.price() > 0) {
            times.add(q.timestamp() / 1000L);
            values.add((float) q.price());
        }
        long[] t = new long[times.size()];
        float[] v = new float[values.size()];
        for (int i = 0; i < t.length; i++) {
            t[i] = times.get(i);
            v[i] = values.get(i);
        }
        String note;
        if (v.length < 2) {
            note = "No history yet. This server records one price a day; add free Alpaca keys for full history.";
        } else {
            note = "Prices recorded by this server since " + closes.firstKey() + " (Alpaca keys add full history)";
        }
        return new Chart(symbol, range, v.length > 0 ? v[0] : 0, t, v, note);
    }

    private static List<AlpacaProvider.Bar> downsample(List<AlpacaProvider.Bar> bars) {
        if (bars.size() <= MAX_POINTS) return bars;
        List<AlpacaProvider.Bar> out = new ArrayList<>(MAX_POINTS);
        double step = (bars.size() - 1) / (double) (MAX_POINTS - 1);
        for (int i = 0; i < MAX_POINTS; i++) out.add(bars.get((int) Math.round(i * step)));
        return out;
    }
}
