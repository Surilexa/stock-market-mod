package com.surilexa.stockmarket.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.network.Payloads;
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
 * The player's own filters: named lists of stocks ("Chips": NVDA, AMD, INTC) for the Phone and the
 * Computer, made in the {@link FiltersWindow}. Kept on the player's own computer in {@code config/stockmarket-client.json}, so they
 * work on every server.
 */
public final class SavedLists {
    public static final int MAX_LISTS = 20;
    public static final int MAX_SYMBOLS = 50;
    public static final int MAX_NAME = 24;
    /** The list the star buttons add to. */
    public static final String FAVORITES = "Favorites";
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

    /** True when no more filters can be made. Favorites doesn't count, since the star makes that one. */
    public static boolean full() {
        return all().stream().filter(l -> !l.name().equals(FAVORITES)).count() >= MAX_LISTS;
    }

    /** Makes an empty filter called "New filter" (or "New filter 2", and so on). Returns its name, or null when there are too many. */
    public static String create() {
        if (full()) return null;
        String name = "New filter";
        for (int i = 2; taken(name, null); i++) name = "New filter " + i;
        List<StockList> next = new ArrayList<>(all());
        next.add(new StockList(name, List.of()));
        lists = next;
        save();
        return name;
    }

    /** True if a filter other than {@code except} has this name, in capitals or not. */
    private static boolean taken(String name, String except) {
        return FAVORITES.equalsIgnoreCase(name) || all().stream().anyMatch(l -> !l.name().equals(except) && l.name().equalsIgnoreCase(name));
    }

    /** Renames a filter. Returns why it can't have that name, or null when it worked. */
    public static String rename(String name, String to) {
        String clean = to.trim();
        if (name.equals(FAVORITES)) return "\u2605 Favorites keeps its name";
        if (clean.isEmpty()) return "Give it a name";
        if (clean.length() > MAX_NAME) return "That name is too long";
        if (taken(clean, name)) return "You already have a filter called that";
        List<StockList> next = new ArrayList<>(all());
        next.replaceAll(l -> l.name().equals(name) ? new StockList(clean, l.symbols()) : l);
        lists = next;
        save();
        return null;
    }

    public static boolean has(String name, String symbol) {
        StockList list = get(name);
        return list != null && list.symbols().contains(symbol.toUpperCase(Locale.ROOT));
    }

    public static boolean isFavorite(String symbol) {
        return has(FAVORITES, symbol);
    }

    /** Adds a stock to a filter, or takes it out if it's there. Favorites is made the first time. Returns a short message for the player. */
    public static Payloads.TradeFeedback toggle(String name, String symbol) {
        String up = symbol.toUpperCase(Locale.ROOT);
        boolean favorites = name.equals(FAVORITES);
        StockList list = get(name);
        if (list == null && !favorites) return new Payloads.TradeFeedback(false, "That filter is gone");
        List<String> symbols = list == null ? new ArrayList<>() : new ArrayList<>(list.symbols());
        boolean removed = symbols.remove(up);
        if (!removed) {
            if (symbols.size() >= MAX_SYMBOLS) {
                return new Payloads.TradeFeedback(false, "\u2605 " + name + " is full (" + MAX_SYMBOLS + " stocks). Remove one first.");
            }
            symbols.add(up);
        }
        StockList changed = new StockList(name, List.copyOf(symbols));
        List<StockList> next = new ArrayList<>(all());
        if (list == null) next.add(0, changed);
        else next.set(next.indexOf(list), changed);
        lists = next;
        save();
        return new Payloads.TradeFeedback(true, up + (removed ? " removed from" : " added to") + " \u2605 " + name);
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
