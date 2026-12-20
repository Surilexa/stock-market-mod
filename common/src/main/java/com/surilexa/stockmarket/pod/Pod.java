package com.surilexa.stockmarket.pod;

import com.google.gson.JsonElement;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.Valuation;
import com.surilexa.stockmarket.account.WorthHistory;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.trade.TradingRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A group of players who compete over one season: everyone starts with the same cash in a season
 * account of their own, and whoever has the highest net worth at the end wins. Pure Java so it can
 * be unit tested; {@link PodService} adds messages, items and prices.
 */
public final class Pod {
    public enum State {
        /** Players can be invited and can join; the creator can still change the settings. */
        OPEN,
        /** The season is on: members trade, and players who are invited can still join. */
        RUNNING,
        /** The season is over and the standings are final. */
        ENDED
    }

    public static final int MAX_MEMBERS = 50;
    /** How long an invitation from a player can be answered: one day. */
    public static final long INVITE_MS = 24 * 3_600_000L;
    /** A server-wide season has room for everyone. */
    public static final int MAX_SERVER_MEMBERS = 1000;
    /** Stands in for the creator of a server-wide season: any server admin may act as it. */
    public static final UUID SERVER = new UUID(0, 0);
    /** 1st, 2nd and 3rd place can have a reward. */
    public static final int PLACES = 3;
    /** Most item stacks in one place's reward. */
    public static final int MAX_ITEMS = 5;

    /** A player in the pod. */
    public static final class Member {
        public String name = "";
        /** True for someone who left while the season was on. They can't win. */
        public boolean left;
        /** Their season account: null before the season starts, and again once it's over. */
        public Account account;
        /** Their season account's net worth over time, for the chart. */
        public WorthHistory worth = new WorthHistory();
    }

    /** One place's reward. The pod holds the cash and items from the moment they're added. */
    public static final class Prize {
        public BigDecimal cash = BigDecimal.ZERO;
        /** Item stacks, in the form the game saves them in. */
        public List<JsonElement> items = new ArrayList<>();

        public boolean isEmpty() {
            return cash.signum() <= 0 && items.isEmpty();
        }
    }

    /** One player's place. {@code percent} is the gain on the starting cash. {@code place} is 0 for someone who left. */
    public record Standing(int place, UUID player, String name, BigDecimal netWorth, BigDecimal percent) {
        public boolean left() {
            return place <= 0;
        }
    }

    /** Never changes and is never used again, so it's what packets and commands refer to a pod by. */
    public String id = "";
    /** The creator, or {@link #SERVER}. */
    public UUID owner;
    public String ownerName = "";
    public PodSettings settings;
    public State state = State.OPEN;
    /** When the season really ended, in epoch millis. */
    public long endedAt;
    /** In the order they joined. */
    public Map<UUID, Member> members = new LinkedHashMap<>();
    /** Players who haven't answered yet, with their names. */
    public Map<UUID, String> invited = new LinkedHashMap<>();
    /** When each of them was invited. An invitation runs out {@link #INVITE_MS} later. */
    public Map<UUID, Long> invitedAt = new HashMap<>();
    /** Always {@link #PLACES} long. */
    public List<Prize> prizes = new ArrayList<>();
    /** The final standings, once it's over. */
    public List<Standing> results = new ArrayList<>();
    /** Set up by a server admin for everyone on the server. */
    public boolean server;
    /** Whether a server-wide season was shown to players yet. Until then only admins see it. */
    public boolean announced;
    /** When it was shown to players. */
    public long announcedAt;
    /** When each player last got a message that asks them to join a server-wide season. */
    public Map<UUID, Long> askedAt = new HashMap<>();
    /** Players who turned a server-wide season down. They can change their mind, but aren't asked again. */
    public Set<UUID> declined = new LinkedHashSet<>();
    /** The number of the first season, for all seasons of one that repeats. */
    public String series = "";
    /** 1 for the first season, 2 for the one after it. */
    public int season = 1;
    /** The start and end that repeats follow. The season itself can start earlier, or end sooner to miss a weekend. */
    public long planStart;
    public long planEnd;
    /** While a season that repeats is on: the one after it. */
    public PodSettings next;
    /** True once the creator changed the times of {@link #next}, so later seasons follow those instead. */
    public boolean nextChanged;

