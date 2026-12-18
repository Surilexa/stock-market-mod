package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The market list's filter and sort, shared by the Phone and the Computer. */
public final class MarketView {
    public enum Filter { ALL, UP, DOWN, MINE, LIST }

    public enum Sort { NONE, SYMBOL, PRICE, CHANGE }

    public Filter filter = Filter.ALL;
    /** The saved list shown when {@link #filter} is LIST. */
    public String listName;
    public Sort sort = Sort.NONE;
    public boolean descending = true;
    private final Set<String> lookedUp = new HashSet<>();

    public void showList(String name) {
        filter = Filter.LIST;
        listName = name;
        lookedUp.clear();
    }

    /** Clicking a column: first click sorts (high to low for numbers, A to Z for names), second reverses, third clears. */
    public void clickSort(Sort column) {
        boolean defaultDesc = column != Sort.SYMBOL;
        if (sort != column) {
            sort = column;
            descending = defaultDesc;
        } else if (descending == defaultDesc) {
            descending = !descending;
        } else {
            sort = Sort.NONE;
        }
    }

    /** " \u25BC" or " \u25B2" after a sorted column's title. */
    public String mark(Sort column) {
        if (sort != column) return "";
        return descending ? " \u25BC" : " \u25B2";
    }

    public List<Payloads.QuoteEntry> rows() {
        List<Payloads.QuoteEntry> out = new ArrayList<>();
        if (filter == Filter.LIST) {
            SavedLists.StockList list = listName == null ? null : SavedLists.get(listName);
            if (list != null) {
                for (String symbol : list.symbols()) {
                    Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
                    if (q != null) {
                        out.add(q);
                    } else if (lookedUp.add(symbol)) {
                        // Not on the board yet: ask the server to start tracking it.
                        Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
                    }
                }
            }
        } else {
            for (Payloads.QuoteEntry q : ClientMarketData.quotes()) {
                boolean keep = switch (filter) {
                    case ALL, LIST -> true;
                    case UP -> q.previousClose() > 0 && q.price() > q.previousClose();
                    case DOWN -> q.previousClose() > 0 && q.price() < q.previousClose();
                    case MINE -> ClientMarketData.holding(q.symbol()) != null;
                };
                if (keep) out.add(q);
            }
        }
        Comparator<Payloads.QuoteEntry> c = switch (sort) {
            case NONE -> null;
            case SYMBOL -> Comparator.comparing(Payloads.QuoteEntry::symbol);
            case PRICE -> Comparator.comparingDouble(Payloads.QuoteEntry::price);
            case CHANGE -> Comparator.comparingDouble(Payloads.QuoteEntry::changePercent);
        };
        if (c != null) out.sort(descending ? c.reversed() : c);
        return out;
    }

    // ------------------------------------------------------------------------- portfolio totals

    /** What the player's stocks are worth, what they paid, and how much they changed today. */
    public record Totals(BigDecimal value, BigDecimal cost, BigDecimal today) {
        public BigDecimal gain() {
            return value.subtract(cost);
        }

        public double gainPercent() {
            return percentOf(gain(), cost);
        }

        public double todayPercent() {
            return percentOf(today, value.subtract(today));
        }

        /** part / whole as a percent rounded to 2 places, so the arrow and the number always agree. */
        private static double percentOf(BigDecimal part, BigDecimal whole) {
            if (whole.signum() <= 0) return 0;
            return part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_UP).doubleValue() + 0.0;
        }
    }

    public static Totals totals() {
        BigDecimal value = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal today = BigDecimal.ZERO;
        Payloads.Portfolio p = ClientMarketData.portfolio();
        if (p != null) {
            for (Payloads.Holding h : p.holdings()) {
                BigDecimal shares = new BigDecimal(h.shares());
                BigDecimal basis = new BigDecimal(h.costBasis());
                Payloads.QuoteEntry q = ClientMarketData.quote(h.symbol());
                cost = cost.add(basis);
                if (q != null) {
                    // Rounded per stock, like the rows, so the totals add up to what the rows show.
                    value = value.add(shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP));
                    if (q.previousClose() > 0) {
                        today = today.add(shares.multiply(BigDecimal.valueOf(q.price() - q.previousClose())).setScale(2, RoundingMode.HALF_UP));
                    }
                } else {
                    value = value.add(basis);
                }
            }
        }
        return new Totals(value.setScale(2, RoundingMode.HALF_UP), cost.setScale(2, RoundingMode.HALF_UP), today.setScale(2, RoundingMode.HALF_UP));
    }

    /** One holding's gain: value now minus what was paid, in dollars and percent. */
    public static BigDecimal[] gain(Payloads.Holding h) {
        Payloads.QuoteEntry q = ClientMarketData.quote(h.symbol());
        BigDecimal basis = new BigDecimal(h.costBasis());
        if (q == null) return new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal value = new BigDecimal(h.shares()).multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
        BigDecimal gain = value.subtract(basis);
        BigDecimal pct = basis.signum() > 0 ? gain.multiply(BigDecimal.valueOf(100)).divide(basis, 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        return new BigDecimal[]{gain, pct};
    }

    // ------------------------------------------------------------------------------ trade input

    /**
     * Turns what the player typed into the server's amount syntax. In dollar mode "250" means $250;
     * "all" and anything already starting with "$" are passed through.
     */
    public static String amount(String typed, boolean dollars) {
        String t = typed.trim();
        if (t.isEmpty() || !dollars || t.startsWith("$") || t.equalsIgnoreCase("all") || t.equalsIgnoreCase("max")) return t;
        return "$" + t;
    }

    /** "About 0.5123 shares" or "About $250.00" for what was typed. */
    public static String estimate(Payloads.QuoteEntry q, String typed, boolean dollars) {
        String raw = amount(typed, dollars).toLowerCase(java.util.Locale.ROOT).replace(",", "");
        if (raw.isEmpty() || raw.equals("all") || raw.equals("max") || q.price() <= 0) return "";
        try {
            if (raw.startsWith("$")) {
                BigDecimal d = new BigDecimal(raw.substring(1));
                return "= " + com.surilexa.stockmarket.trade.Money.shares(d.divide(BigDecimal.valueOf(q.price()), 4, RoundingMode.DOWN)) + " shares";
            }
            return "= " + com.surilexa.stockmarket.trade.Money.usd(new BigDecimal(raw).multiply(BigDecimal.valueOf(q.price())));
        } catch (NumberFormatException | ArithmeticException e) {
            return "";
        }
    }
}
