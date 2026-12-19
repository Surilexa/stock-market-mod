package com.surilexa.stockmarket.market;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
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
    /** How long a chart is reused. Today's chart gets a new point every minute, so it's rebuilt often. */
    private static final long[] TTL_MS = {30_000, 300_000, 1_800_000, 10_800_000};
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
            case DAY -> { timeframe = "1Min"; start = now.minus(Duration.ofDays(5)); firstMinute = 570; }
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
        String note = values.length < 2 ? "Today's chart gets a new point every minute while the market is open." : "";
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

    // ------------------------------------------------------------------------------ small charts

    /** Most prices in one small chart in the stock list (the previous close goes in front). */
    public static final int LINE_POINTS = 59;
    private static final int LINE_BATCH = 100;
    private static final int LINE_STEP_MINUTES = 5;
    private static final long LINE_REFRESH_OPEN_MS = 120_000;
    private static final long LINE_REFRESH_CLOSED_MS = 30 * 60_000;
    private static final long LINE_RETRY_MS = 5 * 60_000;

    /** The latest session's prices for each stock, from Alpaca's 5-minute bars, oldest first. */
    private volatile Map<String, float[]> lines = Map.of();
    private volatile long linesDueAt;

    /**
     * The small charts in the stock list, from Alpaca, so they match the big 1D chart: the latest
     * session's prices for each stock, oldest first (today's, or the last trading day's while the
     * market is closed). Empty without Alpaca keys; the server's own samples are used then.
     */
    public Map<String, float[]> lines() {
        return lines;
    }

    /**
     * Fetches the small charts from Alpaca when they're due: every 2 minutes while the market is
     * open, every 30 minutes while it's closed. About one request per 100 stocks each time.
     *
     * @return true when they changed
     */
    boolean refreshLines(Collection<String> symbols, boolean open) {
        if (!alpaca.isConfigured()) {
            if (lines.isEmpty()) return false;
            lines = Map.of();
            return true;
        }
        long now = System.currentTimeMillis();
        if (now < linesDueAt || symbols.isEmpty()) return false;
        linesDueAt = now + (open ? LINE_REFRESH_OPEN_MS : LINE_REFRESH_CLOSED_MS);
        List<String> list = List.copyOf(symbols);
        LocalDate day = lastSession(now, open);
        Map<String, List<AlpacaProvider.Bar>> bars = new HashMap<>();
        try {
            // A holiday has no bars, so step back to the trading day before (at most a few times).
            for (int attempt = 0; attempt < 4; attempt++) {
                Instant start = day.atTime(9, 30).atZone(NEW_YORK).toInstant();
                for (int i = 0; i < list.size(); i += LINE_BATCH) {
                    bars.putAll(alpaca.fetchBars(list.subList(i, Math.min(list.size(), i + LINE_BATCH)), LINE_STEP_MINUTES + "Min", start));
                }
                if (!bars.isEmpty()) break;
                day = previousWeekday(day);
            }
        } catch (MarketDataProvider.ProviderException e) {
            StockMarket.LOG.debug("Alpaca bars for the small charts failed: {}", e.getMessage());
            linesDueAt = now + LINE_RETRY_MS;
            return false;
        }
        Map<String, float[]> out = new HashMap<>();
        for (Map.Entry<String, List<AlpacaProvider.Bar>> e : bars.entrySet()) {
            float[] line = sessionLine(e.getValue(), day);
            if (line.length >= 2) out.put(e.getKey(), line);
        }
        lines = out;
        return true;
    }

    /**
     * One session's closes from 9:30 to the last bar, one per 5 minutes, then cut down to
     * {@link #LINE_POINTS}. A 5 minutes with no trades repeats the price before it, so the line keeps
     * time evenly.
     */
    static float[] sessionLine(List<AlpacaProvider.Bar> bars, LocalDate day) {
        int slots = (960 - 570) / LINE_STEP_MINUTES;
        float[] bySlot = new float[slots];
        int last = -1;
        for (AlpacaProvider.Bar b : bars) {
            ZonedDateTime t = Instant.ofEpochSecond(b.time()).atZone(NEW_YORK);
            if (!t.toLocalDate().equals(day)) continue;
            int minute = t.getHour() * 60 + t.getMinute();
            if (minute < 570 || minute >= 960) continue; // regular session only
            int slot = (minute - 570) / LINE_STEP_MINUTES;
            bySlot[slot] = (float) b.close();
            last = Math.max(last, slot);
        }
        if (last < 0) return new float[0];
        List<Float> filled = new ArrayList<>(last + 1);
        float previous = 0;
        for (int i = 0; i <= last; i++) {
            if (bySlot[i] > 0) previous = bySlot[i];
            if (previous > 0) filled.add(previous);
        }
        int len = Math.min(filled.size(), LINE_POINTS);
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            int index = len == filled.size() ? i : (int) Math.round(i * (filled.size() - 1) / (double) (len - 1));
            out[i] = filled.get(index);
        }
        return out;
    }

    /**
     * The trading day the small charts show: today while the market is open or after today's close,
     * otherwise the weekday before (Friday on a weekend or Monday morning).
     */
    static LocalDate lastSession(long nowMs, boolean open) {
        ZonedDateTime now = Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        LocalDate day = now.toLocalDate();
        boolean weekend = day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
        if (open || (!weekend && now.getHour() * 60 + now.getMinute() >= 570)) return day;
        return previousWeekday(day);
    }

    private static LocalDate previousWeekday(LocalDate day) {
        LocalDate d = day.minusDays(1);
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.minusDays(1);
        return d;
    }

    private static List<AlpacaProvider.Bar> downsample(List<AlpacaProvider.Bar> bars) {
        if (bars.size() <= MAX_POINTS) return bars;
        List<AlpacaProvider.Bar> out = new ArrayList<>(MAX_POINTS);
        double step = (bars.size() - 1) / (double) (MAX_POINTS - 1);
        for (int i = 0; i < MAX_POINTS; i++) out.add(bars.get((int) Math.round(i * step)));
        return out;
    }
}
