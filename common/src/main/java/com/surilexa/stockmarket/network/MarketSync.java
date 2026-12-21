package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.PodService;
import com.surilexa.stockmarket.trade.DayTrades;
import com.surilexa.stockmarket.trade.Notices;
import com.surilexa.stockmarket.trade.OrderService;
import com.surilexa.stockmarket.trade.TradeAmount;
import com.surilexa.stockmarket.trade.TradeResult;
import com.surilexa.stockmarket.trade.TradeService;
import com.surilexa.stockmarket.trade.Trader;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends prices and portfolios to clients that have the mod, and handles their requests. Server thread only.
 */
public final class MarketSync {
    private static long lastSentVersion = -1;
    private static long lastHistoryVersion = -1;
    private static long lastHistorySentAt;
    private static final int HISTORY_POINTS = 60;
    private static final long HISTORY_INTERVAL_MS = 120_000;
    private static final int LEADERBOARD_TOP = 10;
    private static final long LEADERBOARD_CACHE_MS = 5_000;
    private static List<com.surilexa.stockmarket.account.Leaderboard.Ranked> leaderboard = List.of();
    private static long leaderboardAt;
    private static MarketStatus lastSentStatus = MarketStatus.UNKNOWN;
    private static int ticks;

    private MarketSync() {}

    private static final RequestLimit actions = new RequestLimit(20, 2);
    private static final Map<UUID, Long> lastSync = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean allowed(ServerPlayer player) {
        if (actions.allow(player.getUUID(), 1, System.currentTimeMillis())) return true;
        reply(player, TradeResult.fail("That's a lot at once. Wait a few seconds and try again"));
        return false;
    }

    private static boolean known(String symbol) {
        return PriceService.getIfRunning().map(p -> p.knows(symbol)).orElse(false);
    }

    public static void reset() {
        lastSentVersion = -1;
        lastHistoryVersion = -1;
        lastHistorySentAt = 0;
        leaderboard = List.of();
        leaderboardAt = 0;
        ticks = 0;
        actions.clear();
        lastSync.clear();
        PodSync.reset();
    }

