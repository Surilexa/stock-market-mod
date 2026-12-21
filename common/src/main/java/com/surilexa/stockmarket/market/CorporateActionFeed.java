package com.surilexa.stockmarket.market;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Known dividends and splits, from Alpaca, a few times a day. Upcoming ones are fetched weeks ahead
 * and saved in {@code corporate-actions.json}, so they take effect on time even if the data source
 * is down that day. Fetching runs on the price threads; {@link #actions} can be read from any thread.
 */
public final class CorporateActionFeed {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int DAYS_BACK = 30;
    private static final int DAYS_AHEAD = 60;
    private static final int KEEP_DAYS = 45;
    private static final long REFRESH_MS = 6 * 3_600_000L;
    private static final int BATCH = 100;

    private final Path file;
    private final AlpacaProvider alpaca;
    private final Map<String, CorporateAction> known = new TreeMap<>();
    private final Set<String> closesAdjusted = new HashSet<>();
    private volatile List<CorporateAction> actions = List.of();
    private volatile long since;
    private long refreshedAt;
    private boolean warned;

    private record Saved(long since, List<CorporateAction> actions, Set<String> closesAdjusted) {}

    CorporateActionFeed(Path dir, AlpacaProvider alpaca) {
        this.file = dir.resolve("corporate-actions.json");
        this.alpaca = alpaca;
        load();
    }

    public List<CorporateAction> actions() {
        return actions;
    }

    public long since() {
        return since;
    }

    public boolean awaitingSplitPrice(String symbol, Quote quote, long now) {
        for (CorporateAction a : actions) {
            if (a.isSplit() && a.symbol().equals(symbol)) {
                long at = a.effectiveAt();
                if (at >= since && at <= now && quote.timestamp() < at) return true;
            }
        }
        return false;
    }

    synchronized void refresh(Collection<String> symbols) {
        long now = System.currentTimeMillis();
        if (!StockConfig.get().dividendsAndSplits || !alpaca.isConfigured() || symbols.isEmpty() || now - refreshedAt < REFRESH_MS) return;
        LocalDate today = LocalDate.parse(MarketHours.today());
        Map<String, CorporateAction> got = new TreeMap<>();
        List<String> all = List.copyOf(symbols);
        try {
            for (int i = 0; i < all.size(); i += BATCH) {
                for (CorporateAction a : alpaca.fetchCorporateActions(all.subList(i, Math.min(all.size(), i + BATCH)),
                        today.minusDays(DAYS_BACK), today.plusDays(DAYS_AHEAD))) {
                    got.put(a.key(), a);
                }
            }
        } catch (MarketDataProvider.ProviderException e) {
            if (!warned) StockMarket.LOG.warn("Could not get dividends and splits from Alpaca: {}", e.getMessage());
            warned = true;
            return;
        }
        refreshedAt = now;
        warned = false;
        known.values().removeIf(a -> a.effectiveAt() > now);
        got.forEach(known::putIfAbsent);
        publish(now);
        save();
    }

    synchronized void adjustCloses(PriceService prices) {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (CorporateAction a : actions) {
            if (!a.isSplit() || a.effectiveAt() > now || a.effectiveAt() < since || !closesAdjusted.add(a.key())) continue;
            prices.scaleClosesBefore(a.symbol(), a.exDate(), a.rate().doubleValue());
            changed = true;
        }
        if (changed) save();
    }

    private void publish(long now) {
        String oldest = MarketHours.dateOf(now - KEEP_DAYS * 24 * 3_600_000L);
        known.values().removeIf(a -> a.exDate().compareTo(oldest) < 0);
        closesAdjusted.retainAll(known.keySet());
        actions = List.copyOf(known.values());
    }

    private void load() {
        long now = System.currentTimeMillis();
        since = now;
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                Saved saved = GSON.fromJson(reader, Saved.class);
                if (saved != null) {
                    if (saved.since() > 0) since = Math.min(now, saved.since());
                    if (saved.actions() != null) {
                        for (CorporateAction a : saved.actions()) if (a != null && a.valid()) known.put(a.key(), a);
                    }
                    if (saved.closesAdjusted() != null) closesAdjusted.addAll(saved.closesAdjusted());
                }
            } catch (IOException | RuntimeException e) {
                StockMarket.LOG.warn("Could not read saved dividends and splits", e);
            }
            publish(now);
        } else {
            save();
        }
    }

    private void save() {
        try {
            com.surilexa.stockmarket.SafeFiles.write(file, GSON.toJson(new Saved(since, List.copyOf(known.values()), closesAdjusted)));
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save dividends and splits", e);
        }
    }
}
