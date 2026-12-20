package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Fills trades against the server's cached prices, in the account the player is using (their main
 * one or a season's). Must be called on the server thread, which makes every trade atomic with
 * respect to other players.
 */
public final class TradeService {
    private TradeService() {}

    public static TradeResult buy(ServerPlayer player, String symbol, TradeAmount amount) {
        Trader t = Trader.of(player);
        Optional<String> blocked = checkTradable(symbol, t);
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        BigDecimal price = price(symbol);
        Ledger.Fill fill = Ledger.fillBuy(t.account(), symbol, amount, price, StockConfig.get());
        if (fill.success()) opened(t, "BUY", symbol, price, fill);
        return fill.result();
    }

    public static TradeResult sell(ServerPlayer player, String symbol, TradeAmount amount) {
        Trader t = Trader.of(player);
        if (!t.account().positions.containsKey(symbol)) return TradeResult.fail(Ledger.notOwned(t.account(), symbol));
        Optional<String> blocked = checkTradable(symbol, t).or(() -> dayTradeRule(symbol, t));
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        BigDecimal price = price(symbol);
        Ledger.Fill fill = Ledger.fillSell(t.account(), symbol, amount, price, StockConfig.get());
        if (fill.success()) closed(t, "SELL", symbol, price, fill);
        return fill.result();
    }

    /** Sells borrowed shares, to buy back later. See {@link Shorts}. */
    public static TradeResult sellShort(ServerPlayer player, String symbol, TradeAmount amount) {
        Trader t = Trader.of(player);
        TradingRules rules = t.rules();
        if (!rules.allowsShorts()) {
            return TradeResult.fail(t.pod() == null ? "Selling short is turned off on this server" : t.name() + " doesn't allow selling short");
        }
        Optional<String> blocked = checkTradable(symbol, t);
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        PriceService prices = PriceService.get();
        BigDecimal price = price(symbol);
        Ledger.Fill fill = Shorts.open(t.account(), symbol, amount, price, prices.snapshot(), rules,
                rules.borrowFees() ? prices.borrowRate(symbol) : 0, System.currentTimeMillis(), StockConfig.get());
        if (fill.success()) opened(t, "SHORT", symbol, price, fill);
        return fill.result();
    }

    /** Buys back shares the player is short. */
    public static TradeResult cover(ServerPlayer player, String symbol, TradeAmount amount) {
        Trader t = Trader.of(player);
        if (!t.account().shorts.containsKey(symbol)) return TradeResult.fail("You aren't short any " + symbol);
        Optional<String> blocked = checkTradable(symbol, t).or(() -> dayTradeRule(symbol, t));
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        BigDecimal price = price(symbol);
        Ledger.Fill fill = Shorts.cover(t.account(), symbol, amount, price, System.currentTimeMillis(), StockConfig.get());
        if (fill.success()) closed(t, "COVER", symbol, price, fill);
        return fill.result();
    }

    private static BigDecimal price(String symbol) {
        return BigDecimal.valueOf(PriceService.get().getQuote(symbol).orElseThrow().price());
    }

    private static void opened(Trader t, String action, String symbol, BigDecimal price, Ledger.Fill fill) {
        DayTrades.opened(t.account(), symbol, t.rules(), System.currentTimeMillis());
        record(t, action, symbol, fill.shares(), price, fill.total());
        PriceService.get().track(List.of(symbol)); // keep its price updating from now on
    }

    private static void closed(Trader t, String action, String symbol, BigDecimal price, Ledger.Fill fill) {
        DayTrades.closed(t.account(), symbol, t.rules(), System.currentTimeMillis());
        record(t, action, symbol, fill.shares(), price, fill.total());
    }

    private static Optional<String> dayTradeRule(String symbol, Trader t) {
        return Optional.ofNullable(DayTrades.blocked(t.account(), symbol, t.netWorth(), t.rules(), System.currentTimeMillis()));
    }

    // ------------------------------------------------------------------------------ emerald bank

    private static final String MAIN_ONLY = "Emeralds only go in and out of your main account. Switch to it first";

