package com.surilexa.stockmarket.network;

import com.google.gson.JsonElement;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.PodService;
import com.surilexa.stockmarket.pod.Pods;
import com.surilexa.stockmarket.pod.Repeat;
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.Trader;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Sends players their pods and handles what they do in the Competitions app. Server thread only. */
public final class PodSync {
    /** Players whose pods changed since they were last sent. */
    private static final Set<UUID> queued = new HashSet<>();
    /** Something changed that everyone sees. */
    private static boolean everyone;

    /**
     * Roughly how much item data one packet may carry, counted in the items' saved form. Anything
     * past it is sent as a plain item without its details, so a pile of items with a lot in them
     * can't make a packet too big for the game.
     */
    private static final int ITEM_DATA = 200_000;

    /** What a player can do in the app in a short time. Things that others get a message about cost more. */
    private static final RequestLimit limit = new RequestLimit(30, 3);

    private PodSync() {}

    static void reset() {
        queued.clear();
        everyone = false;
        limit.clear();
    }

    /** Sends the player their pods again soon. */
    public static void queue(UUID player) {
        queued.add(player);
    }

    /** Sends everyone their pods again soon. */
    public static void queueEveryone() {
        everyone = true;
    }

    /** Called twice a second. */
    static void flush(MinecraftServer server) {
        if (everyone) server.getPlayerList().getPlayers().forEach(p -> queued.add(p.getUUID()));
        everyone = false;
        if (queued.isEmpty()) return;
        for (UUID id : queued) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) send(player);
        }
        queued.clear();
    }

    private static void send(ServerPlayer player) {
        if (!Services.NETWORK.canSend(player, PodPayloads.PodsData.TYPE)) return;
        UUID me = player.getUUID();
        Pods pods = AccountStore.get().pods();
        Map<String, Quote> quotes = Trader.quotes();
        Items items = new Items(player.level().getServer().registryAccess());
        List<PodPayloads.ParcelEntry> parcels = new ArrayList<>();
        for (Pods.Parcel p : pods.parcels(me)) parcels.add(new PodPayloads.ParcelEntry(items.load(p.item()), p.note()));
        List<PodPayloads.PodEntry> entries = new ArrayList<>();
        boolean admin = PodService.isAdmin(player);
        for (Pod p : pods.of(me, admin)) entries.add(entry(p, me, admin, quotes, items));
        Services.NETWORK.sendToPlayer(player, new PodPayloads.PodsData(StockConfig.get().allowPods, admin, entries, parcels));
    }

    private static PodPayloads.PodEntry entry(Pod pod, UUID me, boolean admin, Map<String, Quote> quotes, Items items) {
        List<PodPayloads.MemberEntry> members = new ArrayList<>();
        for (Pod.Standing s : pod.standings(quotes)) {
            if (members.size() >= Pod.MAX_MEMBERS && !s.player().equals(me)) continue;
            members.add(new PodPayloads.MemberEntry(s.place(), s.name(), s.netWorth().toPlainString(), s.percent().toPlainString(),
                    s.player().equals(me)));
        }
        List<PodPayloads.PrizeEntry> prizes = new ArrayList<>();
        for (Pod.Prize p : pod.prizes) {
            prizes.add(new PodPayloads.PrizeEntry(p.cash.toPlainString(), p.items.stream().map(items::load).toList()));
        }
        long now = System.currentTimeMillis();
        return new PodPayloads.PodEntry(pod.id, pod.ownerName, pod.isOwner(me) || pod.server && admin, pod.has(me), pod.isInvited(me, now),
                pod.state.ordinal(), pod.settings, pod.endedAt, members,
                pod.invited.entrySet().stream().map(e -> new PodPayloads.WaitingEntry(e.getValue(), pod.inviteEnds(e.getKey()))).toList(), prizes, pod.server,
                pod.canJoin(me, now), pod.announced, pod.season, pod.playing(), pod.next, pod.inviteEnds(me));
    }

    /** Loads items for one packet, within its {@link #ITEM_DATA}. */
    private static final class Items {
        private final HolderLookup.Provider registries;
        private int used;

        Items(HolderLookup.Provider registries) {
            this.registries = registries;
        }

        ItemStack load(JsonElement saved) {
            ItemStack stack = PodService.load(saved, registries);
            used += saved.toString().length();
            return used <= ITEM_DATA || stack.isEmpty() ? stack : new ItemStack(stack.getItem(), stack.getCount());
        }
    }

    // ------------------------------------------------------------------------- request handlers

    public static void handleRequest(ServerPlayer player) {
        queue(player.getUUID());
    }

    private static boolean allowed(ServerPlayer player, int cost) {
        if (limit.allow(player.getUUID(), cost, System.currentTimeMillis())) return true;
        reply(player, TradeResult.fail("That's a lot at once. Wait a few seconds and try again"));
        return false;
    }

    public static void handleEdit(ServerPlayer player, PodPayloads.PodEdit request) {
        if (!allowed(player, 5 + Math.min(20, request.invites().size()))) return;
        if (request.podId().isEmpty()) {
            reply(player, PodService.create(player, request.settings(), request.server(), request.invites()));
            return;
        }
        Pod pod = find(player, request.podId());
        if (pod != null) reply(player, PodService.edit(player, pod, request.settings()));
    }

    public static void handleAction(ServerPlayer player, PodPayloads.PodAction request) {
        if (!allowed(player, switch (request.action()) {
            case START, CANCEL, ANNOUNCE -> 5;
            case REPEAT -> 3;
            case INVITE, PLAYERS -> 2;
            default -> 1;
        })) return;
        if (request.action() == PodPayloads.Action.CLAIM) {
            reply(player, PodService.claim(player));
            return;
        }
        if (request.action() == PodPayloads.Action.PLAYERS) {
            Services.NETWORK.sendToPlayer(player, new PodPayloads.PodPlayers(PodService.knownPlayers()));
            return;
        }
        if (request.action() == PodPayloads.Action.OPEN_REWARDS) {
            PodService.openRewards(player);
            return;
        }
        if (request.action() == PodPayloads.Action.USE && request.podId().isEmpty()) {
            reply(player, PodService.use(player, null));
            return;
        }
        Pod pod = find(player, request.podId());
        if (pod == null) return;
        reply(player, switch (request.action()) {
            case INVITE -> PodService.invite(player, pod, request.text());
            case REMOVE -> PodService.remove(player, pod, request.text());
            case ACCEPT -> PodService.accept(player, pod);
            case DECLINE -> PodService.decline(player, pod);
            case LEAVE -> PodService.leave(player, pod);
            case START -> PodService.start(player, pod);
            case CANCEL -> PodService.cancel(player, pod, false);
            case USE -> PodService.use(player, pod);
            case PRIZE_CASH -> PodService.addCash(player, pod, request.number(), request.text());
            case PRIZE_BACK -> PodService.takeBack(player, pod, request.number());
            case ANNOUNCE -> PodService.announce(player, pod);
            case REPEAT -> PodService.repeat(player, pod, Repeat.byId(request.number()));
            case INVITE_NEW -> PodService.inviteNew(player, pod, request.number() != 0);
            case CLAIM, OPEN_REWARDS, PLAYERS -> PodService.claim(player);
        });
    }

    public static void handlePrizeItem(ServerPlayer player, PodPayloads.PrizeItem request) {
        if (!allowed(player, 1)) return;
        Pod pod = find(player, request.podId());
        if (pod != null) {
            reply(player, PodService.addItem(player, pod, request.place(), request.slot(), request.count(), request.item()));
        }
    }

    /** One of the player's own pods; others don't exist as far as they're told. */
    private static Pod find(ServerPlayer player, String id) {
        Pod pod = AccountStore.get().pods().get(id);
        UUID me = player.getUUID();
        if (pod != null && Pods.sees(pod, me, PodService.isAdmin(player))) return pod;
        queue(me); // their list is out of date
        reply(player, TradeResult.fail("That pod is gone, or you aren't in it any more"));
        return null;
    }

    private static void reply(ServerPlayer player, TradeResult result) {
        Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(result.success(), result.message()));
    }
}
