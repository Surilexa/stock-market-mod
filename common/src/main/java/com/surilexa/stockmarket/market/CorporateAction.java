package com.surilexa.stockmarket.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * A cash dividend or a stock split a company announced. It takes effect when the market opens on
 * {@code exDate}: whoever held the stock at that moment gets the dividend or has their shares
 * changed, and anyone who buys later doesn't.
 *
 * @param exDate New York date, as yyyy-MM-dd
 * @param rate   dollars per share for a dividend; new shares per old share for a split (2 for a
 *               2-for-1 split, 0.1 for a 1-for-10 reverse split)
 */
public record CorporateAction(String symbol, Kind kind, String exDate, BigDecimal rate, boolean special) {
    public enum Kind { DIVIDEND, SPLIT }

    /** Identifies the action, so each account gets it once, even if its rate is corrected later. */
    public String key() {
        return symbol + "|" + kind + "|" + exDate + (special ? "|special" : "");
    }

    /** When it takes effect: 9:30 AM New York time on the ex-date, in epoch millis. */
    public long effectiveAt() {
        return MarketHours.openOn(exDate);
    }

    public boolean isSplit() {
        return kind == Kind.SPLIT;
    }

    /** "2-for-1 split", "1-for-10 reverse split", or "1.05-for-1 split". */
    public String splitName() {
        if (rate.compareTo(BigDecimal.ONE) >= 0) return rate.stripTrailingZeros().toPlainString() + "-for-1 split";
        BigDecimal old = BigDecimal.ONE.divide(rate, 4, RoundingMode.HALF_UP).stripTrailingZeros();
        return "1-for-" + old.toPlainString() + " reverse split";
    }

    /** False for a record with missing or impossible values, like one hand-edited in the saved file. */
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
