package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Price alerts: "tell me when NVDA hits $200" or "when it moves 5% in a day". An alert goes off
 * once and is then removed. Pure math with no Minecraft or network access, so it can be unit tested.
 */
public final class PriceAlerts {
    private static final BigDecimal MIN_MOVE = new BigDecimal("0.5");
    private static final BigDecimal MAX_MOVE = new BigDecimal("100");

    private PriceAlerts() {}

    /** A new (or refused) alert. */
    public record Added(TradeResult result, Account.PriceAlert alert) {
        static Added fail(String message) {
            return new Added(TradeResult.fail(message), null);
        }
    }

    /**
     * Adds an alert from what the player typed: a price ("200", "$200") or a move ("5%").
     *
     * @param price the stock's price now, which decides whether a price alert waits for a rise or a fall
     */
    public static Added add(Account account, String symbol, String typed, BigDecimal price, long now, StockConfig config) {
        if (!config.allowPriceAlerts) return Added.fail("Price alerts are turned off on this server");
        if (account.alerts.size() >= config.maxPriceAlerts) {
            return Added.fail("You already have " + account.alerts.size() + " price alerts. Cancel one first");
        }
        String text = typed == null ? "" : typed.trim().replace("$", "").replace(",", "");
        boolean move = text.endsWith("%");
        if (move) text = text.substring(0, text.length() - 1).trim();
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            return Added.fail("Enter a price like 200, or a move like 5%");
        }
        Account.PriceAlert alert = new Account.PriceAlert();
        alert.symbol = symbol;
        alert.createdAt = now;
        if (move) {
            value = value.abs();
            if (value.compareTo(MIN_MOVE) < 0 || value.compareTo(MAX_MOVE) > 0) {
                return Added.fail("A move has to be from " + StopOrders.percent(MIN_MOVE) + " to " + StopOrders.percent(MAX_MOVE));
            }
            alert.percent = value.setScale(2, RoundingMode.HALF_UP);
        } else {
            if (value.signum() <= 0) return Added.fail("Enter a price above $0");
            if (value.compareTo(LimitOrders.MAX_PRICE) > 0) return Added.fail("That price is too high");
            value = LimitOrders.roundPrice(value);
            if (value.signum() <= 0) return Added.fail("Enter a price above $0");
            if (price == null || price.signum() <= 0) return Added.fail("No price for " + symbol + " yet");
            int c = value.compareTo(price);
            if (c == 0) return Added.fail(symbol + " is at " + Money.usd(price) + " right now. Pick a price above or under it");
            alert.price = value;
            alert.above = c > 0;
        }
        for (Account.PriceAlert other : account.alerts) {
            if (describe(other).equals(describe(alert))) return Added.fail("You already have that alert");
        }
        alert.id = account.nextOrderId++;
        account.alerts.add(alert);
        return new Added(TradeResult.ok("Alert #" + alert.id + ": you'll be told when " + describe(alert)), alert);
    }

    /** True when the alert should go off at this quote. */
    public static boolean fires(Account.PriceAlert alert, Quote quote, boolean marketOpen) {
        if (quote == null || quote.price() <= 0) return false;
        if (alert.percent != null) {
            // Before today's first trade the quote still shows yesterday's move, so wait for one from today.
            return marketOpen && quote.previousClose() > 0
                    && MarketHours.dateOf(quote.timestamp()).equals(MarketHours.dateOf(quote.fetchedAt()))
                    && Math.abs(quote.changePercent()) >= alert.percent.doubleValue();
        }
        int c = BigDecimal.valueOf(quote.price()).compareTo(alert.price);
        return alert.above ? c >= 0 : c <= 0;
    }

    /** "NVDA rises to $200.00", "NVDA falls to $150.00", "NVDA moves 5% in a day". */
    public static String describe(Account.PriceAlert a) {
        if (a.percent != null) return a.symbol + " moves " + StopOrders.percent(a.percent) + " in a day";
        return a.symbol + (a.above ? " rises to " : " falls to ") + Money.usd(a.price);
    }

    /** "Price alert: NVDA rose to $200.15 (your alert was $200.00)." */
    public static String firedMessage(Account.PriceAlert a, Quote q) {
        if (a.percent != null) {
            return "Price alert: " + a.symbol + " is " + (q.change() >= 0 ? "up " : "down ")
                    + StopOrders.percent(BigDecimal.valueOf(Math.abs(q.changePercent())).setScale(2, RoundingMode.HALF_UP))
                    + " today, at " + Money.usd(q.price()) + ".";
        }
        return "Price alert: " + a.symbol + (a.above ? " rose to " : " fell to ") + Money.usd(q.price()) + " (your alert was "
                + Money.usd(a.price) + ").";
    }
}
