package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.market.MarketHours;

import java.math.BigDecimal;

/**
 * The pattern day trader rule as US brokers long had it: an account under $25,000 can make 3 day
 * trades in any 5 business days, and the trade that would be the 4th is refused. A day trade is
 * getting into a stock and out of it on the same day. Pods can turn the rule on. Pure logic with no
 * Minecraft or network access, so it can be unit tested.
 */
public final class DayTrades {
    public static final BigDecimal MIN_WORTH = new BigDecimal("25000");
    public static final int MAX = 3;
    public static final int BUSINESS_DAYS = 5;

    private DayTrades() {}

    public static void opened(Account account, String symbol, TradingRules rules, long now) {
        if (!rules.dayTradeLimit()) return;
        String today = MarketHours.dateOf(now);
        account.openedOn.values().removeIf(day -> !day.equals(today));
        account.openedOn.put(symbol, today);
    }

    public static void closed(Account account, String symbol, TradingRules rules, long now) {
        if (!rules.dayTradeLimit() || !wouldCount(account, symbol, now)) return;
        account.openedOn.remove(symbol);
        String oldest = windowStart(now);
        account.dayTrades.removeIf(day -> day.compareTo(oldest) < 0);
        account.dayTrades.add(MarketHours.dateOf(now));
    }

    private static boolean wouldCount(Account account, String symbol, long now) {
        return MarketHours.dateOf(now).equals(account.openedOn.get(symbol));
    }

    private static String windowStart(long now) {
        return MarketHours.businessDaysBefore(MarketHours.dateOf(now), BUSINESS_DAYS - 1);
    }

    public static int left(Account account, long now) {
        String oldest = windowStart(now);
        int made = (int) account.dayTrades.stream().filter(day -> day.compareTo(oldest) >= 0).count();
        return Math.max(0, MAX - made);
    }

    public static String blocked(Account account, String symbol, BigDecimal netWorth, TradingRules rules, long now) {
        if (!rules.dayTradeLimit() || netWorth.compareTo(MIN_WORTH) >= 0 || !wouldCount(account, symbol, now)
                || left(account, now) > 0) {
            return null;
        }
        return "Day trade rule: you've made " + MAX + " day trades in " + BUSINESS_DAYS + " business days, the most for an account under "
                + Money.usd(MIN_WORTH) + ". You got into " + symbol + " today, so you can get out from the next trading day";
    }
}
