package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;

/**
 * What one account may do: when it can trade, how much it can sell short, and which broker rules it
 * has to follow. A player's main account follows the server config; a season account follows the
 * settings its pod's creator picked.
 *
 * @param shortPercent  most an account can be short, in percent of its net worth; 0 turns shorts off
 * @param borrowFees    whether borrowed shares cost a yearly fee, charged every night
 * @param dayTradeLimit whether accounts under $25,000 can only make 3 day trades in 5 business days
 */
public record TradingRules(Hours hours, int shortPercent, boolean borrowFees, boolean dayTradeLimit) {
    /** When an account can trade. The order is part of saved pods and packets, so only add to the end. */
    public enum Hours {
        /** 9:30 AM to 4 PM New York time, while the market is open. */
        REGULAR,
        /** Regular hours plus pre-market (from 4 AM) and after-hours (until 8 PM). */
        EXTENDED,
        /** Any time, at the last price while the market is closed. */
        ANYTIME;

        private static final Hours[] ALL = values();

        public static Hours byId(int id) {
            return id >= 0 && id < ALL.length ? ALL[id] : REGULAR;
        }
    }

    /** The rules of players' main accounts. */
    public static TradingRules main(StockConfig config) {
        return new TradingRules(config.allowTradingWhenMarketClosed ? Hours.ANYTIME : Hours.REGULAR,
                config.allowShortSelling ? config.maxShortPercent : 0, config.shortBorrowFees, false);
    }

    public boolean allowsShorts() {
        return shortPercent > 0;
    }

    /**
     * Whether the account can trade right now.
     *
     * @param marketOpen    the regular session is on
     * @param extendedHours pre-market or after-hours trading is on
     */
    public boolean canTrade(boolean marketOpen, boolean extendedHours) {
        return marketOpen || hours == Hours.ANYTIME || hours == Hours.EXTENDED && extendedHours;
    }

    /**
     * When an order placed now starts looking for its price: right away during trading hours,
     * otherwise when they next begin (9:30 AM New York time, or 4 AM with extended hours).
     */
    public long orderStart(long now, boolean marketOpen, boolean extendedHours) {
        return hours == Hours.REGULAR ? MarketHours.sessionStart(now, marketOpen)
                : MarketHours.extendedStart(now, marketOpen || extendedHours);
    }
}
