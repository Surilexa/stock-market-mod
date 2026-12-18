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
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.TradeService;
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
import java.util.Comparator;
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
        List<String> owned = player == null ? List.of() : List.copyOf(TradeService.account(player).positions.keySet());
        return SharedSuggestionProvider.suggest(owned, builder);
    };
    private static final SuggestionProvider<CommandSourceStack> AMOUNTS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("1", "10", "$100", "$1000", "all"), builder);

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
                .then(Commands.literal("list").executes(StockCommands::list))
                .then(Commands.literal("market").executes(StockCommands::market))
                .then(Commands.literal("buy")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(SYMBOLS)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, true)))))
                .then(Commands.literal("sell")
                        .then(Commands.argument("symbol", StringArgumentType.word()).suggests(OWNED)
                                .then(Commands.argument("amount", StringArgumentType.greedyString()).suggests(AMOUNTS)
                                        .executes(ctx -> trade(ctx, false)))))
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
                                            : symbol + " is already tracked, or the list is full (" + StockConfig.MAX_TICKERS + ")"), true);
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
        line(s, "/stock search <names>", "find stocks by company name, e.g. nvidia apple");
        line(s, "/stock list", "all tracked stocks");
        line(s, "/stock buy <symbol> <amount>", "amount: shares (10), dollars ($500) or all");
        line(s, "/stock sell <symbol> <amount>", "same amounts as buy");
        line(s, "/stock portfolio", "your holdings and profit");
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
        source.sendSystemMessage(header("Tracked stocks").append(marketTag(service.get().status())));
        int shown = 0;
        for (String symbol : service.get().watchlist()) {
            Quote q = quotes.get(symbol);
            if (q != null) {
                source.sendSystemMessage(formatQuote(q));
                shown++;
            }
        }
        if (shown == 0) {
            String err = service.get().lastError();
            source.sendSystemMessage(Component.literal("No prices yet." + (err.isEmpty() ? "" : " " + err)).withStyle(ChatFormatting.GRAY));
        }
        return shown;
    }

    private static int market(CommandContext<CommandSourceStack> ctx) {
        PriceService service = PriceService.get();
        MarketStatus status = service.status();
        CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(header("US market").append(marketTag(status)));
        line(s, "Session", status.session());
        line(s, "Data", service.providerSummary() + (service.isStreaming() ? ", live stream connected" : ""));
        line(s, "Trading", status.open() || StockConfig.get().allowTradingWhenMarketClosed ? "allowed" : "closed until the market opens");
        if (!service.lastError().isEmpty()) line(s, "Last error", service.lastError());
        return 1;
    }

    private static int trade(CommandContext<CommandSourceStack> ctx, boolean buy) throws CommandSyntaxException {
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
            if (p == null) return;
            TradeResult result = buy ? TradeService.buy(p, symbol, amount) : TradeService.sell(p, symbol, amount);
            report(source, result);
        });
        return 1;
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
        Account account = TradeService.account(ctx.getSource().getPlayerOrException());
        ctx.getSource().sendSystemMessage(Component.literal("Cash: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(Money.usd(account.cash)).withStyle(ChatFormatting.GREEN))
                .append(Component.literal("  Net worth: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(Money.usd(TradeService.netWorth(account))).withStyle(ChatFormatting.GOLD)));
        return 1;
    }

    private static int portfolio(CommandSourceStack source, ServerPlayer target) {
        Account account = TradeService.account(target);
        Map<String, Quote> quotes = PriceService.get().snapshot();
        source.sendSystemMessage(header(target.getPlainTextName() + "'s portfolio"));
        BigDecimal unrealized = BigDecimal.ZERO;
        for (Map.Entry<String, Account.Position> e : account.positions.entrySet()) {
            Account.Position pos = e.getValue();
            Quote q = quotes.get(e.getKey());
            MutableComponent row = Component.literal(String.format("%-6s ", e.getKey())).withStyle(ChatFormatting.AQUA)
                    .append(Component.literal(Money.shares(pos.shares) + " sh @ " + Money.usd(pos.averageCost())).withStyle(ChatFormatting.GRAY));
            if (q != null) {
                BigDecimal value = Money.cash(pos.shares.multiply(BigDecimal.valueOf(q.price())), RoundingMode.HALF_UP);
                BigDecimal pnl = value.subtract(pos.costBasis);
                unrealized = unrealized.add(pnl);
                row.append(Component.literal("  " + Money.usd(value) + " ").withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(Money.signedUsd(pnl)).withStyle(pnl.signum() >= 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
            }
            source.sendSystemMessage(row);
        }
        if (account.positions.isEmpty()) {
            source.sendSystemMessage(Component.literal("No stocks yet. Try /stock buy AAPL $500").withStyle(ChatFormatting.GRAY));
        }
        line(source, "Cash", Money.usd(account.cash));
        line(source, "Net worth", Money.usd(TradeService.netWorth(account)));
        line(source, "Unrealized P/L", Money.signedUsd(unrealized));
        line(source, "Realized P/L", Money.signedUsd(account.realizedProfit));
        return 1;
    }

    private static int top(CommandContext<CommandSourceStack> ctx) {
        record Row(String name, BigDecimal worth) {}
        List<Row> rows = new ArrayList<>();
        AccountStore.get().all().values().forEach(a -> rows.add(new Row(a.name, TradeService.netWorth(a))));
        rows.sort(Comparator.comparing(Row::worth).reversed());
        CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(header("Top traders"));
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            Row r = rows.get(i);
            s.sendSystemMessage(Component.literal((i + 1) + ". ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(r.name() + "  ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(Money.usd(r.worth())).withStyle(ChatFormatting.GREEN)));
        }
        return rows.size();
    }

    private static int adjust(CommandContext<CommandSourceStack> ctx, boolean give) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        BigDecimal amount;
        try {
            amount = new BigDecimal(StringArgumentType.getString(ctx, "dollars").replace("$", "")).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            ctx.getSource().sendFailure(Component.literal("Not a dollar amount"));
            return 0;
        }
        Account account = TradeService.account(target);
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
        if (cached.isPresent()) {
            action.accept(cached.get());
            return;
        }
        if (!service.get().watchlist().contains(symbol) && !StockConfig.get().allowUnlistedSymbols) {
            source.sendFailure(Component.literal(symbol + " isn't traded on this server. See /stock list"));
            return;
        }
        source.sendSystemMessage(Component.literal("Looking up " + symbol + "...").withStyle(ChatFormatting.GRAY));
        service.get().lookup(symbol).whenComplete((quote, error) -> source.getServer().execute(() -> {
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

    private static void report(CommandSourceStack source, TradeResult result) {
        if (result.success()) {
            source.sendSystemMessage(Component.literal(result.message()).withStyle(ChatFormatting.GREEN));
        } else {
            source.sendFailure(Component.literal(result.message()));
        }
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

    private static MutableComponent header(String title) {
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
