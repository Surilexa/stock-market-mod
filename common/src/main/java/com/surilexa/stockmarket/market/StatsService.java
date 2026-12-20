package com.surilexa.stockmarket.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.FinnhubProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Key numbers about a stock for the ticket: market cap, P/E, the year's high and low, and volume.
 * Company numbers come from Finnhub, volume from Alpaca's daily bars; either one fills in the
 * year's high and low. Numbers no source has are 0 and show as a dash.
 */
public final class StatsService {
    /**
     * @param marketCap     dollars
     * @param pe            price divided by the last 12 months' earnings per share; 0 for a company that lost money
     * @param volume        shares traded in the latest session, about 15 minutes behind
     * @param averageVolume shares traded on a usual day
     * @param dividendYield yearly dividends as a percent of the price
     */
    public record Stats(String symbol, double marketCap, double pe, double yearHigh, double yearLow, double volume,
                        double averageVolume, double dividendYield) {}

    /** What Finnhub knows about the company. */
    record Company(double marketCap, double pe, double yearHigh, double yearLow, double averageVolume, double dividendYield) {
        static final Company NONE = new Company(0, 0, 0, 0, 0, 0);
    }

    /** What a year of daily bars says. */
    record Year(double high, double low, double volume, double averageVolume) {
        static final Year NONE = new Year(0, 0, 0, 0);
    }

    private record Cached<T>(T value, long at, long ttl) {
        boolean fresh(long now) {
            return now - at < ttl;
        }
    }

    private static final long COMPANY_TTL = 12 * 3_600_000L;
    private static final long YEAR_TTL = 5 * 60_000L;
    private static final long FAILED_TTL = 2 * 60_000L;
    /** Days that count toward the average volume when it comes from the bars. */
    private static final int AVERAGE_DAYS = 30;

    private final FinnhubProvider finnhub;
    private final AlpacaProvider alpaca;
    private final Executor executor;
    private final Map<String, Cached<Company>> companies = new ConcurrentHashMap<>();
    private final Map<String, Cached<Year>> years = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Stats>> inFlight = new ConcurrentHashMap<>();

    StatsService(FinnhubProvider finnhub, AlpacaProvider alpaca, Executor executor) {
        this.finnhub = finnhub;
        this.alpaca = alpaca;
        this.executor = executor;
    }

    public CompletableFuture<Stats> stats(String symbol) {
        long now = System.currentTimeMillis();
        Cached<Company> company = companies.get(symbol);
        Cached<Year> year = years.get(symbol);
        if (company != null && company.fresh(now) && year != null && year.fresh(now)) {
            return CompletableFuture.completedFuture(merge(symbol, company.value(), year.value()));
        }
        // One fetch at a time per stock, however many players are looking at it.
        CompletableFuture<Stats> future = inFlight.computeIfAbsent(symbol,
                s -> CompletableFuture.supplyAsync(() -> merge(s, company(s), year(s)), executor));
        future.whenComplete((stats, error) -> inFlight.remove(symbol, future));
        return future;
    }

    /** A company's size in dollars if it was looked up before, otherwise 0. */
    double marketCap(String symbol) {
        Cached<Company> company = companies.get(symbol);
        return company == null ? 0 : company.value().marketCap();
    }

    /** Looks up the company's numbers in the background, unless they're recent. */
    CompletableFuture<Void> loadCompany(String symbol) {
        Cached<Company> company = companies.get(symbol);
        if (company != null && company.fresh(System.currentTimeMillis()) || !finnhub.isConfigured()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> company(symbol), executor);
    }

    static Stats merge(String symbol, Company c, Year y) {
        return new Stats(symbol, c.marketCap(), c.pe(), c.yearHigh() > 0 ? c.yearHigh() : y.high(),
                c.yearLow() > 0 ? c.yearLow() : y.low(), y.volume(), y.averageVolume() > 0 ? y.averageVolume() : c.averageVolume(),
                c.dividendYield());
    }

    private Company company(String symbol) {
        long now = System.currentTimeMillis();
        Cached<Company> old = companies.get(symbol);
        if (old != null && old.fresh(now)) return old.value();
        Company c = old != null ? old.value() : Company.NONE;
        long ttl = COMPANY_TTL;
        if (finnhub.isConfigured()) {
            try {
                c = parseCompany(finnhub.fetchMetrics(symbol));
            } catch (MarketDataProvider.ProviderException | RuntimeException e) {
                StockMarket.LOG.debug("No company numbers for {}: {}", symbol, e.getMessage());
                ttl = FAILED_TTL;
            }
        }
        companies.put(symbol, new Cached<>(c, now, ttl));
        return c;
    }

    private Year year(String symbol) {
        long now = System.currentTimeMillis();
        Cached<Year> old = years.get(symbol);
        if (old != null && old.fresh(now)) return old.value();
        Year y = old != null ? old.value() : Year.NONE;
        long ttl = YEAR_TTL;
        if (alpaca.isConfigured()) {
            try {
                y = summarize(alpaca.fetchDailyBars(symbol, Instant.ofEpochMilli(now).minus(Duration.ofDays(365))));
            } catch (MarketDataProvider.ProviderException | RuntimeException e) {
                StockMarket.LOG.debug("No volume for {}: {}", symbol, e.getMessage());
                ttl = FAILED_TTL;
            }
        }
        years.put(symbol, new Cached<>(y, now, ttl));
        return y;
    }

    /** Reads Finnhub's "basic financials". Market cap and volume come in millions. */
    static Company parseCompany(JsonObject root) {
        JsonElement e = root.get("metric");
        if (e == null || !e.isJsonObject()) return Company.NONE;
        JsonObject m = e.getAsJsonObject();
        return new Company(first(m, "marketCapitalization") * 1e6,
                first(m, "peTTM", "peBasicExclExtraTTM", "peExclExtraTTM", "peAnnual"),
                first(m, "52WeekHigh"), first(m, "52WeekLow"), first(m, "10DayAverageTradingVolume", "3MonthAverageTradingVolume") * 1e6,
                first(m, "dividendYieldIndicatedAnnual", "currentDividendYieldTTM"));
    }

    /** The first of these fields that has a number above zero, or 0. */
    private static double first(JsonObject o, String... fields) {
        for (String f : fields) {
            JsonElement e = o.get(f);
            if (e == null || !e.isJsonPrimitive()) continue;
            try {
                double v = e.getAsDouble();
                if (v > 0 && !Double.isInfinite(v)) return v;
            } catch (NumberFormatException ignored) {
                // not a number; try the next field
            }
        }
        return 0;
    }

    static Year summarize(List<AlpacaProvider.DayBar> bars) {
        if (bars.isEmpty()) return Year.NONE;
        double high = 0;
        double low = Double.MAX_VALUE;
        for (AlpacaProvider.DayBar b : bars) {
            high = Math.max(high, b.high());
            if (b.low() > 0) low = Math.min(low, b.low());
        }
        // The last bar is the session in progress, so it isn't part of a usual day's volume.
        int end = bars.size() - 1;
        int from = Math.max(0, end - AVERAGE_DAYS);
        double total = 0;
        for (int i = from; i < end; i++) total += bars.get(i).volume();
        return new Year(high, low == Double.MAX_VALUE ? 0 : low, bars.get(end).volume(), end > from ? total / (end - from) : 0);
    }
}
