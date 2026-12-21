package com.surilexa.stockmarket.market;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NewSymbolGuardTest {
    @Test
    void aFloodOfNewTickersRunsOutAndComesBackSlowly() {
        NewSymbolGuard guard = new NewSymbolGuard();
        long now = 1_000_000;
        int allowed = 0;
        for (int i = 0; i < 1000; i++) if (guard.allow("FAKE" + i, now)) allowed++;
        assertEquals(NewSymbolGuard.MOST, allowed);
        assertFalse(guard.allow("REAL", now + 1000));
        assertTrue(guard.allow("REAL", now + 3000));
        assertFalse(guard.allow("NEXT", now + 3000));
    }

    @Test
    void aTickerWithoutAPriceIsLeftAloneForAWhile() {
        NewSymbolGuard guard = new NewSymbolGuard();
        long now = 1_000_000;
        assertTrue(guard.allow("ZZZZ", now));
        guard.notFound("ZZZZ", now);
        assertFalse(guard.allow("ZZZZ", now + 60_000));
        assertTrue(guard.allow("ZZZZ", now + NewSymbolGuard.NOT_FOUND_MS));
        guard.notFound("ZZZZ", now);
        guard.found("ZZZZ");
        assertTrue(guard.allow("ZZZZ", now + 1));
    }
}
