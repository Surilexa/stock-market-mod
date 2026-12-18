package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.TradeAmount;
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.TradeService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Sends prices and portfolios to clients that have the mod, and handles their requests. Server thread only. */
public final class MarketSync {
    private static long lastSentVersion = -1;
    private static long lastHistoryVersion = -1;
    private static boolean lastSentOpen;
    private static int ticks;

    private MarketSync() {}

    public static void reset() {
        lastSentVersion = -1;
        lastHistoryVersion = -1;
        ticks = 0;
    }

    /** Called every server tick. */
    public static void tick(MinecraftServer server) {
        ticks++;
        int interval = StockConfig.get().clientSyncIntervalSeconds * 20;
        if (ticks % interval == 0) {
            PriceService.getIfRunning().ifPresent(prices -> {
                if (prices.version() != lastSentVersion || prices.status().open() != lastSentOpen) {
                    lastSentVersion = prices.version();
                    lastSentOpen = prices.status().open();
                    Payloads.MarketSnapshot snapshot = buildSnapshot(prices);
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                        send(player, snapshot);
                    }
                }
            });
        }
        if (ticks % 100 == 0) {
            PriceService.getIfRunning().ifPresent(prices -> {
                if (prices.historyVersion() != lastHistoryVersion) {
                    lastHistoryVersion = prices.historyVersion();
                    Payloads.PriceHistory history = buildHistory(prices);
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                        if (Services.NETWORK.canSend(player, Payloads.PriceHistory.TYPE)) Services.NETWORK.sendToPlayer(player, history);
                    }
                }
            });
        }
        // Portfolios change on trades and when prices move (handled client-side), so only send on change.
        if (ticks % 10 == 0) {
            for (UUID id : AccountStore.get().drainChanged()) {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null) sendPortfolio(player);
            }
        }
        if (ticks % (20 * 60) == 0) {
            AccountStore.get().saveIfDirty();
        }
    }

    public static void onPlayerJoin(ServerPlayer player) {
        TradeService.account(player); // create the account on first join
        sendAll(player);
    }

    public static void sendAll(ServerPlayer player) {
        PriceService.getIfRunning().ifPresent(prices -> {
            send(player, buildSnapshot(prices));
            if (Services.NETWORK.canSend(player, Payloads.PriceHistory.TYPE)) Services.NETWORK.sendToPlayer(player, buildHistory(prices));
        });
        sendPortfolio(player);
    }

    public static void sendPortfolio(ServerPlayer player) {
        if (!Services.NETWORK.canSend(player, Payloads.Portfolio.TYPE)) return;
        Account account = TradeService.account(player);
        StockConfig config = StockConfig.get();
        List<Payloads.Holding> holdings = new ArrayList<>();
        account.positions.forEach((symbol, pos) ->
                holdings.add(new Payloads.Holding(symbol, pos.shares.toPlainString(), pos.costBasis.toPlainString())));
        Services.NETWORK.sendToPlayer(player, new Payloads.Portfolio(
                account.cash.toPlainString(),
                account.realizedProfit.toPlainString(),
                config.emeraldExchange.enabled,
                config.emeraldExchange.dollarsPerEmerald.toPlainString(),
                TradeService.countEmeralds(player),
                config.allowFractionalShares,
                holdings,
                account.history.stream()
                        .map(h -> new Payloads.Activity(h.time(), h.action(), h.detail(), h.amount()))
                        .toList()));
    }

    private static Payloads.PriceHistory buildHistory(PriceService prices) {
        Map<String, float[]> out = new java.util.HashMap<>();
        prices.intraday().forEach((symbol, points) -> {
            float[] values = new float[points.size()];
            for (int i = 0; i < values.length; i++) values[i] = points.get(i);
            out.put(symbol, values);
        });
        return new Payloads.PriceHistory(out);
    }

    private static void send(ServerPlayer player, Payloads.MarketSnapshot snapshot) {
        if (Services.NETWORK.canSend(player, Payloads.MarketSnapshot.TYPE)) {
            Services.NETWORK.sendToPlayer(player, snapshot);
        }
    }

    private static Payloads.MarketSnapshot buildSnapshot(PriceService prices) {
        Map<String, Quote> quotes = prices.snapshot();
        List<Payloads.QuoteEntry> entries = new ArrayList<>();
        java.util.Set<String> listed = new java.util.LinkedHashSet<>(prices.watchlist());
        listed.addAll(quotes.keySet());
        for (String symbol : listed) {
            Quote q = quotes.get(symbol);
            if (q != null) entries.add(new Payloads.QuoteEntry(symbol, q.price(), q.previousClose(), q.timestamp()));
        }
        MarketStatus status = prices.status();
        boolean allowed = status.open() || StockConfig.get().allowTradingWhenMarketClosed;
        return new Payloads.MarketSnapshot(status.open(), allowed, status.session(), prices.providerSummary(),
                prices.isStreaming(), prices.lastError(), entries);
    }

    // ------------------------------------------------------------------------- request handlers

    public static void handleTrade(ServerPlayer player, Payloads.TradeRequest request) {
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        TradeResult result;
        if (symbol == null) {
            result = TradeResult.fail("Unknown symbol");
        } else {
            try {
                TradeAmount amount = TradeAmount.parse(request.amount());
                result = request.buy() ? TradeService.buy(player, symbol, amount) : TradeService.sell(player, symbol, amount);
            } catch (IllegalArgumentException e) {
                result = TradeResult.fail(e.getMessage());
            }
        }
        reply(player, result);
    }

    public static void handleExchange(ServerPlayer player, Payloads.ExchangeRequest request) {
        int count = request.count() < 0 ? Integer.MAX_VALUE : request.count();
        reply(player, request.deposit() ? TradeService.depositEmeralds(player, count) : TradeService.withdrawEmeralds(player, count));
    }

    /** Opens a market screen on the player's client and sends fresh data with it. */
    public static void openScreen(ServerPlayer player, int kind, net.minecraft.core.BlockPos pos) {
        if (!Services.NETWORK.canSend(player, Payloads.OpenScreen.TYPE)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "Install the Stock Market mod to use this screen. You can still trade with /stock."));
            return;
        }
        sendAll(player);
        Services.NETWORK.sendToPlayer(player, new Payloads.OpenScreen(kind, java.util.Optional.ofNullable(pos)));
    }

    public static void handleLookup(ServerPlayer player, Payloads.LookupRequest request) {
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null) {
            reply(player, TradeResult.fail("\"" + request.symbol() + "\" isn't a valid ticker symbol"));
            return;
        }
        PriceService.getIfRunning().ifPresent(prices -> prices.lookup(symbol).whenComplete((quote, error) ->
                player.level().getServer().execute(() -> {
                    if (error != null || quote.isEmpty()) {
                        reply(player, TradeResult.fail("No price found for " + symbol));
                    } else {
                        sendAll(player);
                        reply(player, TradeResult.ok(symbol + " " + com.surilexa.stockmarket.trade.Money.usd(quote.get().price())));
                    }
                })));
    }

    public static void handleSyncRequest(ServerPlayer player) {
        sendAll(player);
    }

    private static void reply(ServerPlayer player, TradeResult result) {
        Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(result.success(), result.message()));
        if (result.success()) sendPortfolio(player);
    }
}
