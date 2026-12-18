package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.StockMarket;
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
            if (q != null) entries.add(new Payloads.QuoteEntry(symbol,
                    com.surilexa.stockmarket.market.search.SymbolDirectory.name(symbol).orElse(""),
                    q.price(), q.previousClose(), q.open(), q.high(), q.low(), q.timestamp()));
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

    private static final Map<java.util.UUID, Long> lastSearch = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<java.util.UUID, long[]> chartBudget = new java.util.concurrent.ConcurrentHashMap<>();

    /** At most 8 chart requests per player every 2 seconds (switching tabs quickly is fine, flooding is not). */
    private static boolean allowChart(ServerPlayer player) {
        long now = System.currentTimeMillis();
        long[] b = chartBudget.computeIfAbsent(player.getUUID(), k -> new long[]{now, 0});
        synchronized (b) {
            if (now - b[0] > 2000) {
                b[0] = now;
                b[1] = 0;
            }
            return ++b[1] <= 8;
        }
    }

    /** True at most every {@code ms} per player, so a client can't flood the server or the API. */
    private static boolean allow(Map<java.util.UUID, Long> last, ServerPlayer player, long ms) {
        long now = System.currentTimeMillis();
        Long prev = last.get(player.getUUID());
        if (prev != null && now - prev < ms) return false;
        last.put(player.getUUID(), now);
        return true;
    }

    public static void handleSearch(ServerPlayer player, Payloads.SearchRequest request) {
        String query = request.query().trim();
        if (query.isEmpty() || !allow(lastSearch, player, 500)) return;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> search(query)).whenComplete((results, error) ->
                player.level().getServer().execute(() -> {
                    if (error != null) {
                        StockMarket.LOG.error("Search failed for \"{}\"", query, error);
                        reply(player, TradeResult.fail("Search failed, try again"));
                    } else if (!player.hasDisconnected()) {
                        Services.NETWORK.sendToPlayer(player, results);
                    }
                }));
    }

    /** Runs a name search and attaches cached prices. Safe to call from any thread. */
    public static Payloads.SearchResults search(String query) {
        List<Payloads.SearchGroup> groups = new ArrayList<>();
        Map<String, Quote> quotes = PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of());
        for (com.surilexa.stockmarket.market.search.SymbolSearch.Group g :
                com.surilexa.stockmarket.market.search.SymbolSearch.search(
                        com.surilexa.stockmarket.market.search.SymbolDirectory.index(), query, 5)) {
            List<Payloads.SearchMatch> matches = new ArrayList<>();
            for (com.surilexa.stockmarket.market.search.SymbolSearch.Match m : g.matches()) {
                Quote q = quotes.get(m.info().symbol());
                matches.add(new Payloads.SearchMatch(m.info().symbol(), m.info().name(), q != null ? q.price() : 0, m.exact()));
            }
            // A ticker the list doesn't know yet (a new listing) can still be looked up directly.
            String asSymbol = StockConfig.normalizeSymbol(g.term());
            if (asSymbol != null && matches.stream().noneMatch(m -> m.symbol().equals(asSymbol) || m.exact()) && g.term().length() <= 5
                    && !g.term().contains(" ")) {
                matches.add(new Payloads.SearchMatch(asSymbol, "Look up ticker " + asSymbol, 0, false));
            }
            groups.add(new Payloads.SearchGroup(g.term(), matches));
        }
        return new Payloads.SearchResults(query, groups);
    }

    public static void handleChart(ServerPlayer player, Payloads.ChartRequest request) {
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null || !allowChart(player)) return;
        PriceService.getIfRunning().ifPresent(prices -> prices.chart(symbol, request.range()).whenComplete((chart, error) ->
                player.level().getServer().execute(() -> {
                    if (error != null || chart == null || player.hasDisconnected()) return;
                    Services.NETWORK.sendToPlayer(player, new Payloads.ChartData(chart.symbol(), chart.range(), chart.baseline(),
                            chart.times(), chart.values(), chart.note()));
                })));
    }

    private static final Map<java.util.UUID, Long> lastNews = new java.util.concurrent.ConcurrentHashMap<>();

    public static void handleNews(ServerPlayer player, Payloads.NewsRequest request) {
        String raw = request.symbol().trim();
        String symbol = raw.isEmpty() ? "" : StockConfig.normalizeSymbol(raw);
        if (symbol == null || !allow(lastNews, player, 1000)) return;
        PriceService.getIfRunning().ifPresent(prices -> prices.news(symbol).whenComplete((news, error) ->
                player.level().getServer().execute(() -> {
                    if (error != null || news == null || player.hasDisconnected()) return;
                    List<Payloads.NewsItem> items = new ArrayList<>();
                    for (com.surilexa.stockmarket.market.NewsService.Item i : news.items()) {
                        items.add(new Payloads.NewsItem(i.headline(), i.source(), i.url(), i.time(), i.related(), i.summary()));
                    }
                    Services.NETWORK.sendToPlayer(player, new Payloads.NewsData(news.symbol(), movers(news.gainers()),
                            movers(news.losers()), news.moversNote(), items, news.error()));
                })));
    }

    private static List<Payloads.Mover> movers(List<com.surilexa.stockmarket.market.NewsService.Mover> list) {
        List<Payloads.Mover> out = new ArrayList<>();
        for (var m : list) out.add(new Payloads.Mover(m.symbol(), m.name(), m.price(), m.changePercent()));
        return out;
    }

    public static void handleSyncRequest(ServerPlayer player) {
        sendAll(player);
    }

    private static void reply(ServerPlayer player, TradeResult result) {
        Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(result.success(), result.message()));
        if (result.success()) sendPortfolio(player);
    }
}
