package com.surilexa.stockmarket.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.surilexa.stockmarket.ServerHooks;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradeAmount;
import com.surilexa.stockmarket.trade.Shorts;
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.TradeService;
import com.surilexa.stockmarket.trade.Trader;
import com.surilexa.stockmarket.account.Valuation;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** The /stock command tree. Works for players with or without the mod installed on their client. */
public final class StockCommands {
    private static final SuggestionProvider<CommandSourceStack> SYMBOLS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(PriceService.getIfRunning().map(PriceService::watchlist).orElse(List.of()), builder);
    private static final SuggestionProvider<CommandSourceStack> OWNED = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        List<String> owned = player == null ? List.of() : List.copyOf(Trader.of(player).account().positions.keySet());
        return SharedSuggestionProvider.suggest(owned, builder);
    };
    private static final SuggestionProvider<CommandSourceStack> SHORTS = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        return SharedSuggestionProvider.suggest(player == null ? List.of() : List.copyOf(Trader.of(player).account().shorts.keySet()), builder);
    };
    private static final SuggestionProvider<CommandSourceStack> AMOUNTS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("1", "10", "$100", "$1000", "all"), builder);
    private static final SuggestionProvider<CommandSourceStack> SECTORS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(com.surilexa.stockmarket.market.Catalog.sectors().stream()
                    .map(s -> s.name().toLowerCase(java.util.Locale.ROOT)).toList(), builder);
    private static final SuggestionProvider<CommandSourceStack> LIMIT_DETAILS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("$500 at 150", "10 at 150", "$500 at 150 for 72h", "all at 200 for 24h"), builder);
    private static final SuggestionProvider<CommandSourceStack> STOP_DETAILS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("all at 150", "10 at 150", "all at 150 for day", "10 at 150 for 72h"), builder);
    private static final SuggestionProvider<CommandSourceStack> TRAIL_DETAILS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("all 10%", "10 5%", "all 10% for day"), builder);
    private static final SuggestionProvider<CommandSourceStack> ORDER_IDS = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        List<String> ids = new ArrayList<>(List.of("all"));
        if (player != null) {
            Account account = Trader.of(player).account();
            account.orders.forEach(o -> ids.add(String.valueOf(o.id)));
            account.alerts.forEach(a -> ids.add(String.valueOf(a.id)));
            account.recurring.forEach(r -> ids.add(String.valueOf(r.id)));
        }
        return SharedSuggestionProvider.suggest(ids, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> ALERT_DETAILS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("200", "5%"), builder);
    private static final SuggestionProvider<CommandSourceStack> RECURRING_AMOUNTS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("25", "100", "500"), builder);
    private static final SuggestionProvider<CommandSourceStack> SCHEDULES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("daily", "monday", "tuesday", "wednesday", "thursday", "friday", "monthly", "monthly 15"), builder);

    private StockCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("stock")
                .executes(StockCommands::help)
                .then(Commands.literal("help").executes(StockCommands::help))
                .then(Commands.literal("quote")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .executes(ctx -> quote(ctx, StringArgumentType.getString(ctx, "symbol")))))
                .then(Commands.literal("search")
                        .then(Commands.argument("query", StringArgumentType.greedyString())
                                .executes(ctx -> search(ctx, StringArgumentType.getString(ctx, "query")))))
                .then(Commands.literal("list").executes(StockCommands::list)
                        .then(Commands.argument("sector", StringArgumentType.word()).suggests(SECTORS)
                                .executes(ctx -> listSector(ctx, StringArgumentType.getString(ctx, "sector")))))
                .then(Commands.literal("market").executes(StockCommands::market))
                .then(Commands.literal("buy")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, TradeService::buy)))))
                .then(Commands.literal("sell")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(OWNED)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, TradeService::sell)))))
                .then(Commands.literal("short")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, TradeService::sellShort)))))
                .then(Commands.literal("cover")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SHORTS)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, TradeService::cover)))))
                .then(PodCommands.tree())
                .then(Commands.literal("limit")
                        .then(Commands.literal("buy")
                                .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                        .then(Commands.argument("details", StringArgumentType.greedyString()).suggests(LIMIT_DETAILS)
                                                .executes(ctx -> limit(ctx, true)))))
                        .then(Commands.literal("sell")
                                .then(Commands.argument("symbol", StringArgumentType.word()).suggests(OWNED)
                                        .then(Commands.argument("details", StringArgumentType.greedyString()).suggests(LIMIT_DETAILS)
                                                .executes(ctx -> limit(ctx, false))))))
                .then(Commands.literal("stop")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(OWNED)
                                .then(Commands.argument("details", StringArgumentType.greedyString()).suggests(STOP_DETAILS)
                                        .executes(ctx -> stop(ctx, false)))))
                .then(Commands.literal("trail")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(OWNED)
                                .then(Commands.argument("details", StringArgumentType.greedyString()).suggests(TRAIL_DETAILS)
                                        .executes(ctx -> stop(ctx, true)))))
                .then(Commands.literal("orders").executes(StockCommands::orders))
                .then(Commands.literal("stats")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS).executes(StockCommands::stats)))
                .then(Commands.literal("alert").executes(StockCommands::alerts)
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .then(Commands.argument("when", StringArgumentType.greedyString()).suggests(ALERT_DETAILS)
                                        .executes(ctx -> withStock(ctx, (p, symbol) -> com.surilexa.stockmarket.trade.OrderService.addAlert(
                                                p, symbol, StringArgumentType.getString(ctx, "when")))))))
                .then(Commands.literal("recurring").executes(StockCommands::recurring)
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .then(Commands.argument("dollars", IntegerArgumentType.integer(1)).suggests(RECURRING_AMOUNTS)
                                        .then(Commands.argument("schedule", StringArgumentType.greedyString()).suggests(SCHEDULES)
                                                .executes(ctx -> withStock(ctx, (p, symbol) -> com.surilexa.stockmarket.trade.OrderService.addRecurring(
                                                        p, symbol, String.valueOf(IntegerArgumentType.getInteger(ctx, "dollars")),
                                                        StringArgumentType.getString(ctx, "schedule"))))))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("order", StringArgumentType.word()).suggests(ORDER_IDS)
                                .executes(StockCommands::cancel)))
                .then(Commands.literal("portfolio")
                        .executes(ctx -> portfolio(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> portfolio(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("balance").executes(StockCommands::balance))
                .then(Commands.literal("top").executes(StockCommands::top))
                .then(Commands.literal("deposit")
                        .then(Commands.literal("all").executes(ctx -> exchange(ctx, true, Integer.MAX_VALUE)))
                        .then(Commands.argument("emeralds", IntegerArgumentType.integer(1))
                                .executes(ctx -> exchange(ctx, true, IntegerArgumentType.getInteger(ctx, "emeralds")))))
                .then(Commands.literal("withdraw")
                        .then(Commands.literal("all").executes(ctx -> exchange(ctx, false, Integer.MAX_VALUE)))
                        .then(Commands.argument("emeralds", IntegerArgumentType.integer(1))
                                .executes(ctx -> exchange(ctx, false, IntegerArgumentType.getInteger(ctx, "emeralds")))))
                .then(Commands.literal("open")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> open(ctx, com.surilexa.stockmarket.network.Payloads.OpenScreen.COMPUTER))
                        .then(Commands.literal("computer").executes(ctx -> open(ctx, com.surilexa.stockmarket.network.Payloads.OpenScreen.COMPUTER)))
                        .then(Commands.literal("phone").executes(ctx -> open(ctx, com.surilexa.stockmarket.network.Payloads.OpenScreen.PHONE))))
                .then(admin());
        dispatcher.register(root);
        dispatcher.register(Commands.literal("stocks").executes(StockCommands::list));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> admin() {
        return Commands.literal("admin")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(PodCommands.admin())
                .then(Commands.literal("reload").executes(ctx -> {
                    ServerHooks.reload(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> Component.literal("Stock market config reloaded"), true);
                    return 1;
                }))
                .then(Commands.literal("setkey")
                        .then(Commands.literal("finnhub")
                                .then(Commands.argument("key", StringArgumentType.word())
                                        .executes(ctx -> setKey(ctx, "finnhub"))))
                        .then(Commands.literal("alpaca")
                                .then(Commands.argument("keyId", StringArgumentType.word())
                                        .then(Commands.argument("secret", StringArgumentType.word())
                                                .executes(ctx -> setKey(ctx, "alpaca"))))))
                .then(Commands.literal("give")
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("dollars", StringArgumentType.word())
                                        .executes(ctx -> adjust(ctx, true)))))
                .then(Commands.literal("take")
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("dollars", StringArgumentType.word())
                                        .executes(ctx -> adjust(ctx, false)))))
                .then(Commands.literal("reset")
                        .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                            ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
                            AccountStore.get().reset(target.getUUID());
                            ctx.getSource().sendSuccess(() -> Component.literal("Reset " + target.getPlainTextName() + "'s account"), true);
                            return 1;
                        })))
                .then(Commands.literal("watch")
                        .then(Commands.literal("add")
                                .then(Commands.argument("symbol", StringArgumentType.word()).executes(ctx -> {
                                    String symbol = symbol(ctx);
                                    boolean added = PriceService.get().addToWatchlist(symbol);
                                    ctx.getSource().sendSuccess(() -> Component.literal(added ? "Now tracking " + symbol
                                            : symbol + " is already tracked, or the board is full (" + StockConfig.MAX_TRACKED + ")"), true);
                                    return added ? 1 : 0;
                                })))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS).executes(ctx -> {
                                    String symbol = symbol(ctx);
                                    boolean removed = PriceService.get().removeFromWatchlist(symbol);
                                    ctx.getSource().sendSuccess(() -> Component.literal(removed ? "Stopped tracking " + symbol
                                            : symbol + " wasn't tracked"), true);
                                    return removed ? 1 : 0;
                                }))));
    }

    // ------------------------------------------------------------------------------- handlers

    /**
     * Saves a market data key to the server config and restarts the price feed, so ops don't have to edit the file.
     * The key itself is never echoed back or logged.
     */
    private static int setKey(CommandContext<CommandSourceStack> ctx, String provider) {
        java.nio.file.Path configDir = com.surilexa.stockmarket.platform.Services.PLATFORM.getConfigDir();
        StockConfig config = StockConfig.load(configDir);
        String label;
        if (provider.equals("finnhub")) {
            config.finnhubApiKey = StringArgumentType.getString(ctx, "key").trim();
            label = "Finnhub";
        } else {
            config.alpacaApiKeyId = StringArgumentType.getString(ctx, "keyId").trim();
            config.alpacaApiSecretKey = StringArgumentType.getString(ctx, "secret").trim();
            label = "Alpaca";
        }
        try {
            config.save(configDir);
        } catch (java.io.IOException e) {
            StockMarket.LOG.error("Could not save the stock market config", e);
            ctx.getSource().sendFailure(Component.literal("Could not save the config file. Check the server log."));
            return 0;
        }
        ServerHooks.reload(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(label
                + " key saved. Prices should appear within a few seconds; check with /stock market."), true);
        return 1;
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(header("Stock Market"));
        line(s, "/stock quote <symbol>", "price of one stock");
        line(s, "/stock search <name>", "find a stock by company name or ticker, e.g. bank of america");
        line(s, "/stock list [sector]", "featured stocks, or a sector like chips or games");
        line(s, "/stock buy <symbol> <amount>", "amount: shares (10), dollars ($500) or all");
        line(s, "/stock sell <symbol> <amount>", "same amounts as buy");
        if (StockConfig.get().allowShortSelling || StockConfig.get().allowPods) {
            line(s, "/stock short <symbol> <amount>", "sell borrowed shares, and gain if the price falls. Losses have no limit if it rises");
            line(s, "/stock cover <symbol> <amount>", "buy back shares you're short");
        }
        if (StockConfig.get().allowLimitOrders) {
            line(s, "/stock limit buy|sell <symbol> <amount> at <price> [for <hours>h]",
                    "fills at your price or better, e.g. $500 at 150 for 72h. Without \"for\" it lasts until today's close");
        }
        if (StockConfig.get().allowStopOrders) {
            line(s, "/stock stop <symbol> <shares|all> at <price> [for <hours>h|day]",
                    "stop-loss: sells if the price falls to your stop, e.g. all at 150. Without \"for\" it lasts until you cancel it");
            line(s, "/stock trail <symbol> <shares|all> <percent> [for <hours>h|day]",
                    "trailing stop: sells if the price falls that far from its high, e.g. all 10%");
        }
        if (StockConfig.get().allowLimitOrders || StockConfig.get().allowStopOrders) {
            line(s, "/stock orders", "your open orders and stops");
            line(s, "/stock cancel <number|all>", "cancel orders and stops");
        }
        line(s, "/stock stats <symbol>", "market cap, P/E, volume and the year's high and low");
        if (StockConfig.get().allowPriceAlerts) {
            line(s, "/stock alert <symbol> <price|percent>", "a message when it gets there, e.g. 200, or moves that much in a day, e.g. 5%. "
                    + "/stock alert alone lists yours");
        }
        if (StockConfig.get().allowRecurringBuys) {
            line(s, "/stock recurring <symbol> <dollars> <schedule>", "buys on a schedule: daily, monday, monthly 15. /stock recurring alone lists yours");
        }
        line(s, "/stock portfolio", "your holdings and profit");
        line(s, "/stock pod", "your pods: trading seasons with other players. Add invite, accept, start, standings, use or claim");
        line(s, "/stock top", "richest traders");
        if (StockConfig.get().emeraldExchange.enabled) {
            line(s, "/stock deposit|withdraw <emeralds|all>", "1 emerald = " + Money.usd(StockConfig.get().emeraldExchange.dollarsPerEmerald));
        }
        return 1;
    }

    private static int quote(CommandContext<CommandSourceStack> ctx, String raw) {
        CommandSourceStack source = ctx.getSource();
        String symbol = StockConfig.normalizeSymbol(raw);
        boolean known = symbol != null && (com.surilexa.stockmarket.market.search.SymbolDirectory.name(symbol).isPresent()
                || PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol)).isPresent());
        if (!known) {
            // Maybe a company name, like "nvidia".
            List<com.surilexa.stockmarket.market.search.SymbolSearch.Match> m = com.surilexa.stockmarket.market.search.SymbolSearch.best(
                    com.surilexa.stockmarket.market.search.SymbolDirectory.index(), raw, 1);
            if (!m.isEmpty() && m.get(0).exact()) {
                String found = m.get(0).info().symbol();
                withQuote(source, found, q -> source.sendSystemMessage(formatQuote(q)));
                return 1;
            }
        }
        if (symbol == null) {
            source.sendFailure(Component.literal("\"" + raw + "\" isn't a valid ticker symbol. Try /stock search " + raw));
            return 0;
        }
        withQuote(source, symbol, q -> source.sendSystemMessage(formatQuote(q)));
        return 1;
    }

    private static int search(CommandContext<CommandSourceStack> ctx, String query) {
        CommandSourceStack source = ctx.getSource();
        com.surilexa.stockmarket.network.Payloads.SearchResults results = com.surilexa.stockmarket.network.MarketSync.search(query);
        source.sendSystemMessage(header("Search: " + query));
        int found = 0;
        for (com.surilexa.stockmarket.network.Payloads.SearchGroup g : results.groups()) {
            if (results.groups().size() > 1) {
                source.sendSystemMessage(Component.literal("\"" + g.term() + "\"").withStyle(ChatFormatting.YELLOW));
            }
            if (g.matches().isEmpty()) {
                source.sendSystemMessage(Component.literal("  No matches").withStyle(ChatFormatting.GRAY));
            }
            for (com.surilexa.stockmarket.network.Payloads.SearchMatch m : g.matches()) {
                found++;
                MutableComponent line = Component.literal("  ")
                        .append(Component.literal(m.symbol()).withStyle(s -> s.withColor(ChatFormatting.AQUA)
                                .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/stock quote " + m.symbol()))
                                .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal("Click for the price")))))
                        .append(Component.literal(" " + m.name()).withStyle(ChatFormatting.WHITE));
                if (m.price() > 0) line.append(Component.literal(" " + Money.usd(m.price())).withStyle(ChatFormatting.GRAY));
                source.sendSystemMessage(line);
            }
        }
        return found;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return 0;
        Map<String, Quote> quotes = service.get().snapshot();
        source.sendSystemMessage(header("Featured stocks").append(marketTag(service.get().status())));
        int shown = 0;
        List<String> featured = StockConfig.get().tickers.isEmpty() ? service.get().watchlist() : StockConfig.get().tickers;
        for (String symbol : featured) {
            Quote q = quotes.get(symbol);
            if (q != null && shown < 20) {
                source.sendSystemMessage(formatQuote(q));
                shown++;
            }
        }
        if (shown == 0) {
            String err = service.get().lastError();
            source.sendSystemMessage(Component.literal("No prices yet." + (err.isEmpty() ? "" : " " + err)).withStyle(ChatFormatting.GRAY));
        }
        int total = service.get().watchlist().size();
        if (total > shown) {
            source.sendSystemMessage(Component.literal(total + " stocks in all. See a sector with /stock list <sector>: "
                    + String.join(", ", com.surilexa.stockmarket.market.Catalog.sectors().stream()
                    .map(c -> c.name().toLowerCase(java.util.Locale.ROOT)).toList())).withStyle(ChatFormatting.GRAY));
        }
        return shown;
    }

    private static int listSector(CommandContext<CommandSourceStack> ctx, String name) {
        CommandSourceStack source = ctx.getSource();
        Optional<com.surilexa.stockmarket.market.Catalog.Sector> sector = com.surilexa.stockmarket.market.Catalog.sector(name);
        Optional<PriceService> service = PriceService.getIfRunning();
        if (sector.isEmpty() || service.isEmpty()) {
            source.sendFailure(Component.literal("No sector called \"" + name + "\". Try: " + String.join(", ",
                    com.surilexa.stockmarket.market.Catalog.sectors().stream().map(c -> c.name().toLowerCase(java.util.Locale.ROOT)).toList())));
            return 0;
        }
        Map<String, Quote> quotes = service.get().snapshot();
        source.sendSystemMessage(header(sector.get().name()).append(Component.literal("  " + sector.get().about()).withStyle(ChatFormatting.GRAY)));
        int shown = 0;
        for (String symbol : sector.get().symbols()) {
            Quote q = quotes.get(symbol);
            if (q != null) {
                source.sendSystemMessage(formatQuote(q));
                shown++;
            }
        }
        if (shown == 0) source.sendSystemMessage(Component.literal("No prices yet").withStyle(ChatFormatting.GRAY));
        return shown;
    }

    private static int market(CommandContext<CommandSourceStack> ctx) {
        PriceService service = PriceService.get();
        MarketStatus status = service.status();
        CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(header("US market").append(marketTag(status)));
        line(s, "Session", status.session());
        line(s, "Data", service.providerSummary() + (service.isStreaming() ? ", live stream connected" : ""));
        ServerPlayer player = s.getPlayer();
        com.surilexa.stockmarket.trade.TradingRules rules = player == null
                ? com.surilexa.stockmarket.trade.TradingRules.main(StockConfig.get()) : Trader.of(player).rules();
        line(s, "Trading", rules.canTrade(status.open(), status.extended()) ? "allowed" : "closed until "
                + com.surilexa.stockmarket.market.MarketHours.describeNewYork(rules.orderStart(System.currentTimeMillis(), status.open(), status.extended())));
        if (!service.lastError().isEmpty()) line(s, "Last error", service.lastError());
        return 1;
    }

    /** One of {@link TradeService}'s trades. */
    private interface Trade {
        TradeResult run(ServerPlayer player, String symbol, TradeAmount amount);
    }

    private static int trade(CommandContext<CommandSourceStack> ctx, Trade trade) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        String symbol = symbol(ctx);
        if (symbol == null) {
            source.sendFailure(Component.literal("That isn't a valid ticker symbol"));
            return 0;
        }
        TradeAmount amount;
        try {
            amount = TradeAmount.parse(StringArgumentType.getString(ctx, "amount"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        UUID id = player.getUUID();
        withQuote(source, symbol, q -> {
            ServerPlayer p = source.getServer().getPlayerList().getPlayer(id);
            if (p != null) report(source, trade.run(p, symbol, amount));
        });
        return 1;
    }

    /** /stock limit buy AAPL $500 at 150 for 72h — "at" and "for" are optional. */
    private static int limit(CommandContext<CommandSourceStack> ctx, boolean buy) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        String symbol = symbol(ctx);
        if (symbol == null) {
            source.sendFailure(Component.literal("That isn't a valid ticker symbol"));
            return 0;
        }
        LimitDetails details;
        try {
            details = LimitDetails.parse(StringArgumentType.getString(ctx, "details"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        UUID id = player.getUUID();
        withQuote(source, symbol, q -> {
            ServerPlayer p = source.getServer().getPlayerList().getPlayer(id);
            if (p == null) return;
            report(source, com.surilexa.stockmarket.trade.OrderService.place(p, symbol, buy, details.amount(), details.price(), details.hours()));
        });
        return 1;
    }

    /** /stock stop AAPL all at 150 [for 72h], /stock trail AAPL all 10% [for day]. Without "for" a stop lasts until cancelled. */
    private static int stop(CommandContext<CommandSourceStack> ctx, boolean trailing) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        String symbol = symbol(ctx);
        if (symbol == null) {
            source.sendFailure(Component.literal("That isn't a valid ticker symbol"));
            return 0;
        }
        LimitDetails details;
        try {
            details = LimitDetails.parse(StringArgumentType.getString(ctx, "details"),
                    com.surilexa.stockmarket.trade.OrderService.UNTIL_CANCELLED, trailing
                            ? "Use: /stock trail AAPL <shares|all> <percent> [for <hours>h|day], e.g. all 10%"
                            : "Use: /stock stop AAPL <shares|all> at <price> [for <hours>h|day], e.g. all at 150");
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        UUID id = player.getUUID();
        withQuote(source, symbol, q -> {
            ServerPlayer p = source.getServer().getPlayerList().getPlayer(id);
            if (p == null) return;
            report(source, com.surilexa.stockmarket.trade.OrderService.placeStop(p, symbol, details.amount(), details.price(),
                    details.hours(), trailing));
        });
        return 1;
    }

    /** The words after the symbol in /stock limit, stop and trail: an amount, a price (or percent), and how long. */
    record LimitDetails(String amount, String price, int hours) {
        static LimitDetails parse(String text) {
            return parse(text, com.surilexa.stockmarket.trade.OrderService.DAY,
                    "Use: /stock limit buy AAPL <amount> at <price> [for <hours>h], e.g. $500 at 150 for 72h");
        }

        /** @param hours how long it lasts when no "for" is given */
        static LimitDetails parse(String text, int hours, String usage) {
            List<String> words = new ArrayList<>(List.of(text.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+")));
            words.removeIf(w -> w.equals("at") || w.equals("for") || w.equals("@") || w.isEmpty());
            if (words.size() < 2 || words.size() > 3) {
                throw new IllegalArgumentException(usage);
            }
            String price = words.get(1).replace("$", "").replace("%", "");
            if (words.size() == 3) {
                String d = words.get(2);
                if (d.equals("day") || d.equals("today")) {
                    hours = com.surilexa.stockmarket.trade.OrderService.DAY;
                } else {
                    try {
                        if (d.endsWith("d")) hours = Integer.parseInt(d.substring(0, d.length() - 1)) * 24;
                        else hours = Integer.parseInt(d.endsWith("h") ? d.substring(0, d.length() - 1) : d);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("How long should it last? Use day, or hours like 24h or 72h");
                    }
                    if (hours < 1) throw new IllegalArgumentException("Use at least 1 hour, or day");
                }
            }
            return new LimitDetails(words.get(0), price, hours);
        }
    }

    private static int orders(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        Trader t = Trader.of(source.getPlayerOrException());
        Account account = t.account();
        source.sendSystemMessage(header("Your orders").append(accountTag(t)));
        if (account.orders.isEmpty()) {
            source.sendSystemMessage(Component.literal("No open orders. Try /stock limit buy AAPL $500 at 150, or /stock stop AAPL all at 150")
                    .withStyle(ChatFormatting.GRAY));
            return 0;
        }
        long now = System.currentTimeMillis();
        for (Account.Order o : account.orders) {
            String noun = com.surilexa.stockmarket.trade.StopOrders.noun(o);
            String label = o.isStop() ? com.surilexa.stockmarket.trade.StopOrders.capitalized(noun) + ": " : "";
            String ends = o.expiresAt == com.surilexa.stockmarket.trade.StopOrders.NO_END ? "  until you cancel it "
                    : "  ends in " + timeLeft(o.expiresAt - now) + " ";
            MutableComponent row = Component.literal("#" + o.id + " ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(label + com.surilexa.stockmarket.trade.LimitOrders.describe(o))
                            .withStyle(o.isStop() ? ChatFormatting.LIGHT_PURPLE : o.buy ? ChatFormatting.GREEN : ChatFormatting.RED))
                    .append(Component.literal(ends).withStyle(ChatFormatting.GRAY))
                    .append(Component.literal("[cancel]").withStyle(st -> st.withColor(ChatFormatting.YELLOW)
                            .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/stock cancel " + o.id))
                            .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal("Cancel " + noun + " #" + o.id)))));
            source.sendSystemMessage(row);
        }
        line(source, "Cash held for orders", Money.usd(account.heldCash()));
        return account.orders.size();
    }

    /** Runs a player's request about a stock once its price is known, and reports the result. */
    private static int withStock(CommandContext<CommandSourceStack> ctx, java.util.function.BiFunction<ServerPlayer, String, TradeResult> action)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        UUID id = source.getPlayerOrException().getUUID();
        String symbol = symbol(ctx);
        if (symbol == null) {
            source.sendFailure(Component.literal("That isn't a valid ticker symbol"));
            return 0;
        }
        withQuote(source, symbol, q -> {
            ServerPlayer p = source.getServer().getPlayerList().getPlayer(id);
            if (p != null) report(source, action.apply(p, symbol));
        });
        return 1;
    }

    private static int alerts(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Trader t = Trader.of(ctx.getSource().getPlayerOrException());
        Account account = t.account();
        ctx.getSource().sendSystemMessage(header("Your price alerts").append(accountTag(t)));
        if (account.alerts.isEmpty()) {
            ctx.getSource().sendSystemMessage(Component.literal("None yet. Try /stock alert NVDA 200, or /stock alert NVDA 5%").withStyle(ChatFormatting.GRAY));
        }
        for (Account.PriceAlert a : account.alerts) {
            cancelRow(ctx.getSource(), a.id, com.surilexa.stockmarket.trade.PriceAlerts.describe(a));
        }
        return account.alerts.size();
    }

    private static int recurring(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Trader t = Trader.of(ctx.getSource().getPlayerOrException());
        Account account = t.account();
        ctx.getSource().sendSystemMessage(header("Your recurring buys").append(accountTag(t)));
        if (account.recurring.isEmpty()) {
            ctx.getSource().sendSystemMessage(Component.literal("None yet. Try /stock recurring SPY 100 monday").withStyle(ChatFormatting.GRAY));
        }
        for (Account.RecurringBuy r : account.recurring) {
            cancelRow(ctx.getSource(), r.id, com.surilexa.stockmarket.trade.RecurringBuys.describe(r) + ", next "
                    + com.surilexa.stockmarket.market.MarketHours.describeNewYorkDate(r.nextAt));
        }
        return account.recurring.size();
    }

    /** "#4 NVDA rises to $200.00 [cancel]". */
    private static void cancelRow(CommandSourceStack source, int id, String text) {
        source.sendSystemMessage(Component.literal("#" + id + " ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text + " ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("[cancel]").withStyle(st -> st.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/stock cancel " + id)))));
    }

    private static int stats(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String symbol = symbol(ctx);
        if (symbol == null) {
            source.sendFailure(Component.literal("That isn't a valid ticker symbol"));
            return 0;
        }
        withQuote(source, symbol, q -> PriceService.get().stats(symbol).whenComplete((k, error) -> source.getServer().execute(() -> {
            if (error != null || k == null) {
                source.sendFailure(Component.literal("No key stats for " + symbol + " right now"));
                return;
            }
            source.sendSystemMessage(header(symbol));
            source.sendSystemMessage(formatQuote(q));
            line(source, "Market cap", k.marketCap() > 0 ? "$" + Money.compact(k.marketCap()) : "-");
            line(source, "P/E", k.pe() > 0 ? String.format(java.util.Locale.US, "%.1f", k.pe()) : "-");
            line(source, "52-week range", k.yearHigh() > 0 ? Money.usd(k.yearLow()) + " to " + Money.usd(k.yearHigh()) : "-");
            line(source, "Volume", Money.compact(k.volume()) + " (usually " + Money.compact(k.averageVolume()) + ")");
            line(source, "Dividend yield", k.dividendYield() > 0 ? String.format(java.util.Locale.US, "%.2f%%", k.dividendYield()) : "-");
            PriceService prices = PriceService.get();
            line(source, "Borrow fee", Shorts.rateText(prices.borrowRate(symbol)) + " a year" + (prices.easyToBorrow(symbol) ? "" : ", hard to borrow"));
        })));
        return 1;
    }

    private static int cancel(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String raw = StringArgumentType.getString(ctx, "order").replace("#", "");
        int id;
        if (raw.equalsIgnoreCase("all")) {
            id = -1;
        } else {
            try {
                id = Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                ctx.getSource().sendFailure(Component.literal("Use an order number from /stock orders, or all"));
                return 0;
            }
        }
        TradeResult result = com.surilexa.stockmarket.trade.OrderService.cancel(ctx.getSource().getPlayerOrException(), id);
        report(ctx.getSource(), result);
        return result.success() ? 1 : 0;
    }

    /** "3h 20m", "2d 4h". */
    static String timeLeft(long ms) {
        long mins = Math.max(0, ms / 60_000);
        if (mins < 60) return mins + "m";
        if (mins < 24 * 60) return (mins / 60) + "h " + (mins % 60) + "m";
        return (mins / 1440) + "d " + ((mins % 1440) / 60) + "h";
    }

    private static int open(CommandContext<CommandSourceStack> ctx, int kind) throws CommandSyntaxException {
        com.surilexa.stockmarket.network.MarketSync.openScreen(ctx.getSource().getPlayerOrException(), kind, null);
        return 1;
    }

    private static int exchange(CommandContext<CommandSourceStack> ctx, boolean deposit, int count) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        TradeResult result = deposit ? TradeService.depositEmeralds(player, count) : TradeService.withdrawEmeralds(player, count);
        report(ctx.getSource(), result);
        return result.success() ? 1 : 0;
    }

    private static int balance(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Trader t = Trader.of(ctx.getSource().getPlayerOrException());
        ctx.getSource().sendSystemMessage(Component.literal(t.label() + "Cash: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(Money.usd(t.account().cash)).withStyle(ChatFormatting.GREEN))
                .append(Component.literal("  Net worth: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(Money.usd(t.netWorth())).withStyle(ChatFormatting.GOLD)));
        return 1;
    }

    private static int portfolio(CommandSourceStack source, ServerPlayer target) {
        // What someone holds in a season is their secret; others see their main account.
        Trader t = source.getPlayer() == target ? Trader.of(target) : Trader.main(target);
        Account account = t.account();
        Map<String, Quote> quotes = PriceService.get().snapshot();
        Valuation worth = Valuation.of(account, quotes);
        source.sendSystemMessage(header(target.getPlainTextName() + "'s portfolio").append(accountTag(t)));
        for (Map.Entry<String, Account.Position> e : account.positions.entrySet()) {
            Account.Position pos = e.getValue();
            Quote q = quotes.get(e.getKey());
            MutableComponent row = Component.literal(String.format("%-6s ", e.getKey())).withStyle(ChatFormatting.AQUA)
                    .append(Component.literal(Money.shares(pos.shares) + " sh @ " + Money.usd(pos.averageCost())).withStyle(ChatFormatting.GRAY));
            if (q != null) {
                BigDecimal value = Money.cash(pos.shares.multiply(BigDecimal.valueOf(q.price())), RoundingMode.HALF_UP);
                BigDecimal pnl = value.subtract(pos.costBasis);
                row.append(Component.literal("  " + Money.usd(value) + " ").withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(Money.signedUsd(pnl)).withStyle(pnl.signum() >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            }
            source.sendSystemMessage(row);
        }
        for (Map.Entry<String, Account.ShortPosition> e : account.shorts.entrySet()) {
            Account.ShortPosition s = e.getValue();
            Quote q = quotes.get(e.getKey());
            MutableComponent row = Component.literal(String.format("%-6s ", e.getKey())).withStyle(ChatFormatting.LIGHT_PURPLE)
                    .append(Component.literal("short " + Money.shares(s.shares) + " sh @ " + Money.usd(s.averagePrice())).withStyle(ChatFormatting.GRAY));
            if (q != null) {
                BigDecimal value = Money.cash(s.shares.multiply(BigDecimal.valueOf(q.price())), RoundingMode.HALF_UP);
                BigDecimal pnl = s.proceeds.subtract(value);
                row.append(Component.literal("  " + Money.usd(value) + " ").withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(Money.signedUsd(pnl)).withStyle(pnl.signum() >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            }
            source.sendSystemMessage(row);
        }
        if (account.positions.isEmpty() && account.shorts.isEmpty()) {
            source.sendSystemMessage(Component.literal("No stocks yet. Try /stock buy AAPL $500").withStyle(ChatFormatting.GRAY));
        }
        line(source, "Cash", Money.usd(account.cash));
        line(source, "Net worth", Money.usd(worth.netWorth()));
        line(source, "Unrealized P/L", Money.signedUsd(worth.unrealized()));
        line(source, "Realized P/L", Money.signedUsd(account.realizedProfit));
        return 1;
    }

    /** The same ranking as the Computer's Leaderboard app. */
    private static int top(CommandContext<CommandSourceStack> ctx) {
        List<com.surilexa.stockmarket.account.Leaderboard.Ranked> rows = com.surilexa.stockmarket.account.Leaderboard.rank(
                AccountStore.get().all(), PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of()));
        CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(header("Leaderboard"));
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            com.surilexa.stockmarket.account.Leaderboard.Ranked r = rows.get(i);
            s.sendSystemMessage(Component.literal((i + 1) + ". ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(r.name() + "  ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(Money.usd(r.netWorth())).withStyle(ChatFormatting.GREEN)));
        }
        return rows.size();
    }

    private static int adjust(CommandContext<CommandSourceStack> ctx, boolean give) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        BigDecimal typed = Money.parse(StringArgumentType.getString(ctx, "dollars"));
        if (typed == null) {
            ctx.getSource().sendFailure(Component.literal("Not a dollar amount"));
            return 0;
        }
        BigDecimal amount = typed.setScale(2, RoundingMode.HALF_UP);
        Account account = Trader.main(target).account();
        account.cash = give ? account.cash.add(amount) : account.cash.subtract(amount).max(BigDecimal.ZERO);
        AccountStore.get().markChanged(target.getUUID());
        ctx.getSource().sendSuccess(() -> Component.literal(target.getPlainTextName() + " now has " + Money.usd(account.cash)), true);
        return 1;
    }

    // -------------------------------------------------------------------------------- helpers

    /** Runs {@code action} on the server thread once a price for {@code symbol} is available. */
    private static void withQuote(CommandSourceStack source, String symbol, Consumer<Quote> action) {
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal("The market isn't running"));
            return;
        }
        Optional<Quote> cached = service.get().getQuote(symbol);
        // With hundreds of stocks on the board, some prices are a few minutes old: get a new one first.
        if (cached.isPresent() && System.currentTimeMillis() - cached.get().fetchedAt() <= 60_000) {
            action.accept(cached.get());
            return;
        }
        if (cached.isEmpty()) {
            if (!service.get().watchlist().contains(symbol) && !StockConfig.get().allowUnlistedSymbols) {
                source.sendFailure(Component.literal(symbol + " isn't traded on this server. See /stock list"));
                return;
            }
            source.sendSystemMessage(Component.literal("Looking up " + symbol + "...").withStyle(ChatFormatting.GRAY));
        }
        service.get().fresh(symbol, 60_000).whenComplete((quote, error) -> source.getServer().execute(() -> {
            if (error != null || quote.isEmpty()) {
                String why = service.get().lastError();
                source.sendFailure(Component.literal("No price found for " + symbol + (why.isEmpty() ? "" : " (" + why + ")")));
            } else {
                action.accept(quote.get());
            }
        }));
    }

    private static String symbol(CommandContext<CommandSourceStack> ctx) {
        return StockConfig.normalizeSymbol(StringArgumentType.getString(ctx, "symbol"));
    }

    static int report(CommandSourceStack source, TradeResult result) {
        if (result.success()) {
            source.sendSystemMessage(Component.literal(result.message()).withStyle(ChatFormatting.GREEN));
            return 1;
        }
        source.sendFailure(Component.literal(result.message()));
        return 0;
    }

    /** "  Winter Cup" after a heading about a season account; nothing for the main one. */
    private static Component accountTag(Trader t) {
        return t.pod() == null ? Component.empty() : Component.literal("  " + t.name()).withStyle(ChatFormatting.AQUA);
    }

    static MutableComponent formatQuote(Quote q) {
        double pct = q.changePercent();
        ChatFormatting color = pct > 0 ? ChatFormatting.GREEN : pct < 0 ? ChatFormatting.RED : ChatFormatting.GRAY;
        MutableComponent c = Component.literal(String.format("%-6s ", q.symbol())).withStyle(ChatFormatting.AQUA)
                .append(Component.literal(Money.usd(q.price())).withStyle(ChatFormatting.WHITE));
        if (q.previousClose() > 0) {
            c.append(Component.literal("  " + (q.change() >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", q.change())
                    + " (" + Money.percent(pct) + ")").withStyle(color));
        }
        return c;
    }

    static MutableComponent header(String title) {
        return Component.literal("== " + title + " ==").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }

    private static MutableComponent marketTag(MarketStatus status) {
        return status.open()
                ? Component.literal("  OPEN").withStyle(ChatFormatting.GREEN)
                : Component.literal("  CLOSED (last prices)").withStyle(ChatFormatting.RED);
    }

    private static void line(CommandSourceStack s, String label, String value) {
        s.sendSystemMessage(Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(value).withStyle(ChatFormatting.WHITE)));
    }
}
