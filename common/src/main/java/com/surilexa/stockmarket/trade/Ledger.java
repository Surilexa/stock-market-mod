package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Order bookkeeping on an {@link Account}: pure math with no Minecraft or network access, so it
 * can be unit tested. {@link TradeService} adds price lookup, market-hours checks and logging.
 */
public final class Ledger {
    private Ledger() {}

    /** A completed (or refused) order. {@code total} is cash paid for a buy, or received for a sell. */
    public record Fill(TradeResult result, BigDecimal shares, BigDecimal total) {
        static Fill fail(String message) {
            return new Fill(TradeResult.fail(message), BigDecimal.ZERO, BigDecimal.ZERO);
        }

        public boolean success() {
            return result.success();
        }
    }

    /**
     * Applies a buy to {@code account} at {@code price}. Pure bookkeeping, no game state. Cash held
     * for open limit orders can't be spent.
     */
    public static Fill fillBuy(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config) {
        return fillBuy(account, symbol, amount, price, config, account.availableCash());
    }

    /** {@link #fillBuy} with the cash it may use given: a filling limit order may use what it held. */
    static Fill fillBuy(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config,
                        BigDecimal available) {
        Account.ShortPosition owed = account.shorts.get(symbol);
        if (owed != null) {
            return Fill.fail("You're short " + Money.shares(owed.shares) + " " + symbol + ". Cover them (buy them back) before buying shares to keep");
        }
        BigDecimal fee = config.commissionPerTrade;
        BigDecimal spendable = available.subtract(fee);
        BigDecimal shares = switch (amount.kind()) {
            case SHARES -> amount.value();
            case DOLLARS -> amount.value().min(spendable).max(BigDecimal.ZERO).divide(price, Money.SHARE_SCALE, RoundingMode.DOWN);
            case ALL -> spendable.signum() > 0 ? spendable.divide(price, Money.SHARE_SCALE, RoundingMode.DOWN) : BigDecimal.ZERO;
        };
        shares = roundShares(shares, config);
        if (amount.kind() == TradeAmount.Kind.SHARES && shares.compareTo(amount.value()) != 0) {
            return Fill.fail(config.allowFractionalShares ? "Shares can have at most " + Money.SHARE_SCALE + " decimal places"
                    : "Only whole shares can be traded on this server");
        }
        if (shares.signum() <= 0) {
            return Fill.fail(config.allowFractionalShares
                    ? "That isn't enough to buy any " + symbol
                    : "That isn't enough for one whole share of " + symbol + " at " + Money.usd(price));
        }
        // Round cost up so fractional trades can't be used to mint pennies.
        BigDecimal cost = Money.cash(shares.multiply(price), RoundingMode.CEILING);
        BigDecimal total = cost.add(fee);
        if (total.compareTo(available) > 0) {
            BigDecimal held = account.heldCash();
            return Fill.fail("Not enough cash: " + Money.shares(shares) + " " + symbol + " costs " + Money.usd(total)
                    + ", you have " + Money.usd(available)
                    + (held.signum() > 0 ? " free (" + Money.usd(held) + " is held for your limit orders)" : ""));
        }
        CorporateActions.mark(account, symbol, System.currentTimeMillis());
        account.cash = account.cash.subtract(total);
        Account.Position pos = account.positions.computeIfAbsent(symbol, k -> new Account.Position());
        pos.shares = pos.shares.add(shares);
        pos.costBasis = pos.costBasis.add(cost);
        return new Fill(TradeResult.ok("Bought " + Money.shares(shares) + " " + symbol + " at " + Money.usd(price)
                + " for " + Money.usd(total) + feeNote(fee) + ". Cash: " + Money.usd(account.cash)), shares, total);
    }

    /**
     * Applies a sell to {@code account} at {@code price}. Pure bookkeeping, no game state. Shares
     * held for open limit sell orders and stops can't be sold.
     */
    public static Fill fillSell(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config) {
        return fillSell(account, symbol, amount, price, config, account.availableShares(symbol));
    }

