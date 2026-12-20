package com.surilexa.stockmarket.pod;

import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The rules of a season, picked by the pod's creator. They can change until the season starts. Pure
 * Java, shared by the server and the form on the Computer.
 *
 * @param startsAt      epoch millis when trading starts
 * @param endsAt        epoch millis when trading stops and the winners are decided
 * @param cash          what every season account starts with
 * @param shortPercent  most an account can be short, in percent of its net worth; 0 for no shorts
 * @param borrowFees    charge a nightly fee for shares sold short
 * @param dayTradeLimit the pattern day trader rule for accounts under $25,000
 * @param repeat        how often the season comes back
 * @param inviteNew     for a server-wide season: whether someone who plays on the server for the first time is invited right away
 * @param description   what the competition is about, in the creator's words; "" without one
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
    /** The furthest ahead a season can be planned. */
    public static final long MAX_AHEAD = 366 * DAY;

    public PodSettings {
        // Saved before these existed.
        if (repeat == null) repeat = Repeat.OFF;
        if (inviteNew == null) inviteNew = true;
        if (description == null) description = "";
    }

    /** A season that doesn't repeat. */
    public PodSettings(String name, long startsAt, long endsAt, BigDecimal cash, TradingRules.Hours hours, int shortPercent,
                       boolean borrowFees, boolean dayTradeLimit) {
        this(name, startsAt, endsAt, cash, hours, shortPercent, borrowFees, dayTradeLimit, Repeat.OFF, true, "");
    }

    /** A season with the usual rules: $50,000 each, regular hours, short limit 100%, borrow fees, no day trade rule. */
    public static PodSettings usual(String name, long startsAt, long endsAt) {
        return new PodSettings(name, startsAt, endsAt, DEFAULT_CASH, TradingRules.Hours.REGULAR, DEFAULT_SHORT, true, false);
    }

    /** The same settings with tidy values: no double spaces in the name, whole cents, times to the minute. */
    public PodSettings tidy() {
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ").replaceAll("[\\p{Cntrl}\u00a7\"]", "");
        return new PodSettings(n, startsAt / 60_000L * 60_000L, endsAt / 60_000L * 60_000L,
                cash == null ? BigDecimal.ZERO : cash.setScale(2, RoundingMode.HALF_UP), hours == null ? TradingRules.Hours.REGULAR : hours,
                shortPercent, borrowFees, dayTradeLimit, repeat, inviteNew, tidyText(description));
    }

    /** Single spaces, at most one empty line at a time, and nothing that isn't text. */
    private static String tidyText(String text) {
        return text.replace("\r", "").replace('\t', ' ').replaceAll("[\\p{Cntrl}\u00a7&&[^\n]]", "").replaceAll(" +", " ").replaceAll(" ?\n ?", "\n")
                .replaceAll("\n{3,}", "\n\n").strip();
    }

    public PodSettings startingAt(long start) {
        return during(start, endsAt);
    }

    /** The same rules at another time. */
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

    /** Why these settings can't be used, in words for the creator, or null when they're fine. */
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

    /** "$50,000.00 each, regular hours, shorts up to 100% of net worth, day trade rule off", for chat messages. */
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

    /** False for settings from a damaged save. */
    boolean usable() {
        return name != null && !name.isBlank() && endsAt > startsAt && cash != null && cash.signum() > 0 && hours != null
                && shortPercent >= 0 && shortPercent <= MAX_SHORT;
    }
}
