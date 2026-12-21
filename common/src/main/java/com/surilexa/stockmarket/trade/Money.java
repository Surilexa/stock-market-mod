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

    public static BigDecimal parse(String typed) {
        String s = typed == null ? "" : typed.strip().replace("$", "").replace(",", "");
        return s.matches("[+-]?(\\d{1,18}(\\.\\d{0,18})?|\\.\\d{1,18})") ? new BigDecimal(s) : null;
    }

    public static String usd(double amount) {
        return usd(BigDecimal.valueOf(amount));
    }

    public static String signedUsd(BigDecimal amount) {
        return (amount.signum() >= 0 ? "+" : "") + usd(amount);
    }

    public static String shares(BigDecimal shares) {
        return SHARES.get().format(shares);
    }

    public static String percent(double pct) {
        double rounded = Math.round(pct * 100.0) / 100.0 + 0.0;
        return String.format(Locale.US, "%+.2f%%", rounded);
    }

    public static String compact(double v) {
        if (v <= 0) return "-";
        String[] units = {"", "K", "M", "B", "T"};
        int u = 0;
        while (v >= 999.5 && u < units.length - 1) {
            v /= 1000;
            u++;
        }
        return String.format(Locale.US, u == 0 || v >= 99.95 ? "%.0f" : v >= 9.995 ? "%.1f" : "%.2f", v) + units[u];
    }

    public static BigDecimal cash(BigDecimal v, RoundingMode mode) {
        return v.setScale(CASH_SCALE, mode);
    }
}