    public static TradeResult depositEmeralds(ServerPlayer player, int count) {
        StockConfig.EmeraldExchange ex = StockConfig.get().emeraldExchange;
        if (!ex.enabled || !ex.allowDeposit) return TradeResult.fail("Emerald deposits are turned off on this server");
        Trader t = Trader.of(player);
        if (t.pod() != null) return TradeResult.fail(MAIN_ONLY);
        int have = countEmeralds(player);
        if (count == Integer.MAX_VALUE) count = have;
        if (count <= 0) return TradeResult.fail("You have no emeralds to deposit");
        if (count > have) return TradeResult.fail("You only have " + have + " emeralds");
        int removed = player.getInventory().clearOrCountMatchingItems(s -> s.is(Items.EMERALD), false, count, player.inventoryMenu.getCraftSlots());
        BigDecimal value = ex.dollarsPerEmerald.multiply(BigDecimal.valueOf(removed));
        Account account = t.account();
        account.cash = Money.cash(account.cash.add(value), RoundingMode.HALF_UP);
        player.inventoryMenu.broadcastChanges();
        record(t, "DEPOSIT", "EMERALD", BigDecimal.valueOf(removed), ex.dollarsPerEmerald, value);
        return TradeResult.ok("Deposited " + removed + " emeralds for " + Money.usd(value) + ". Cash: " + Money.usd(account.cash));
    }

    public static TradeResult withdrawEmeralds(ServerPlayer player, int count) {
        StockConfig.EmeraldExchange ex = StockConfig.get().emeraldExchange;
        if (!ex.enabled || !ex.allowWithdraw) return TradeResult.fail("Emerald withdrawals are turned off on this server");
        Trader t = Trader.of(player);
        if (t.pod() != null) return TradeResult.fail(MAIN_ONLY);
        Account account = t.account();
        // Cash held for limit orders, or needed for shorts, stays in the account.
        BigDecimal free = Shorts.withdrawable(account, Trader.quotes());
        int affordable = free.divide(ex.dollarsPerEmerald, 0, RoundingMode.DOWN).min(BigDecimal.valueOf(64 * 36)).intValue();
        if (count == Integer.MAX_VALUE) count = affordable;
        if (count <= 0) return TradeResult.fail("You need at least " + Money.usd(ex.dollarsPerEmerald) + " to withdraw an emerald" + heldNote(account, free));
        if (count > affordable) {
            return TradeResult.fail(count + " emeralds cost " + Money.usd(ex.dollarsPerEmerald.multiply(BigDecimal.valueOf(count)))
                    + ", you have " + Money.usd(free) + " free" + heldNote(account, free));
        }
        BigDecimal cost = ex.dollarsPerEmerald.multiply(BigDecimal.valueOf(count));
        account.cash = Money.cash(account.cash.subtract(cost), RoundingMode.HALF_UP);
        int left = count;
        while (left > 0) {
            int n = Math.min(left, Items.EMERALD.getDefaultMaxStackSize());
            ItemStack stack = new ItemStack(Items.EMERALD, n);
            if (!player.getInventory().add(stack) && !stack.isEmpty()) {
                player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
            }
            left -= n;
        }
        player.inventoryMenu.broadcastChanges();
        record(t, "WITHDRAW", "EMERALD", BigDecimal.valueOf(count), ex.dollarsPerEmerald, cost);
        return TradeResult.ok("Withdrew " + count + " emeralds for " + Money.usd(cost) + ". Cash: " + Money.usd(account.cash));
    }

    /** Why less than all the cash can leave the account, or "". */
    public static String heldNote(Account account, BigDecimal free) {
        if (free.compareTo(account.cash) >= 0) return "";
        boolean orders = account.heldCash().signum() > 0;
        boolean shorts = !account.shorts.isEmpty();
        return " (the rest is " + (shorts && orders ? "held for your limit orders and shorts" : shorts ? "needed for your shorts"
                : "held for your limit orders") + ")";
    }

    public static int countEmeralds(ServerPlayer player) {
        return player.getInventory().clearOrCountMatchingItems(s -> s.is(Items.EMERALD), true, -1, player.inventoryMenu.getCraftSlots());
    }

    // ----------------------------------------------------------------------------------- helpers

