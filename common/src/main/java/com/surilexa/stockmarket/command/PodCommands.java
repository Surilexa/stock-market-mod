package com.surilexa.stockmarket.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.PodService;
import com.surilexa.stockmarket.pod.PodSettings;
import com.surilexa.stockmarket.pod.Pods;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradeResult;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * /stock pod: competitions from chat, for players without a Computer nearby (or without the mod).
 * Exact times, custom rules and rewards are set in the Computer's Competitions app; a pod made here
 * has the usual rules.
 */
final class PodCommands {
    private static final long DAY = 24 * 3_600_000L;
    /** A pod made with the command starts this much later, to leave time for invitations. */
    private static final long LEAD = DAY;

    /** The player's pods by number, in a given state or any when null. */
    private static SuggestionProvider<CommandSourceStack> pods(Pod.State state) {
        return (ctx, builder) -> {
            ServerPlayer player = ctx.getSource().getPlayer();
            List<String> ids = player == null ? List.of() : AccountStore.get().pods().of(player.getUUID(), PodService.isAdmin(player)).stream()
                    .filter(p -> state == null || p.state == state).map(p -> p.id).toList();
            return SharedSuggestionProvider.suggest(ids, builder);
        };
    }

    /** Pods the player can join now. */
    private static final SuggestionProvider<CommandSourceStack> JOINABLE = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        long now = System.currentTimeMillis();
        return SharedSuggestionProvider.suggest(player == null ? List.of() : AccountStore.get().pods().of(player.getUUID()).stream()
                .filter(p -> p.canJoin(player.getUUID(), now)).map(p -> p.id).toList(), builder);
    };

    private static final SuggestionProvider<CommandSourceStack> ACCOUNTS = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        List<String> names = new ArrayList<>(List.of("main"));
        if (player != null) AccountStore.get().pods().playing(player.getUUID()).forEach(p -> names.add(p.id));
        return SharedSuggestionProvider.suggest(names, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> PLAYERS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(ctx.getSource().getServer().getPlayerList().getPlayers().stream()
                    .map(ServerPlayer::getPlainTextName).toList(), builder);

    private PodCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("pod").executes(PodCommands::list)
                .then(Commands.literal("create")
                        .then(Commands.argument("days", IntegerArgumentType.integer(1, 366))
                                .then(Commands.argument("name", StringArgumentType.greedyString()).executes(PodCommands::create))))
                .then(Commands.literal("invite")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                                .executes(ctx -> withPod(ctx, "", invite(ctx)))
                                .then(Commands.argument("pod", StringArgumentType.greedyString()).suggests(pods(Pod.State.OPEN))
                                        .executes(ctx -> withPod(ctx, pod(ctx), invite(ctx))))))
                .then(Commands.literal("accept").then(podArgument(JOINABLE, PodService::accept)))
                .then(Commands.literal("decline").then(podArgument(JOINABLE, PodService::decline)))
                .then(Commands.literal("leave").then(podArgument(pods(null), PodService::leave)))
                .then(Commands.literal("start").then(podArgument(pods(Pod.State.OPEN), PodService::start)))
                .then(Commands.literal("cancel").then(podArgument(pods(Pod.State.OPEN), (p, pod) -> PodService.cancel(p, pod, false))))
                .then(Commands.literal("use")
                        .then(Commands.argument("pod", StringArgumentType.greedyString()).suggests(ACCOUNTS).executes(ctx ->
                                pod(ctx).equalsIgnoreCase("main")
                                        ? StockCommands.report(ctx.getSource(), PodService.use(ctx.getSource().getPlayerOrException(), null))
                                        : withPod(ctx, pod(ctx), PodService::use))))
                .then(Commands.literal("standings").executes(ctx -> standings(ctx, ""))
                        .then(Commands.argument("pod", StringArgumentType.greedyString()).suggests(pods(null))
                                .executes(ctx -> standings(ctx, pod(ctx)))))
                .then(Commands.literal("rewards").executes(ctx ->
                        StockCommands.report(ctx.getSource(), PodService.rewards(ctx.getSource().getPlayerOrException()))))
                .then(Commands.literal("claim").executes(ctx ->
                        StockCommands.report(ctx.getSource(), PodService.claim(ctx.getSource().getPlayerOrException()))));
    }

    /** /stock admin pod: every pod on the server, and cancelling one that went wrong. */
    static LiteralArgumentBuilder<CommandSourceStack> admin() {
        return Commands.literal("pod")
                .then(Commands.literal("list").executes(ctx -> {
                    ctx.getSource().sendSystemMessage(StockCommands.header("Every pod"));
                    List<Pod> all = List.copyOf(AccountStore.get().pods().all());
                    for (Pod p : all) ctx.getSource().sendSystemMessage(row(p).append(Component.literal("  by " + p.ownerName).withStyle(ChatFormatting.GRAY)));
                    if (all.isEmpty()) ctx.getSource().sendSystemMessage(Component.literal("There are none").withStyle(ChatFormatting.GRAY));
                    return all.size();
                }))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("number", IntegerArgumentType.integer(1)).executes(ctx -> {
                            Pod pod = AccountStore.get().pods().get(String.valueOf(IntegerArgumentType.getInteger(ctx, "number")));
                            if (pod == null) {
                                ctx.getSource().sendFailure(Component.literal("No pod with that number. See /stock admin pod list"));
                                return 0;
                            }
                            return StockCommands.report(ctx.getSource(), PodService.cancel(ctx.getSource().getPlayerOrException(), pod, true));
                        })));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> podArgument(
            SuggestionProvider<CommandSourceStack> which, BiFunction<ServerPlayer, Pod, TradeResult> action) {
        return Commands.argument("pod", StringArgumentType.greedyString()).suggests(which)
                .executes(ctx -> withPod(ctx, pod(ctx), action));
    }

    private static String pod(CommandContext<CommandSourceStack> ctx) {
        return StringArgumentType.getString(ctx, "pod").strip();
    }

    private static BiFunction<ServerPlayer, Pod, TradeResult> invite(CommandContext<CommandSourceStack> ctx) {
        return (player, pod) -> PodService.invite(player, pod, StringArgumentType.getString(ctx, "player"));
    }

    /** Does something with one of the player's pods, by number or name; without either, with their only one. */
    private static int withPod(CommandContext<CommandSourceStack> ctx, String text, BiFunction<ServerPlayer, Pod, TradeResult> action)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<Pod> pod = find(ctx.getSource(), player, text);
        return pod.isEmpty() ? 0 : StockCommands.report(ctx.getSource(), action.apply(player, pod.get()));
    }

    private static Optional<Pod> find(CommandSourceStack source, ServerPlayer player, String text) {
        Pods pods = AccountStore.get().pods();
        boolean admin = PodService.isAdmin(player);
        Pod pod = pods.find(player.getUUID(), text, admin);
        if (pod == null) {
            source.sendFailure(Component.literal(pods.of(player.getUUID(), admin).isEmpty() ? "You aren't in any pods yet"
                    : text.isEmpty() ? "Which pod? Add its number from /stock pod" : "You have no pod \"" + text + "\". See /stock pod"));
        }
        return Optional.ofNullable(pod);
    }

    private static int create(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        long start = System.currentTimeMillis() + LEAD;
        PodSettings settings = PodSettings.usual(StringArgumentType.getString(ctx, "name"), start,
                start + IntegerArgumentType.getInteger(ctx, "days") * DAY);
        return StockCommands.report(ctx.getSource(), PodService.create(ctx.getSource().getPlayerOrException(), settings, false));
    }

    private static int list(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        List<Pod> mine = AccountStore.get().pods().of(player.getUUID(), PodService.isAdmin(player));
        long now = System.currentTimeMillis();
        source.sendSystemMessage(StockCommands.header("Your pods"));
        for (Pod p : mine) {
            MutableComponent row = row(p);
            if (p.server) row.append(Component.literal(", whole server").withStyle(ChatFormatting.GRAY));
            if (p.canJoin(player.getUUID(), now) && !p.isInvited(player.getUUID(), now)) {
                row.append(" ").append(button("join", "/stock pod accept " + p.id));
            } else if (p.isInvited(player.getUUID(), now)) {
                row.append(" ").append(button("accept", "/stock pod accept " + p.id)).append(" ").append(button("decline", "/stock pod decline " + p.id));
            } else if (p.account(player.getUUID()) != null) {
                boolean used = AccountStore.get().pods().active(player.getUUID()) == p;
                row.append(" ").append(used ? Component.literal("(in use)").withStyle(ChatFormatting.AQUA) : button("use", "/stock pod use " + p.id));
            }
            source.sendSystemMessage(row);
        }
        if (mine.isEmpty()) {
            source.sendSystemMessage(Component.literal(StockConfig.get().allowPods
                    ? "None yet. Make one in Competitions on a Computer, or with /stock pod create 30 Winter Cup"
                    : "None, and making pods is turned off on this server").withStyle(ChatFormatting.GRAY));
        }
        if (AccountStore.get().pods().active(player.getUUID()) != null) {
            source.sendSystemMessage(Component.literal("Back to your main account: ").withStyle(ChatFormatting.GRAY)
                    .append(button("use main", "/stock pod use main")));
        }
        return mine.size();
    }

    /** "#3 Winter Cup  4 players, starts Mon, Dec 21 at 9:30 AM New York time". */
    private static MutableComponent row(Pod p) {
        String when = switch (p.state) {
            case OPEN -> "starts " + MarketHours.describeNewYorkTime(p.settings.startsAt());
            case RUNNING -> "ends " + MarketHours.describeNewYorkTime(p.settings.endsAt());
            case ENDED -> "over" + p.results.stream().filter(r -> r.place() == 1).findFirst()
                    .map(r -> ", won by " + r.name() + " with " + Money.usd(r.netWorth())).orElse("");
        };
        return Component.literal("#" + p.id + " ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(p.title()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("  " + p.playing() + (p.playing() == 1 ? " player, " : " players, ") + when).withStyle(ChatFormatting.GRAY));
    }

    private static MutableComponent button(String label, String command) {
        return Component.literal("[" + label + "]").withStyle(s -> s.withColor(ChatFormatting.YELLOW)
                .withClickEvent(new ClickEvent.RunCommand(command)).withHoverEvent(new HoverEvent.ShowText(Component.literal(command))));
    }

    private static int standings(CommandContext<CommandSourceStack> ctx, String text) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<Pod> pod = find(ctx.getSource(), player, text);
        if (pod.isEmpty()) return 0;
        PodService.sendStandings(player, pod.get());
        ctx.getSource().sendSystemMessage(Component.literal(pod.get().settings.describe()).withStyle(ChatFormatting.GRAY));
        return 1;
    }
}
