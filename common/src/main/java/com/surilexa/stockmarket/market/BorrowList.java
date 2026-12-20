package com.surilexa.stockmarket.market;

import com.google.gson.Gson;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which stocks are hard to borrow, from Alpaca's stock list. Downloaded at most once a day and saved
 * in {@code borrow.json}. Refreshing runs on the price threads; {@link #status} can be read from any
 * thread. Without Alpaca keys every stock is {@link BorrowRates.Status#UNKNOWN}.
 */
final class BorrowList {
    private static final Gson GSON = new Gson();
    private static final long MAX_AGE_MS = 24 * 3_600_000L;

    private final Path file;
    private final AlpacaProvider alpaca;
    /** Symbol to true when it's hard to borrow. */
    private volatile Map<String, Boolean> hard = Map.of();
    private volatile long fetchedAt;

    private record Saved(long fetchedAt, Map<String, Boolean> hard) {}

    BorrowList(Path dir, AlpacaProvider alpaca) {
        this.file = dir.resolve("borrow.json");
        this.alpaca = alpaca;
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            Saved saved = GSON.fromJson(reader, Saved.class);
            if (saved != null && saved.hard() != null) {
                saved.hard().values().removeIf(java.util.Objects::isNull);
                hard = Map.copyOf(saved.hard());
                fetchedAt = saved.fetchedAt();
            }
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read the saved list of hard-to-borrow stocks, it will be downloaded again", e);
        }
    }

    BorrowRates.Status status(String symbol) {
        Boolean h = hard.get(symbol);
        return h == null ? BorrowRates.Status.UNKNOWN : h ? BorrowRates.Status.HARD : BorrowRates.Status.EASY;
    }

    /** Downloads the list if it's been a day. Blocks; call on a price thread. */
    void refreshIfStale() {
        long now = System.currentTimeMillis();
        if (!alpaca.isConfigured() || now - fetchedAt < MAX_AGE_MS) return;
        try {
            Map<String, Boolean> got = alpaca.fetchBorrowStatus();
            if (got.isEmpty()) return;
            hard = Map.copyOf(got);
            fetchedAt = now;
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file)) {
                GSON.toJson(new Saved(now, new TreeMap<>(got)), writer);
            }
        } catch (MarketDataProvider.ProviderException e) {
            StockMarket.LOG.warn("Could not get the list of hard-to-borrow stocks from Alpaca: {}", e.getMessage());
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save the list of hard-to-borrow stocks", e);
        }
    }
}