    public Pod() {
        for (int i = 0; i < PLACES; i++) prizes.add(new Prize());
    }

    public String name() {
        return settings.name();
    }

    /** The name, with the season's number for one that repeats. */
    public String title() {
        return season > 1 || settings.repeat().on() ? name() + " (season " + season + ")" : name();
    }

    /** True if the player can join now, which they also can while the season is on. */
    public boolean canJoin(UUID player, long now) {
        if (members.containsKey(player) || over(now)) return false;
        return server ? announced && members.size() < MAX_SERVER_MEMBERS : invited.containsKey(player) && now < inviteEnds(player);
    }

    /** Shows a server-wide season to players. */
    void announce(long now) {
        if (announced) return;
        announced = true;
        announcedAt = now;
    }

    /** True if a message to this player about the server-wide season wouldn't be one too many: they haven't answered, or been asked in the last day. */
    boolean mayAsk(UUID player, long now) {
        Long last = askedAt.get(player);
        return isInvited(player, now) && (last == null || now - last >= INVITE_MS);
    }

    /** When the player's invitation runs out, or 0 without one. */
    public long inviteEnds(UUID player) {
        return invited.containsKey(player) ? invitedAt.getOrDefault(player, 0L) + INVITE_MS : 0;
    }

    /** Drops an invitation. False if there was none. */
    boolean uninvite(UUID player) {
        invitedAt.remove(player);
        return invited.remove(player) != null;
    }

    /** True if the player still has to answer whether they join. */
    public boolean isInvited(UUID player, long now) {
        return canJoin(player, now) && !declined.contains(player);
    }

    public boolean isOwner(UUID player) {
        return player.equals(owner);
    }

    /** True for someone who is in the pod and hasn't left. */
    public boolean has(UUID player) {
        Member m = members.get(player);
        return m != null && !m.left;
    }

    /** The player's season account while the season is on, or null. */
    public Account account(UUID player) {
        Member m = members.get(player);
        return state == State.RUNNING && m != null && !m.left ? m.account : null;
    }

    /** True once the end time has passed, even if the results aren't worked out yet. No trades from then on. */
    public boolean over(long now) {
        return state == State.ENDED || now >= settings.endsAt();
    }

    public boolean hasPrizes() {
        return prizes.stream().anyMatch(p -> !p.isEmpty());
    }

    /** Players still in it. */
    public int playing() {
        return (int) members.values().stream().filter(m -> !m.left).count();
    }

    Member join(UUID player, String name) {
        Member m = new Member();
        m.name = name;
        members.put(player, m);
        uninvite(player);
        declined.remove(player);
        return m;
    }

    /** Gives a member their season account with the starting cash. */
    void open(Member m, long now) {
        m.account = new Account();
        m.account.name = m.name;
        m.account.cash = settings.cash();
        m.account.createdAt = now;
        m.worth = new WorthHistory();
        m.worth.record(now, settings.cash().doubleValue());
    }

    /** Opens a season account with the starting cash for every member. */
    void start(long now) {
        state = State.RUNNING;
        settings = settings.startingAt(now);
        announce(now);
        members.values().forEach(m -> open(m, now));
        planNext();
    }

    /** Works out the season after this one from the pattern. */
    void planNext() {
        next = settings.repeat().on() ? follow(settings, planStart, planEnd, settings.endsAt()) : null;
        nextChanged = false;
    }

    /** The first season at or after {@code after} with these rules that follows the pattern. */
    static PodSettings follow(PodSettings rules, long planStart, long planEnd, long after) {
        Repeat.Span span = rules.repeat().next(planStart, planEnd, after, rules.hours() == TradingRules.Hours.ANYTIME);
        return rules.during(span.start(), span.end());
    }

