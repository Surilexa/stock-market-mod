package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.Catalog;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the market list shows, shared by the Phone and the Computer: a scope (every stock, one
 * sector, or a saved list), a quick filter on top of it (gaining, falling, owned) and a sort. Also
 * what the player has in each stock, with gains and totals.
 */
public final class MarketView {
    public enum Scope { ALL, SECTOR, LIST }

    public enum Filter { ALL, UP, DOWN, MINE }

    public enum Sort { NONE, SYMBOL, PRICE, CHANGE }

    public Scope scope = Scope.ALL;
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

    public void listRemoved(String name) {
        if (showing(Scope.LIST, name)) showAll();
    }

    public void listRenamed(String from, String to) {
        if (showing(Scope.LIST, from)) scopeName = to;
    }

    public String scopeLabel() {
        return switch (scope) {
            case ALL -> "All stocks";
            case SECTOR -> scopeName;
            case LIST -> "\u2605 " + scopeName;
        };
    }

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

    public List<String> missing() {
        List<String> symbols = scopeSymbols();
        if (symbols == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : symbols) if (ClientMarketData.quote(s) == null) out.add(s);
        return out;
    }

    public static int onBoard(Catalog.Sector sector) {
        int n = 0;
        for (String s : sector.symbols()) if (ClientMarketData.quote(s) != null) n++;
        return n;
    }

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

    public String mark(Sort column) {
        if (sort != column) return "";
        return descending ? " \u25BC" : " \u25B2";
    }

    public List<Payloads.QuoteEntry> rows() {
        if (scope == Scope.LIST && SavedLists.get(scopeName) == null && !SavedLists.FAVORITES.equals(scopeName)) showAll();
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
                case MINE -> stake(q.symbol()) != null;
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
                    : "This filter has no stocks yet. Edit it with the \u2605 button on the Computer to add some.";
        }
        if (scope != Scope.ALL && !missing().isEmpty() && rowsIgnoringFilter() == 0) {
            return scope == Scope.LIST ? "Loading the stocks in this filter..."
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

    private static double percentOf(BigDecimal part, BigDecimal whole) {
        if (whole.signum() <= 0) return 0;
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_UP).doubleValue() + 0.0;
    }

    public record Stake(String symbol, BigDecimal shares, BigDecimal basis, boolean owed) {
        public boolean priced() {
            return ClientMarketData.quote(symbol) != null;
        }

        public BigDecimal value() {
            return priced() ? shares.multiply(BigDecimal.valueOf(ClientMarketData.quote(symbol).price())).setScale(2, RoundingMode.HALF_UP) : basis;
        }

        public BigDecimal gain() {
            return owed ? basis.subtract(value()) : value().subtract(basis);
        }

        public double gainPercent() {
            return percentOf(gain(), basis);
        }

        public BigDecimal today() {
            Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
            if (q == null || q.previousClose() <= 0) return BigDecimal.ZERO;
            BigDecimal moved = shares.multiply(BigDecimal.valueOf(q.price() - q.previousClose())).setScale(2, RoundingMode.HALF_UP);
            return owed ? moved.negate() : moved;
        }

        public BigDecimal averagePrice() {
            return basis.divide(shares, 2, RoundingMode.HALF_UP);
        }
    }

    public static List<Stake> stakes() {
        List<Stake> out = new ArrayList<>();
        Payloads.Portfolio p = ClientMarketData.portfolio();
        if (p == null) return out;
        for (Payloads.Holding h : p.holdings()) out.add(stake(h));
        for (Payloads.ShortEntry s : p.shorts()) out.add(stake(s));
        return out;
    }

    public static Stake stake(String symbol) {
        Payloads.Holding h = ClientMarketData.holding(symbol);
        if (h != null) return stake(h);
        Payloads.ShortEntry s = ClientMarketData.shortOf(symbol);
        return s == null ? null : stake(s);
    }

    private static Stake stake(Payloads.Holding h) {
        return new Stake(h.symbol(), new BigDecimal(h.shares()), new BigDecimal(h.costBasis()), false);
    }

    private static Stake stake(Payloads.ShortEntry s) {
        return new Stake(s.symbol(), new BigDecimal(s.shares()), new BigDecimal(s.proceeds()), true);
    }

    public record Totals(BigDecimal cost, BigDecimal gain, BigDecimal before, BigDecimal today) {
        public double gainPercent() {
            return percentOf(gain, cost);
        }

        public double todayPercent() {
            return percentOf(today, before);
        }
    }

    public static Totals totals() {
        BigDecimal zero = new BigDecimal("0.00");
        Totals t = new Totals(zero, zero, zero, zero);
        for (Stake s : stakes()) {
            BigDecimal before = s.owed() ? s.value().add(s.today()) : s.value().subtract(s.today());
            t = new Totals(t.cost().add(s.basis()), t.gain().add(s.gain()), t.before().add(before), t.today().add(s.today()));
        }
        return t;
    }

    public static String amount(String typed, boolean dollars) {
        String t = typed.trim();
        if (t.isEmpty() || !dollars || t.startsWith("$") || t.equalsIgnoreCase("all") || t.equalsIgnoreCase("max")) return t;
        return "$" + t;
    }

    public static String estimate(Payloads.QuoteEntry q, String typed, boolean dollars) {
        String raw = amount(typed, dollars);
        BigDecimal value = Money.parse(raw);
        if (value == null || q.price() <= 0) return "";
        BigDecimal price = BigDecimal.valueOf(q.price());
        return "= " + (raw.startsWith("$") ? Money.shares(value.divide(price, 4, RoundingMode.DOWN)) + " shares" : Money.usd(value.multiply(price)));
    }
}
