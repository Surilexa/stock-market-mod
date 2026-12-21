package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * Recurring buys: "$100 of SPY every Monday". Pure math with no Minecraft or network access, so it
 * can be unit tested. {@link OrderService} makes the purchases.
 */
public final class RecurringBuys {
    private static final LocalTime RUN_AT = LocalTime.of(9, 35);
    private static final BigDecimal MAX_DOLLARS = new BigDecimal("1000000000");

    private RecurringBuys() {}

    public record Added(TradeResult result, Account.RecurringBuy buy) {
        static Added fail(String message) {
            return new Added(TradeResult.fail(message), null);
        }
    }

    public static String parseSchedule(String typed) {
        String s = typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT).replaceFirst("^every\\s+", "");
        if (s.equals("daily") || s.equals("day") || s.equals("weekday")) return "daily";
        if (s.equals("monthly") || s.equals("month")) return "month-1";
        if (s.matches("month(ly)?[\\s-]+\\d{1,2}")) {
            int day = Integer.parseInt(s.replaceAll("\\D", ""));
            return day >= 1 && day <= 28 ? "month-" + day : null;
        }
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.getValue() > 5) break;
            String full = d.getDisplayName(TextStyle.FULL, Locale.US).toLowerCase(Locale.ROOT);
            if (s.equals(full) || s.equals(full.substring(0, 3))) return full.substring(0, 3);
        }
        return null;
    }

    public static String describeSchedule(String schedule) {
        if (schedule.equals("daily")) return "every weekday";
        if (schedule.startsWith("month-")) return "on day " + schedule.substring(6) + " of every month";
        return "every " + day(schedule).getDisplayName(TextStyle.FULL, Locale.US);
    }

    private static DayOfWeek day(String schedule) {
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().substring(0, 3).equalsIgnoreCase(schedule)) return d;
        }
        throw new IllegalArgumentException("Not a schedule: " + schedule);
    }

    public static long nextRun(String schedule, long after) {
        ZonedDateTime from = Instant.ofEpochMilli(after).atZone(MarketHours.NEW_YORK);
        for (LocalDate date = from.toLocalDate(); ; date = date.plusDays(1)) {
            boolean match;
            if (schedule.equals("daily")) match = date.getDayOfWeek().getValue() <= 5;
            else if (schedule.startsWith("month-")) match = date.getDayOfMonth() == Integer.parseInt(schedule.substring(6));
            else match = date.getDayOfWeek() == day(schedule);
            ZonedDateTime at = date.atTime(RUN_AT).atZone(MarketHours.NEW_YORK);
            if (match && at.isAfter(from)) return at.toInstant().toEpochMilli();
        }
    }

    public static Added add(Account account, String symbol, String amount, String typedSchedule, long now, StockConfig config) {
        if (!config.allowRecurringBuys) return Added.fail("Recurring buys are turned off on this server");
        if (account.recurring.size() >= config.maxRecurringBuys) {
            return Added.fail("You already have " + account.recurring.size() + " recurring buys. Cancel one first");
        }
        String schedule = parseSchedule(typedSchedule);
        if (schedule == null) return Added.fail("Pick a schedule: daily, a day like monday, or monthly (day 1 to 28)");
        BigDecimal dollars = Money.parse(amount);
        if (dollars == null) return Added.fail("Enter a dollar amount, like $100");
        if (dollars.compareTo(BigDecimal.ONE) < 0) return Added.fail("A recurring buy has to be at least $1");
        if (dollars.compareTo(MAX_DOLLARS) > 0) return Added.fail("Amount is too large");
        Account.RecurringBuy buy = new Account.RecurringBuy();
        buy.symbol = symbol;
        buy.dollars = Money.cash(dollars, RoundingMode.DOWN);
        buy.schedule = schedule;
        buy.nextAt = nextRun(schedule, now);
        buy.id = account.nextOrderId++;
        account.recurring.add(buy);
        return new Added(TradeResult.ok("Recurring buy #" + buy.id + ": " + describe(buy) + ". First buy "
                + MarketHours.describeNewYorkDate(buy.nextAt)), buy);
    }

    public static String describe(Account.RecurringBuy b) {
        return Money.usd(b.dollars) + " of " + b.symbol + " " + describeSchedule(b.schedule);
    }

    public static Ledger.Fill run(Account account, Account.RecurringBuy buy, BigDecimal price, long now, StockConfig config) {
        buy.nextAt = nextRun(buy.schedule, now);
        BigDecimal need = buy.dollars.add(config.commissionPerTrade);
        BigDecimal free = account.availableCash();
        if (free.compareTo(need) < 0) {
            return Ledger.Fill.fail("it needs " + Money.usd(need) + " and you have " + Money.usd(free) + " free");
        }
        return Ledger.fillBuy(account, buy.symbol, TradeAmount.parse("$" + buy.dollars.toPlainString()), price, config);
    }
}
