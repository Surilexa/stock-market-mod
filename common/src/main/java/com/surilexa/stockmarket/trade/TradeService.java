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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Fills trades against the server's cached prices. Must be called on the server thread, which
 * makes every trade atomic with respect to other players.
 */
public final class TradeService {
    private TradeService() {}

    public static TradeResult buy(ServerPlayer player, String symbol, TradeAmount amount) {
        Optional<String> blocked = checkTradable(symbol);
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        BigDecimal price = BigDecimal.valueOf(PriceService.get().getQuote(symbol).orElseThrow().price());
        Account account = account(player);
        Ledger.Fill fill = Ledger.fillBuy(account, symbol, amount, price, StockConfig.get());
        if (fill.success()) {
            changed(player, "BUY", symbol, fill.shares(), price, fill.total(), account);
            PriceService.get().track(java.util.List.of(symbol)); // keep its price updating while it's owned
        }
        return fill.result();
    }

    public static TradeResult sell(ServerPlayer player, String symbol, TradeAmount amount) {
        Account account = account(player);
        Account.Position pos = account.positions.get(symbol);
        if (pos == null || pos.shares.signum() <= 0) {
            return TradeResult.fail("You don't own any " + symbol);
        }
        Optional<String> blocked = checkTradable(symbol);
        if (blocked.isPresent()) return TradeResult.fail(blocked.get());
        BigDecimal price = BigDecimal.valueOf(PriceService.get().getQuote(symbol).orElseThrow().price());
        Ledger.Fill fill = Ledger.fillSell(account, symbol, amount, price, StockConfig.get());
        if (fill.success()) changed(player, "SELL", symbol, fill.shares(), price, fill.total(), account);
        return fill.result();
    }

    // ------------------------------------------------------------------------------ emerald bank

    public static TradeResult depositEmeralds(ServerPlayer player, int count) {
        StockConfig.EmeraldExchange ex = StockConfig.get().emeraldExchange;
        if (!ex.enabled || !ex.allowDeposit) return TradeResult.fail("Emerald deposits are turned off on this server");
        int have = countEmeralds(player);
        if (count == Integer.MAX_VALUE) count = have;
        if (count <= 0) return TradeResult.fail("You have no emeralds to deposit");
        if (count > have) return TradeResult.fail("You only have " + have + " emeralds");
        int removed = player.getInventory().clearOrCountMatchingItems(s -> s.is(Items.EMERALD), false, count, player.inventoryMenu.getCraftSlots());
        BigDecimal value = ex.dollarsPerEmerald.multiply(BigDecimal.valueOf(removed));
        Account account = account(player);
        account.cash = Money.cash(account.cash.add(value), RoundingMode.HALF_UP);
        player.inventoryMenu.broadcastChanges();
        changed(player, "DEPOSIT", "EMERALD", BigDecimal.valueOf(removed), ex.dollarsPerEmerald, value, account);
        return TradeResult.ok("Deposited " + removed + " emeralds for " + Money.usd(value) + ". Cash: " + Money.usd(account.cash));
    }

    public static TradeResult withdrawEmeralds(ServerPlayer player, int count) {
        StockConfig.EmeraldExchange ex = StockConfig.get().emeraldExchange;
        if (!ex.enabled || !ex.allowWithdraw) return TradeResult.fail("Emerald withdrawals are turned off on this server");
        Account account = account(player);
        // Cash held for limit orders stays in the account.
        int affordable = account.availableCash().divide(ex.dollarsPerEmerald, 0, RoundingMode.DOWN).min(BigDecimal.valueOf(64 * 36)).intValue();
        if (count == Integer.MAX_VALUE) count = affordable;
        if (count <= 0) return TradeResult.fail("You need at least " + Money.usd(ex.dollarsPerEmerald) + " to withdraw an emerald");
        if (count > affordable) {
            return TradeResult.fail(count + " emeralds cost " + Money.usd(ex.dollarsPerEmerald.multiply(BigDecimal.valueOf(count)))
                    + ", you have " + Money.usd(account.availableCash())
                    + (account.heldCash().signum() > 0 ? " free (the rest is held for limit orders)" : ""));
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
        changed(player, "WITHDRAW", "EMERALD", BigDecimal.valueOf(count), ex.dollarsPerEmerald, cost, account);
        return TradeResult.ok("Withdrew " + count + " emeralds for " + Money.usd(cost) + ". Cash: " + Money.usd(account.cash));
    }

    public static int countEmeralds(ServerPlayer player) {
        return player.getInventory().clearOrCountMatchingItems(s -> s.is(Items.EMERALD), true, -1, player.inventoryMenu.getCraftSlots());
    }

    // ----------------------------------------------------------------------------------- helpers

    public static Account account(ServerPlayer player) {
        return AccountStore.get().getOrCreate(player.getUUID(), player.getPlainTextName());
    }

    /** Cash plus every position at its current cached price. */
    public static BigDecimal netWorth(Account account) {
        Map<String, Quote> quotes = PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of());
        BigDecimal total = account.cash;
        for (Map.Entry<String, Account.Position> e : account.positions.entrySet()) {
            Quote q = quotes.get(e.getKey());
            BigDecimal value = q != null ? e.getValue().shares.multiply(BigDecimal.valueOf(q.price())) : e.getValue().costBasis;
            total = total.add(value);
        }
        return Money.cash(total, RoundingMode.HALF_UP);
    }