    /**
     * Everyone's place: by net worth at these prices while the season is on, or the final standings
     * once it's over. Whoever joined first wins a tie. People who left come last, without a place.
     */
    public List<Standing> standings(Map<String, Quote> quotes) {
        if (state == State.ENDED) return results;
        List<Standing> all = new ArrayList<>();
        members.forEach((id, m) -> {
            BigDecimal worth = m.account == null ? settings.cash() : Valuation.of(m.account, quotes).netWorth();
            BigDecimal percent = worth.subtract(settings.cash()).multiply(BigDecimal.valueOf(100))
                    .divide(settings.cash(), 2, RoundingMode.HALF_UP);
            all.add(new Standing(m.left ? 0 : 1, id, m.name, worth, percent));
        });
        // A stable sort, so players with the same net worth stay in the order they joined.
        all.sort(Comparator.comparing(Standing::left).thenComparing(Comparator.comparing(Standing::netWorth).reversed()));
        List<Standing> out = new ArrayList<>();
        for (Standing s : all) {
            out.add(s.left() ? s : new Standing(out.size() + 1, s.player(), s.name(), s.netWorth(), s.percent()));
        }
        return out;
    }

    /** Freezes the standings at these prices and closes the season accounts. */
    void end(Map<String, Quote> quotes, long now) {
        results = standings(quotes);
        state = State.ENDED;
        endedAt = now;
        invited.clear();
        invitedAt.clear();
        askedAt.clear();
        members.values().forEach(m -> {
            m.account = null;
            m.worth = new WorthHistory();
        });
    }

    /** Fills in what a damaged save lacks. False for a pod that can't be used. */
    boolean sanitize() {
        if (id == null || id.isEmpty() || owner == null || settings == null || !settings.usable()) return false;
        if (ownerName == null) ownerName = "";
        if (state == null) state = State.OPEN;
        members = members == null ? new LinkedHashMap<>() : new LinkedHashMap<>(members);
        members.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
        members.values().forEach(m -> {
            if (m.name == null) m.name = "";
            if (m.worth == null) m.worth = new WorthHistory();
            m.worth.sanitize();
            if (state == State.RUNNING && m.account == null) {
                m.account = new Account();
                m.account.cash = settings.cash();
            }
            if (m.account != null) m.account.sanitize();
        });
        invited = invited == null ? new LinkedHashMap<>() : new LinkedHashMap<>(invited);
        invited.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
        invitedAt = invitedAt == null ? new HashMap<>() : new HashMap<>(invitedAt);
        invitedAt.keySet().retainAll(invited.keySet());
        // Invitations from before they could run out get a whole day from now.
        long now = System.currentTimeMillis();
        for (UUID id : invited.keySet()) if (invitedAt.get(id) == null) invitedAt.put(id, now);
        prizes = prizes == null ? new ArrayList<>() : new ArrayList<>(prizes);
        prizes.replaceAll(p -> p == null ? new Prize() : p);
        while (prizes.size() < PLACES) prizes.add(new Prize());
        for (Prize p : prizes) {
            if (p.cash == null) p.cash = BigDecimal.ZERO;
            p.items = p.items == null ? new ArrayList<>() : new ArrayList<>(p.items);
            p.items.removeIf(i -> i == null || i.isJsonNull());
        }
        results = results == null ? new ArrayList<>() : new ArrayList<>(results);
        results.removeIf(r -> r == null || r.player() == null || r.name() == null || r.netWorth() == null || r.percent() == null);
        declined = declined == null ? new LinkedHashSet<>() : new LinkedHashSet<>(declined);
        declined.remove(null);
        askedAt = askedAt == null ? new HashMap<>() : new HashMap<>(askedAt);
        askedAt.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
        if (series == null || series.isEmpty()) series = id;
        season = Math.max(1, season);
        if (planStart <= 0 || planEnd <= planStart) {
            planStart = settings.startsAt();
            planEnd = settings.endsAt();
        }
        if (next != null && !next.usable()) next = null;
        return true;
    }
}
