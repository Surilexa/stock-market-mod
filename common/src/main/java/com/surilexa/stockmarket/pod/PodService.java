package com.surilexa.stockmarket.pod;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.content.RewardsMenu;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.network.PodSync;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.Notices;
import com.surilexa.stockmarket.trade.Shorts;
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.TradeService;
import com.surilexa.stockmarket.trade.Trader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * The parts of pods that touch the game: telling players, taking and handing out rewards, and
 * starting and ending seasons on time. The rules themselves are in {@link Pods}. Server thread only.
 */
public final class PodService {
    /** The longest saved form of an item that can be a reward. A shulker box full of written books would be too much to send around. */
    private static final int MAX_ITEM_DATA = 16_000;
    /** Most cash in one place's reward for a server-wide season. */
    private static final BigDecimal MAX_SERVER_CASH = new BigDecimal("1000000000");
    /** A player gets at most one chat message about invitations from the same player in this time. */
    private static final long INVITE_AGAIN_MS = 60_000;
    /** When someone last got a message about an invitation, by who sent it and who got it. */
    private static final Map<String, Long> invitedAt = new HashMap<>();
    /** With more people in a pod than this, its creator sees who joins in the app instead of getting a message for each of them. */
    private static final int QUIET_ABOVE = 10;
    /** A season's last prices may be this old. */
    private static final long SETTLE_PRICE_AGE_MS = 60_000;
    private static final int SETTLE_TIMEOUT_S = 20;
    /** How long a finished season waits for the first price after a split that day. */
    private static final long SPLIT_WAIT_MS = 12 * 3_600_000L;

    /** Seasons that are over and waiting for their last prices. */
    private static final Set<String> settling = new HashSet<>();
    private static int ticks;

    private PodService() {}

    public static void reset() {
        settling.clear();
        invitedAt.clear();
        ticks = 0;
    }

    private static Pods pods() {
        return AccountStore.get().pods();
    }

    private static MinecraftServer server(ServerPlayer player) {
        return player.level().getServer();
    }

    /** True for server operators, who can set up server-wide seasons. */
    public static boolean isAdmin(ServerPlayer player) {
        return Commands.<CommandSourceStack>hasPermission(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack());
    }

    /** Who the player acts as: the server for an admin who changes a server-wide season, otherwise themself. */
    private static UUID actor(ServerPlayer player, Pod pod) {
        return pod.server && isAdmin(player) ? Pod.SERVER : player.getUUID();
    }

    /** Tells a small pod's creator what one player did. In a big one that would flood their chat, and a server-wide season has no creator. */
    private static void tellOwner(ServerPlayer from, Pod pod, String message, boolean good) {
        if (!pod.server && pod.playing() + pod.invited.size() <= QUIET_ABOVE) Notices.tell(server(from), pod.owner, message, good);
    }

    /** Saves the pods and shows the change to everyone it's about, plus {@code also}. */
    private static void changed(Pod pod, UUID... also) {
        AccountStore.get().markPodsChanged();
        if (pod.server) PodSync.queueEveryone();
        PodSync.queue(pod.owner);
        pod.members.keySet().forEach(PodSync::queue);
        pod.invited.keySet().forEach(PodSync::queue);
        for (UUID id : also) PodSync.queue(id);
    }

    // ---------------------------------------------------------------------------------- setting up

    /** @param server make a season for everyone on the server, which only admins can */
    public static TradeResult create(ServerPlayer player, PodSettings settings, boolean server) {
        return create(player, settings, server, List.of());
    }

    /** @param invites names of players to invite right away, which a server-wide season doesn't need */
    public static TradeResult create(ServerPlayer player, PodSettings settings, boolean server, List<String> invites) {
        if (server) {
            if (!isAdmin(player)) return TradeResult.fail("Only server admins can set up a server season");
            Pods.Created made = pods().createForServer(settings, System.currentTimeMillis());
            if (made.problem() != null) return TradeResult.fail(made.problem());
            changed(made.pod());
            return TradeResult.ok("Made " + made.pod().name() + ". Add rewards, then press Invite all. It starts "
                    + MarketHours.describeNewYorkTime(made.pod().settings.startsAt()));
        }
        Pods.Created made = pods().create(player.getUUID(), player.getPlainTextName(), settings, System.currentTimeMillis(), StockConfig.get());
        if (made.problem() != null) return TradeResult.fail(made.problem());
        changed(made.pod());
        int invited = 0;
        String refused = "";
        for (String name : new LinkedHashSet<>(invites)) {
            TradeResult result = invite(player, made.pod(), name);
            if (result.success()) invited++;
            else refused = ". " + result.message();
        }
        String starts = MarketHours.describeNewYorkTime(made.pod().settings.startsAt());
        return TradeResult.ok("Made " + made.pod().name() + (invited == 0 ? ". Now invite players; it starts " + starts
                : " and invited " + invited + (invited == 1 ? " player" : " players") + ". It starts " + starts) + refused);
    }

