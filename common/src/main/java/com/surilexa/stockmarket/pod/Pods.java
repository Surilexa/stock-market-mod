package com.surilexa.stockmarket.pod;

import com.google.gson.JsonElement;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Every pod on the server, saved as {@code pods.json}, with the rules for who may do what. Pure Java
 * so it can be unit tested. Methods that change something return why they refused, or null when it's
 * done; {@link PodService} tells the players. Server thread only.
 */
public final class Pods {
    /** Pods that ended stay on the list this long. */
    static final long KEEP_ENDED_MS = 90L * 24 * 3_600_000L;
    /** Of a season that repeats, only this many finished ones stay. */
    static final int KEEP_ENDED_SEASONS = 10;
    /** A season that was planned for a moment ago still starts. One that's later than this moves on to the next time. */
    private static final long LATE_MS = 3_600_000L;

    /** An item waiting for a player to pick it up, and where it's from. */
    public record Parcel(JsonElement item, String note) {}

    private int nextId = 1;
    private Map<String, Pod> pods = new LinkedHashMap<>();
    /** Rewards won (or returned to their giver) that haven't been picked up yet. */
    private Map<UUID, List<Parcel>> parcels = new HashMap<>();
    /** The season account each player trades with. Players who aren't here use their main account. */
    private Map<UUID, String> active = new HashMap<>();
    /** Not saved: it only has to outlast someone who keeps clicking. */
    private final transient InviteCooldown cooldown = new InviteCooldown();

    // ------------------------------------------------------------------------------------ queries

    public Collection<Pod> all() {
        return List.copyOf(pods.values());
    }

    public Pod get(String id) {
        return pods.get(id);
    }

    /** Pods the player created, joined or is invited to, and server-wide seasons, newest first. */
    public List<Pod> of(UUID player) {
        return of(player, false);
    }

    /** {@link #of(UUID)}. Admins also see server-wide seasons that aren't announced yet, or that they weren't in. */
    public List<Pod> of(UUID player, boolean admin) {
        List<Pod> out = new ArrayList<>();
        for (Pod p : pods.values()) if (sees(p, player, admin)) out.add(0, p);
        return out;
    }

    public static boolean sees(Pod p, UUID player, boolean admin) {
        return p.isOwner(player) || p.members.containsKey(player) || p.invited.containsKey(player)
                || p.server && (admin || p.announced && p.state != Pod.State.ENDED);
    }

    /** Pods with a season on that the player is still in. */
    public List<Pod> playing(UUID player) {
        return pods.values().stream().filter(p -> p.account(player) != null).toList();
    }

    /** One of the player's pods by number ("#3") or name, or null. Without text, the only one there is. */
    public Pod find(UUID player, String text) {
        return find(player, text, false);
    }

    public Pod find(UUID player, String text, boolean admin) {
        List<Pod> mine = of(player, admin);
        String t = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return mine.size() == 1 ? mine.get(0) : null;
        for (Pod p : mine) if (t.equals(p.id) || t.equals("#" + p.id)) return p;
        for (Pod p : mine) if (p.name().toLowerCase(Locale.ROOT).equals(t) && p.state != Pod.State.ENDED) return p;
        for (Pod p : mine) if (p.name().toLowerCase(Locale.ROOT).equals(t)) return p;
        for (Pod p : mine) if (p.name().toLowerCase(Locale.ROOT).startsWith(t)) return p;
        return null;
    }

    /** The pod whose season account the player trades with, or null for their main account. */
    public Pod active(UUID player) {
        String id = active.get(player);
        Pod p = id == null ? null : pods.get(id);
        return p != null && p.account(player) != null ? p : null;
    }

    public List<Parcel> parcels(UUID player) {
        return List.copyOf(parcels.getOrDefault(player, List.of()));
    }

    // ------------------------------------------------------------------------------ what players do

