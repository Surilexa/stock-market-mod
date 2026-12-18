package com.surilexa.stockmarket.trade;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * What a player typed for a trade size: a number of shares ("10", "2.5"), a dollar amount ("$500"),
 * or everything possible ("max" / "all").
 */
public record TradeAmount(Kind kind, BigDecimal value) {
    public enum Kind { SHARES, DOLLARS, ALL }

    public static TradeAmount parse(String raw) throws IllegalArgumentException {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replace(",", "");
        if (s.equals("all") || s.equals("max")) {
            return new TradeAmount(Kind.ALL, BigDecimal.ZERO);
        }
        boolean dollars = s.startsWith("$");
        if (dollars) s = s.substring(1);
        BigDecimal v;
        try {
            v = new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Enter a number of shares, a dollar amount like $500, or \"all\"");
        }
        if (v.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be more than zero");
        }
        if (v.compareTo(new BigDecimal("1000000000")) > 0) {
            throw new IllegalArgumentException("Amount is too large");
        }
        return new TradeAmount(dollars ? Kind.DOLLARS : Kind.SHARES, v);
    }

    @Override
    public String toString() {
        return switch (kind) {
            case ALL -> "all";
            case DOLLARS -> "$" + value.toPlainString();
            case SHARES -> value.toPlainString();
        };
    }
}
