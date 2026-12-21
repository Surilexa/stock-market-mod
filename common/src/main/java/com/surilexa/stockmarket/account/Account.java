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
    public BigDecimal realizedProfit = BigDecimal.ZERO;
    public long createdAt = System.currentTimeMillis();
    public List<HistoryEntry> history = new ArrayList<>();
    public List<Order> orders = new ArrayList<>();
    public int nextOrderId = 1;
    public List<String> notices = new ArrayList<>();
    public List<PriceAlert> alerts = new ArrayList<>();
    public List<RecurringBuy> recurring = new ArrayList<>();
    public BigDecimal dividends = BigDecimal.ZERO;
    public Map<String, TreeMap<String, BigDecimal>> shareMarks = new TreeMap<>();
    public Map<String, String> appliedActions = new TreeMap<>();
    public Map<String, ShortPosition> shorts = new TreeMap<>();
    public BigDecimal borrowFees = BigDecimal.ZERO;
    public boolean marginWarned;
    public List<String> dayTrades = new ArrayList<>();
    public Map<String, String> openedOn = new TreeMap<>();

    public static final int HISTORY_LIMIT = 50;
    public static final int NOTICE_LIMIT = 20;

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
        public BigDecimal costBasis = BigDecimal.ZERO;

        public BigDecimal averageCost() {
            return shares.signum() == 0 ? BigDecimal.ZERO
                    : costBasis.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }
    }

    public static final class ShortPosition {
        public BigDecimal shares = BigDecimal.ZERO;
        public BigDecimal proceeds = BigDecimal.ZERO;
        public double rate;
        public String feesThrough;
        public BigDecimal feeCarry = BigDecimal.ZERO;
        public BigDecimal fees = BigDecimal.ZERO;

        public BigDecimal averagePrice() {
            return shares.signum() == 0 ? BigDecimal.ZERO : proceeds.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }

        boolean repair() {
            if (shares == null || shares.signum() <= 0) return false;
            if (proceeds == null) proceeds = BigDecimal.ZERO;
            if (feeCarry == null) feeCarry = BigDecimal.ZERO;
            if (fees == null) fees = BigDecimal.ZERO;
            if (!(rate >= 0)) rate = 0;
            if (feesThrough != null && !feesThrough.matches("\\d{4}-\\d{2}-\\d{2}")) feesThrough = null;
            return true;
        }
    }

    public static final class PriceAlert {
        public int id;
        public String symbol = "";
        public BigDecimal price;
        public boolean above;
        public BigDecimal percent;
        public long createdAt;

        boolean usable() {
            return symbol != null && !symbol.isEmpty()
                    && (percent != null ? percent.signum() > 0 : price != null && price.signum() > 0);
        }
    }

    public static final class RecurringBuy {
        public int id;
        public String symbol = "";
        public BigDecimal dollars = BigDecimal.ZERO;
        public String schedule = "";
        public long nextAt;

        boolean usable() {
            return symbol != null && !symbol.isEmpty() && dollars != null && dollars.signum() > 0 && schedule != null
                    && schedule.matches("daily|mon|tue|wed|thu|fri|month-([1-9]|1[0-9]|2[0-8])");
        }
    }

    public enum OrderType {
        LIMIT,
        STOP,
        TRAILING_STOP
    }

    public static final class Order {
        public int id;
        public OrderType type = OrderType.LIMIT;
        public String symbol = "";
        public boolean buy;
        public String amount = "";
        public BigDecimal limit = BigDecimal.ZERO;
        public BigDecimal stopPrice;
        public BigDecimal trailPercent;
        public BigDecimal highWater;
        public long placedAt;
        public long startsAt;
        public long expiresAt;
        public BigDecimal heldCash = BigDecimal.ZERO;
        public BigDecimal heldShares = BigDecimal.ZERO;

        public boolean isStop() {
            return type == OrderType.STOP || type == OrderType.TRAILING_STOP;
        }

        boolean repair() {
            if (symbol == null || amount == null) return false;
            if (type == null) type = OrderType.LIMIT;
            if (heldCash == null) heldCash = BigDecimal.ZERO;
            if (heldShares == null) heldShares = BigDecimal.ZERO;
            if (type == OrderType.LIMIT) return limit != null && limit.signum() > 0;
            if (limit == null) limit = BigDecimal.ZERO;
            if (buy || stopPrice == null || stopPrice.signum() <= 0) return false;
            try {
                if (new BigDecimal(amount).signum() <= 0) return false;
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

    public BigDecimal heldCash() {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (o.buy) total = total.add(o.heldCash);
        }
        return total;
    }

    public BigDecimal heldShares(String symbol) {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (!o.buy && o.symbol.equals(symbol)) total = total.add(o.heldShares);
        }
        return total;
    }

    public BigDecimal availableCash() {
        return cash.subtract(heldCash()).max(BigDecimal.ZERO);
    }

    public BigDecimal availableShares(String symbol) {
        Position pos = positions.get(symbol);
        if (pos == null) return BigDecimal.ZERO;
        return pos.shares.subtract(heldShares(symbol)).max(BigDecimal.ZERO);
    }

    public void sanitize() {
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
        alerts = alerts == null ? new ArrayList<>() : new ArrayList<>(alerts);
        alerts.removeIf(a -> a == null || !a.usable());
        for (PriceAlert a : alerts) nextOrderId = Math.max(nextOrderId, a.id + 1);
        recurring = recurring == null ? new ArrayList<>() : new ArrayList<>(recurring);
        recurring.removeIf(r -> r == null || !r.usable());
        for (RecurringBuy r : recurring) nextOrderId = Math.max(nextOrderId, r.id + 1);
        if (nextOrderId < 1) nextOrderId = 1;
        if (dividends == null) dividends = BigDecimal.ZERO;
        shareMarks = shareMarks == null ? new TreeMap<>() : new TreeMap<>(shareMarks);
        shareMarks.values().removeIf(m -> m == null || m.containsValue(null));
        appliedActions = appliedActions == null ? new TreeMap<>() : new TreeMap<>(appliedActions);
        appliedActions.values().removeIf(java.util.Objects::isNull);
        shorts = shorts == null ? new TreeMap<>() : new TreeMap<>(shorts);
        shorts.entrySet().removeIf(e -> e.getValue() == null || !e.getValue().repair() || positions.containsKey(e.getKey()));
        if (borrowFees == null) borrowFees = BigDecimal.ZERO;
        dayTrades = dayTrades == null ? new ArrayList<>() : new ArrayList<>(dayTrades);
        dayTrades.removeIf(java.util.Objects::isNull);
        openedOn = openedOn == null ? new TreeMap<>() : new TreeMap<>(openedOn);
        openedOn.values().removeIf(java.util.Objects::isNull);
        notices = notices == null ? new ArrayList<>() : new ArrayList<>(notices);
        notices.removeIf(java.util.Objects::isNull);
    }
}