    /** Trades with a season account from now on, or with the main account when {@code pod} is null. */
    public String use(UUID player, Pod pod) {
        if (pod == null) {
            active.remove(player);
            return null;
        }
        if (pod.state == Pod.State.OPEN) return pod.name() + " hasn't started yet";
        if (pod.state == Pod.State.ENDED) return pod.name() + " is over";
        if (pod.account(player) == null) return "You aren't in " + pod.name();
        active.put(player, pod.id);
        return null;
    }

    /** A new pod, or why it can't be made. */
    public record Created(Pod pod, String problem) {}

    /** Makes a pod with its creator as the first member. */
    public Created create(UUID owner, String name, PodSettings settings, long now, StockConfig config) {
        if (!config.allowPods) return new Created(null, "Pods are turned off on this server");
        long mine = pods.values().stream().filter(p -> p.isOwner(owner) && p.state != Pod.State.ENDED).count();
        if (mine >= config.maxPodsPerPlayer) {
            return new Created(null, "You already have " + mine + (mine == 1 ? " pod" : " pods") + " going. Finish or cancel one first");
        }
        PodSettings tidy = settings.tidy();
        String problem = problem(tidy, null, now);
        if (problem != null) return new Created(null, problem);
        Pod pod = add(owner, name, tidy);
        pod.join(owner, name);
        return new Created(pod, null);
    }

    /** Makes a server-wide season. Nobody is in it, and players don't see it until it's announced. */
    public Created createForServer(PodSettings settings, long now) {
        PodSettings tidy = settings.tidy();
        String problem = problem(tidy, null, now);
        if (problem != null) return new Created(null, problem);
        Pod pod = add(Pod.SERVER, "the server", tidy);
        pod.server = true;
        return new Created(pod, null);
    }

    private Pod add(UUID owner, String ownerName, PodSettings settings) {
        Pod pod = new Pod();
        pod.id = String.valueOf(nextId++);
        pod.series = pod.id;
        pod.owner = owner;
        pod.ownerName = ownerName;
        pod.settings = settings;
        pod.planStart = settings.startsAt();
        pod.planEnd = settings.endsAt();
        pods.put(pod.id, pod);
        return pod;
    }

    private String problem(PodSettings settings, Pod except, long now) {
        String problem = settings.problem(now);
        if (problem != null) return problem;
        boolean taken = pods.values().stream().anyMatch(p -> p != except && p.state != Pod.State.ENDED
                && p.name().equalsIgnoreCase(settings.name()));
        return taken ? "There's already a pod called " + settings.name() + ". Pick another name" : null;
    }

    /** Changes the settings before the season starts. While one that repeats is on, changes the season after it. */
    public String edit(Pod pod, UUID by, PodSettings settings, long now) {
        String refused = ownerOnly(pod, by, "change its settings");
        if (refused != null) return refused;
        boolean later = pod.state == Pod.State.RUNNING && pod.next != null;
        if (pod.state != Pod.State.OPEN && !later) return "The season has started, so its settings can't change any more";
        PodSettings tidy = settings.tidy();
        String problem = problem(tidy, pod, now);
        if (problem != null) return problem;
        if (later) {
            if (tidy.startsAt() < pod.settings.endsAt()) return "The next season can't start before this one ends";
            if (tidy.startsAt() != pod.next.startsAt() || tidy.endsAt() != pod.next.endsAt()) pod.nextChanged = true;
            pod.next = tidy;
            return null;
        }
        if (tidy.startsAt() != pod.settings.startsAt() || tidy.endsAt() != pod.settings.endsAt()) {
            pod.planStart = tidy.startsAt();
            pod.planEnd = tidy.endsAt();
        }
        pod.settings = tidy;
        return null;
    }

    /** Changes how often the season comes back, also while it's on. */
    public String repeat(Pod pod, UUID by, Repeat often, long now) {
        String refused = ownerOnly(pod, by, "change how often it repeats");
        if (refused != null) return refused;
        if (pod.over(now)) return pod.name() + " is over";
        String problem = often.problem(pod.planEnd - pod.planStart);
        if (problem != null) return problem;
        pod.settings = pod.settings.repeating(often);
        if (pod.state == Pod.State.RUNNING) pod.planNext();
        return null;
    }

