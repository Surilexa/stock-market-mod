package com.surilexa.stockmarket.account;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountTest {
    private static Account.Order order(int id, Account.OrderType type) {
        Account.Order o = new Account.Order();
        o.id = id;
        o.type = type;
        o.symbol = "AAPL";
        o.amount = "10";
        return o;
    }

    @Test
    void ordersFromOlderSavesLoadAsLimitOrders() {
        Account a = new Account();
        Account.Order old = order(3, null); // saved before order types existed
        old.limit = new BigDecimal("150.00");
        old.heldCash = null;
        a.orders.add(old);
        a.sanitize();
        assertEquals(1, a.orders.size());
        assertEquals(Account.OrderType.LIMIT, old.type);
        assertEquals(BigDecimal.ZERO, old.heldCash);
        assertEquals(4, a.nextOrderId);
    }

    @Test
    void stopsLoadWithoutALimitPrice() {
        Account a = new Account();
        Account.Order stop = order(1, Account.OrderType.STOP);
        stop.stopPrice = new BigDecimal("165.00");
        stop.limit = null;
        Account.Order trailing = order(2, Account.OrderType.TRAILING_STOP);
        trailing.stopPrice = new BigDecimal("90.00");
        trailing.trailPercent = new BigDecimal("10.00");
        a.orders.add(stop);
        a.orders.add(trailing);
        a.sanitize();
        assertEquals(2, a.orders.size(), "stops have no limit price and must not be dropped");
        assertEquals(BigDecimal.ZERO, stop.limit);
        assertEquals(trailing.stopPrice, trailing.highWater, "a missing high starts at the stop");
    }

    @Test
    void unusableOrdersAreDropped() {
        Account a = new Account();
        a.orders.add(order(1, Account.OrderType.LIMIT)); // no limit price
        a.orders.add(order(2, Account.OrderType.STOP)); // no stop price
        Account.Order noTrail = order(3, Account.OrderType.TRAILING_STOP);
        noTrail.stopPrice = new BigDecimal("90");
        a.orders.add(noTrail);
        Account.Order dollars = order(4, Account.OrderType.STOP);
        dollars.stopPrice = new BigDecimal("90");
        dollars.amount = "$500"; // stops sell shares
        a.orders.add(dollars);
        Account.Order buyStop = order(5, Account.OrderType.STOP);
        buyStop.stopPrice = new BigDecimal("90");
        buyStop.buy = true;
        a.orders.add(buyStop);
        a.orders.add(null);
        a.sanitize();
        assertTrue(a.orders.isEmpty());
    }
}
