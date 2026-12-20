package com.surilexa.stockmarket.trade;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class MoneyTest {
    @Test
    void readsPlainNumbers() {
        assertEquals(new BigDecimal("180"), Money.parse("180"));
        assertEquals(new BigDecimal("1250.50"), Money.parse(" $1,250.50 "));
        assertEquals(new BigDecimal("0.5"), Money.parse(".5"));
        assertEquals(new BigDecimal("-3"), Money.parse("-3"));
    }

    @Test
    void refusesEverythingElse() {
        for (String typed : List.of("", " ", "$", ".", "abc", "1.2.3", "5%", "0x10", "1e5", "1E-5", "NaN", "Infinity", "1 2", "9".repeat(19))) {
            assertNull(Money.parse(typed), typed);
        }
        assertNull(Money.parse(null));
    }

    /** Rounding 1e-50000000 takes over 20 seconds, so one player could have frozen the whole server by typing it. */
    @Test
    void hugeExponentsCantFreezeTheServer() {
        for (String typed : List.of("1e-50000000", "1e999999999", "$1e-50000000", "$1e999999999")) {
            assertTimeoutPreemptively(Duration.ofSeconds(1),
                    () -> assertThrows(IllegalArgumentException.class, () -> TradeAmount.parse(typed)), typed);
        }
    }
}