    /** Shows a server-wide season to everyone, so they can join. */
    public String announce(Pod pod, UUID by, long now) {
        String refused = ownerOnly(pod, by, "invite everyone");
        if (refused != null) return refused;
        if (!pod.server) return "Only server seasons can invite everyone";
        if (pod.over(now)) return pod.name() + " is over";
        pod.announce(now);
        return null;
    }

    /** Remembers that the player was just asked to join a server-wide season. False if they shouldn't be asked now. */
    public boolean ask(Pod pod, UUID player, long now) {
        if (!pod.mayAsk(player, now)) return false;
        pod.askedAt.put(player, now);
        return true;
    }

    /**
     * A player came online. True if they should be asked now to join this server-wide season: once, and
     * for someone who is new on the server only when the season invites new players. Without that they can
     * still join it in the app.
     *
     * @param firstPlayed when they first played on this server
     */
    public boolean greet(Pod pod, UUID player, long firstPlayed, long now) {
        if (!pod.isInvited(player, now) || pod.askedAt.containsKey(player)) return false;
        if (!pod.settings.inviteNew() && firstPlayed > pod.announcedAt) {
            pod.declined.add(player);
            return false;
        }
        return ask(pod, player, now);
    }

    /** Changes whether a server-wide season invites new players, also while it's on. */
    public String inviteNew(Pod pod, UUID by, boolean on, long now) {
        String refused = ownerOnly(pod, by, "change who's invited");
        if (refused != null) return refused;
        if (!pod.server) return "Only server seasons invite new players";
        if (pod.over(now)) return pod.name() + " is over";
        pod.settings = pod.settings.invitingNew(on);
        if (pod.next != null) pod.next = pod.next.invitingNew(on);
        return null;
    }

    private static String ownerOnly(Pod pod, UUID by, String what) {
        if (pod.isOwner(by)) return null;
        return pod.server ? "Only server admins can " + what : "Only " + pod.ownerName + ", who made " + pod.name() + ", can " + what;
    }

    /** Invites a player for one day, also while the season is on. Once that ran out, they can be invited again. */
    public String invite(Pod pod, UUID by, UUID target, String name, long now) {
        String refused = ownerOnly(pod, by, "invite players");
        if (refused != null) return refused;
        if (pod.server) return "Everyone on the server can join this one";
        if (pod.over(now)) return pod.name() + " is over";
        if (pod.members.containsKey(target)) return by.equals(target) ? "You're already in it" : name + " is already in " + pod.name();
        if (now < pod.inviteEnds(target)) return name + " is already invited";
        long wait = cooldown.left(by, target, now);
        if (wait > 0) {
            long minutes = (wait + 59_999) / 60_000;
            return "You just invited " + name + ". You can invite them again in " + minutes + (minutes == 1 ? " minute" : " minutes");
        }
        if (pod.members.size() + pod.invited.size() >= Pod.MAX_MEMBERS) return "A pod can have at most " + Pod.MAX_MEMBERS + " players";
        pod.invited.put(target, name);
        pod.invitedAt.put(target, now);
        return null;
    }

    /** Joins the pod. Someone who joins while the season is on starts with the same cash as everyone did. */
    public String accept(Pod pod, UUID player, String name, long now) {
        Pod.Member already = pod.members.get(player);
        if (already != null) return already.left ? "You gave up this season. You can join the next one" : "You're already in " + pod.name();
        if (!pod.canJoin(player, now)) {
            return pod.over(now) ? pod.name() + " is over" : !pod.server ? "You aren't invited to " + pod.name() + " any more"
                    : pod.announced ? pod.name() + " is full" : pod.name() + " isn't open yet";
        }
        Pod.Member m = pod.join(player, name);
        if (pod.state == Pod.State.RUNNING) pod.open(m, now);
        return null;
    }

