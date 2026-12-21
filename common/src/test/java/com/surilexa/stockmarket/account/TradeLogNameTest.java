package com.surilexa.stockmarket.account;

import org.junit.jupiter.api.Test;

import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TradeLogNameTest {
    @Test
    void aNewLogEachMonth() {
        assertEquals("trades-2026-12.csv", AccountStore.logName("trades", YearMonth.of(2026, 12)));
        assertEquals("season-trades-2027-01.csv", AccountStore.logName("season-trades", YearMonth.of(2027, 1)));
    }
}
