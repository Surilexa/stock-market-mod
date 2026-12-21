package com.surilexa.stockmarket.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * A cash dividend or a stock split a company announced. It takes effect when the market opens on
 * {@code exDate}: whoever held the stock at that moment gets the dividend or has their shares
 * changed, and anyone who buys later doesn't.
 */
public record CorporateAction(String symbol, Kind kind, String exDate, BigDecimal rate, boolean special) {
    public enum Kind { DIVIDEND, SPLIT }

    public String key() {
        return symbol + "|" + kind + "|" + exDate + (special ? "|special" : "");
    }

    public long effectiveAt() {
        return MarketHours.openOn(exDate);
    }

    public boolean isSplit() {
        return kind == Kind.SPLIT;
    }

    public String splitName() {
        if (rate.compareTo(BigDecimal.ONE) >= 0) return rate.stripTrailingZeros().toPlainString() + "-for-1 split";
        BigDecimal old = BigDecimal.ONE.divide(rate, 4, RoundingMode.HALF_UP).stripTrailingZeros();
        return "1-for-" + old.toPlainString() + " reverse split";
    }

    public boolean valid() {
        if (symbol == null || symbol.isEmpty() || kind == null || exDate == null || rate == null || rate.signum() <= 0) return false;
        try {
            LocalDate.parse(exDate);
        } catch (DateTimeParseException e) {
            return false;
        }
        return kind != Kind.SPLIT || rate.compareTo(BigDecimal.ONE) != 0;
    }
}
