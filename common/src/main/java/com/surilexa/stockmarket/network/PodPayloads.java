package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.PodSettings;
import com.surilexa.stockmarket.pod.Repeat;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** The packets of the Competitions app. As with {@link Payloads}, the server re-checks every request. */
public final class PodPayloads {
    /** Most pods one packet carries. */
    private static final int MAX_PODS = 100;
    private static final int MAX_PARCELS = 100;

    private PodPayloads() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, path));
    }

    private static int count(FriendlyByteBuf buf, int max, String what) {
        int n = buf.readVarInt();
        if (n < 0 || n > max) throw new IllegalArgumentException("Too many " + what + ": " + n);
        return n;
    }

    /** Longest description in a packet. The server refuses one over {@link PodSettings#MAX_DESCRIPTION} with a message. */
    private static final int MAX_TEXT = 2 * PodSettings.MAX_DESCRIPTION;

    private static void writeSettings(FriendlyByteBuf buf, PodSettings s) {
        buf.writeUtf(s.name(), 64);
        buf.writeLong(s.startsAt());
        buf.writeLong(s.endsAt());
        buf.writeUtf(s.cash().toPlainString(), 32);
        buf.writeVarInt(s.hours().ordinal());
        buf.writeVarInt(s.shortPercent());
        buf.writeBoolean(s.borrowFees());
        buf.writeBoolean(s.dayTradeLimit());
        buf.writeVarInt(s.repeat().ordinal());
        buf.writeBoolean(s.inviteNew());
        buf.writeUtf(s.description(), MAX_TEXT);
    }

    private static PodSettings readSettings(FriendlyByteBuf buf) {
        String name = buf.readUtf(64);
        long start = buf.readLong();
        long end = buf.readLong();
        BigDecimal cash = Money.parse(buf.readUtf(32));
        return new PodSettings(name, start, end, cash == null ? BigDecimal.ZERO : cash, TradingRules.Hours.byId(buf.readVarInt()),
                buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), Repeat.byId(buf.readVarInt()), buf.readBoolean(), buf.readUtf(MAX_TEXT));
    }

    // ------------------------------------------------------------------------- server -> client

    /** A member with their standing. {@code place} is 0 for someone who left. Amounts are decimal strings. */
    public record MemberEntry(int place, String name, String netWorth, String percent, boolean you) {
        public boolean left() {
            return place <= 0;
        }
    }

    /** One place's reward. */
    public record PrizeEntry(String cash, List<ItemStack> items) {
        public boolean isEmpty() {
            return items.isEmpty() && new BigDecimal(cash).signum() <= 0;
        }
    }

    /** A player who hasn't answered yet, and when their invitation runs out. */
    public record WaitingEntry(String name, long until) {}

    /**
     * A pod the player created, joined or is invited to, or a server-wide season.
     *
     * @param yours     the player created it, or is an admin and it's the server's
     * @param joined    the player is in it, and hasn't left
     * @param invited   the player can accept or decline
     * @param state     a {@link Pod.State} ordinal
     * @param endedAt   when it really ended, or 0
     * @param members   the best or first {@link Pod#MAX_MEMBERS}, and the player
     * @param waiting   the players who haven't answered their invitation
     * @param prizes    for 1st, 2nd and 3rd place
     * @param server    it's a server-wide season
     * @param joinable  the player can join, also after turning it down
     * @param announced players can see the server-wide season
     * @param season    1 for the first season of one that repeats
     * @param players   how many are in it and haven't left
     * @param next      the season after this one, or null
     * @param inviteEnds when the player's own invitation runs out, or 0
     */
    public record PodEntry(String id, String owner, boolean yours, boolean joined, boolean invited, int state, PodSettings settings,
                           long endedAt, List<MemberEntry> members, List<WaitingEntry> waiting, List<PrizeEntry> prizes, boolean server,
                           boolean joinable, boolean announced, int season, int players, PodSettings next, long inviteEnds) {
        public boolean open() {
            return state == Pod.State.OPEN.ordinal();
        }

        public boolean running() {
            return state == Pod.State.RUNNING.ordinal();
        }

        public boolean ended() {
            return state == Pod.State.ENDED.ordinal();
        }

        /** The receiving player's own row, or null. */
        public MemberEntry you() {
            for (MemberEntry m : members) if (m.you()) return m;
            return null;
        }

        private static PodEntry read(RegistryFriendlyByteBuf buf) {
            String id = buf.readUtf(16);
            String owner = buf.readUtf(32);
            boolean yours = buf.readBoolean();
            boolean joined = buf.readBoolean();
            boolean invited = buf.readBoolean();
            int state = buf.readVarInt();
            PodSettings settings = readSettings(buf);
            long endedAt = buf.readLong();
            int n = count(buf, Pod.MAX_MEMBERS + 1, "pod members");
            List<MemberEntry> members = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                members.add(new MemberEntry(buf.readVarInt(), buf.readUtf(32), buf.readUtf(32), buf.readUtf(32), buf.readBoolean()));
            }
            int w = count(buf, Pod.MAX_MEMBERS, "pod invitations");
            List<WaitingEntry> waiting = new ArrayList<>(w);
            for (int i = 0; i < w; i++) waiting.add(new WaitingEntry(buf.readUtf(32), buf.readLong()));
            int p = count(buf, Pod.PLACES, "pod rewards");
            List<PrizeEntry> prizes = new ArrayList<>(p);
            for (int i = 0; i < p; i++) {
                String cash = buf.readUtf(32);
                int k = count(buf, Pod.MAX_ITEMS, "reward items");
                List<ItemStack> items = new ArrayList<>(k);
                for (int j = 0; j < k; j++) items.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
                prizes.add(new PrizeEntry(cash, items));
            }
            return new PodEntry(id, owner, yours, joined, invited, state, settings, endedAt, members, waiting, prizes, buf.readBoolean(),
                    buf.readBoolean(), buf.readBoolean(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean() ? readSettings(buf) : null,
                    buf.readLong());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUtf(id, 16);
            buf.writeUtf(owner, 32);
            buf.writeBoolean(yours);
            buf.writeBoolean(joined);
            buf.writeBoolean(invited);
            buf.writeVarInt(state);
            writeSettings(buf, settings);
            buf.writeLong(endedAt);
            buf.writeVarInt(members.size());
            for (MemberEntry m : members) {
                buf.writeVarInt(m.place());
                buf.writeUtf(m.name(), 32);
                buf.writeUtf(m.netWorth(), 32);
                buf.writeUtf(m.percent(), 32);
                buf.writeBoolean(m.you());
            }
            buf.writeVarInt(waiting.size());
            for (WaitingEntry e : waiting) {
                buf.writeUtf(e.name(), 32);
                buf.writeLong(e.until());
            }
            buf.writeVarInt(prizes.size());
            for (PrizeEntry p : prizes) {
                buf.writeUtf(p.cash(), 32);
                buf.writeVarInt(p.items().size());
                for (ItemStack item : p.items()) ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, item);
            }
            buf.writeBoolean(server);
            buf.writeBoolean(joinable);
            buf.writeBoolean(announced);
            buf.writeVarInt(season);
            buf.writeVarInt(players);
            buf.writeBoolean(next != null);
            if (next != null) writeSettings(buf, next);
            buf.writeLong(inviteEnds);
        }
    }

    /** An item waiting to be picked up, like "1st place in Winter Cup". */
    public record ParcelEntry(ItemStack item, String note) {}

    /**
     * The player's pods, newest first, and the rewards waiting for them. Sent on request and whenever
     * something about their pods changes.
     *
     * @param enabled whether players can make pods on this server
     * @param admin   whether the player can set up server-wide seasons
     */
    public record PodsData(boolean enabled, boolean admin, List<PodEntry> pods, List<ParcelEntry> parcels) implements CustomPacketPayload {
        public static final Type<PodsData> TYPE = id("pods_data");
        public static final StreamCodec<RegistryFriendlyByteBuf, PodsData> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeBoolean(p.enabled);
                    buf.writeBoolean(p.admin);
                    int n = Math.min(p.pods.size(), MAX_PODS);
                    buf.writeVarInt(n);
                    for (int i = 0; i < n; i++) p.pods.get(i).write(buf);
                    int k = Math.min(p.parcels.size(), MAX_PARCELS);
                    buf.writeVarInt(k);
                    for (int i = 0; i < k; i++) {
                        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.parcels.get(i).item());
                        buf.writeUtf(p.parcels.get(i).note(), 96);
                    }
                },
                buf -> {
                    boolean enabled = buf.readBoolean();
                    boolean admin = buf.readBoolean();
                    int n = count(buf, MAX_PODS, "pods");
                    List<PodEntry> pods = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) pods.add(PodEntry.read(buf));
                    int k = count(buf, MAX_PARCELS, "parcels");
                    List<ParcelEntry> parcels = new ArrayList<>(k);
                    for (int i = 0; i < k; i++) parcels.add(new ParcelEntry(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readUtf(96)));
                    return new PodsData(enabled, admin, pods, parcels);
                });

        @Override
        public Type<PodsData> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------------- client -> server

    /** Asks for the player's pods. The Competitions app sends it every few seconds while it's open. */
    public record PodsRequest() implements CustomPacketPayload {
        public static final Type<PodsRequest> TYPE = id("pods_request");
        public static final PodsRequest INSTANCE = new PodsRequest();
        public static final StreamCodec<FriendlyByteBuf, PodsRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<PodsRequest> type() {
            return TYPE;
        }
    }

    /**
     * Makes a pod ({@code podId} is "") or changes the settings of one that hasn't started. For one
     * that repeats and is on, it changes the season after it.
     *
     * @param server  make a server-wide season, for admins
     * @param invites names of players to invite to a new pod right away
     */
    public record PodEdit(String podId, PodSettings settings, boolean server, List<String> invites) implements CustomPacketPayload {
        public static final Type<PodEdit> TYPE = id("pod_edit");
        public static final StreamCodec<FriendlyByteBuf, PodEdit> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.podId, 16);
                    writeSettings(buf, p.settings);
                    buf.writeBoolean(p.server);
                    writeNames(buf, p.invites);
                },
                buf -> new PodEdit(buf.readUtf(16), readSettings(buf), buf.readBoolean(), readNames(buf, Pod.MAX_MEMBERS)));

        @Override
        public Type<PodEdit> type() {
            return TYPE;
        }
    }

    /** The names of players who have played on this server, to pick from when inviting. */
    public record PodPlayers(List<String> names) implements CustomPacketPayload {
        public static final int MAX = 5_000;
        public static final Type<PodPlayers> TYPE = id("pod_players");
        public static final StreamCodec<FriendlyByteBuf, PodPlayers> CODEC = CustomPacketPayload.codec(
                (p, buf) -> writeNames(buf, p.names), buf -> new PodPlayers(readNames(buf, MAX)));

        @Override
        public Type<PodPlayers> type() {
            return TYPE;
        }
    }

    private static void writeNames(FriendlyByteBuf buf, List<String> names) {
        buf.writeVarInt(names.size());
        for (String name : names) buf.writeUtf(name, 32);
    }

    private static List<String> readNames(FriendlyByteBuf buf, int max) {
        int n = count(buf, max, "player names");
        List<String> names = new ArrayList<>(n);
        for (int i = 0; i < n; i++) names.add(buf.readUtf(32));
        return names;
    }

    /** What a {@link PodAction} does. The order is part of the packet, so only add to the end. */
    public enum Action {
        /** {@code text} is the player to invite. */
        INVITE,
        /** {@code text} is the member to remove, or the invited player to take the invitation back from. */
        REMOVE,
        ACCEPT,
        DECLINE,
        LEAVE,
        START,
        CANCEL,
        /** Trade with this season's account, or with the main account when {@code podId} is "". */
        USE,
        /** Put the items that are waiting into the player's inventory. */
        CLAIM,
        /** Add {@code text} dollars to the reward for place {@code number} (0 to 2). */
        PRIZE_CASH,
        /** Take back the whole reward for place {@code number}. */
        PRIZE_BACK,
        /** Open the inventory with the items that are waiting. */
        OPEN_REWARDS,
        /** Invite everyone to a server-wide season. */
        ANNOUNCE,
        /** Come back as often as the {@link Repeat} with ordinal {@code number}. */
        REPEAT,
        /** Ask for the {@link PodPlayers}. */
        PLAYERS,
        /** Invite players who are new on the server to this server-wide season: {@code number} is 1 for yes. */
        INVITE_NEW
    }

    public record PodAction(Action action, String podId, String text, int number) implements CustomPacketPayload {
        public static final Type<PodAction> TYPE = id("pod_action");
        public static final StreamCodec<FriendlyByteBuf, PodAction> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeEnum(p.action);
                    buf.writeUtf(p.podId, 16);
                    buf.writeUtf(p.text, 32);
                    buf.writeVarInt(p.number);
                },
                buf -> new PodAction(buf.readEnum(Action.class), buf.readUtf(16), buf.readUtf(32), buf.readVarInt()));

        public static PodAction of(Action action, String podId) {
            return new PodAction(action, podId, "", 0);
        }

        @Override
        public Type<PodAction> type() {
            return TYPE;
        }
    }

    /**
     * Adds items from the player's inventory to the reward for {@code place} (0 to 2).
     *
     * @param item the id of the item the player picked, to make sure the slot still holds it
     */
    public record PrizeItem(String podId, int place, int slot, int count, String item) implements CustomPacketPayload {
        public static final Type<PrizeItem> TYPE = id("prize_item");
        public static final StreamCodec<FriendlyByteBuf, PrizeItem> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.podId, 16);
                    buf.writeVarInt(p.place);
                    buf.writeVarInt(p.slot);
                    buf.writeVarInt(p.count);
                    buf.writeUtf(p.item, 256);
                },
                buf -> new PrizeItem(buf.readUtf(16), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(256)));

        @Override
        public Type<PrizeItem> type() {
            return TYPE;
        }
    }
}