    public String decline(Pod pod, UUID player, long now) {
        if (pod.server) {
            if (pod.members.containsKey(player)) return "You're already in " + pod.name();
            pod.declined.add(player);
            return null;
        }
        if (!pod.uninvite(player)) return "You aren't invited to " + pod.name() + " any more";
        cooldown.undone(pod.owner, player, now);
        return null;
    }

    /** An invitation that ran out before the player answered. */
    public record Expired(Pod pod, UUID player, String name) {}

    /** Drops the invitations that ran out, and returns them. */
    public List<Expired> expireInvites(long now) {
        List<Expired> out = new ArrayList<>();
        for (Pod pod : pods.values()) {
            for (Map.Entry<UUID, String> e : List.copyOf(pod.invited.entrySet())) {
                if (now >= pod.inviteEnds(e.getKey())) out.add(new Expired(pod, e.getKey(), e.getValue()));
            }
        }
        for (Expired e : out) e.pod().uninvite(e.player());
        return out;
    }

    /** Leaves the pod. While a season is on that gives up any chance to win, and the season account is closed. */
    public String leave(Pod pod, UUID player) {
        if (!pod.has(player)) return "You aren't in " + pod.name();
        if (pod.state == Pod.State.ENDED) return pod.name() + " is over";
        if (pod.state == Pod.State.OPEN) {
            if (pod.isOwner(player)) return "You made this pod. Cancel it instead of leaving";
            pod.members.remove(player);
            if (pod.server) pod.declined.add(player);
        } else {
            pod.members.get(player).left = true;
        }
        if (pod.id.equals(active.get(player))) active.remove(player);
        return null;
    }

    /** The creator takes back an invitation, or removes someone before the season starts. */
    public String remove(Pod pod, UUID by, UUID target, long now) {
        String refused = ownerOnly(pod, by, "remove players");
        if (refused != null) return refused;
        if (pod.uninvite(target)) {
            cooldown.undone(by, target, now);
            return null;
        }
        if (pod.state != Pod.State.OPEN) return "The season has started, so players can't be removed";
        if (pod.isOwner(target)) return "You made this pod, so you're in it";
        if (pod.members.remove(target) != null) return null;
        return "They aren't in " + pod.name();
    }

    /** The creator starts the season before its planned time. */
    public String startNow(Pod pod, UUID by, long now) {
        String refused = ownerOnly(pod, by, "start it");
        if (refused != null) return refused;
        if (pod.state != Pod.State.OPEN) return pod.name() + " has already started";
        if (pod.settings.endsAt() > now + PodSettings.MAX_LENGTH) return "A season can last at most a year. Move the end closer first";
        pod.start(now);
        return null;
    }

    /** Why this player can't cancel the pod, or null when they can. */
    public String cancelProblem(Pod pod, UUID by, boolean admin) {
        if (pod.state == Pod.State.ENDED) return pod.name() + " is over";
        if (admin) return null;
        String refused = ownerOnly(pod, by, "cancel it");
        if (refused != null) return refused;
        return pod.state == Pod.State.RUNNING ? "The season has started, so only a server admin can cancel it" : null;
    }

    // ------------------------------------------------------------------------------------- rewards

    /** Why this player can't change the rewards now, or null. They can be added until the end, but only taken back before the start, except in a server-wide season. */
    public String prizeProblem(Pod pod, UUID by, int place, boolean takeBack) {
        String refused = ownerOnly(pod, by, "change its rewards");
        if (refused != null) return refused;
        if (place < 0 || place >= Pod.PLACES) return "Only 1st, 2nd and 3rd place can have a reward";
        if (pod.state == Pod.State.ENDED) return pod.name() + " is over";
        if (takeBack && pod.state != Pod.State.OPEN && !pod.server) return "The season has started, so rewards can't be taken back. You can still add more";
        return null;
    }