    public static void tick(MinecraftServer server) {
        ticks++;
        OrderService.tick(server);
        PodService.tick(server);
        int interval = StockConfig.get().clientSyncIntervalSeconds * 20;
        if (ticks % interval == 0) {
            PriceService.getIfRunning().ifPresent(prices -> {
                MarketStatus status = prices.status();
                if (prices.version() != lastSentVersion || status.open() != lastSentStatus.open()
                        || !status.session().equals(lastSentStatus.session())) {
                    lastSentVersion = prices.version();
                    lastSentStatus = status;
                    Payloads.MarketSnapshot snapshot = buildSnapshot(prices);
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                        send(player, snapshot);
                    }
                }
            });
        }
        if (ticks % 100 == 0) {
            PriceService.getIfRunning().ifPresent(prices -> {
                long now = System.currentTimeMillis();
                if (prices.historyVersion() != lastHistoryVersion && now - lastHistorySentAt >= HISTORY_INTERVAL_MS) {
                    lastHistoryVersion = prices.historyVersion();
                    lastHistorySentAt = now;
                    Payloads.PriceHistory history = buildHistory(prices);
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                        if (Services.NETWORK.canSend(player, Payloads.PriceHistory.TYPE)) Services.NETWORK.sendToPlayer(player, history);
                    }
                }
            });
        }
        if (ticks % 10 == 0) {
            for (UUID id : AccountStore.get().drainChanged()) {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null) sendPortfolio(player);
            }
            PodSync.flush(server);
        }
        if (ticks % (20 * 60) == 0) {
            AccountStore.get().saveIfDirty();
        }
    }

    public static void onPlayerJoin(ServerPlayer player) {
        Trader.main(player);
        sendAll(player);
        Notices.deliver(player);
        PodService.onJoin(player);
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
        Trader trader = Trader.of(player);
        Account account = trader.account();
        TradingRules rules = trader.rules();
        StockConfig config = StockConfig.get();
        List<Payloads.AccountEntry> accounts = new ArrayList<>(List.of(accountEntry(null)));
        for (Pod pod : AccountStore.get().pods().playing(player.getUUID())) accounts.add(accountEntry(pod));
        List<Payloads.ShortEntry> shorts = new ArrayList<>();
        account.shorts.forEach((symbol, s) -> shorts.add(new Payloads.ShortEntry(symbol, s.shares.toPlainString(), s.proceeds.toPlainString(),
                s.rate, s.fees.toPlainString())));
        List<Payloads.Holding> holdings = new ArrayList<>();
        account.positions.forEach((symbol, pos) ->
                holdings.add(new Payloads.Holding(symbol, pos.shares.toPlainString(), pos.costBasis.toPlainString())));
        List<Payloads.OrderEntry> orders = new ArrayList<>();
        for (Account.Order o : account.orders) {
            int kind = switch (o.type) {
                case STOP -> Payloads.KIND_STOP;
                case TRAILING_STOP -> Payloads.KIND_TRAILING_STOP;
                default -> Payloads.KIND_LIMIT;
            };
            orders.add(new Payloads.OrderEntry(o.id, o.symbol, o.buy, o.amount, o.limit.toPlainString(), o.placedAt,
                    Math.max(o.placedAt, o.startsAt), o.expiresAt, (o.buy ? o.heldCash : o.heldShares).toPlainString(), kind,
                    plain(o.stopPrice), plain(o.trailPercent), plain(o.highWater)));
        }
        Services.NETWORK.sendToPlayer(player, new Payloads.Portfolio(
                account.cash.toPlainString(),
                account.realizedProfit.toPlainString(),
                config.emeraldExchange.enabled && trader.pod() == null,
                config.emeraldExchange.dollarsPerEmerald.toPlainString(),
                TradeService.countEmeralds(player),
                config.allowFractionalShares,
                holdings,
                account.history.stream()
                        .map(h -> new Payloads.Activity(h.time(), h.action(), h.detail(), h.amount()))
                        .toList(),
                config.allowLimitOrders,
                config.maxOrderHours,
                orders,
                config.allowStopOrders,
                config.maxStopDays,
                config.maxTrailPercent,
                account.dividends.toPlainString(),
                config.allowPriceAlerts,
                account.alerts.stream().map(a -> new Payloads.AlertEntry(a.id, a.symbol, plain(a.price), a.above, plain(a.percent))).toList(),
                config.allowRecurringBuys,
                account.recurring.stream().map(r -> new Payloads.RecurringEntry(r.id, r.symbol, r.dollars.toPlainString(), r.schedule,
                        r.nextAt)).toList(),
                accountEntry(trader.pod()),
                accounts,
                rules,
                rules.dayTradeLimit() && trader.netWorth().compareTo(DayTrades.MIN_WORTH) < 0
                        ? DayTrades.left(account, System.currentTimeMillis()) : -1,
                shorts,
                account.borrowFees.toPlainString()));
    }

    private static Payloads.AccountEntry accountEntry(Pod pod) {
        return pod == null ? new Payloads.AccountEntry("", "Main", 0, "0")
                : new Payloads.AccountEntry(pod.id, pod.name(), pod.settings.endsAt(), pod.settings.cash().toPlainString());
    }

    private static String plain(java.math.BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    private static Payloads.PriceHistory buildHistory(PriceService prices) {
        Map<String, float[]> out = new java.util.HashMap<>();
        prices.intraday().forEach((symbol, points) -> out.put(symbol, downsample(points, HISTORY_POINTS)));
        prices.alpacaLines().forEach((symbol, line) -> {
            double previousClose = prices.getQuote(symbol).map(com.surilexa.stockmarket.market.Quote::previousClose).orElse(0.0);
            float[] points = new float[line.length + 1];
            points[0] = previousClose > 0 ? (float) previousClose : line[0];
            System.arraycopy(line, 0, points, 1, line.length);
            out.put(symbol, points);
        });
        return new Payloads.PriceHistory(out);
    }

    static float[] downsample(List<Float> points, int max) {
        int n = points.size();
        int len = Math.min(n, max);
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            int index = len == n ? i : (int) Math.round(i * (n - 1) / (double) (len - 1));
            out[i] = points.get(index);
        }
        return out;
    }

    private static final Map<UUID, Long> lastLeaderboard = new java.util.concurrent.ConcurrentHashMap<>();

    public static void handleLeaderboard(ServerPlayer player) {
        if (!allow(lastLeaderboard, player, 1000) || !Services.NETWORK.canSend(player, Payloads.Leaderboard.TYPE)) return;
        long now = System.currentTimeMillis();
        if (now - leaderboardAt >= LEADERBOARD_CACHE_MS) {
            leaderboard = com.surilexa.stockmarket.account.Leaderboard.rank(AccountStore.get().all(),
                    PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of()));
            leaderboardAt = now;
        }
        UUID me = player.getUUID();
        List<Payloads.Board> boards = new ArrayList<>();
        for (com.surilexa.stockmarket.account.Leaderboard.Board kind : com.surilexa.stockmarket.account.Leaderboard.Board.values()) {
            List<com.surilexa.stockmarket.account.Leaderboard.Ranked> ranked =
                    com.surilexa.stockmarket.account.Leaderboard.board(leaderboard, kind);
            List<Payloads.LeaderEntry> entries = new ArrayList<>();
            boolean shown = false;
            for (int i = 0; i < ranked.size() && i < LEADERBOARD_TOP; i++) {
                com.surilexa.stockmarket.account.Leaderboard.Ranked r = ranked.get(i);
                shown |= r.id().equals(me);
                entries.add(entry(i + 1, r, r.id().equals(me)));
            }
            for (int i = LEADERBOARD_TOP; !shown && i < ranked.size(); i++) {
                if (ranked.get(i).id().equals(me)) {
                    entries.add(entry(i + 1, ranked.get(i), true));
                    shown = true;
                }
            }
            boards.add(new Payloads.Board(kind.ordinal(), ranked.size(), entries));
        }
        Services.NETWORK.sendToPlayer(player, new Payloads.Leaderboard(boards, leaderboard.size(), leaderboardAt));
    }

    private static Payloads.LeaderEntry entry(int rank, com.surilexa.stockmarket.account.Leaderboard.Ranked r, boolean you) {
        return new Payloads.LeaderEntry(rank, r.name(), r.netWorth().toPlainString(), r.profit().toPlainString(),
                r.percent() == null ? "" : r.percent().toPlainString(), you);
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
            if (entries.size() >= Payloads.MAX_QUOTES) break;
            Quote q = quotes.get(symbol);
            if (q != null) entries.add(new Payloads.QuoteEntry(symbol,
                    com.surilexa.stockmarket.market.search.SymbolDirectory.name(symbol).orElse(""),
                    q.price(), q.previousClose(), q.open(), q.high(), q.low(), q.timestamp()));
        }
        MarketStatus status = prices.status();
        return new Payloads.MarketSnapshot(status.open(), status.extended(), status.session(), prices.providerSummary(),
                prices.isStreaming(), prices.lastError(), entries);
    }

    private static final long TRADE_PRICE_MAX_AGE_MS = 60_000;

    private static boolean sameAccount(ServerPlayer player, String shown) {
        Trader t = Trader.of(player);
        if (t.id().equals(shown)) return true;
        sendPortfolio(player);
        reply(player, TradeResult.fail("You're using your " + (t.pod() == null ? "main" : t.name()) + " account now, so nothing was done. Check and try again"));
        return false;
    }

    private static void withFreshPrice(ServerPlayer player, String account, String symbol, java.util.function.Supplier<TradeResult> action) {
        withFreshPrice(player, symbol, () -> {
            if (sameAccount(player, account)) reply(player, action.get());
        });
    }

    public static void handleTrade(ServerPlayer player, Payloads.TradeRequest request) {
        if (!allowed(player)) return;
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null) {
            reply(player, TradeResult.fail("Unknown symbol"));
            return;
        }
        TradeAmount amount;
        try {
            amount = TradeAmount.parse(request.amount());
        } catch (IllegalArgumentException e) {
            reply(player, TradeResult.fail(e.getMessage()));
            return;
        }
        if (request.side() == Payloads.Side.SHORT) {
            PriceService.getIfRunning().ifPresent(prices -> prices.loadCompany(symbol).whenComplete((done, error) ->
                    player.level().getServer().execute(() -> {
                        if (!player.hasDisconnected()) {
                            withFreshPrice(player, request.account(), symbol, () -> TradeService.sellShort(player, symbol, amount));
                        }
                    })));
            return;
        }
        withFreshPrice(player, request.account(), symbol, () -> switch (request.side()) {
            case BUY -> TradeService.buy(player, symbol, amount);
            case SELL -> TradeService.sell(player, symbol, amount);
            case SHORT -> TradeService.sellShort(player, symbol, amount);
            case COVER -> TradeService.cover(player, symbol, amount);
        });
    }

    public static void handleOrder(ServerPlayer player, Payloads.OrderRequest request) {
        if (!allowed(player)) return;
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null) {
            reply(player, TradeResult.fail("Unknown symbol"));
            return;
        }
        int kind = request.kind();
        if (kind != Payloads.KIND_LIMIT && kind != Payloads.KIND_STOP && kind != Payloads.KIND_TRAILING_STOP) {
            reply(player, TradeResult.fail("Unknown order type"));
            return;
        }
        if (kind == Payloads.KIND_LIMIT ? !StockConfig.get().allowLimitOrders : !StockConfig.get().allowStopOrders) {
            reply(player, TradeResult.fail(kind == Payloads.KIND_LIMIT ? "Limit orders are turned off on this server"
                    : "Stop-loss orders are turned off on this server"));
            return;
        }
        withFreshPrice(player, request.account(), symbol, () -> kind == Payloads.KIND_LIMIT
                ? OrderService.place(player, symbol, request.buy(), request.amount(), request.price(), request.hours())
                : OrderService.placeStop(player, symbol, request.amount(), request.price(), request.hours(),
                        kind == Payloads.KIND_TRAILING_STOP));
    }

    public static void handleAlert(ServerPlayer player, Payloads.AlertRequest request) {
        if (!allowed(player)) return;
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null) {
            reply(player, TradeResult.fail("Unknown symbol"));
            return;
        }
        withFreshPrice(player, request.account(), symbol, () -> OrderService.addAlert(player, symbol, request.when()));
    }

    public static void handleRecurring(ServerPlayer player, Payloads.RecurringRequest request) {
        if (!allowed(player)) return;
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null) {
            reply(player, TradeResult.fail("Unknown symbol"));
            return;
        }
        withFreshPrice(player, request.account(), symbol,
                () -> OrderService.addRecurring(player, symbol, request.dollars(), request.schedule()));
    }

    private static final Map<UUID, Long> lastStats = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID, Long> lastWorth = new java.util.concurrent.ConcurrentHashMap<>();

    public static void handleStats(ServerPlayer player, Payloads.StatsRequest request) {
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null || !known(symbol) || !allow(lastStats, player, 250)) return;
        StockConfig config = StockConfig.get();
        String note = !config.hasFinnhub() && !config.hasAlpaca() ? "Key stats need a Finnhub or Alpaca key on the server."
                : !config.hasFinnhub() ? "Market cap and P/E need a Finnhub key on the server."
                : !config.hasAlpaca() ? "Today's volume needs Alpaca keys on the server." : "";
        PriceService.getIfRunning().ifPresent(prices -> prices.stats(symbol).whenComplete((s, error) ->
                player.level().getServer().execute(() -> {
                    if (error != null || s == null || player.hasDisconnected()) return;
                    Services.NETWORK.sendToPlayer(player, new Payloads.KeyStats(s.symbol(), s.marketCap(), s.pe(), s.yearHigh(),
                            s.yearLow(), s.volume(), s.averageVolume(), s.dividendYield(), note, prices.borrowRate(symbol),
                            !prices.easyToBorrow(symbol)));
                })));
    }

    private static final int WORTH_DAYS = 400;

    public static void handleWorth(ServerPlayer player) {
        if (!allow(lastWorth, player, 1000)) return;
        Trader trader = Trader.of(player);
        OrderService.recordWorth(trader, System.currentTimeMillis(), trader.netWorth());
        com.surilexa.stockmarket.account.WorthHistory history = trader.pod() == null ? AccountStore.get().worth(player.getUUID())
                : trader.pod().members.get(player.getUUID()).worth;
        List<com.surilexa.stockmarket.account.WorthHistory.Point> recent = history.recent();
        List<com.surilexa.stockmarket.account.WorthHistory.Point> daily = history.daily(WORTH_DAYS);
        Services.NETWORK.sendToPlayer(player, new Payloads.WorthData(trader.id(), times(recent), values(recent), times(daily), values(daily)));
    }

    private static long[] times(List<com.surilexa.stockmarket.account.WorthHistory.Point> points) {
        return points.stream().mapToLong(p -> p.time() / 1000L).toArray();
    }

    private static float[] values(List<com.surilexa.stockmarket.account.WorthHistory.Point> points) {
        float[] out = new float[points.size()];
        for (int i = 0; i < out.length; i++) out[i] = (float) points.get(i).value();
        return out;
    }

    public static void handleCancelOrder(ServerPlayer player, Payloads.CancelOrderRequest request) {
        if (!allowed(player)) return;
        if (sameAccount(player, request.account())) reply(player, OrderService.cancel(player, request.orderId()));
    }

    private static final Map<java.util.UUID, Long> lastWatch = new java.util.concurrent.ConcurrentHashMap<>();

    public static void handleWatch(ServerPlayer player, Payloads.WatchRequest request) {
        if (!allow(lastWatch, player, 500)) return;
        List<String> symbols = new ArrayList<>();
        for (String raw : request.symbols()) {
            String s = StockConfig.normalizeSymbol(raw);
            if (s != null && !symbols.contains(s)) symbols.add(s);
        }
        String selected = request.selected().isEmpty() ? null : StockConfig.normalizeSymbol(request.selected());
        PriceService.getIfRunning().ifPresent(prices -> prices.focus(player.getUUID(), selected, symbols));
    }

    private static void withFreshPrice(ServerPlayer player, String symbol, Runnable action) {
        java.util.Optional<PriceService> prices = PriceService.getIfRunning();
        if (prices.isEmpty()) {
            action.run();
            return;
        }
        prices.get().fresh(symbol, TRADE_PRICE_MAX_AGE_MS).whenComplete((quote, error) ->
                player.level().getServer().execute(() -> {
                    if (!player.hasDisconnected()) action.run();
                }));
    }

    public static void handleExchange(ServerPlayer player, Payloads.ExchangeRequest request) {
        if (!allowed(player)) return;
        int count = request.count() < 0 ? Integer.MAX_VALUE : request.count();
        reply(player, request.deposit() ? TradeService.depositEmeralds(player, count) : TradeService.withdrawEmeralds(player, count));
    }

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
        if (!allowed(player)) return;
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

    public static Payloads.SearchResults search(String query) {
        List<Payloads.SearchGroup> groups = new ArrayList<>();
        Map<String, Quote> quotes = PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of());
        for (com.surilexa.stockmarket.market.search.SymbolSearch.Group g :
                com.surilexa.stockmarket.market.search.SymbolSearch.search(
                        com.surilexa.stockmarket.market.search.SymbolDirectory.index(), query, Payloads.SearchResults.MAX_MATCHES)) {
            List<Payloads.SearchMatch> matches = new ArrayList<>();
            for (com.surilexa.stockmarket.market.search.SymbolSearch.Match m : g.matches()) {
                Quote q = quotes.get(m.info().symbol());
                matches.add(new Payloads.SearchMatch(m.info().symbol(), m.info().name(), q != null ? q.price() : 0, m.exact()));
            }
            String asSymbol = StockConfig.normalizeSymbol(g.term());
            if (asSymbol != null && matches.stream().noneMatch(m -> m.symbol().equals(asSymbol) || m.exact()) && g.term().length() <= 5
                    && !g.term().contains(" ")) {
                if (matches.size() >= Payloads.SearchResults.MAX_MATCHES) matches.remove(matches.size() - 1);
                matches.add(new Payloads.SearchMatch(asSymbol, "Look up ticker " + asSymbol, 0, false));
            }
            groups.add(new Payloads.SearchGroup(g.term(), matches));
        }
        return new Payloads.SearchResults(query, groups);
    }

    public static void handleChart(ServerPlayer player, Payloads.ChartRequest request) {
        String symbol = StockConfig.normalizeSymbol(request.symbol());
        if (symbol == null || !known(symbol) || !allowChart(player)) return;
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
        if (symbol == null || !symbol.isEmpty() && !known(symbol) || !allow(lastNews, player, 1000)) return;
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
        if (!allow(lastSync, player, 250)) return;
        sendAll(player);
    }

    private static void reply(ServerPlayer player, TradeResult result) {
        Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(result.success(), result.message()));
        if (result.success()) sendPortfolio(player);
    }
}
