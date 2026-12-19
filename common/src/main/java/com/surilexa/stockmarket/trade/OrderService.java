package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Places, cancels and fills limit orders and stops. Server thread only. Once a second it checks
 * every open order against the latest price while trading is allowed: it fills limit orders whose
 * price was reached, moves trailing stops up after new highs, and sells stops whose price was
 * reached. It also ends orders that ran out of time and stops on stocks the player no longer owns.
 * Players who are offline hear about it when they join. It also pays dividends, applies stock
 * splits, makes recurring buys and checks price alerts.
 */
public final class OrderService {
    /** {@code hours} value meaning "until the market closes today". */
    public static final int DAY = 0;
    /** {@code hours} value for a stop meaning "until the player cancels it". */
    public static final int UNTIL_CANCELLED = -1;

    private static int ticks;

    private OrderService() {}

    /**
     * When an order with this duration ends, given when it starts (see
     * {@link MarketHours#sessionStart}): {@code hours} after the start, or the close of the day it
     * starts.
     */
    public static long expiryFor(int hours, long start) {
        return LimitOrders.expiryFor(hours <= DAY ? 0 : hours, start);
    }

    /** "until today's close (4 PM New York time)", "for 72 hours", or "for 24 hours, starting Mon 9:30 AM New York time". */
    public static String durationText(int hours, long now, long start) {
        if (hours > DAY) {
            String text = "for " + hours + (hours == 1 ? " hour" : " hours");
            return start > now ? text + ", starting when the market opens " + MarketHours.describeNewYork(start) : text;
        }
        long close = MarketHours.nextClose(start);
        boolean today = close - now < 24 * 3_600_000L && MarketHours.today().equals(MarketHours.dateOf(close));
        return (today ? "until today's close" : "until the next close") + " (4 PM New York time)";
    }