    /** What one place's reward went to: the player who won it, or the creator when nobody took that place. */
    public record Payout(int place, UUID player, BigDecimal cash, List<JsonElement> items, boolean returned) {}

    /**
     * Ends the season at these prices and says who gets which reward. Items are added to their
     * winners' parcels here; the cash is up to the caller.
     */
    public List<Payout> finish(Pod pod, Map<String, Quote> quotes, long now) {
        pod.end(quotes, now);
        active.values().removeIf(pod.id::equals);
        List<Payout> out = new ArrayList<>();
        for (int i = 0; i < Pod.PLACES; i++) {
            Pod.Prize prize = pod.prizes.get(i);
            if (prize.isEmpty()) continue;
            int place = i + 1;
            UUID winner = pod.results.stream().filter(r -> r.place() == place).map(Pod.Standing::player).findFirst().orElse(null);
            if (winner == null && pod.server) continue; // the server made it, so there's nobody to give it back to
            out.add(new Payout(i, winner == null ? pod.owner : winner, prize.cash, List.copyOf(prize.items), winner == null));
        }
        for (Payout p : out) deliver(p, pod.title());
        return out;
    }

    /**
     * Sets up the season after one that just ended, or returns null when it doesn't repeat. Members of
     * a player's pod stay in unless they gave up, and its creator adds new rewards. A server-wide
     * season keeps its rewards, and everyone is asked again.
     */
    public Pod followUp(Pod ended, long now, StockConfig config) {
        if (ended.state != Pod.State.ENDED || !ended.settings.repeat().on()) return null;
        if (!ended.server && (!config.allowPods || !ended.has(ended.owner))) return null;
        PodSettings rules = ended.next == null ? ended.settings : ended.next;
        long planStart = ended.nextChanged ? rules.startsAt() : ended.planStart;
        long planEnd = ended.nextChanged ? rules.endsAt() : ended.planEnd;
        boolean late = ended.next == null || now - rules.startsAt() > LATE_MS || rules.endsAt() - now < PodSettings.MIN_LENGTH / 2;
        if (late && !rules.repeat().on()) return null; // the last one planned, and its time is past
        Pod pod = add(ended.owner, ended.ownerName, late ? Pod.follow(rules, planStart, planEnd, now) : rules);
        pod.planStart = planStart;
        pod.planEnd = planEnd;
        pod.series = ended.series;
        pod.season = ended.season + 1;
        pod.server = ended.server;
        if (pod.server) {
            pod.announce(now);
            for (int i = 0; i < Pod.PLACES; i++) {
                pod.prizes.get(i).cash = ended.prizes.get(i).cash;
                pod.prizes.get(i).items = new ArrayList<>(ended.prizes.get(i).items);
            }
        } else {
            ended.members.forEach((id, m) -> {
                if (!m.left) pod.join(id, m.name);
            });
        }
        List<Pod> old = pods.values().stream().filter(p -> p.state == Pod.State.ENDED && p.series.equals(pod.series)).toList();
        for (int i = 0; i < old.size() - KEEP_ENDED_SEASONS; i++) pods.remove(old.get(i).id);
        return pod;
    }

    /** Moves a repeating season that never started, because the server was off, to its next time. False if it doesn't repeat. */
    public boolean moveOn(Pod pod, long now) {
        if (pod.state != Pod.State.OPEN || !pod.settings.repeat().on()) return false;
        pod.settings = Pod.follow(pod.settings, pod.planStart, pod.planEnd, now);
        return true;
    }

    /** Removes the pod and gives every reward back to its creator. */
    public List<Payout> cancel(Pod pod, long now) {
        for (UUID target : pod.invited.keySet()) cooldown.undone(pod.owner, target, now);
        pods.remove(pod.id);
        active.values().removeIf(pod.id::equals);
        List<Payout> out = new ArrayList<>();
        for (int i = 0; i < Pod.PLACES; i++) {
            Pod.Prize prize = pod.prizes.get(i);
            if (!prize.isEmpty() && !pod.server) out.add(new Payout(i, pod.owner, prize.cash, List.copyOf(prize.items), true));
        }
        for (Payout p : out) deliver(p, pod.title());
        return out;
    }

