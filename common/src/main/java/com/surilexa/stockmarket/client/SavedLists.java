package com.surilexa.stockmarket.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.platform.Services;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The player's saved stock lists ("Tech": AAPL, NVDA, GOOGL), used as filters on the Phone and the
 * Computer. Kept on the player's own computer in {@code config/stockmarket-client.json}, so they
 * work on every server.
 */
public final class SavedLists {
    public static final int MAX_LISTS = 20;
    public static final int MAX_SYMBOLS = 20;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "stockmarket-client.json";

    public record StockList(String name, List<String> symbols) {}

    private static final class Saved {
        List<StockList> lists = new ArrayList<>();
    }

    private static List<StockList> lists;

    private SavedLists() {}

    public static List<StockList> all() {
        if (lists == null) load();
        return lists;
    }

    public static StockList get(String name) {
        for (StockList l : all()) if (l.name().equals(name)) return l;
        return null;
    }

    /** Saves a list, replacing one with the same name. Returns the saved list. */
    public static StockList put(String name, List<String> symbols) {
        String clean = name.trim();
        if (clean.length() > 40) clean = clean.substring(0, 40);
        List<String> unique = new ArrayList<>();
        for (String s : symbols) {
            String up = s.toUpperCase(Locale.ROOT);
            if (!unique.contains(up) && unique.size() < MAX_SYMBOLS) unique.add(up);
        }
        StockList list = new StockList(clean, List.copyOf(unique));
        List<StockList> next = new ArrayList<>(all());
        String finalName = clean;
        next.removeIf(l -> l.name().equals(finalName));
        next.add(0, list);
        while (next.size() > MAX_LISTS) next.remove(next.size() - 1);
        lists = next;
        save();
        return list;
    }

    public static void remove(String name) {
        List<StockList> next = new ArrayList<>(all());
        next.removeIf(l -> l.name().equals(name));
        lists = next;
        save();
    }

    private static Path file() {
        return Services.PLATFORM.getConfigDir().resolve(FILE_NAME);
    }

    private static void load() {
        lists = new ArrayList<>();
        Path file = file();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            Saved saved = GSON.fromJson(reader, Saved.class);
            if (saved != null && saved.lists != null) {
                for (StockList l : saved.lists) {
                    if (l != null && l.name() != null && l.symbols() != null) lists.add(new StockList(l.name(), List.copyOf(l.symbols())));
                }
            }
        } catch (IOException | JsonParseException e) {
            StockMarket.LOG.warn("Could not read saved stock lists", e);
        }
    }

    private static void save() {
        Saved saved = new Saved();
        saved.lists = new ArrayList<>(lists);
        try {
            Files.createDirectories(file().getParent());
            try (Writer writer = Files.newBufferedWriter(file())) {
                GSON.toJson(saved, writer);
            }
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save stock lists", e);
        }
    }
}
