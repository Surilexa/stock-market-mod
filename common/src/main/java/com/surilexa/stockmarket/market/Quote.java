package com.surilexa.stockmarket.market;

/** A cached price for one symbol. */
public record Quote(String symbol, double price, double previousClose, double open, double high, double low,
                    long timestamp, long fetchedAt, String source) {
    public double change() {
        return previousClose > 0 ? price - previousClose : 0;
    }

    public double changePercent() {
        return previousClose > 0 ? (price - previousClose) / previousClose * 100.0 : 0;
    }

    public Quote withTrade(double newPrice, long tradeTime, long now, String newSource) {
        return new Quote(symbol, newPrice, previousClose, open, Math.max(high, newPrice),
                low > 0 ? Math.min(low, newPrice) : newPrice, tradeTime, now, newSource);
    }
}
