package com.surilexa.stockmarket.market;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides whether the server may ask the data provider about a ticker it has never seen. Every player
 * together gets a few such lookups, refilled over time, and a ticker nobody had a price for isn't asked
 * about again for a while. So made-up tickers from a modified client can't use up the server's free
 * data plan and leave everyone with old prices.
 */
public final class NewSymbolGuard {
    static final int MOST = 20;
    static final double PER_SECOND = 1 / 3.0;
    static final long NOT_FOUND_MS = 10 * 60_000;
    private static final int MAX_REMEMBERED = 5000;

    private final Map<String, Long> notFound = new ConcurrentHashMap<>();
    private double left = MOST;
    private long at;

    public synchronized boolean allow(String symbol, long now) {
        Long miss = notFound.get(symbol);
        if (miss != null && now - miss < NOT_FOUND_MS) return false;
        left = Math.min(MOST, left + Math.max(0, now - at) / 1000.0 * PER_SECOND);
        at = now;
        if (left < 1) return false;
        left -= 1;
        return true;
    }

    public void notFound(String symbol, long now) {
        if (notFound.size() >= MAX_REMEMBERED) notFound.values().removeIf(t -> now - t >= NOT_FOUND_MS);
        if (notFound.size() < MAX_REMEMBERED) notFound.put(symbol, now);
    }

    public void found(String symbol) {
        notFound.remove(symbol);
    }
}
