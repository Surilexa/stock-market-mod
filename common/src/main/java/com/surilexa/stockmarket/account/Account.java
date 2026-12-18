package com.surilexa.stockmarket.account;

import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;

/** One player's cash and stock positions. Mutated only on the server thread. */
public final class Account {
    public String name = "";
    public BigDecimal cash = BigDecimal.ZERO;
    public Map<String, Position> positions = new TreeMap<>();
    /** Profit or loss locked in by selling, in dollars. */
    public BigDecimal realizedProfit = BigDecimal.ZERO;
    public long createdAt = System.currentTimeMillis();
    /** Most recent trades and exchanges, newest first, capped at {@link #HISTORY_LIMIT}. */
    public java.util.List<HistoryEntry> history = new java.util.ArrayList<>();

    public static final int HISTORY_LIMIT = 50;

    /**
     * One line of the Bank tab's activity list.
     *
     * @param amount signed dollar change to cash, e.g. "-674.38"
     */
    public record HistoryEntry(long time, String action, String detail, String amount) {}

    public void addHistory(HistoryEntry entry) {
        history.add(0, entry);
        while (history.size() > HISTORY_LIMIT) history.remove(history.size() - 1);
    }

    public static final class Position {
        public BigDecimal shares = BigDecimal.ZERO;
        /** Total dollars paid for the shares still held (average cost basis). */
        public BigDecimal costBasis = BigDecimal.ZERO;

        public BigDecimal averageCost() {
            return shares.signum() == 0 ? BigDecimal.ZERO
                    : costBasis.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }
    }

    void sanitize() {
        if (name == null) name = "";
        if (cash == null) cash = BigDecimal.ZERO;
        if (realizedProfit == null) realizedProfit = BigDecimal.ZERO;
        if (positions == null) positions = new TreeMap<>();
        history = history == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(history);
        history.removeIf(java.util.Objects::isNull);
        positions = new TreeMap<>(positions);
        positions.values().removeIf(p -> p == null || p.shares == null || p.shares.signum() <= 0);
        positions.values().forEach(p -> {
            if (p.costBasis == null) p.costBasis = BigDecimal.ZERO;
        });
    }
}
