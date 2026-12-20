package com.surilexa.stockmarket.network;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A budget for each player's requests. It fills up again over time, so clicking through an app never
 * runs out, but a modified client can't flood the server or other players' chats.
 */
final class RequestLimit {
    private record Budget(double left, long at) {}

    private final double most;
    private final double perSecond;
    private final Map<UUID, Budget> budgets = new HashMap<>();

    RequestLimit(double most, double perSecond) {
        this.most = most;
        this.perSecond = perSecond;
    }

    /** Takes {@code cost} out of the player's budget, or returns false when there isn't enough left. */
    boolean allow(UUID player, double cost, long now) {
        Budget b = budgets.get(player);
        double left = b == null ? most : Math.min(most, b.left + Math.max(0, now - b.at) / 1000.0 * perSecond);
        boolean enough = left >= cost;
        budgets.put(player, new Budget(enough ? left - cost : left, now));
        return enough;
    }

    void clear() {
        budgets.clear();
    }
}
