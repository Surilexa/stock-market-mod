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

    /** Applies a buy to {@code account} at {@code price}. Pure bookkeeping, no game state. */
    public static Fill fillBuy(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config) {
        BigDecimal fee = config.commissionPerTrade;
        BigDecimal spendable = account.cash.subtract(fee);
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
        if (total.compareTo(account.cash) > 0) {
            return Fill.fail("Not enough cash: " + Money.shares(shares) + " " + symbol + " costs " + Money.usd(total)
                    + ", you have " + Money.usd(account.cash));
        }
        account.cash = account.cash.subtract(total);
        Account.Position pos = account.positions.computeIfAbsent(symbol, k -> new Account.Position());
        pos.shares = pos.shares.add(shares);
        pos.costBasis = pos.costBasis.add(cost);
        return new Fill(TradeResult.ok("Bought " + Money.shares(shares) + " " + symbol + " at " + Money.usd(price)
                + " for " + Money.usd(total) + feeNote(fee) + ". Cash: " + Money.usd(account.cash)), shares, total);
    }

    /** Applies a sell to {@code account} at {@code price}. Pure bookkeeping, no game state. */
    public static Fill fillSell(Account account, String symbol, TradeAmount amount, BigDecimal price, StockConfig config) {
        Account.Position pos = account.positions.get(symbol);
        if (pos == null || pos.shares.signum() <= 0) {
            return Fill.fail("You don't own any " + symbol);
        }
        BigDecimal shares = switch (amount.kind()) {
            case SHARES -> amount.value();
            case DOLLARS -> amount.value().divide(price, Money.SHARE_SCALE, RoundingMode.UP);
            case ALL -> pos.shares;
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
        shares = shares.min(pos.shares);
        if (shares.signum() <= 0) {
            return Fill.fail("That's less than one share of " + symbol);
        }
        BigDecimal proceeds = Money.cash(shares.multiply(price), RoundingMode.FLOOR);
        BigDecimal fee = config.commissionPerTrade;
        BigDecimal net = proceeds.subtract(fee);
        if (net.add(account.cash).signum() < 0) {
            return Fill.fail("The " + Money.usd(fee) + " fee is more than this sale and your cash combined");
        }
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

    static BigDecimal roundShares(BigDecimal shares, StockConfig config) {
        return config.allowFractionalShares ? shares.setScale(Money.SHARE_SCALE, RoundingMode.DOWN)
                : shares.setScale(0, RoundingMode.DOWN);
    }

    static String feeNote(BigDecimal fee) {
        return fee.signum() > 0 ? " (incl. " + Money.usd(fee) + " fee)" : "";
    }
}