    /** {@link #fillSell} with the shares it may sell given: a filling order (limit or stop) may sell what it held. */
    static Fill fillSell(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config,
                         BigDecimal free) {
        Account.Position pos = account.positions.get(symbol);
        if (pos == null || pos.shares.signum() <= 0) {
            return Fill.fail(notOwned(account, symbol));
        }
        free = free.min(pos.shares);
        if (free.signum() <= 0) {
            return Fill.fail("Your " + symbol + " shares are held by open orders (stops or limit sells). Cancel one to sell them now");
        }
        BigDecimal shares = switch (amount.kind()) {
            case SHARES -> amount.value();
            case DOLLARS -> amount.value().divide(price, Money.SHARE_SCALE, RoundingMode.UP);
            case ALL -> free;
        };
        if (amount.kind() != TradeAmount.Kind.ALL) {
            BigDecimal rounded = roundShares(shares, config);
            if (amount.kind() == TradeAmount.Kind.SHARES && rounded.compareTo(shares) != 0) {
                return Fill.fail(config.allowFractionalShares ? "Shares can have at most " + Money.SHARE_SCALE + " decimal places"
                        : "Only whole shares can be traded on this server");
            }
            shares = amount.kind() == TradeAmount.Kind.DOLLARS && !config.allowFractionalShares
                    ? shares.setScale(0, RoundingMode.UP) : rounded;
        }
        shares = shares.min(free);
        if (shares.signum() <= 0) {
            return Fill.fail("That's less than one share of " + symbol);
        }
        BigDecimal proceeds = Money.cash(shares.multiply(price), RoundingMode.FLOOR);
        BigDecimal fee = config.commissionPerTrade;
        BigDecimal net = proceeds.subtract(fee);
        if (net.add(account.cash).signum() < 0) {
            return Fill.fail("The " + Money.usd(fee) + " fee is more than this sale and your cash combined");
        }
        CorporateActions.mark(account, symbol, System.currentTimeMillis());
        // Average-cost accounting: remove the sold fraction of the cost basis.
        BigDecimal basisSold = pos.shares.compareTo(shares) == 0 ? pos.costBasis
                : Money.cash(pos.costBasis.multiply(shares).divide(pos.shares, 10, RoundingMode.HALF_UP), RoundingMode.HALF_UP);
        BigDecimal profit = net.subtract(basisSold);
        pos.shares = pos.shares.subtract(shares);
        pos.costBasis = pos.costBasis.subtract(basisSold).max(BigDecimal.ZERO);
        if (pos.shares.signum() <= 0) account.positions.remove(symbol);
        account.cash = account.cash.add(net);
        account.realizedProfit = account.realizedProfit.add(profit);
        return new Fill(TradeResult.ok("Sold " + Money.shares(shares) + " " + symbol + " at " + Money.usd(price) + " for "
                + Money.usd(net) + feeNote(fee) + " (" + Money.signedUsd(profit) + "). Cash: " + Money.usd(account.cash)), shares, net);
    }

    /** "You don't own any AAPL", with a hint for someone who is short it. */
    static String notOwned(Account account, String symbol) {
        Account.ShortPosition owed = account.shorts.get(symbol);
        return "You don't own any " + symbol + (owed == null ? "" : ". You're short " + Money.shares(owed.shares)
                + "; cover them to close it");
    }

    static BigDecimal roundShares(BigDecimal shares, StockConfig config) {
        return config.allowFractionalShares ? shares.setScale(Money.SHARE_SCALE, RoundingMode.DOWN)
                : shares.setScale(0, RoundingMode.DOWN);
    }

    static String feeNote(BigDecimal fee) {
        return fee.signum() > 0 ? " (incl. " + Money.usd(fee) + " fee)" : "";
    }
}
