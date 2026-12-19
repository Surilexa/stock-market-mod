package com.surilexa.stockmarket.account;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One player's cash and stock positions. Mutated only on the server thread. */
public final class Account {
    public String name = "";
    public BigDecimal cash = BigDecimal.ZERO;
    public Map<String, Position> positions = new TreeMap<>();
    /** Profit or loss locked in by selling, in dollars. */
    public BigDecimal realizedProfit = BigDecimal.ZERO;
    public long createdAt = System.currentTimeMillis();
    /** Most recent trades and exchanges, newest first, capped at {@link #HISTORY_LIMIT}. */
    public List<HistoryEntry> history = new ArrayList<>();
    /** Open orders (limit orders and stops), oldest first. */
    public List<Order> orders = new ArrayList<>();
    public int nextOrderId = 1;
    /** Messages for the player about orders that filled or expired while they were offline. */
    public List<String> notices = new ArrayList<>();

    public static final int HISTORY_LIMIT = 50;
    public static final int NOTICE_LIMIT = 20;

    /**
     * One line of the Bank tab's activity list.
     *
     * @param amount signed dollar change to cash, e.g. "-674.38"
     */
    public record HistoryEntry(long time, String action, String detail, String amount) {}

    public void addHistory(HistoryEntry entry) {
        history.add(0, entry);
        while (history.size() > HISTORY_LIMIT) history.remove(history.size() - 1);
    }

    public void addNotice(String message) {
        notices.add(message);
        while (notices.size() > NOTICE_LIMIT) notices.remove(0);
    }

    public static final class Position {
        public BigDecimal shares = BigDecimal.ZERO;
        /** Total dollars paid for the shares still held (average cost basis). */
        public BigDecimal costBasis = BigDecimal.ZERO;

        public BigDecimal averageCost() {
            return shares.signum() == 0 ? BigDecimal.ZERO
                    : costBasis.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }
    }

    /** What an order does when its price is reached. */
    public enum OrderType {
        /** Buy at or below a limit price, or sell at or above one. */
        LIMIT,
        /** A stop-loss: sell once the price falls to a stop price. */
        STOP,
        /** A stop that follows the price up, staying a set percent under the highest price seen. */
        TRAILING_STOP
    }

    /**
     * An order waiting for its price: a limit order, or a stop that sells shares the player owns if
     * the price falls. A buy holds the most it could cost so the cash can't be spent twice; a sell
     * (limit or stop) holds the shares it would sell.
     */
    public static final class Order {
        public int id;
        /** Limit order, stop-loss or trailing stop. Orders saved by older versions are all limit orders. */
        public OrderType type = OrderType.LIMIT;
        public String symbol = "";
        /** True for a limit buy. Stops always sell. */
        public boolean buy;
        /** What to trade, as a trade amount: shares ("10") or dollars ("$500"). Stops always use shares. */
        public String amount = "";
        /** Buy at this price or lower, or sell at this price or higher. 0 for stops. */
        public BigDecimal limit = BigDecimal.ZERO;
        /**
         * A stop's trigger: once the price is at or below this, it sells at the market price. A
         * trailing stop's rises with the price and never falls. Null for limit orders.
         */
        public BigDecimal stopPrice;
        /** How far under its highest price a trailing stop stays, in percent: 10 means 10%. */
        public BigDecimal trailPercent;
        /** The highest price a trailing stop has seen while it was active. */
        public BigDecimal highWater;
        public long placedAt;
        /**
         * When the order starts: when it was placed, or the next market open for one placed while
         * the market was closed. It can't fill before this, and its hours count from here. 0 in
         * orders saved by older versions, which started right away.
         */
        public long startsAt;
        /** When the order ends if it hasn't filled. {@link Long#MAX_VALUE} for a stop that lasts until cancelled. */
        public long expiresAt;
        /** Cash set aside for a buy: the most it can cost, plus any fee. */
        public BigDecimal heldCash = BigDecimal.ZERO;
        /** Shares set aside for a sell. */
        public BigDecimal heldShares = BigDecimal.ZERO;

        public boolean isStop() {
            return type == OrderType.STOP || type == OrderType.TRAILING_STOP;
        }

        /** Fills in what older saves lack. False for an order that can't be used, which is dropped on load. */
        boolean repair() {
            if (symbol == null || amount == null) return false;
            if (type == null) type = OrderType.LIMIT;
            if (heldCash == null) heldCash = BigDecimal.ZERO;
            if (heldShares == null) heldShares = BigDecimal.ZERO;
            if (type == OrderType.LIMIT) return limit != null && limit.signum() > 0;
            if (limit == null) limit = BigDecimal.ZERO;
            if (buy || stopPrice == null || stopPrice.signum() <= 0) return false;
            try {
                if (new BigDecimal(amount).signum() <= 0) return false; // stops sell a number of shares
            } catch (NumberFormatException e) {
                return false;
            }
            if (type == OrderType.TRAILING_STOP) {
                if (trailPercent == null || trailPercent.signum() <= 0) return false;
                if (highWater == null || highWater.compareTo(stopPrice) < 0) highWater = stopPrice;
            }
            return true;
        }
    }

    /** Cash set aside for open buy orders. */
    public BigDecimal heldCash() {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (o.buy) total = total.add(o.heldCash);
        }
        return total;
    }

    /** Shares of {@code symbol} set aside for open sell orders and stops. */
    public BigDecimal heldShares(String symbol) {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (!o.buy && o.symbol.equals(symbol)) total = total.add(o.heldShares);
        }
        return total;
    }

    /** Cash that isn't set aside for orders. */
    public BigDecimal availableCash() {
        return cash.subtract(heldCash()).max(BigDecimal.ZERO);
    }

    /** Shares of {@code symbol} owned and not set aside for sell orders or stops. */
    public BigDecimal availableShares(String symbol) {
        Position pos = positions.get(symbol);
        if (pos == null) return BigDecimal.ZERO;
        return pos.shares.subtract(heldShares(symbol)).max(BigDecimal.ZERO);
    }

    void sanitize() {
        if (name == null) name = "";
        if (cash == null) cash = BigDecimal.ZERO;
        if (realizedProfit == null) realizedProfit = BigDecimal.ZERO;
        if (positions == null) positions = new TreeMap<>();
        history = history == null ? new ArrayList<>() : new ArrayList<>(history);
        history.removeIf(java.util.Objects::isNull);
        positions = new TreeMap<>(positions);
        positions.values().removeIf(p -> p == null || p.shares == null || p.shares.signum() <= 0);
        positions.values().forEach(p -> {
            if (p.costBasis == null) p.costBasis = BigDecimal.ZERO;
        });
        orders = orders == null ? new ArrayList<>() : new ArrayList<>(orders);
        orders.removeIf(o -> o == null || !o.repair());
        for (Order o : orders) nextOrderId = Math.max(nextOrderId, o.id + 1);
        if (nextOrderId < 1) nextOrderId = 1;
        notices = notices == null ? new ArrayList<>() : new ArrayList<>(notices);
        notices.removeIf(java.util.Objects::isNull);
    }
}
