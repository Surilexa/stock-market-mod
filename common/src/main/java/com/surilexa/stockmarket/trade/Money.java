package com.surilexa.stockmarket.trade;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Formatting helpers for dollars and share counts. */
public final class Money {
    public static final int CASH_SCALE = 2;
    public static final int SHARE_SCALE = 4;

    private static final ThreadLocal<DecimalFormat> DOLLARS = ThreadLocal.withInitial(
            () -> new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US)));
    private static final ThreadLocal<DecimalFormat> SHARES = ThreadLocal.withInitial(
            () -> new DecimalFormat("#,##0.####", DecimalFormatSymbols.getInstance(Locale.US)));

    private Money() {}

    public static String usd(BigDecimal amount) {
        String s = DOLLARS.get().format(amount.abs());
        return (amount.signum() < 0 ? "-$" : "$") + s;
    }

    public static String usd(double amount) {
        return usd(BigDecimal.valueOf(amount));
    }

    /** "+$1.23" or "-$1.23". */
    public static String signedUsd(BigDecimal amount) {
        return (amount.signum() >= 0 ? "+" : "") + usd(amount);
    }

    public static String shares(BigDecimal shares) {
        return SHARES.get().format(shares);
    }

    public static String percent(double pct) {
        return String.format(Locale.US, "%+.2f%%", pct);
    }

    public static BigDecimal cash(BigDecimal v, RoundingMode mode) {
        return v.setScale(CASH_SCALE, mode);
    }
}
