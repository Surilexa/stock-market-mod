package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.Catalog;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the market list shows, shared by the Phone and the Computer: a scope (every stock, one
 * sector, or a saved list), a quick filter on top of it (gaining, falling, owned) and a sort.
 */
public final class MarketView {
    /** Which stocks the list starts from. */
    public enum Scope { ALL, SECTOR, LIST }

    /** A quick filter on top of the scope. */
    public enum Filter { ALL, UP, DOWN, MINE }

    public enum Sort { NONE, SYMBOL, PRICE, CHANGE }

    public Scope scope = Scope.ALL;
    /** The sector or saved list shown, when {@link #scope} isn't ALL. */
    public String scopeName;
    public Filter filter = Filter.ALL;
    public Sort sort = Sort.NONE;
    public boolean descending = true;
    private final Set<String> lookedUp = new HashSet<>();

    public void showAll() {
        scope = Scope.ALL;
        scopeName = null;
    }

    public void showSector(String name) {
        scope = Scope.SECTOR;
        scopeName = name;
    }

    public void showList(String name) {
        scope = Scope.LIST;
        scopeName = name;
        lookedUp.clear();
    }

    public boolean showing(Scope s, String name) {
        return scope == s && (s == Scope.ALL || java.util.Objects.equals(scopeName, name));
    }

    /** Call after a saved list is deleted, so the view doesn't keep showing it. */
    public void listRemoved(String name) {
        if (showing(Scope.LIST, name)) showAll();
    }

    /** "All stocks", "Tech", or "\u2605 My list". */
    public String scopeLabel() {
        return switch (scope) {
            case ALL -> "All stocks";
            case SECTOR -> scopeName;
            case LIST -> "\u2605 " + scopeName;
        };
    }

    /** The scope's stocks in order, or null for every stock on the board. */
    public List<String> scopeSymbols() {
        return switch (scope) {
            case ALL -> null;
            case SECTOR -> Catalog.sector(scopeName).map(Catalog.Sector::symbols).orElse(List.of());
            case LIST -> {
                SavedLists.StockList list = scopeName == null ? null : SavedLists.get(scopeName);
                yield list == null ? List.of() : list.symbols();
            }
        };
    }

    /** Stocks in the scope that have no price on the board yet. */
    public List<String> missing() {
        List<String> symbols = scopeSymbols();
        if (symbols == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : symbols) if (ClientMarketData.quote(s) == null) out.add(s);
        return out;
    }

    /** How many stocks of a sector have a price on the board. */
    public static int onBoard(Catalog.Sector sector) {
        int n = 0;
        for (String s : sector.symbols()) if (ClientMarketData.quote(s) != null) n++;
        return n;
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
        List<Payloads.QuoteEntry> base = new ArrayList<>();
        List<String> symbols = scopeSymbols();
        if (symbols == null) {
            base.addAll(ClientMarketData.quotes());
        } else {
            for (String symbol : symbols) {
                Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
                if (q != null) {
                    base.add(q);
                } else if (scope == Scope.LIST && lookedUp.add(symbol)) {
                    // A saved stock the server isn't tracking: ask it to start. (Sector stocks are all
                    // tracked; they're just still loading.)
                    Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
                }
            }
        }
        List<Payloads.QuoteEntry> out = new ArrayList<>();
        for (Payloads.QuoteEntry q : base) {
            boolean keep = switch (filter) {
                case ALL -> true;
                case UP -> q.previousClose() > 0 && q.price() > q.previousClose();
                case DOWN -> q.previousClose() > 0 && q.price() < q.previousClose();
                case MINE -> ClientMarketData.holding(q.symbol()) != null;
            };
            if (keep) out.add(q);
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

    /** Why the list is empty, for the message shown in its place. */
    public String emptyMessage() {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (ClientMarketData.quotes().isEmpty()) {
            return snap != null && !snap.error().isEmpty() ? snap.error()
                    : net.minecraft.network.chat.Component.translatable("screen.stockmarket.no_prices").getString();
        }
        if (filter == Filter.MINE && scope == Scope.ALL) {
            return net.minecraft.network.chat.Component.translatable("screen.stockmarket.none_owned").getString();
        }
        if (scope == Scope.LIST && scopeSymbols().isEmpty()) {
            return SavedLists.FAVORITES.equals(scopeName) ? "No favorites yet. Click \u2606 next to a stock's name to add it here."
                    : "This list is empty.";
        }
        if (scope != Scope.ALL && !missing().isEmpty() && rowsIgnoringFilter() == 0) {
            return scope == Scope.LIST ? "Loading the stocks in this list..."
                    : "Loading prices for " + scopeName + ". A server fetches a few hundred stocks over its first few minutes.";
        }
        return switch (filter) {
            case UP -> "Nothing here is up today.";
            case DOWN -> "Nothing here is down today.";
            case MINE -> "You don't own any of these.";
            case ALL -> net.minecraft.network.chat.Component.translatable("screen.stockmarket.no_matches").getString();
        };
    }

    private int rowsIgnoringFilter() {
        List<String> symbols = scopeSymbols();
        if (symbols == null) return ClientMarketData.quotes().size();
        int n = 0;
        for (String s : symbols) if (ClientMarketData.quote(s) != null) n++;
        return n;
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
