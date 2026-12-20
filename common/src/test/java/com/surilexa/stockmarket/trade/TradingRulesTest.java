package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.trade.TradingRules.Hours;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradingRulesTest {
    private static TradingRules rules(Hours hours) {
        return new TradingRules(hours, 100, true, false);
    }

    private static long newYork(String time) {
        return LocalDateTime.parse(time).atZone(MarketHours.NEW_YORK).toInstant().toEpochMilli();
    }

    @Test
    void hoursDecideWhenAnAccountTrades() {
        assertTrue(rules(Hours.REGULAR).canTrade(true, false));
        assertFalse(rules(Hours.REGULAR).canTrade(false, true));
        assertTrue(rules(Hours.EXTENDED).canTrade(true, false));
        assertTrue(rules(Hours.EXTENDED).canTrade(false, true));
        assertFalse(rules(Hours.EXTENDED).canTrade(false, false));
        assertTrue(rules(Hours.ANYTIME).canTrade(false, false));
    }

    @Test
    void ordersStartWithTheAccountsTradingDay() {
        long night = newYork("2026-12-16T02:00"); // a Wednesday
        assertEquals(newYork("2026-12-16T09:30"), rules(Hours.REGULAR).orderStart(night, false, false));
        assertEquals(newYork("2026-12-16T04:00"), rules(Hours.EXTENDED).orderStart(night, false, false));

        long morning = newYork("2026-12-16T07:00");
        assertEquals(newYork("2026-12-16T09:30"), rules(Hours.REGULAR).orderStart(morning, false, true));
        assertEquals(morning, rules(Hours.EXTENDED).orderStart(morning, false, true));

        long noon = newYork("2026-12-16T12:00");
        assertEquals(noon, rules(Hours.REGULAR).orderStart(noon, true, false));
        assertEquals(noon, rules(Hours.EXTENDED).orderStart(noon, true, false));

        long friday = newYork("2026-12-18T21:00");
        assertEquals(newYork("2026-12-21T09:30"), rules(Hours.REGULAR).orderStart(friday, false, false));
        assertEquals(newYork("2026-12-21T04:00"), rules(Hours.EXTENDED).orderStart(friday, false, false));
    }

    @Test
    void mainAccountsFollowTheServer() {
        StockConfig config = new StockConfig();
        assertEquals(new TradingRules(Hours.REGULAR, 100, true, false), TradingRules.main(config));
        config.allowShortSelling = false;
        config.allowTradingWhenMarketClosed = true;
        TradingRules rules = TradingRules.main(config);
        assertFalse(rules.allowsShorts());
        assertEquals(Hours.ANYTIME, rules.hours());
    }
}
