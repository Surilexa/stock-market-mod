package com.surilexa.stockmarket.account;

import com.surilexa.stockmarket.market.MarketHours;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * One player's net worth over time, for the portfolio chart: a point every half hour for the last
 * week, and one a day (the day's last) for as long as they've played.
 */
public final class WorthHistory {
    private static final long SLOT_MS = 30 * 60_000L;
    private static final long RECENT_MS = 8 * 24 * 3_600_000L;
    /** About ten years of trading days. */
    private static final int MAX_DAYS = 2600;

    /** Net worth at a moment in epoch millis. */
    public record Point(long time, double value) {}

    /** Half-hour points, oldest first. */
    List<Point> recent = new ArrayList<>();
    /** The last net worth of each New York date (yyyy-MM-dd). */
    TreeMap<String, Double> daily = new TreeMap<>();

    /** Notes the net worth now. Returns false when nothing changed since the last note. */
    public boolean record(long now, double value) {
        String day = MarketHours.dateOf(now);
        Point last = recent.isEmpty() ? null : recent.get(recent.size() - 1);
        // Nights and weekends, when nothing moves, don't need points of their own.
        if (last != null && last.value() == value && daily.lastEntry() != null && daily.lastEntry().getValue() == value) return false;
        // The first point stays, so a new account's chart starts where the account did.
        if (last != null && recent.size() > 1 && last.time() / SLOT_MS == now / SLOT_MS) recent.remove(recent.size() - 1);
        recent.add(new Point(now, value));
        recent.removeIf(p -> now - p.time() > RECENT_MS && recent.size() > 2);
        daily.put(day, value);
        while (daily.size() > MAX_DAYS) daily.pollFirstEntry();
        return true;
    }

    public List<Point> recent() {
        return List.copyOf(recent);
    }

    /** One point a day, at 4 PM New York time, oldest first; at most {@code max}, evenly thinned out. */
    public List<Point> daily(int max) {
        List<Point> all = new ArrayList<>();
        daily.forEach((day, value) -> all.add(new Point(MarketHours.closeOn(day), value)));
        if (all.size() <= max) return all;
        List<Point> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(all.get((int) Math.round(i * (all.size() - 1) / (double) (max - 1))));
        return out;
    }

    /** Fills in what a damaged save lacks. */
    public void sanitize() {
        recent = recent == null ? new ArrayList<>() : new ArrayList<>(recent);
        recent.removeIf(java.util.Objects::isNull);
        daily = daily == null ? new TreeMap<>() : new TreeMap<>(daily);
        daily.values().removeIf(java.util.Objects::isNull);
        daily.keySet().removeIf(d -> !d.matches("\\d{4}-\\d{2}-\\d{2}"));
    }
}