    /** Returns why {@code symbol} can't be traded right now, or empty if it can. */
    public static Optional<String> checkTradable(String symbol) {
        StockConfig config = StockConfig.get();
        Optional<PriceService> service = PriceService.getIfRunning();
        if (service.isEmpty()) return Optional.of("The market isn't running");
        Optional<Quote> quote = service.get().getQuote(symbol);
        if (quote.isEmpty()) {
            return Optional.of("No price for " + symbol + " yet. Try /stock quote " + symbol + " first");
        }
        MarketStatus status = service.get().status();
        if (!status.open()) {
            if (!config.allowTradingWhenMarketClosed) {
                return Optional.of("The market is closed. Last price for " + symbol + ": " + Money.usd(quote.get().price()));
            }
        } else {
            long age = (System.currentTimeMillis() - quote.get().fetchedAt()) / 1000;
            if (age > config.maxQuoteAgeSeconds) {
                return Optional.of("The price for " + symbol + " is " + age + "s old; waiting for a fresh one");
            }
        }
        if (service.get().corporateActions().awaitingSplitPrice(symbol, quote.get(), System.currentTimeMillis())) {
            return Optional.of(symbol + " just split. Waiting for its first price since then");
        }
        return Optional.empty();
    }

    private static void changed(ServerPlayer player, String action, String symbol, BigDecimal shares, BigDecimal price,
                                BigDecimal total, Account account) {
        record(player.getUUID(), player.getPlainTextName(), action, symbol, shares, price, total, account);
    }

    /**
     * Adds a trade to the player's activity list and the trade log, and marks their portfolio for
     * sending. Works for offline players too (limit orders fill while they're away).
     *
     * @param action BUY, SELL, LIMIT_BUY, LIMIT_SELL, STOP_SELL, AUTO_BUY, DIVIDEND, SPLIT, DEPOSIT or
     *               WITHDRAW. For a dividend {@code price} is dollars per share; for a split
     *               {@code shares} is the new share count.
     */
    public static void record(UUID id, String name, String action, String symbol, BigDecimal shares, BigDecimal price,
                              BigDecimal total, Account account) {
        AccountStore store = AccountStore.get();
        store.markChanged(id);
        boolean emeralds = "EMERALD".equals(symbol);
        String detail = emeralds ? shares.toPlainString() + " emeralds"
                : action.equals("SPLIT") ? symbol + ": now " + Money.shares(shares) + " shares"
                : action.equals("DIVIDEND") ? symbol + " on " + Money.shares(shares) + " shares"
                : Money.shares(shares) + " " + symbol + " @ " + Money.usd(price);
        boolean spent = action.endsWith("BUY") || action.equals("WITHDRAW");
        BigDecimal signed = spent ? total.negate() : total;
        String words = action.replace('_', ' ');
        String label = words.charAt(0) + words.substring(1).toLowerCase(java.util.Locale.ROOT);
        account.addHistory(new Account.HistoryEntry(System.currentTimeMillis(), label, detail, signed.toPlainString()));
        store.logTrade(String.join(",", Instant.now().toString(), name, id.toString(), action, symbol,
                shares.toPlainString(), price.toPlainString(), total.toPlainString(), account.cash.toPlainString()));
    }
}
