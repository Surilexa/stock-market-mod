package com.surilexa.stockmarket.trade;

/** Outcome of a trade or exchange, with a message for the player. */
public record TradeResult(boolean success, String message) {
    public static TradeResult ok(String message) {
        return new TradeResult(true, message);
    }

    public static TradeResult fail(String message) {
        return new TradeResult(false, message);
    }
}
