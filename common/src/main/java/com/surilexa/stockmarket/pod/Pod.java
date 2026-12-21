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
        OPEN,
        RUNNING,
        ENDED
    }

    public static final int MAX_MEMBERS = 50;
    public static final long INVITE_MS = 24 * 3_600_000L;
    public static final int MAX_SERVER_MEMBERS = 1000;
    public static final UUID SERVER = new UUID(0, 0);
    public static final int PLACES = 3;
    public static final int MAX_ITEMS = 5;

    public static final class Member {
        public String name = "";
        public boolean left;
        public Account account;
        public WorthHistory worth = new WorthHistory();
    }

    public static final class Prize {
        public BigDecimal cash = BigDecimal.ZERO;
        public List<JsonElement> items = new ArrayList<>();

        public boolean isEmpty() {
            return cash.signum() <= 0 && items.isEmpty();
        }
    }

    public record Standing(int place, UUID player, String name, BigDecimal netWorth, BigDecimal percent) {
        public boolean left() {
            return place <= 0;
        }
    }

    public String id = "";
    public UUID owner;
    public String ownerName = "";
    public PodSettings settings;
    public State state = State.OPEN;
    public long endedAt;
    public Map<UUID, Member> members = new LinkedHashMap<>();
    public Map<UUID, String> invited = new LinkedHashMap<>();
    public Map<UUID, Long> invitedAt = new HashMap<>();
    public List<Prize> prizes = new ArrayList<>();
    public List<Standing> results = new ArrayList<>();
    public boolean server;
    public boolean announced;
    public long announcedAt;
    public Map<UUID, Long> askedAt = new HashMap<>();
    public Set<UUID> declined = new LinkedHashSet<>();
    public String series = "";
    public int season = 1;
    public long planStart;
    public long planEnd;
    public PodSettings next;
    public boolean nextChanged;

    public Pod() {
        for (int i = 0; i < PLACES; i++) prizes.add(new Prize());
    }

    public String name() {
        return settings.name();
    }

    public String title() {
        return season > 1 || settings.repeat().on() ? name() + " (season " + season + ")" : name();
    }

    public boolean canJoin(UUID player, long now) {
        if (members.containsKey(player) || over(now)) return false;
        return server ? announced && members.size() < MAX_SERVER_MEMBERS : invited.containsKey(player) && now < inviteEnds(player);
    }

    void announce(long now) {
        if (announced) return;
        announced = true;
        announcedAt = now;
    }

    boolean mayAsk(UUID player, long now) {
        Long last = askedAt.get(player);
        return isInvited(player, now) && (last == null || now - last >= INVITE_MS);
    }

    public long inviteEnds(UUID player) {
        return invited.containsKey(player) ? invitedAt.getOrDefault(player, 0L) + INVITE_MS : 0;
    }

    boolean uninvite(UUID player) {
        invitedAt.remove(player);
        return invited.remove(player) != null;
    }

    public boolean isInvited(UUID player, long now) {
        return canJoin(player, now) && !declined.contains(player);
    }

    public boolean isOwner(UUID player) {
        return player.equals(owner);
    }

    public boolean has(UUID player) {
        Member m = members.get(player);
        return m != null && !m.left;
    }

    public Account account(UUID player) {
        Member m = members.get(player);
        return state == State.RUNNING && m != null && !m.left ? m.account : null;
    }

    public boolean over(long now) {
        return state == State.ENDED || now >= settings.endsAt();
    }

    public boolean hasPrizes() {
        return prizes.stream().anyMatch(p -> !p.isEmpty());
    }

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

    void open(Member m, long now) {
        m.account = new Account();
        m.account.name = m.name;
        m.account.cash = settings.cash();
        m.account.createdAt = now;
        m.worth = new WorthHistory();
        m.worth.record(now, settings.cash().doubleValue());
    }

    void start(long now) {
        state = State.RUNNING;
        settings = settings.startingAt(now);
        announce(now);
        members.values().forEach(m -> open(m, now));
        planNext();
    }

    void planNext() {
        next = settings.repeat().on() ? follow(settings, planStart, planEnd, settings.endsAt()) : null;
        nextChanged = false;
    }

    static PodSettings follow(PodSettings rules, long planStart, long planEnd, long after) {
        Repeat.Span span = rules.repeat().next(planStart, planEnd, after, rules.hours() == TradingRules.Hours.ANYTIME);
        return rules.during(span.start(), span.end());
    }

    public List<Standing> standings(Map<String, Quote> quotes) {
        if (state == State.ENDED) return results;
        List<Standing> all = new ArrayList<>();
        members.forEach((id, m) -> {
            BigDecimal worth = m.account == null ? settings.cash() : Valuation.of(m.account, quotes).netWorth();
            BigDecimal percent = worth.subtract(settings.cash()).multiply(BigDecimal.valueOf(100))
                    .divide(settings.cash(), 2, RoundingMode.HALF_UP);
            all.add(new Standing(m.left ? 0 : 1, id, m.name, worth, percent));
        });
        all.sort(Comparator.comparing(Standing::left).thenComparing(Comparator.comparing(Standing::netWorth).reversed()));
        List<Standing> out = new ArrayList<>();
        for (Standing s : all) {
            out.add(s.left() ? s : new Standing(out.size() + 1, s.player(), s.name(), s.netWorth(), s.percent()));
        }
        return out;
    }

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
