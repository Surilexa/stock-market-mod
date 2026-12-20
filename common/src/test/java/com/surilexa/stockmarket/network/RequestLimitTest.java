package com.surilexa.stockmarket.network;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestLimitTest {
    private static final UUID ANA = new UUID(0, 1);
    private static final UUID BEN = new UUID(0, 2);

    @Test
    void refillsOverTimeUpToTheMost() {
        RequestLimit limit = new RequestLimit(10, 2);
        for (int i = 0; i < 5; i++) assertTrue(limit.allow(ANA, 2, 1000));
        assertFalse(limit.allow(ANA, 1, 1000), "used up");
        assertTrue(limit.allow(BEN, 10, 1000), "everyone has their own");
        assertFalse(limit.allow(ANA, 2, 1900));
        assertTrue(limit.allow(ANA, 2, 2000), "asking too early doesn't cost anything");
        assertFalse(limit.allow(ANA, 11, 9_000_000), "never more than the most");
        assertTrue(limit.allow(ANA, 10, 9_000_000));
        assertFalse(limit.allow(ANA, 1, 5_000_000), "a clock that goes back gives nothing");
    }
}
