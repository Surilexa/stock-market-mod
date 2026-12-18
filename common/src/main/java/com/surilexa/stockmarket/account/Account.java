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
        positions = new TreeMap<>(positions);
        positions.values().removeIf(p -> p == null || p.shares == null || p.shares.signum() <= 0);
        positions.values().forEach(p -> {
            if (p.costBasis == null) p.costBasis = BigDecimal.ZERO;
        });
    }
}
