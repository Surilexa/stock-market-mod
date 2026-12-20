package com.surilexa.stockmarket.account;

import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * What an account is worth at the latest prices. A stock with no price yet counts at what was paid
 * for it, or what it was sold short for.
 *
 * @param stocks        value of the shares owned
 * @param stockCost     what was paid for them
 * @param shortProceeds dollars set aside from selling short
 * @param shortValue    what it would cost to buy back every share owed
 */
public record Valuation(BigDecimal cash, BigDecimal stocks, BigDecimal stockCost, BigDecimal shortProceeds, BigDecimal shortValue) {
    public static Valuation of(Account account, Map<String, Quote> quotes) {
        BigDecimal stocks = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        for (Map.Entry<String, Account.Position> e : account.positions.entrySet()) {
            Account.Position pos = e.getValue();
            Quote q = quotes.get(e.getKey());
            stocks = stocks.add(q != null && q.price() > 0 ? pos.shares.multiply(BigDecimal.valueOf(q.price())) : pos.costBasis);
            cost = cost.add(pos.costBasis);
        }
        BigDecimal proceeds = BigDecimal.ZERO;
        BigDecimal owed = BigDecimal.ZERO;
        for (Map.Entry<String, Account.ShortPosition> e : account.shorts.entrySet()) {
            Account.ShortPosition s = e.getValue();
            Quote q = quotes.get(e.getKey());
            owed = owed.add(q != null && q.price() > 0 ? s.shares.multiply(BigDecimal.valueOf(q.price())) : s.proceeds);
            proceeds = proceeds.add(s.proceeds);
        }
        return new Valuation(account.cash, stocks, cost, proceeds, owed);
    }

    /** Cash, plus stocks, plus what closing every short would leave (or cost). */
    public BigDecimal netWorth() {
        return cash.add(stocks).add(shortProceeds).subtract(shortValue).setScale(2, RoundingMode.HALF_UP);
    }

    /** Gain or loss on everything still open, owned and short. */
    public BigDecimal unrealized() {
        return stocks.subtract(stockCost).add(shortProceeds).subtract(shortValue);
    }
}
