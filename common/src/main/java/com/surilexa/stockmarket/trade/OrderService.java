package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.account.Valuation;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.CorporateAction;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.pod.Pod;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Places, cancels and fills limit orders and stops. Server thread only. Once a second it checks
 * every open order against the latest price while its account can trade: it fills limit orders whose
 * price was reached, moves trailing stops up after new highs, and sells stops whose price was
 * reached. It also ends orders that ran out of time and stops on stocks the player no longer owns.
 * Players who are offline hear about it when they join. It also pays dividends, applies stock
 * splits, makes recurring buys, checks price alerts, and looks after shorts: borrow fees, warnings
 * and automatic buybacks. Season accounts get the same treatment as main ones, by their own rules.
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
     * {@link TradingRules#orderStart}): {@code hours} after the start, or the close of the day it
     * starts.
     */
    public static long expiryFor(int hours, long start) {
        return LimitOrders.expiryFor(hours <= DAY ? 0 : hours, start);
    }

    /** "until today's close (4 PM New York time)", "for 72 hours", or "for 24 hours, starting when the market opens Mon 9:30 AM New York time". */
    static String durationText(int hours, long now, long start, TradingRules rules) {
        if (hours > DAY) {
            String text = "for " + hours + (hours == 1 ? " hour" : " hours");
            return start > now ? text + ", starting when " + opens(start, rules) : text;
        }
        long close = MarketHours.nextClose(start);
        boolean today = close - now < 24 * 3_600_000L && MarketHours.today().equals(MarketHours.dateOf(close));
        return (today ? "until today's close" : "until the next close") + " (4 PM New York time)";
    }

    /** "the market opens Mon 9:30 AM New York time", or when pre-market trading starts for accounts that can use it. */
    private static String opens(long start, TradingRules rules) {
        return (rules.hours() == TradingRules.Hours.REGULAR ? "the market opens " : "pre-market trading starts ")
                + MarketHours.describeNewYork(start);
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
        try {
            amount = TradeAmount.parse(amountText);
        } catch (IllegalArgumentException e) {
            return TradeResult.fail(e.getMessage());
        }
        BigDecimal limit = Money.parse(limitText);
        if (limit == null) return TradeResult.fail("Enter a limit price, like 180 or 180.50");
        if (hours < DAY || hours > config.maxOrderHours) {
            return TradeResult.fail("Orders can stay open for 1 to " + config.maxOrderHours + " hours, or until today's close");
        }
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);

        Trader t = Trader.of(player);
        long now = System.currentTimeMillis();
        if (t.over(now)) return TradeResult.fail(TradeService.seasonOver(t));
        // Placed while the market is closed, the order starts at the next open (Monday morning on a
        // weekend), and its hours count from then.
        MarketStatus market = PriceService.get().status();
        long start = t.rules().orderStart(now, market.open(), market.extended());
        LimitOrders.Placed placed = LimitOrders.place(t.account(), symbol, buy, amount, limit, now, start, expiryFor(hours, start), config);
        if (!placed.success()) return placed.result();
        Account.Order o = placed.order();
        watch(t);

        BigDecimal price = BigDecimal.valueOf(quote.get().price());
        String status;
        if (LimitOrders.crosses(o, price)) {
            boolean soon = start <= now && t.rules().canTrade(market.open(), market.extended());
            status = " " + symbol + " is at " + Money.usd(price) + " now, so it fills " + (soon ? "in a moment." : "when trading starts.");
        } else {
            status = " " + symbol + " is at " + Money.usd(price) + " now.";
        }
        String held = o.buy ? " Holding " + Money.usd(o.heldCash) + " of your cash." : "";
        return TradeResult.ok("Order #" + o.id + ": " + LimitOrders.describe(o) + ", " + durationText(hours, now, start, t.rules()) + "."
                + status + held);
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
        try {
            amount = TradeAmount.parse(amountText);
        } catch (IllegalArgumentException e) {
            return TradeResult.fail(e.getMessage());
        }
        BigDecimal value = Money.parse(stopText.replace("%", ""));
        if (value == null) {
            return TradeResult.fail(trailing ? "Enter how far under the high to sell, like 10 for 10%" : "Enter a stop price, like 165 or 165.50");
        }
        if (hours < UNTIL_CANCELLED || hours > config.maxOrderHours) {
            return TradeResult.fail("Stops can last until you cancel them, until today's close, or 1 to " + config.maxOrderHours + " hours");
        }
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);

        Trader t = Trader.of(player);
        long now = System.currentTimeMillis();
        if (t.over(now)) return TradeResult.fail(TradeService.seasonOver(t));
        // Placed while the market is closed, the stop starts watching at the next open.
        MarketStatus market = PriceService.get().status();
        long start = t.rules().orderStart(now, market.open(), market.extended());
        long from = Math.max(now, start);
        long expiresAt = hours == UNTIL_CANCELLED
                ? (config.maxStopDays > 0 ? from + config.maxStopDays * 24 * 3_600_000L : StopOrders.NO_END)
                : expiryFor(hours, start);
        BigDecimal price = BigDecimal.valueOf(quote.get().price());
        LimitOrders.Placed placed = trailing
                ? StopOrders.placeTrailing(t.account(), symbol, amount, value, price, now, start, expiresAt, config)
                : StopOrders.place(t.account(), symbol, amount, value, price, now, start, expiresAt, config);
        if (!placed.success()) return placed.result();
        Account.Order o = placed.order();
        watch(t);

        String duration = hours == UNTIL_CANCELLED
                ? (config.maxStopDays > 0 ? "for " + config.maxStopDays + (config.maxStopDays == 1 ? " day" : " days") : "until you cancel it")
                : hours > DAY ? "for " + hours + (hours == 1 ? " hour" : " hours") : durationText(hours, now, start, t.rules());
        String status = " " + symbol + " is at " + Money.usd(price) + " now, so it has to fall "
                + String.format(java.util.Locale.US, "%.1f%%", StopOrders.percentBelow(price, o.stopPrice)) + " to reach the stop.";
        String waits = start > now ? " It starts watching when " + opens(start, t.rules()) + "." : "";
        return TradeResult.ok(StopOrders.capitalized(StopOrders.noun(o)) + " #" + o.id + ": " + StopOrders.describe(o) + ", "
                + duration + "." + status + waits);
    }

    /** Sets a price alert from "200", "$200" or "5%". The caller should make sure a recent price is cached first. */
    public static TradeResult addAlert(ServerPlayer player, String symbol, String when) {
        Optional<Quote> quote = PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol));
        if (quote.isEmpty()) return TradeResult.fail("No price found for " + symbol);
        Trader t = Trader.of(player);
        PriceAlerts.Added added = PriceAlerts.add(t.account(), symbol, when, BigDecimal.valueOf(quote.get().price()),
                System.currentTimeMillis(), StockConfig.get());
        if (added.result().success()) watch(t);
        return added.result();
    }

    /** Sets up a recurring buy of a dollar amount. {@code schedule} is like "daily", "monday" or "monthly 15". */
    public static TradeResult addRecurring(ServerPlayer player, String symbol, String amount, String schedule) {
        if (PriceService.getIfRunning().flatMap(p -> p.getQuote(symbol)).isEmpty()) {
            return TradeResult.fail("No price found for " + symbol);
        }
        Trader t = Trader.of(player);
        RecurringBuys.Added added = RecurringBuys.add(t.account(), symbol, amount, schedule, System.currentTimeMillis(), StockConfig.get());
        if (added.result().success()) watch(t);
        return added.result();
    }

    /** Saves the account and keeps the prices it now needs fresh. */
    private static void watch(Trader t) {
        t.changed();
        PriceService.get().setOrderSymbols(orderSymbols());
    }

    /** Cancels one of the player's orders, alerts or recurring buys, or all orders when {@code id} is negative. */
    public static TradeResult cancel(ServerPlayer player, int id) {
        Trader t = Trader.of(player);
        Account account = t.account();
        if (id < 0) {
            int n = account.orders.size();
            if (n == 0) return TradeResult.fail("You have no open orders");
            account.orders.clear();
            t.changed();
            return TradeResult.ok("Cancelled " + n + (n == 1 ? " order" : " orders"));
        }
        // Alerts and recurring buys share the orders' numbers.
        for (Account.PriceAlert a : account.alerts) {
            if (a.id != id) continue;
            account.alerts.remove(a);
            t.changed();
            return TradeResult.ok("Cancelled alert #" + id + ": " + PriceAlerts.describe(a));
        }
        for (Account.RecurringBuy r : account.recurring) {
            if (r.id != id) continue;
            account.recurring.remove(r);
            t.changed();
            return TradeResult.ok("Cancelled recurring buy #" + id + ": " + RecurringBuys.describe(r));
        }
        Account.Order o = LimitOrders.cancel(account, id);
        if (o == null) return TradeResult.fail("You have no order, alert or recurring buy #" + id);
        t.changed();
        return TradeResult.ok("Cancelled " + StopOrders.noun(o) + " #" + o.id + ": " + LimitOrders.describe(o));
    }

    // ------------------------------------------------------------------------------ once a second

    /** Everything the checks of one round share. */
    private record Round(MinecraftServer server, PriceService prices, Map<String, Quote> quotes, MarketStatus market,
                         StockConfig config, long now) {
        /** The price to trade {@code symbol} at, or null while it's too old or from before a split. */
        BigDecimal price(String symbol) {
            Quote q = quote(symbol);
            return q == null ? null : BigDecimal.valueOf(q.price());
        }

        Quote quote(String symbol) {
            Quote q = quotes.get(symbol);
            if (q == null || market.open() && now - q.fetchedAt() > config.maxQuoteAgeSeconds * 1000L) return null;
            return awaitingSplit(symbol) ? null : q;
        }

        boolean awaitingSplit(String symbol) {
            Quote q = quotes.get(symbol);
            return q != null && prices.corporateActions().awaitingSplitPrice(symbol, q, now);
        }

        /** Right after a split, net worth at the old price would show a jump that never happened. */
        boolean awaitingSplit(Account account) {
            return account.positions.keySet().stream().anyMatch(this::awaitingSplit)
                    || account.shorts.keySet().stream().anyMatch(this::awaitingSplit);
        }

        boolean canTrade(Trader t) {
            return t.rules().canTrade(market.open(), market.extended());
        }

        void tell(Trader t, String message, boolean good) {
            Notices.tell(server, t.player(), t.label() + message, good);
        }
    }

    /** Called every server tick; does its work once a second. */
    public static void tick(MinecraftServer server) {
        if (++ticks % 20 != 0) return;
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return;
        PriceService prices = service.get();
        long now = System.currentTimeMillis();
        Round round = new Round(server, prices, prices.snapshot(), prices.status(), StockConfig.get(), now);
        boolean worth = ticks % (20 * 60 * WORTH_MINUTES) == 0;
        Set<String> symbols = new HashSet<>();
        for (Trader t : Trader.all(now)) {
            // Splits first, so orders and alerts are compared with prices on the same scale.
            if (round.config.dividendsAndSplits) applyCorporateActions(round, t);
            if (!t.account().shorts.isEmpty()) watchShorts(round, t);
            checkAlerts(round, t);
            if (round.canTrade(t)) buyRecurring(round, t);
            addSymbols(t.account(), now, symbols);
            if (!t.account().orders.isEmpty()) checkOrders(round, t);
            if (worth) recordWorth(round, t);
        }
        prices.setOrderSymbols(symbols);
        prices.setExtendedTrading(AccountStore.get().pods().all().stream()
                .anyMatch(p -> p.state == Pod.State.RUNNING && p.settings.hours() != TradingRules.Hours.REGULAR));
    }

    private static void checkOrders(Round round, Trader t) {
        Account account = t.account();
        for (Account.Order o : LimitOrders.expire(account, round.now)) {
            t.changed();
            round.tell(t, "Your " + StopOrders.noun(o) + " #" + o.id + " ended without " + (o.isStop() ? "selling: " : "filling: ")
                    + LimitOrders.describe(o), false);
        }
        for (Account.Order o : StopOrders.endUnowned(account)) {
            t.changed();
            round.tell(t, "Your " + StopOrders.noun(o) + " #" + o.id + " ended because you don't own any " + o.symbol + " now", false);
        }
        if (!round.canTrade(t)) return;
        for (Account.Order o : List.copyOf(account.orders)) {
            if (round.now < o.startsAt) continue; // placed while the market was closed; waits for the open
            // Never fills on an old price; the symbol is refreshed often because it has an order.
            BigDecimal price = round.price(o.symbol);
            if (price == null) continue;
            // A trailing stop that moved up is saved and shown to the player.
            if (o.isStop() && StopOrders.raiseTrail(o, price)) t.changed();
            if (o.isStop() ? !StopOrders.fires(o, price) : !LimitOrders.crosses(o, price)) continue;
            if (!o.buy && waitsForDayTradeRule(round, t, o)) continue;
            // A stop sells at the price now, which after a gap down can be under the stop.
            Ledger.Fill fill = LimitOrders.fill(account, o, price, round.config);
            t.changed();
            String name = StopOrders.capitalized(StopOrders.noun(o)) + " #" + o.id;
            if (!fill.success()) {
                round.tell(t, name + " was cancelled: " + fill.result().message(), false);
                continue;
            }
            if (o.buy) DayTrades.opened(account, o.symbol, t.rules(), round.now);
            else DayTrades.closed(account, o.symbol, t.rules(), round.now);
            TradeService.record(t, o.isStop() ? "STOP_SELL" : o.buy ? "LIMIT_BUY" : "LIMIT_SELL", o.symbol, fill.shares(), price, fill.total());
            round.tell(t, o.isStop() ? StopOrders.firedMessage(o, fill, price) : name + " filled. " + fill.result().message(), true);
        }
    }

    /** Puts off a sale that would break the day trade rule to the next trading day, and says so. */
    private static boolean waitsForDayTradeRule(Round round, Trader t, Account.Order o) {
        String why = DayTrades.blocked(t.account(), o.symbol, t.netWorth(round.quotes), t.rules(), round.now);
        if (why == null) return false;
        o.startsAt = t.rules().orderStart(round.now, false, false);
        t.changed();
        round.tell(t, "Your " + StopOrders.noun(o) + " #" + o.id + " couldn't sell. " + why + ". It tries again when "
                + opens(o.startsAt, t.rules()), false);
        return true;
    }

    /** How often net worth is noted for the portfolio charts. */
    private static final int WORTH_MINUTES = 5;

    private static void recordWorth(Round round, Trader t) {
        if (!round.awaitingSplit(t.account())) recordWorth(t, round.now, t.netWorth(round.quotes));
    }

    /** Notes an account's net worth now, for its portfolio chart. */
    public static void recordWorth(Trader t, long now, BigDecimal netWorth) {
        if (t.pod() == null) {
            AccountStore.get().recordWorth(t.player(), now, netWorth);
        } else if (t.pod().members.get(t.player()).worth.record(now, netWorth.doubleValue())) {
            AccountStore.get().markPodsChanged();
        }
    }

    private static void applyCorporateActions(Round round, Trader t) {
        List<CorporateAction> actions = round.prices.corporateActions().actions();
        if (actions.isEmpty()) return;
        Account account = t.account();
        int applied = account.appliedActions.size();
        for (CorporateActions.Applied a : CorporateActions.apply(account, actions, round.now, round.prices.corporateActions().since(),
                s -> round.quotes.containsKey(s) ? BigDecimal.valueOf(round.quotes.get(s).price()) : null, round.config)) {
            boolean split = a.action().isSplit();
            TradeService.record(t, split ? "SPLIT" : "DIVIDEND", a.action().symbol(), split ? a.sharesNow() : a.shares(),
                    split ? BigDecimal.ZERO : a.action().rate(), a.cash());
            round.tell(t, a.message(), a.cash().signum() >= 0);
        }
        if (account.appliedActions.size() != applied) t.changed();
    }

    private static void checkAlerts(Round round, Trader t) {
        if (t.account().alerts.isEmpty()) return;
        for (Account.PriceAlert a : List.copyOf(t.account().alerts)) {
            Quote q = round.quote(a.symbol);
            if (q == null || !PriceAlerts.fires(a, q, round.market.open())) continue;
            t.account().alerts.remove(a);
            t.changed();
            round.tell(t, PriceAlerts.firedMessage(a, q), true);
            ServerPlayer player = round.server.getPlayerList().getPlayer(t.player());
            if (player != null) {
                player.playSound(net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
            }
        }
    }

    private static void buyRecurring(Round round, Trader t) {
        Account account = t.account();
        if (account.recurring.isEmpty() || !round.config.allowRecurringBuys) return;
        for (Account.RecurringBuy r : List.copyOf(account.recurring)) {
            if (round.now < r.nextAt) continue;
            BigDecimal price = round.price(r.symbol);
            if (price == null) continue;
            Ledger.Fill fill = RecurringBuys.run(account, r, price, round.now, round.config);
            t.changed();
            if (fill.success()) {
                DayTrades.opened(account, r.symbol, t.rules(), round.now);
                TradeService.record(t, "AUTO_BUY", r.symbol, fill.shares(), price, fill.total());
                round.tell(t, "Recurring buy: " + fill.result().message(), true);
            } else {
                round.tell(t, "Skipped your recurring buy of " + RecurringBuys.describe(r) + ": " + fill.result().message()
                        + ". Next try " + MarketHours.describeNewYorkDate(r.nextAt), false);
            }
        }
    }

    // ------------------------------------------------------------------------------------- shorts

    /** Charges borrow fees for each night, and warns about shorts the account can barely carry or buys them back. */
    private static void watchShorts(Round round, Trader t) {
        chargeBorrowFees(round, t);
        Account account = t.account();
        for (String symbol : account.shorts.keySet()) if (round.quote(symbol) == null) return;
        if (round.awaitingSplit(account)) return;
        Valuation v = Valuation.of(account, round.quotes);
        Shorts.Health health = Shorts.health(v);
        if (health == Shorts.Health.CALL && round.canTrade(t)) {
            buyBack(round, t, v);
        } else if (health != Shorts.Health.SAFE && !account.marginWarned) {
            account.marginWarned = true;
            t.changed();
            round.tell(t, "Your shorts are getting risky: your net worth of " + Money.usd(v.netWorth()) + " is " + percent(v) + " of the "
                    + Money.usd(v.shortValue()) + " you're short. Under " + Shorts.CALL_PERCENT
                    + "%, shares are bought back for you. Cover some to stay safe", false);
        } else if (account.marginWarned && Shorts.percent(v) >= Shorts.SAFE_PERCENT) {
            account.marginWarned = false; // warn again if it comes back
            t.changed();
        }
    }

    private static String percent(Valuation v) {
        return Math.round(Shorts.percent(v)) + "%";
    }

    private static void buyBack(Round round, Trader t, Valuation before) {
        List<String> done = new ArrayList<>();
        for (Shorts.ForcedTrade f : Shorts.buyBack(t.account(), round.quotes, round.now, round.config)) {
            TradeService.record(t, f.cover() ? "FORCED_COVER" : "FORCED_SELL", f.symbol(), f.fill().shares(), f.price(), f.fill().total());
            done.add((f.cover() ? "bought back " : "sold ") + Money.shares(f.fill().shares()) + " " + f.symbol() + " at " + Money.usd(f.price()));
        }
        if (done.isEmpty()) return;
        t.account().marginWarned = false;
        t.changed();
        round.tell(t, "Automatic buyback: your net worth fell to " + percent(before) + " of what you were short, so the market "
                + String.join(", ", done) + ". Net worth: " + Money.usd(t.netWorth(round.quotes)), false);
    }

    private static void chargeBorrowFees(Round round, Trader t) {
        String today = MarketHours.dateOf(round.now);
        BigDecimal total = BigDecimal.ZERO;
        List<String> charged = new ArrayList<>();
        for (Map.Entry<String, Account.ShortPosition> e : t.account().shorts.entrySet()) {
            Account.ShortPosition s = e.getValue();
            if (today.equals(s.feesThrough)) continue;
            Quote q = round.quotes.get(e.getKey());
            if (q == null || round.awaitingSplit(e.getKey())) continue; // charged later, for every night since
            if (t.rules().borrowFees()) {
                BigDecimal fee = Shorts.chargeFees(t.account(), e.getKey(), BigDecimal.valueOf(q.price()), round.now);
                if (fee.signum() > 0) charged.add(e.getKey());
                total = total.add(fee);
                s.rate = round.prices.borrowRate(e.getKey());
            } else {
                s.rate = 0;
            }
            s.feesThrough = today;
            t.changed();
        }
        if (total.signum() > 0) {
            TradeService.recordCash(t, "BORROW_FEE", "Borrow fee", String.join(", ", charged), total.negate());
        }
    }

    // ------------------------------------------------------------------------------------- symbols

    /** Stocks whose prices have to stay fresh for this account: shorts, orders, alerts, and recurring buys that are due soon. */
    private static void addSymbols(Account account, long now, Set<String> symbols) {
        symbols.addAll(account.shorts.keySet());
        for (Account.Order o : account.orders) symbols.add(o.symbol);
        for (Account.PriceAlert a : account.alerts) symbols.add(a.symbol);
        for (Account.RecurringBuy r : account.recurring) if (r.nextAt - now < 10 * 60_000L) symbols.add(r.symbol);
    }

    private static Set<String> orderSymbols() {
        long now = System.currentTimeMillis();
        Set<String> symbols = new HashSet<>();
        for (Trader t : Trader.all(now)) addSymbols(t.account(), now, symbols);
        return symbols;
    }

    /** Every stock an account owns, is short or waits for, to start following their prices when the server starts. */
    public static Set<String> allSymbols() {
        Set<String> symbols = new java.util.LinkedHashSet<>();
        for (Trader t : Trader.all(System.currentTimeMillis())) {
            Account a = t.account();
            symbols.addAll(a.positions.keySet());
            symbols.addAll(a.shorts.keySet());
            a.orders.forEach(o -> symbols.add(o.symbol));
            a.alerts.forEach(o -> symbols.add(o.symbol));
            a.recurring.forEach(o -> symbols.add(o.symbol));
        }
        return symbols;
    }
}