    static String seasonOver(Trader t) {
        return t.name() + " is over. The results are being worked out";
    }

    /** Returns why this account can't trade {@code symbol} right now, or empty if it can. */
    public static Optional<String> checkTradable(String symbol, Trader t) {
        StockConfig config = StockConfig.get();
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return Optional.of("The market isn't running");
        long now = System.currentTimeMillis();
        if (t.over(now)) return Optional.of(seasonOver(t));
        Optional<Quote> quote = service.get().getQuote(symbol);
        if (quote.isEmpty()) {
            return Optional.of("No price for " + symbol + " yet. Try /stock quote " + symbol + " first");
        }
        MarketStatus status = service.get().status();
        if (!t.rules().canTrade(status.open(), status.extended())) {
            boolean extended = t.rules().hours() == TradingRules.Hours.EXTENDED;
            return Optional.of((extended ? "Trading is closed until 4 AM New York time on a weekday" : "The market is closed")
                    + ". Last price for " + symbol + ": " + Money.usd(quote.get().price()));
        }
        if (status.open()) {
            long age = (now - quote.get().fetchedAt()) / 1000;
            if (age > config.maxQuoteAgeSeconds) {
                return Optional.of("The price for " + symbol + " is " + age + "s old; waiting for a fresh one");
            }
        }
        if (service.get().corporateActions().awaitingSplitPrice(symbol, quote.get(), now)) {
            return Optional.of(symbol + " just split. Waiting for its first price since then");
        }
        return Optional.empty();
    }

    /** Actions that cost the account money. */
    private static final Set<String> SPENDS = Set.of("BUY", "LIMIT_BUY", "AUTO_BUY", "COVER", "FORCED_COVER", "WITHDRAW");

    /**
     * Adds a trade to the account's activity list and the trade log, and marks the portfolio for
     * sending. Works for offline players too (limit orders fill while they're away).
     *
     * @param action BUY, SELL, SHORT, COVER, LIMIT_BUY, LIMIT_SELL, STOP_SELL, AUTO_BUY, FORCED_COVER,
     *               FORCED_SELL, DIVIDEND, SPLIT, DEPOSIT or WITHDRAW. For a dividend {@code price} is
     *               dollars per share; for a split {@code shares} is the new share count.
     */
    public static void record(Trader t, String action, String symbol, BigDecimal shares, BigDecimal price, BigDecimal total) {
        boolean emeralds = "EMERALD".equals(symbol);
        boolean owed = shares.signum() < 0;
        String count = Money.shares(shares.abs());
        String detail = emeralds ? shares.toPlainString() + " emeralds"
                : action.equals("SPLIT") ? symbol + (owed ? ": now short " : ": now ") + count + " shares"
                : action.equals("DIVIDEND") ? symbol + " on " + count + (owed ? " shares short" : " shares")
                : count + " " + symbol + " @ " + Money.usd(price);
        String words = action.replace('_', ' ');
        add(t, action, words.charAt(0) + words.substring(1).toLowerCase(java.util.Locale.ROOT), detail, symbol, shares, price, total,
                SPENDS.contains(action) ? total.negate() : total);
    }

    /** Adds something other than a trade to the activity list and the log, like a borrow fee or a pod's reward. */
    public static void recordCash(Trader t, String action, String label, String detail, BigDecimal signed) {
        add(t, action, label, detail, detail, BigDecimal.ZERO, BigDecimal.ZERO, signed.abs(), signed);
    }

    private static void add(Trader t, String action, String label, String detail, String what, BigDecimal shares, BigDecimal price,
                            BigDecimal total, BigDecimal signed) {
        Account account = t.account();
        account.addHistory(new Account.HistoryEntry(System.currentTimeMillis(), label, detail, signed.toPlainString()));
        t.changed();
        String line = String.join(",", Instant.now().toString(), account.name, t.player().toString(), action, what.replace(',', ' '),
                shares.toPlainString(), price.toPlainString(), total.toPlainString(), account.cash.toPlainString());
        if (t.pod() == null) AccountStore.get().logTrade(line);
        else AccountStore.get().logSeasonTrade(t.pod().name().replace(',', ' ') + "," + line);
    }
}