    private void deliver(Payout p, String podName) {
        String note = p.returned() ? "back from " + podName : place(p.place() + 1) + " place in " + podName;
        for (JsonElement item : p.items()) mail(p.player(), new Parcel(item, note));
    }

    /** Keeps an item for the player until they pick it up. */
    public void mail(UUID player, Parcel parcel) {
        parcels.computeIfAbsent(player, k -> new ArrayList<>()).add(parcel);
    }

    /** Takes the player's oldest parcel off the list, or returns null when there's none. */
    public Parcel nextParcel(UUID player) {
        List<Parcel> list = parcels.get(player);
        if (list == null || list.isEmpty()) return null;
        Parcel p = list.remove(0);
        if (list.isEmpty()) parcels.remove(player);
        return p;
    }

    /** Takes this very parcel off the list. False when it's already gone. */
    public boolean take(UUID player, Parcel parcel) {
        return replace(player, parcel, null);
    }

    /** Puts {@code now} in this very parcel's place, or nothing when it's null. False when it's already gone. */
    public boolean replace(UUID player, Parcel parcel, Parcel now) {
        List<Parcel> list = parcels.get(player);
        for (int i = 0; list != null && i < list.size(); i++) {
            if (list.get(i) != parcel) continue;
            if (now != null) list.set(i, now);
            else list.remove(i);
            if (list.isEmpty()) parcels.remove(player);
            return true;
        }
        return false;
    }

    /** "1st", "2nd", "3rd", "11th", "22nd". */
    public static String place(int n) {
        int tens = n % 100;
        String end = tens >= 11 && tens <= 13 ? "th" : switch (n % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
        return n + end;
    }

    // ------------------------------------------------------------------------------------- upkeep

    /** Updates a player's name everywhere, in case they changed it. Returns true if they did. */
    public boolean rename(UUID player, String name) {
        boolean changed = false;
        for (Pod p : pods.values()) {
            if (p.isOwner(player) && !name.equals(p.ownerName)) {
                p.ownerName = name;
                changed = true;
            }
            Pod.Member m = p.members.get(player);
            if (m != null && !name.equals(m.name)) {
                m.name = name;
                if (m.account != null) m.account.name = name;
                changed = true;
            }
            if (p.invited.containsKey(player)) p.invited.put(player, name);
        }
        return changed;
    }

    /** Forgets pods that ended a long time ago. Returns true if there were any. */
    public boolean prune(long now) {
        return pods.values().removeIf(p -> p.state == Pod.State.ENDED && now - p.endedAt > KEEP_ENDED_MS);
    }

    /** Fills in what a damaged save lacks. Call after loading. */
    public void sanitize() {
        pods = pods == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pods);
        pods.entrySet().removeIf(e -> e.getValue() == null || !e.getValue().sanitize() || !e.getValue().id.equals(e.getKey()));
        for (String id : pods.keySet()) {
            if (id.matches("\\d{1,9}")) nextId = Math.max(nextId, Integer.parseInt(id) + 1);
        }
        nextId = Math.max(1, nextId);
        Map<UUID, List<Parcel>> kept = new HashMap<>();
        if (parcels != null) {
            parcels.forEach((id, list) -> {
                if (id == null || list == null) return;
                List<Parcel> good = new ArrayList<>(list);
                good.removeIf(p -> p == null || p.item() == null || p.item().isJsonNull());
                if (!good.isEmpty()) kept.put(id, good);
            });
        }
        parcels = kept;
        active = active == null ? new HashMap<>() : new HashMap<>(active);
        active.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null || !pods.containsKey(e.getValue()));
    }
}
