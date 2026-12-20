package com.surilexa.stockmarket.pod;

import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What a player filled in on the Competitions app's form: a new pod, or changes to one that hasn't
 * started. Numbers are kept as they were typed, so a half-typed one isn't lost. Pure Java so it can
 * be unit tested.
 */
public final class PodDraft {
    private static final long HOUR = 3_600_000L;
    private static final long DAY = 24 * HOUR;
    /** A new pod starts at the first market open after this, so there's time to invite people. */
    private static final long TIME_TO_INVITE = 12 * HOUR;

    /** The season lengths the form offers. Each one ends when the market closes. */
    public enum Length {
        DAY("1 trading day", 0),
        WEEK("1 week", 7),
        TWO_WEEKS("2 weeks", 14),
        MONTH("1 month", 30),
        THREE_MONTHS("3 months", 91),
        SIX_MONTHS("6 months", 182),
        YEAR("1 year", 365);

        public final String label;
        private final int days;

        Length(String label, int days) {
            this.label = label;
            this.days = days;
        }

        /** The last market close within this long after {@code start}, or for a day, the first one that leaves an hour to trade. */
        public long end(long start) {
            return days == 0 ? MarketHours.nextClose(start + PodSettings.MIN_LENGTH - 1) : MarketHours.lastClose(start + days * PodDraft.DAY);
        }
    }

    /** The pod being changed, or "" for a new one. */
    public final String podId;
    public String name;
    public long startsAt;
    public long endsAt;
    /** As typed. */
    public String cash;
    public TradingRules.Hours hours;
    /** The short limit in percent of net worth, as typed. */
    public String shorts;
    public boolean borrowFees;
    public boolean dayTradeLimit;
    public Repeat repeat;
    /** For a server-wide season: whether new players are invited when they first join the server. */
    public boolean inviteNew;
    /** What the competition is about, for the Rules tab. */
    public String description;
    /** Names of players to invite as soon as a new pod is made. */
    public final Set<String> invites = new LinkedHashSet<>();
    /** A season for everyone on the server, which only admins can make. */
    public final boolean server;
    /** This changes the season after the one that's on. */
    public final boolean later;

    private PodDraft(String podId, PodSettings s, boolean server, boolean later) {
        this.podId = podId;
        this.server = server;
        this.later = later;
        name = s.name();
        startsAt = s.startsAt();
        endsAt = s.endsAt();
        cash = s.cash().stripTrailingZeros().toPlainString();
        hours = s.hours();
        shorts = String.valueOf(s.shortPercent());
        borrowFees = s.borrowFees();
        dayTradeLimit = s.dayTradeLimit();
        repeat = s.repeat();
        inviteNew = s.inviteNew();
        description = s.description();
    }

    /** A new pod with the usual rules that lasts a month, named after the player. */
    public static PodDraft fresh(String player, long now) {
        String name = player + "'s Cup";
        long start = MarketHours.sessionStart(now + TIME_TO_INVITE, false);
        return new PodDraft("", PodSettings.usual(name.substring(0, Math.min(name.length(), PodSettings.MAX_NAME)), start, Length.MONTH.end(start)), false, false);
    }

    /** A new server-wide season with the usual rules that lasts a month and comes back every month. */
    public static PodDraft freshForServer(long now) {
        long start = MarketHours.sessionStart(now + TIME_TO_INVITE, false);
        return new PodDraft("", PodSettings.usual("Server Season", start, Length.MONTH.end(start)).repeating(Repeat.MONTH), true, false);
    }

    /** Changes to the season after the one that's on. */
    public static PodDraft later(String podId, PodSettings next, boolean server) {
        return new PodDraft(podId, next, server, true);
    }

    /** Changes to a pod, starting from its settings now. */
    public static PodDraft of(String podId, PodSettings settings, boolean server) {
        return new PodDraft(podId, settings, server, false);
    }

    public boolean isNew() {
        return podId.isEmpty();
    }

    /** The typed short limit, or -1 when it isn't a whole number. */
    private int shortPercent() {
        String s = shorts.replace("%", "").strip();
        return s.matches("\\d{1,6}") ? Integer.parseInt(s) : -1;
    }

    /** What the server will be asked for. Only useful when there's no {@link #problem}. */
    public PodSettings settings() {
        BigDecimal dollars = Money.parse(cash);
        return new PodSettings(name, startsAt, endsAt, dollars == null ? BigDecimal.ZERO : dollars, hours, shortPercent(), borrowFees, dayTradeLimit,
                repeat, inviteNew, description).tidy();
    }

    /** What still has to be fixed, in words for the player, or null when it can be sent. */
    public String problem(long now) {
        if (Money.parse(cash) == null) return "Type the starting cash as a number, like 50000";
        if (shortPercent() < 0) return "Type the short limit as a whole number, like 100. 0 turns shorts off";
        return settings().problem(now);
    }
}