    /**
     * Places a limit order for the player. The caller should make sure a recent price for the
     * symbol is cached first, so the reply can say how far away the limit is.
     *
     * @param hours how long it stays open, or {@link #DAY} for until the next market close
     */
    public static TradeResult place(ServerPlayer player, String symbol, boolean buy, String amountText, String limitText, int hours) {
        StockConfig config = StockConfig.get();
        if (!config.allowLimitOrders) return TradeResult.fail("Limit orders are turned off on this server");
        TradeAmount amount;
        BigDecimal limit;
        try {
            amount = TradeAmount.parse(amountText);
        } catch (IllegalArgumentException e) {
            return TradeResult.fail(e.getMessage());
        }
        try {
            limit = new BigDecimal(limitText.trim().replace("$", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return TradeResult.fail("Enter a limit price, like 180 or 180.50");
        }
        if (hours < DAY || hours > config.maxOrderHours) {
            return TradeResult.fail("Orders can stay open for 1 to " + config.maxOrderHours + " hours, or until today's close");
        }
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);

        long now = System.currentTimeMillis();
        // Placed while the market is closed, the order starts at the next open (Monday morning on a
        // weekend), and its hours count from then.
        long start = MarketHours.sessionStart(now, marketOpen());
        Account account = TradeService.account(player);
        LimitOrders.Placed placed = LimitOrders.place(account, symbol, buy, amount, limit, now, start, expiryFor(hours, start), config);
        if (!placed.success()) return placed.result();
        Account.Order o = placed.order();
        AccountStore.get().markChanged(player.getUUID());
        PriceService.get().setOrderSymbols(orderSymbols());

        BigDecimal price = BigDecimal.valueOf(quote.get().price());
        String status;
        if (LimitOrders.crosses(o, price)) {
            boolean soon = start <= now && tradingAllowed();
            status = " " + symbol + " is at " + Money.usd(price) + " now, so it fills " + (soon ? "in a moment." : "when the market opens.");
        } else {
            status = " " + symbol + " is at " + Money.usd(price) + " now.";
        }
        String held = o.buy ? " Holding " + Money.usd(o.heldCash) + " of your cash." : "";
        return TradeResult.ok("Order #" + o.id + ": " + LimitOrders.describe(o) + ", " + durationText(hours, now, start) + "." + status + held);
    }

    /**
     * Places a stop-loss, or a trailing stop when {@code trailing}, on shares the player owns. The
     * caller should make sure a recent price for the symbol is cached first: the stop has to be
     * under it.
     *
     * @param stopText the stop price, or for a trailing stop how far under the high to sell in percent
     * @param hours    {@link #UNTIL_CANCELLED}, {@link #DAY}, or how many hours it stays open
     */
    public static TradeResult placeStop(ServerPlayer player, String symbol, String amountText, String stopText, int hours,
                                        boolean trailing) {
        StockConfig config = StockConfig.get();
        if (!config.allowStopOrders) return TradeResult.fail("Stop-loss orders are turned off on this server");
        TradeAmount amount;
        BigDecimal value;
        try {
            amount = TradeAmount.parse(amountText);
        } catch (IllegalArgumentException e) {
            return TradeResult.fail(e.getMessage());
        }
        try {
            value = new BigDecimal(stopText.trim().replace("$", "").replace("%", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return TradeResult.fail(trailing ? "Enter how far under the high to sell, like 10 for 10%" : "Enter a stop price, like 165 or 165.50");
        }
        if (hours < UNTIL_CANCELLED || hours > config.maxOrderHours) {
            return TradeResult.fail("Stops can last until you cancel them, until today's close, or 1 to " + config.maxOrderHours + " hours");
        }
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);

        long now = System.currentTimeMillis();
        // Placed while the market is closed, the stop starts watching at the next open.
        long start = MarketHours.sessionStart(now, marketOpen());
        long from = Math.max(now, start);
        long expiresAt = hours == UNTIL_CANCELLED
                ? (config.maxStopDays > 0 ? from + config.maxStopDays * 24 * 3_600_000L : StopOrders.NO_END)
                : expiryFor(hours, start);
        BigDecimal price = BigDecimal.valueOf(quote.get().price());
        Account account = TradeService.account(player);
        LimitOrders.Placed placed = trailing
                ? StopOrders.placeTrailing(account, symbol, amount, value, price, now, start, expiresAt, config)
                : StopOrders.place(account, symbol, amount, value, price, now, start, expiresAt, config);
        if (!placed.success()) return placed.result();
        Account.Order o = placed.order();
        AccountStore.get().markChanged(player.getUUID());
        PriceService.get().setOrderSymbols(orderSymbols());

        String duration = hours == UNTIL_CANCELLED
                ? (config.maxStopDays > 0 ? "for " + config.maxStopDays + (config.maxStopDays == 1 ? " day" : " days") : "until you cancel it")
                : hours > DAY ? "for " + hours + (hours == 1 ? " hour" : " hours") : durationText(hours, now, start);
        String status = " " + symbol + " is at " + Money.usd(price) + " now, so it has to fall "
                + String.format(java.util.Locale.US, "%.1f%%", StopOrders.percentBelow(price, o.stopPrice)) + " to reach the stop.";
        String waits = start > now ? " It starts watching when the market opens " + MarketHours.describeNewYork(start) + "." : "";
        return TradeResult.ok(StopOrders.capitalized(StopOrders.noun(o)) + " #" + o.id + ": " + StopOrders.describe(o) + ", "
                + duration + "." + status + waits);
    }

    /** Sets a price alert from "200", "$200" or "5%". The caller should make sure a recent price is cached first. */
    public static TradeResult addAlert(ServerPlayer player, String symbol, String when) {
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);
        PriceAlerts.Added added = PriceAlerts.add(TradeService.account(player), symbol, when, BigDecimal.valueOf(quote.get().price()),
                System.currentTimeMillis(), StockConfig.get());
        if (added.result().success()) watch(player);
        return added.result();
    }

    /** Sets up a recurring buy of a dollar amount. {@code schedule} is like "daily", "monday" or "monthly 15". */
    public static TradeResult addRecurring(ServerPlayer player, String symbol, String amount, String schedule) {
        if (PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol)).isEmpty()) {
            return TradeResult.fail("No price found for " + symbol);
        }
        RecurringBuys.Added added = RecurringBuys.add(TradeService.account(player), symbol, amount, schedule,
                System.currentTimeMillis(), StockConfig.get());
        if (added.result().success()) watch(player);
        return added.result();
    }

    private static void watch(ServerPlayer player) {
        AccountStore.get().markChanged(player.getUUID());
        PriceService.get().setOrderSymbols(orderSymbols());
    }

    /** Cancels one of the player's orders, alerts or recurring buys, or all orders when {@code id} is negative. */
    public static TradeResult cancel(ServerPlayer player, int id) {
        Account account = TradeService.account(player);
        if (id < 0) {
            int n = account.orders.size();
            if (n == 0) return TradeResult.fail("You have no open orders");
            account.orders.clear();
            AccountStore.get().markChanged(player.getUUID());
            return TradeResult.ok("Cancelled " + n + (n == 1 ? " order" : " orders"));
        }
        // Alerts and recurring buys share the orders' numbers.
        for (Account.PriceAlert a : account.alerts) {
            if (a.id != id) continue;
            account.alerts.remove(a);
            AccountStore.get().markChanged(player.getUUID());
            return TradeResult.ok("Cancelled alert #" + id + ": " + PriceAlerts.describe(a));
        }
        for (Account.RecurringBuy r : account.recurring) {
            if (r.id != id) continue;
            account.recurring.remove(r);
            AccountStore.get().markChanged(player.getUUID());
            return TradeResult.ok("Cancelled recurring buy #" + id + ": " + RecurringBuys.describe(r));
        }
        Account.Order o = LimitOrders.cancel(account, id);
        if (o == null) return TradeResult.fail("You have no order, alert or recurring buy #" + id);
        AccountStore.get().markChanged(player.getUUID());
        return TradeResult.ok("Cancelled " + StopOrders.noun(o) + " #" + o.id + ": " + LimitOrders.describe(o));
    }

    /** Called every server tick; does its work once a second. */
    public static void tick(MinecraftServer server) {
        if (++ticks % 20 != 0) return;
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return;
        PriceService prices = service.get();
        StockConfig config = StockConfig.get();
        AccountStore store = AccountStore.get();
        long now = System.currentTimeMillis();
        boolean open = prices.status().open();
        boolean canFill = open || config.allowTradingWhenMarketClosed;
        Set<String> symbols = new HashSet<>();

        for (Map.Entry<UUID, Account> e : store.all().entrySet()) {
            Account account = e.getValue();
            UUID id = e.getKey();
            // Splits first, so orders and alerts are compared with prices on the same scale.
            if (config.dividendsAndSplits) applyCorporateActions(server, prices, id, account, now, config);
            checkAlerts(server, prices, id, account, now, open, config);
            if (canFill) buyRecurring(server, prices, id, account, now, open, config);
            addSymbols(account, now, symbols);
            if (account.orders.isEmpty()) continue;
            for (Account.Order o : LimitOrders.expire(account, now)) {
                store.markChanged(id);
                tell(server, id, account, "Your " + StopOrders.noun(o) + " #" + o.id + " ended without "
                        + (o.isStop() ? "selling: " : "filling: ") + LimitOrders.describe(o), false);
            }
            for (Account.Order o : StopOrders.endUnowned(account)) {
                store.markChanged(id);
                tell(server, id, account, "Your " + StopOrders.noun(o) + " #" + o.id + " ended because you don't own any "
                        + o.symbol + " now", false);
            }
            if (canFill) {
                boolean trailed = false;
                for (Account.Order o : List.copyOf(account.orders)) {
                    if (now < o.startsAt) continue; // placed while the market was closed; waits for the open
                    Optional<Quote> q = prices.getQuote(o.symbol);
                    if (q.isEmpty()) continue;
                    // Don't fill on an old price; the symbol is refreshed often because it has an order.
                    if (open && now - q.get().fetchedAt() > config.maxQuoteAgeSeconds * 1000L) continue;
                    if (prices.corporateActions().awaitingSplitPrice(o.symbol, q.get(), now)) continue;
                    BigDecimal price = BigDecimal.valueOf(q.get().price());
                    if (o.isStop()) {
                        trailed |= StopOrders.raiseTrail(o, price);
                        if (!StopOrders.fires(o, price)) continue;
                        // Sells at the price now, which after a gap down can be under the stop.
                        Ledger.Fill fill = LimitOrders.fill(account, o, price, config);
                        store.markChanged(id);
                        if (fill.success()) {
                            TradeService.record(id, account.name, "STOP_SELL", o.symbol, fill.shares(), price, fill.total(), account);
                            tell(server, id, account, StopOrders.firedMessage(o, fill, price), true);
                        } else {
                            tell(server, id, account, StopOrders.capitalized(StopOrders.noun(o)) + " #" + o.id
                                    + " was cancelled: " + fill.result().message(), false);
                        }
                        continue;
                    }
                    if (!LimitOrders.crosses(o, price)) continue;
                    Ledger.Fill fill = LimitOrders.fill(account, o, price, config);
                    store.markChanged(id);
                    if (fill.success()) {
                        TradeService.record(id, account.name, o.buy ? "LIMIT_BUY" : "LIMIT_SELL", o.symbol, fill.shares(), price,
                                fill.total(), account);
                        tell(server, id, account, "Order #" + o.id + " filled. " + fill.result().message(), true);
                    } else {
                        tell(server, id, account, "Order #" + o.id + " was cancelled: " + fill.result().message(), false);
                    }
                }
                // A trailing stop that moved up is saved and shown to the player.
                if (trailed) store.markChanged(id);
            }
        }
        prices.setOrderSymbols(symbols);
        if (ticks % (20 * 60 * WORTH_MINUTES) == 0) recordWorth(prices, now);
    }

    /** How often net worth is noted for the portfolio charts. */
    private static final int WORTH_MINUTES = 5;

    private static void recordWorth(PriceService prices, long now) {
        AccountStore.get().all().forEach((id, account) -> {
            // Right after a split the old price would show a jump that never happened.
            boolean wait = account.positions.keySet().stream().anyMatch(s -> prices.getQuote(s)
                    .map(q -> prices.corporateActions().awaitingSplitPrice(s, q, now)).orElse(false));
            if (!wait) AccountStore.get().recordWorth(id, now, TradeService.netWorth(account));
        });
    }

    private static void applyCorporateActions(MinecraftServer server, PriceService prices, UUID id, Account account, long now,
                                              StockConfig config) {
        List<com.surilexa.stockmarket.market.CorporateAction> actions = prices.corporateActions().actions();
        if (actions.isEmpty()) return;
        int applied = account.appliedActions.size();
        for (CorporateActions.Applied a : CorporateActions.apply(account, actions, now, prices.corporateActions().since(),
                s -> prices.getQuote(s).map(q -> BigDecimal.valueOf(q.price())).orElse(null), config)) {
            boolean split = a.action().isSplit();
            TradeService.record(id, account.name, split ? "SPLIT" : "DIVIDEND", a.action().symbol(), split ? a.sharesNow() : a.shares(),
                    split ? BigDecimal.ZERO : a.action().rate(), a.cash(), account);
            tell(server, id, account, a.message(), true);
        }
        if (account.appliedActions.size() != applied) AccountStore.get().markChanged(id);
    }

    private static void checkAlerts(MinecraftServer server, PriceService prices, UUID id, Account account, long now, boolean open,
                                    StockConfig config) {
        if (account.alerts.isEmpty()) return;
        for (Account.PriceAlert a : List.copyOf(account.alerts)) {
            Optional<Quote> q = prices.getQuote(a.symbol);
            if (q.isEmpty() || (open && now - q.get().fetchedAt() > config.maxQuoteAgeSeconds * 1000L)) continue;
            if (prices.corporateActions().awaitingSplitPrice(a.symbol, q.get(), now) || !PriceAlerts.fires(a, q.get(), open)) continue;
            account.alerts.remove(a);
            AccountStore.get().markChanged(id);
            tell(server, id, account, PriceAlerts.firedMessage(a, q.get()), true);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) {
                player.playSound(net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
            }
        }
    }

    private static void buyRecurring(MinecraftServer server, PriceService prices, UUID id, Account account, long now, boolean open,
                                     StockConfig config) {
        if (account.recurring.isEmpty() || !config.allowRecurringBuys) return;
        for (Account.RecurringBuy r : List.copyOf(account.recurring)) {
            if (now < r.nextAt) continue;
            Optional<Quote> q = prices.getQuote(r.symbol);
            if (q.isEmpty() || (open && now - q.get().fetchedAt() > config.maxQuoteAgeSeconds * 1000L)) continue;
            if (prices.corporateActions().awaitingSplitPrice(r.symbol, q.get(), now)) continue;
            BigDecimal price = BigDecimal.valueOf(q.get().price());
            Ledger.Fill fill = RecurringBuys.run(account, r, price, now, config);
            AccountStore.get().markChanged(id);
            if (fill.success()) {
                TradeService.record(id, account.name, "AUTO_BUY", r.symbol, fill.shares(), price, fill.total(), account);
                tell(server, id, account, "Recurring buy: " + fill.result().message(), true);
            } else {
                tell(server, id, account, "Skipped your recurring buy of " + RecurringBuys.describe(r) + ": " + fill.result().message()
                        + ". Next try " + MarketHours.describeNewYorkDate(r.nextAt), false);
            }
        }
    }

    /** Stocks whose prices have to stay fresh for this account: orders, alerts, and recurring buys that are due soon. */
    private static void addSymbols(Account account, long now, Set<String> symbols) {
        for (Account.Order o : account.orders) symbols.add(o.symbol);
        for (Account.PriceAlert a : account.alerts) symbols.add(a.symbol);
        for (Account.RecurringBuy r : account.recurring) if (r.nextAt - now < 10 * 60_000L) symbols.add(r.symbol);
    }

    /** Messages about orders that filled or ended while the player was offline. */
    public static void deliverNotices(ServerPlayer player) {
        Account account = TradeService.account(player);
        if (account.notices.isEmpty()) return;
        player.sendSystemMessage(Component.literal("While you were away:").withStyle(ChatFormatting.GOLD));
        for (String notice : account.notices) {
            player.sendSystemMessage(Component.literal("  " + notice).withStyle(ChatFormatting.GRAY));
        }
        account.notices.clear();
        AccountStore.get().markChanged(player.getUUID());
    }

    private static boolean tradingAllowed() {
        return marketOpen() || StockConfig.get().allowTradingWhenMarketClosed;
    }

    private static boolean marketOpen() {
        return PriceService.getIfRunning().map(p -> p.status().open()).orElse(false);
    }

    private static Set<String> orderSymbols() {
        Set<String> symbols = new HashSet<>();
        for (Account a : AccountStore.get().all().values()) {
            addSymbols(a, System.currentTimeMillis(), symbols);
        }
        return symbols;
    }

    /** Tells the player now if they're online, otherwise when they next join. */
    private static void tell(MinecraftServer server, UUID id, Account account, String message, boolean good) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null) {
            account.addNotice(message);
            return;
        }
        player.sendSystemMessage(Component.literal(message).withStyle(good ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        if (Services.NETWORK.canSend(player, Payloads.TradeFeedback.TYPE)) {
            Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(good, message));
        }
    }

    /** Every open order's symbol, for tracking prices at startup. */
    public static List<String> allOrderSymbols() {
        return new ArrayList<>(orderSymbols());
    }
}
