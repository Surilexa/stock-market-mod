package com.surilexa.stockmarket.market;

/**
 * What borrowing a stock's shares costs a year, in percent, for players who sell it short. No free
 * data source publishes real borrow fees, so these are made up to behave like real ones: stocks that
 * are easy to borrow cost next to nothing, and hard-to-borrow ones cost more the smaller the company
 * is (or, when its size isn't known, the cheaper the stock is).
 */
public final class BorrowRates {
    public enum Status { EASY, HARD, UNKNOWN }

    public static final double EASY_RATE = 0.3;
    private static final double BIG_COMPANY = 2e9;
    private static final double NORMAL_PRICE = 10;

    private BorrowRates() {}

    public static double yearlyPercent(Status status, double price, double marketCap) {
        if (easy(status, price, marketCap)) return EASY_RATE;
        if (marketCap > 0) {
            return marketCap >= 10e9 ? 3 : marketCap >= 2e9 ? 8 : marketCap >= 300e6 ? 25 : marketCap >= 50e6 ? 60 : 120;
        }
        return price >= 50 ? 5 : price >= 10 ? 12 : price >= 5 ? 25 : price >= 1 ? 60 : 120;
    }

    public static boolean easy(Status status, double price, double marketCap) {
        return switch (status) {
            case EASY -> true;
            case HARD -> false;
            case UNKNOWN -> marketCap > 0 ? marketCap >= BIG_COMPANY : price >= NORMAL_PRICE;
        };
    }
}
