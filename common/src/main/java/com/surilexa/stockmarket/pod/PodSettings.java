package com.surilexa.stockmarket.pod;

import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The rules of a season, picked by the pod's creator. They can change until the season starts. Pure
 * Java, shared by the server and the form on the Computer.
 */
public record PodSettings(String name, long startsAt, long endsAt, BigDecimal cash, TradingRules.Hours hours, int shortPercent,
                          boolean borrowFees, boolean dayTradeLimit, Repeat repeat, Boolean inviteNew, String description) {
    public static final int MAX_NAME = 24;
    public static final int MAX_DESCRIPTION = 300;
    public static final BigDecimal MIN_CASH = new BigDecimal("100");
    public static final BigDecimal MAX_CASH = new BigDecimal("1000000");
    public static final BigDecimal DEFAULT_CASH = new BigDecimal("50000");
    public static final int DEFAULT_SHORT = 100;
    public static final int MAX_SHORT = StockConfig.MAX_SHORT_PERCENT;
    private static final long HOUR = 3_600_000L;
    private static final long DAY = 24 * HOUR;
    public static final long MIN_LENGTH = HOUR;
    public static final long MAX_LENGTH = 366 * DAY;
    public static final long MAX_AHEAD = 366 * DAY;

    public PodSettings {
        if (repeat == null) repeat = Repeat.OFF;
        if (inviteNew == null) inviteNew = true;
        if (description == null) description = "";
    }

    public PodSettings(String name, long startsAt, long endsAt, BigDecimal cash, TradingRules.Hours hours, int shortPercent,
                       boolean borrowFees, boolean dayTradeLimit) {
        this(name, startsAt, endsAt, cash, hours, shortPercent, borrowFees, dayTradeLimit, Repeat.OFF, true, "");
    }

    public static PodSettings usual(String name, long startsAt, long endsAt) {
        return new PodSettings(name, startsAt, endsAt, DEFAULT_CASH, TradingRules.Hours.REGULAR, DEFAULT_SHORT, true, false);
    }

    public PodSettings tidy() {
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ").replaceAll("[\\p{Cntrl}\u00a7\"]", "");
        return new PodSettings(n, startsAt / 60_000L * 60_000L, endsAt / 60_000L * 60_000L,
                cash == null ? BigDecimal.ZERO : cash.setScale(2, RoundingMode.HALF_UP), hours == null ? TradingRules.Hours.REGULAR : hours,
                shortPercent, borrowFees, dayTradeLimit, repeat, inviteNew, tidyText(description));
    }

    private static String tidyText(String text) {
        return text.replace("\r", "").replace('\t', ' ').replaceAll("[\\p{Cntrl}\u00a7&&[^\n]]", "").replaceAll(" +", " ").replaceAll(" ?\n ?", "\n")
                .replaceAll("\n{3,}", "\n\n").strip();
    }

    public PodSettings startingAt(long start) {
        return during(start, endsAt);
    }

    public PodSettings during(long start, long end) {
        return new PodSettings(name, start, end, cash, hours, shortPercent, borrowFees, dayTradeLimit, repeat, inviteNew, description);
    }

    public PodSettings repeating(Repeat often) {
        return new PodSettings(name, startsAt, endsAt, cash, hours, shortPercent, borrowFees, dayTradeLimit, often, inviteNew, description);
    }

    public PodSettings invitingNew(boolean on) {
        return new PodSettings(name, startsAt, endsAt, cash, hours, shortPercent, borrowFees, dayTradeLimit, repeat, on, description);
    }

    public PodSettings describedAs(String text) {
        return new PodSettings(name, startsAt, endsAt, cash, hours, shortPercent, borrowFees, dayTradeLimit, repeat, inviteNew, text);
    }

    public String problem(long now) {
        if (name == null || name.isBlank()) return "Give the pod a name";
        if (name.length() > MAX_NAME) return "The name can have at most " + MAX_NAME + " characters";
        if (name.matches("#?\\d+") || name.equalsIgnoreCase("main")) return "Pick a name with some letters in it, other than \"main\"";
        if (description.length() > MAX_DESCRIPTION) return "The description can have at most " + MAX_DESCRIPTION + " characters";
        if (startsAt <= now) return "Pick a start in the future. Once everyone has joined, you can also start it right away";
        if (startsAt > now + MAX_AHEAD) return "The season has to start within a year";
        if (endsAt < startsAt + MIN_LENGTH) return "The season has to end at least an hour after it starts";
        if (endsAt > startsAt + MAX_LENGTH) return "A season can last at most a year";
        if (cash == null || cash.compareTo(MIN_CASH) < 0 || cash.compareTo(MAX_CASH) > 0) {
            return "Starting cash has to be from " + Money.usd(MIN_CASH) + " to " + Money.usd(MAX_CASH);
        }
        if (shortPercent < 0 || shortPercent > MAX_SHORT) return "The short limit has to be from 0% (off) to " + MAX_SHORT + "% of net worth";
        return repeat.problem(endsAt - startsAt);
    }

    public String describe() {
        String trading = switch (hours) {
            case REGULAR -> "regular hours";
            case EXTENDED -> "extended hours";
            case ANYTIME -> "trading at any time";
        };
        return Money.usd(cash) + " each, " + trading + ", "
                + (shortPercent == 0 ? "no shorts" : "shorts up to " + shortPercent + "% of net worth" + (borrowFees ? "" : " without borrow fees"))
                + ", day trade rule " + (dayTradeLimit ? "on" : "off");
    }

    public TradingRules rules() {
        return new TradingRules(hours, shortPercent, borrowFees, dayTradeLimit);
    }

    boolean usable() {
        return name != null && !name.isBlank() && endsAt > startsAt && cash != null && cash.signum() > 0 && hours != null
                && shortPercent >= 0 && shortPercent <= MAX_SHORT;
    }
}
