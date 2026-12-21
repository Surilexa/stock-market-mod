package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;

/**
 * What one account may do: when it can trade, how much it can sell short, and which broker rules it
 * has to follow. A player's main account follows the server config; a season account follows the
 * settings its pod's creator picked.
 */
public record TradingRules(Hours hours, int shortPercent, boolean borrowFees, boolean dayTradeLimit) {
    public enum Hours {
        REGULAR,
        EXTENDED,
        ANYTIME;

        private static final Hours[] ALL = values();

        public static Hours byId(int id) {
            return id >= 0 && id < ALL.length ? ALL[id] : REGULAR;
        }
    }

    public static TradingRules main(StockConfig config) {
        return new TradingRules(config.allowTradingWhenMarketClosed ? Hours.ANYTIME : Hours.REGULAR,
                config.allowShortSelling ? config.maxShortPercent : 0, config.shortBorrowFees, false);
    }

    public boolean allowsShorts() {
        return shortPercent > 0;
    }

    public boolean canTrade(boolean marketOpen, boolean extendedHours) {
        return marketOpen || hours == Hours.ANYTIME || hours == Hours.EXTENDED && extendedHours;
    }

    public long orderStart(long now, boolean marketOpen, boolean extendedHours) {
        return hours == Hours.REGULAR ? MarketHours.sessionStart(now, marketOpen)
                : MarketHours.extendedStart(now, marketOpen || extendedHours);
    }
}