    public static TradeResult edit(ServerPlayer player, Pod pod, PodSettings settings) {
        PodSettings before = pod.settings;
        boolean later = pod.state == Pod.State.RUNNING;
        String problem = pods().edit(pod, actor(player, pod), settings, System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        if (later) {
            changed(pod);
            return TradeResult.ok("Saved. The next season starts " + MarketHours.describeNewYorkTime(pod.next.startsAt()));
        }
        if (pod.settings.equals(before)) return TradeResult.ok("Nothing changed");
        changed(pod);
        for (UUID id : others(pod, player)) {
            Notices.tell(server(player), id, player.getPlainTextName() + " changed the settings of " + before.name() + ". It's now "
                    + (pod.name().equals(before.name()) ? "" : "called " + pod.name() + " and ") + "from " + times(pod.settings) + ": "
                    + pod.settings.describe(), true);
        }
        return TradeResult.ok("Saved the settings of " + pod.name());
    }

    /** Changes how often the season comes back. */
    public static TradeResult repeat(ServerPlayer player, Pod pod, Repeat often) {
        String problem = pods().repeat(pod, actor(player, pod), often, System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod);
        if (!often.on()) return TradeResult.ok(pod.name() + " won't come back after this season");
        return TradeResult.ok(pod.name() + " repeats now: " + often.label.toLowerCase(Locale.ROOT)
                + (pod.next == null ? "" : ". The next season starts " + MarketHours.describeNewYorkTime(pod.next.startsAt())));
    }

    /** Changes whether a server-wide season invites players who are new on the server. */
    public static TradeResult inviteNew(ServerPlayer player, Pod pod, boolean on) {
        String problem = pods().inviteNew(pod, actor(player, pod), on, System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod);
        return TradeResult.ok(on ? "New players are invited to " + pod.name() + " when they first join the server"
                : "New players aren't invited to " + pod.name() + " any more. They can still join it in Competitions");
    }

    /** Invites everyone on the server to a server-wide season. Players who are offline are asked when they join. */
    public static TradeResult announce(ServerPlayer player, Pod pod) {
        String problem = pods().announce(pod, actor(player, pod), System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod);
        int asked = inviteEveryone(server(player), pod);
        return TradeResult.ok((asked == 0 ? "Everyone who's online was already asked today" : "Invited " + asked + (asked == 1 ? " player" : " players")
                + " who " + (asked == 1 ? "is" : "are") + " online") + ". Others are asked when they join the server");
    }

    /** Sends one message to every player who is online and may be asked now, and returns how many that were. */
    private static int inviteEveryone(MinecraftServer server, Pod pod) {
        int asked = 0;
        long now = System.currentTimeMillis();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!pods().ask(pod, p.getUUID(), now)) continue;
            sendInvite(p, pod);
            asked++;
        }
        return asked;
    }

    /** The names of everyone who has played on this server, for the list of players to invite. */
    public static List<String> knownPlayers() {
        return AccountStore.get().all().values().stream().map(a -> a.name).filter(n -> n != null && !n.isBlank() && n.length() <= 32).distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER).limit(PodPayloads.PodPlayers.MAX).toList();
    }

    private static List<UUID> others(Pod pod, ServerPlayer player) {
        List<UUID> out = new ArrayList<>(pod.members.keySet());
        out.remove(player.getUUID());
        return out;
    }

    /** "Mon, Dec 21 at 9:30 AM to Fri, Jan 22 at 4:00 PM New York time". */
    private static String times(PodSettings s) {
        return MarketHours.describeNewYorkTime(s.startsAt()).replace(" New York time", "") + " to " + MarketHours.describeNewYorkTime(s.endsAt());
    }

    /** Invites someone by name. They don't have to be online, but they must have played on this server. */
    public static TradeResult invite(ServerPlayer player, Pod pod, String name) {
        String typed = name.strip();
        ServerPlayer online = server(player).getPlayerList().getPlayer(typed);
        UUID id = online != null ? online.getUUID() : null;
        String exact = online != null ? online.getPlainTextName() : typed;
        for (Map.Entry<UUID, Account> e : AccountStore.get().all().entrySet()) {
            if (id != null) break;
            if (!typed.isEmpty() && typed.equalsIgnoreCase(e.getValue().name)) {
                id = e.getKey();
                exact = e.getValue().name;
            }
        }
        if (id == null) return TradeResult.fail(typed.isEmpty() ? "Type a player's name" : "Nobody called " + typed + " has played on this server");
        String problem = pods().invite(pod, actor(player, pod), id, exact, System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod);
        if (online == null) return TradeResult.ok("Invited " + exact + " for 1 day. They'll see it if they join the server before it runs out");
        // Inviting someone over and over shows up in their app, but not in their chat every time.
        long now = System.currentTimeMillis();
        invitedAt.values().removeIf(at -> now - at >= INVITE_AGAIN_MS);
        if (invitedAt.putIfAbsent(player.getUUID() + " " + id, now) == null) sendInvite(online, pod);
        return TradeResult.ok("Invited " + exact + ". They have 1 day to answer");
    }

    /** The chat message with Accept and Decline, and for a player's own pod also a short line on the screen. */
    private static void sendInvite(ServerPlayer player, Pod pod) {
        String invitation = pod.server ? "You're invited to " + pod.title() : pod.ownerName + " invited you to " + pod.title();
        String when = pod.state == Pod.State.RUNNING ? "that's on now, until " + MarketHours.describeNewYorkTime(pod.settings.endsAt())
                : "from " + times(pod.settings);
        // Everyone on the server gets the one about a server-wide season, so that's a short line with the rules in its tooltip.
        MutableComponent about = pod.server
                ? Component.literal(", a season for the whole server ").withStyle(s -> s.withColor(ChatFormatting.GRAY)
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("A trading season " + when + ": " + pod.settings.describe()))))
                : Component.literal(", a trading season " + when + ": " + pod.settings.describe() + ". The invitation runs out in "
                        + left(pod.inviteEnds(player.getUUID())) + ". ").withStyle(ChatFormatting.GRAY);
        player.sendSystemMessage(Component.literal(invitation).withStyle(ChatFormatting.GOLD).append(about)
                .append(button("Accept", "/stock pod accept " + pod.id, "Join " + pod.name(), ChatFormatting.GREEN)).append(" ")
                .append(button("Decline", "/stock pod decline " + pod.id, "Turn it down", ChatFormatting.RED)));
        // One from a player also shows on their screen. One that goes to the whole server stays in chat.
        if (!pod.server && Services.NETWORK.canSend(player, Payloads.TradeFeedback.TYPE)) {
            Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(true, invitation));
        }
    }

    /** "24 hours", "50 minutes". */
    private static String left(long until) {
        long minutes = Math.max(1, (until - System.currentTimeMillis() + 59_999) / 60_000);
        long n = minutes > 90 ? (minutes + 30) / 60 : minutes;
        return n + (minutes > 90 ? " hour" : " minute") + (n == 1 ? "" : "s");
    }

    private static MutableComponent button(String label, String command, String tip, ChatFormatting color) {
        return Component.literal("[" + label + "]").withStyle(s -> s.withColor(color).withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(tip))));
    }

    public static TradeResult accept(ServerPlayer player, Pod pod) {
        String problem = pods().accept(pod, player.getUUID(), player.getPlainTextName(), System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod);
        tellOwner(player, pod, player.getPlainTextName() + " joined " + pod.name(), true);
        if (pod.state == Pod.State.RUNNING) {
            AccountStore.get().markSeasonChanged(player.getUUID());
            return TradeResult.ok("You joined " + pod.name() + ". You have " + Money.usd(pod.settings.cash()) + " to trade until "
                    + MarketHours.describeNewYorkTime(pod.settings.endsAt()) + ". Switch to its account to use it");
        }
        return TradeResult.ok("You joined " + pod.name() + ". It starts " + MarketHours.describeNewYorkTime(pod.settings.startsAt()));
    }

    public static TradeResult decline(ServerPlayer player, Pod pod) {
        String problem = pods().decline(pod, player.getUUID(), System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod, player.getUUID());
        tellOwner(player, pod, player.getPlainTextName() + " turned down your invitation to " + pod.name(), false);
        return TradeResult.ok("Turned down " + pod.name());
    }

    public static TradeResult leave(ServerPlayer player, Pod pod) {
        boolean running = pod.state == Pod.State.RUNNING;
        String problem = pods().leave(pod, player.getUUID());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod, player.getUUID());
        AccountStore.get().markSeasonChanged(player.getUUID());
        if (!pod.isOwner(player.getUUID())) {
            tellOwner(player, pod, player.getPlainTextName() + " left " + pod.name(), false);
        }
        return TradeResult.ok("You left " + pod.name() + (running ? ". Your season account is closed" : ""));
    }

    /** The creator takes back an invitation or removes a member, by name. */
    public static TradeResult remove(ServerPlayer player, Pod pod, String name) {
        UUID target = null;
        for (Map.Entry<UUID, String> e : pod.invited.entrySet()) if (e.getValue().equalsIgnoreCase(name)) target = e.getKey();
        for (Map.Entry<UUID, Pod.Member> e : pod.members.entrySet()) if (e.getValue().name.equalsIgnoreCase(name)) target = e.getKey();
        if (target == null) return TradeResult.fail(name + " isn't in " + pod.name());
        boolean member = pod.members.containsKey(target);
        String problem = pods().remove(pod, actor(player, pod), target, System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        changed(pod, target);
        Notices.tell(server(player), target, player.getPlainTextName() + (member ? " removed you from " : " took back your invitation to ")
                + pod.name(), false);
        return TradeResult.ok(member ? "Removed " + name + " from " + pod.name() : "Took back the invitation for " + name);
    }

    /** Trades with a season account from now on, or with the main account when {@code pod} is null. */
    public static TradeResult use(ServerPlayer player, Pod pod) {
        String problem = pods().use(player.getUUID(), pod);
        if (problem != null) return TradeResult.fail(problem);
        AccountStore.get().markSeasonChanged(player.getUUID());
        return TradeResult.ok("You're using your " + (pod == null ? "main account" : pod.name() + " account") + " now");
    }

    // ------------------------------------------------------------------------------------- rewards

    /** Moves cash from the creator's main account into one place's reward. The server pays for a server-wide season's. */
    public static TradeResult addCash(ServerPlayer player, Pod pod, int place, String typed) {
        String problem = pods().prizeProblem(pod, actor(player, pod), place, false);
        if (problem != null) return TradeResult.fail(problem);
        BigDecimal typedDollars = Money.parse(typed);
        if (typedDollars == null || typedDollars.compareTo(BigDecimal.ONE) < 0) return TradeResult.fail("Enter at least $1 for the reward");
        BigDecimal dollars = Money.cash(typedDollars, RoundingMode.DOWN);
        if (pod.server) {
            Pod.Prize prize = pod.prizes.get(place);
            if (prize.cash.add(dollars).compareTo(MAX_SERVER_CASH) > 0) return TradeResult.fail("A reward can have at most " + Money.usd(MAX_SERVER_CASH));
            prize.cash = prize.cash.add(dollars);
            changed(pod);
            return TradeResult.ok("Added " + Money.usd(dollars) + " to the reward for " + Pods.place(place + 1) + " place");
        }
        Trader main = Trader.main(player);
        BigDecimal free = Shorts.withdrawable(main.account(), Trader.quotes());
        if (dollars.compareTo(free) > 0) {
            return TradeResult.fail("You have " + Money.usd(free) + " free in your main account" + TradeService.heldNote(main.account(), free));
        }
        main.account().cash = main.account().cash.subtract(dollars);
        Pod.Prize prize = pod.prizes.get(place);
        prize.cash = prize.cash.add(dollars);
        TradeService.recordCash(main, "PRIZE_SET", "Pod reward", Pods.place(place + 1) + " place in " + pod.name(), dollars.negate());
        changed(pod);
        return TradeResult.ok("Added " + Money.usd(dollars) + " to the reward for " + Pods.place(place + 1) + " place");
    }

    /**
     * Moves items from the creator's inventory into one place's reward. For a server-wide season they're
     * copied instead, so an admin only needs one of everything.
     *
     * @param item the item the player saw in the slot, so a changed inventory can't give away something else
     */
    public static TradeResult addItem(ServerPlayer player, Pod pod, int place, int slot, int count, String item) {
        String problem = pods().prizeProblem(pod, actor(player, pod), place, false);
        if (problem != null) return TradeResult.fail(problem);
        Pod.Prize prize = pod.prizes.get(place);
        if (prize.items.size() >= Pod.MAX_ITEMS) {
            return TradeResult.fail("The reward for " + Pods.place(place + 1) + " place already has " + Pod.MAX_ITEMS + " stacks of items");
        }
        if (slot < 0 || slot >= Inventory.INVENTORY_SIZE) return TradeResult.fail("Pick an item from your inventory");
        ItemStack stack = player.getInventory().getItem(slot);
        if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item)) {
            return TradeResult.fail("That item isn't there any more. Pick it again");
        }
        ItemStack gift = stack.copyWithCount(Math.max(1, Math.min(count, stack.getCount())));
        JsonElement saved = save(gift, server(player).registryAccess());
        if (saved == null) return TradeResult.fail(gift.getHoverName().getString() + " can't be a reward");
        if (saved.toString().length() > MAX_ITEM_DATA) {
            return TradeResult.fail(gift.getHoverName().getString() + " holds too much to be a reward. Take some things out of it first");
        }
        if (!pod.server) {
            stack.shrink(gift.getCount());
            player.inventoryMenu.broadcastChanges();
        }
        prize.items.add(saved);
        changed(pod);
        return TradeResult.ok("Added " + describe(gift) + " to the reward for " + Pods.place(place + 1) + " place");
    }

    /** Gives one place's whole reward back to the creator, before the season starts. For a server-wide season it just clears it. */
    public static TradeResult takeBack(ServerPlayer player, Pod pod, int place) {
        String problem = pods().prizeProblem(pod, actor(player, pod), place, true);
        if (problem != null) return TradeResult.fail(problem);
        Pod.Prize prize = pod.prizes.get(place);
        if (prize.isEmpty()) return TradeResult.fail("There's no reward for " + Pods.place(place + 1) + " place");
        pod.prizes.set(place, new Pod.Prize());
        if (pod.server) {
            changed(pod);
            return TradeResult.ok("Cleared the reward for " + Pods.place(place + 1) + " place");
        }
        for (JsonElement item : prize.items) pods().mail(player.getUUID(), new Pods.Parcel(item, "back from " + pod.name()));
        payCash(player.getUUID(), prize.cash, pod, place, true);
        changed(pod);
        TradeResult items = prize.items.isEmpty() ? null : claim(player);
        return TradeResult.ok("Took back the reward for " + Pods.place(place + 1) + " place"
                + (items != null && !items.success() ? ". " + items.message() : ""));
    }

    private static void payCash(UUID player, BigDecimal cash, Pod pod, int place, boolean returned) {
        if (cash.signum() <= 0) return;
        Account account = AccountStore.get().getOrCreate(player, null);
        account.cash = account.cash.add(cash);
        TradeService.recordCash(new Trader(player, account, null), returned ? "PRIZE_BACK" : "PRIZE", returned ? "Reward back" : "Pod reward",
                Pods.place(place + 1) + " place in " + pod.title(), cash);
    }

    /** Opens the inventory with the items that are waiting for the player. */
    public static void openRewards(ServerPlayer player) {
        HolderLookup.Provider registries = server(player).registryAccess();
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new RewardsMenu(id, inventory, new RewardsBox(p.getUUID(), registries)),
                Component.literal("Rewards")));
    }

    /** {@link #openRewards}, or puts the items straight into the inventory of a player who doesn't have the mod. */
    public static TradeResult rewards(ServerPlayer player) {
        if (!Services.NETWORK.canSend(player, PodPayloads.PodsData.TYPE)) return claim(player);
        int waiting = pods().parcels(player.getUUID()).size();
        openRewards(player);
        return waiting == 0 ? TradeResult.fail("Nothing is waiting for you")
                : TradeResult.ok(waiting + (waiting == 1 ? " stack is" : " stacks are") + " waiting for you");
    }

    /** Gives the player the items that are waiting for them, as many as fit in their inventory. */
    public static TradeResult claim(ServerPlayer player) {
        UUID id = player.getUUID();
        // The Rewards inventory shows the same items, so it can't stay open while they're handed out.
        if (player.containerMenu instanceof RewardsMenu) player.closeContainer();
        int waiting = pods().parcels(id).size();
        if (waiting == 0) return TradeResult.fail("Nothing is waiting for you");
        HolderLookup.Provider registries = server(player).registryAccess();
        List<String> got = new ArrayList<>();
        int broken = 0;
        for (int i = 0; i < waiting; i++) {
            Pods.Parcel parcel = pods().nextParcel(id);
            ItemStack stack = load(parcel.item(), registries);
            if (stack.isEmpty()) {
                // From a mod that isn't installed right now: keep it, it may come back.
                pods().mail(id, parcel);
                broken++;
                continue;
            }
            ItemStack whole = stack.copy();
            player.getInventory().add(stack);
            int taken = whole.getCount() - stack.getCount();
            if (taken > 0) got.add(describe(whole.copyWithCount(taken)));
            if (!stack.isEmpty()) pods().mail(id, new Pods.Parcel(taken > 0 ? save(stack, registries) : parcel.item(), parcel.note()));
        }
        player.inventoryMenu.broadcastChanges();
        AccountStore.get().markPodsChanged();
        PodSync.queue(id);
        int left = pods().parcels(id).size() - broken;
        String more = left > 0 ? "Your inventory is full. Make some room, then claim the rest"
                : broken > 0 ? "Some items can't be loaded right now and are kept for you" : "";
        if (got.isEmpty()) return TradeResult.fail(more);
        return new TradeResult(left <= 0, "Picked up " + String.join(", ", got) + (more.isEmpty() ? "" : ". " + more));
    }

    /** "3 Diamond", "Ana's Sword". */
    private static String describe(ItemStack stack) {
        return (stack.getCount() == 1 ? "" : stack.getCount() + " ") + stack.getHoverName().getString();
    }

    /** An item in the form the game saves it in, or null if it can't be saved. */
    static JsonElement save(ItemStack stack, HolderLookup.Provider registries) {
        return ItemStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), stack)
                .resultOrPartial(e -> StockMarket.LOG.warn("Could not save an item for a pod: {}", e)).orElse(null);
    }

    /** The item back from {@link #save}, or an empty stack when the game doesn't know it. */
    public static ItemStack load(JsonElement saved, HolderLookup.Provider registries) {
        return ItemStack.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), saved).result().orElse(ItemStack.EMPTY);
    }

    // ----------------------------------------------------------------------------------- the season

    /** Called every server tick; starts and ends seasons once a second. */
    public static void tick(MinecraftServer server) {
        if (++ticks % 20 != 0) return;
        long now = System.currentTimeMillis();
        Map<Pod, List<String>> expired = new LinkedHashMap<>();
        for (Pods.Expired e : pods().expireInvites(now)) {
            changed(e.pod(), e.player());
            expired.computeIfAbsent(e.pod(), p -> new ArrayList<>()).add(e.name());
        }
        // One message for all of them, however many there were.
        expired.forEach((pod, names) -> Notices.tell(server, pod.owner, names.size() == 1
                ? names.get(0) + " didn't answer your invitation to " + pod.name() + " within a day, so it ran out"
                : names.size() + " players didn't answer your invitation to " + pod.name() + " within a day, so those ran out", false));
        for (Pod pod : pods().all()) {
            if (pod.state == Pod.State.OPEN && now >= pod.settings.startsAt()) {
                if (now < pod.settings.endsAt()) {
                    start(server, pod, now);
                } else if (pods().moveOn(pod, now)) {
                    changed(pod);
                    for (UUID id : pod.members.keySet()) {
                        Notices.tell(server, id, "The server was off for a whole season of " + pod.name() + ". The next one starts "
                                + MarketHours.describeNewYorkTime(pod.settings.startsAt()), true);
                    }
                } else {
                    cancelled(server, pod, pod.name() + " is cancelled, because the server was off for the whole season", null);
                }
            } else if (pod.state == Pod.State.RUNNING && pod.over(now) && !settling.contains(pod.id)) {
                settle(server, pod, now);
            }
        }
        if (ticks % (20 * 3600) == 0 && pods().prune(now)) AccountStore.get().markPodsChanged();
    }

    /** Starts the season at its planned time. */
    private static void start(MinecraftServer server, Pod pod, long now) {
        boolean quiet = pod.server && !pod.announced;
        pod.start(now);
        started(server, pod);
        if (quiet) inviteEveryone(server, pod); // nobody could join yet
    }

    /** The creator starts the season right away. */
    public static TradeResult start(ServerPlayer player, Pod pod) {
        boolean quiet = pod.server && !pod.announced;
        String problem = pods().startNow(pod, actor(player, pod), System.currentTimeMillis());
        if (problem != null) return TradeResult.fail(problem);
        started(server(player), pod);
        if (quiet) inviteEveryone(server(player), pod);
        return TradeResult.ok(pod.name() + " has started");
    }

    private static void started(MinecraftServer server, Pod pod) {
        changed(pod);
        String text = pod.title() + " has started! You have " + Money.usd(pod.settings.cash()) + " to trade until "
                + MarketHours.describeNewYorkTime(pod.settings.endsAt());
        for (UUID id : pod.members.keySet()) {
            AccountStore.get().markSeasonChanged(id); // their account list has a new one
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            Notices.tell(server, id, text, true);
            if (player != null) {
                player.sendSystemMessage(Component.literal("Pick the account at the top of the Stock Market app, or click ")
                        .withStyle(ChatFormatting.GRAY).append(button("Use it now", "/stock pod use " + pod.id,
                                "Trade with your " + pod.name() + " account", ChatFormatting.GREEN)));
            }
        }
    }

    /** Cancels the pod and returns its rewards. Ops can cancel any pod. */
    public static TradeResult cancel(ServerPlayer player, Pod pod, boolean admin) {
        String problem = pods().cancelProblem(pod, actor(player, pod), admin || pod.server && isAdmin(player));
        if (problem != null) return TradeResult.fail(problem);
        String rewards = cancelled(server(player), pod, player.getPlainTextName() + " cancelled " + pod.name(), player.getUUID());
        return TradeResult.ok("Cancelled " + pod.name() + rewards);
    }

    /** Removes the pod and tells everyone in it, except {@code by}: their own answer ends with what this returns. */
    private static String cancelled(MinecraftServer server, Pod pod, String why, UUID by) {
        List<UUID> involved = new ArrayList<>(pod.members.keySet());
        involved.addAll(pod.invited.keySet());
        List<Pods.Payout> back = pods().cancel(pod, System.currentTimeMillis());
        changed(pod);
        for (Pods.Payout p : back) payCash(p.player(), p.cash(), pod, p.place(), true);
        String rewards = back.isEmpty() ? "" : ". The rewards are yours again"
                + (back.stream().anyMatch(p -> !p.items().isEmpty()) ? "; the items are in Rewards on a Computer or Phone" : "");
        for (UUID id : involved) {
            AccountStore.get().markSeasonChanged(id);
            if (!id.equals(by)) Notices.tell(server, id, why + (pod.isOwner(id) ? rewards : ""), false);
        }
        return by != null && pod.isOwner(by) ? rewards : "";
    }

    /** Gets last prices for everything the members hold, then ends the season. Nobody can trade meanwhile. */
    private static void settle(MinecraftServer server, Pod pod, long now) {
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return;
        PriceService prices = service.get();
        Set<String> symbols = new HashSet<>();
        for (Pod.Member m : pod.members.values()) {
            if (m.account == null) continue;
            symbols.addAll(m.account.positions.keySet());
            symbols.addAll(m.account.shorts.keySet());
        }
        // Shares are counted after the split already, so the last price has to be from after it too.
        boolean split = symbols.stream().anyMatch(s -> prices.getQuote(s)
                .map(q -> prices.corporateActions().awaitingSplitPrice(s, q, now)).orElse(false));
        if (split && now < pod.settings.endsAt() + SPLIT_WAIT_MS) return;
        settling.add(pod.id);
        prices.freshAll(symbols, SETTLE_PRICE_AGE_MS).orTimeout(SETTLE_TIMEOUT_S, TimeUnit.SECONDS)
                .whenComplete((done, error) -> server.execute(() -> {
                    if (settling.remove(pod.id) && pods().get(pod.id) == pod && pod.state == Pod.State.RUNNING) finish(server, pod);
                }));
    }

    private static void finish(MinecraftServer server, Pod pod) {
        pod.invited.keySet().forEach(PodSync::queue); // their invitations end with the season
        List<Pods.Payout> payouts = pods().finish(pod, Trader.quotes(), System.currentTimeMillis());
        changed(pod);
        for (Pods.Payout p : payouts) payCash(p.player(), p.cash(), pod, p.place(), p.returned());
        List<Pod.Standing> results = pod.results;
        Pod.Standing first = results.stream().filter(r -> r.place() == 1).findFirst().orElse(null);
        for (Pod.Standing r : results) {
            AccountStore.get().markSeasonChanged(r.player());
            String text = pod.title() + " is over. " + (r.left() ? "You had left"
                    : "You came " + Pods.place(r.place()) + " of " + pod.playing() + " with " + score(r))
                    + (first != null && !first.player().equals(r.player()) ? ". " + first.name() + " won with " + score(first) : "")
                    + reward(payouts, r.player());
            Notices.tell(server, r.player(), text, !r.left());
            ServerPlayer player = server.getPlayerList().getPlayer(r.player());
            if (player != null && results.size() > 1) sendStandings(player, pod);
        }
        if (first != null && results.size() > 1) {
            Component news = Component.literal(first.name() + " won " + pod.name() + " with " + score(first)).withStyle(ChatFormatting.GOLD);
            for (ServerPlayer p : server.getPlayerList().getPlayers()) if (!pod.members.containsKey(p.getUUID())) p.sendSystemMessage(news);
        }
        Pod next = pods().followUp(pod, System.currentTimeMillis(), StockConfig.get());
        if (next == null) return;
        changed(next);
        if (next.server) {
            inviteEveryone(server, next);
            return;
        }
        for (UUID id : next.members.keySet()) {
            Notices.tell(server, id, next.title() + " starts " + MarketHours.describeNewYorkTime(next.settings.startsAt()) + ". You're in it"
                    + (next.isOwner(id) ? "; add new rewards in Competitions" : "; leave in Competitions or with /stock pod leave " + next.id
                    + " if you'd rather not play"), true);
        }
    }

    /** "$52,000.00 (+4.00%)". */
    private static String score(Pod.Standing r) {
        return Money.usd(r.netWorth()) + " (" + Money.percent(r.percent().doubleValue()) + ")";
    }

    private static String reward(List<Pods.Payout> payouts, UUID player) {
        StringBuilder out = new StringBuilder();
        for (Pods.Payout p : payouts) {
            if (!p.player().equals(player)) continue;
            List<String> what = new ArrayList<>();
            if (p.cash().signum() > 0) what.add(Money.usd(p.cash()) + " in your main account");
            if (!p.items().isEmpty()) what.add("items that wait in Rewards on a Computer or Phone");
            out.append(p.returned() ? ". Nobody came " + Pods.place(p.place() + 1) + ", so you get that reward back: " : ". You won ")
                    .append(String.join(" and ", what));
        }
        return out.toString();
    }

    /** The top ten and the player's own place, in chat. */
    public static void sendStandings(ServerPlayer player, Pod pod) {
        player.sendSystemMessage(Component.literal("== " + pod.name() + " ==").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        List<Pod.Standing> standings = pod.standings(Trader.quotes());
        for (Pod.Standing s : standings) {
            boolean you = s.player().equals(player.getUUID());
            if (s.place() > 10 && !you || s.left() && !you) continue;
            MutableComponent row = Component.literal(s.left() ? "-  " : s.place() + ". ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(s.name()).withStyle(you ? ChatFormatting.AQUA : ChatFormatting.WHITE));
            if (s.left()) row.append(Component.literal("  left").withStyle(ChatFormatting.GRAY));
            else if (pod.state != Pod.State.OPEN) {
                row.append(Component.literal("  " + Money.usd(s.netWorth())).withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(" (" + Money.percent(s.percent().doubleValue()) + ")")
                                .withStyle(s.percent().signum() < 0 ? ChatFormatting.RED : ChatFormatting.GREEN));
            }
            player.sendSystemMessage(row);
        }
    }

    // ------------------------------------------------------------------------------------- joining

    /** Tells a player who just joined the server about open invitations and rewards to pick up. Server-wide seasons only ask once. */
    public static void onJoin(ServerPlayer player) {
        UUID id = player.getUUID();
        if (pods().rename(id, player.getPlainTextName())) AccountStore.get().markPodsChanged();
        long now = System.currentTimeMillis();
        long firstPlayed = AccountStore.get().getOrCreate(id, player.getPlainTextName()).createdAt;
        for (Pod pod : pods().of(id)) {
            if (!pod.isInvited(id, now)) continue;
            if (!pod.server || pods().greet(pod, id, firstPlayed, now)) sendInvite(player, pod);
            if (pod.server) AccountStore.get().markPodsChanged();
        }
        if (!pods().parcels(id).isEmpty()) {
            player.sendSystemMessage(Component.literal("Season rewards are waiting for you. ").withStyle(ChatFormatting.GOLD)
                    .append(button("Open", "/stock pod rewards", "See them and take them out", ChatFormatting.GREEN)));
        }
        PodSync.queue(id);
    }
}
