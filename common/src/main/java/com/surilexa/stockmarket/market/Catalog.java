package com.surilexa.stockmarket.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.surilexa.stockmarket.StockMarket;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The built-in list of popular stocks and funds, grouped by sector, so players have plenty to
 * browse. The server tracks all of them (unless the config turns this off) and the client uses the
 * same list to filter the board by sector. Read from {@code catalog.json} in the mod jar.
 */
public final class Catalog {
    /**
     * @param name    short name shown on buttons, e.g. "Chips"
     * @param about   one line saying what's in it
     * @param symbols tickers, most popular first
     */
    public record Sector(String name, String about, List<String> symbols) {
        public Sector {
            symbols = List.copyOf(symbols);
        }
    }

    private static final List<Sector> SECTORS = load();
    private static final List<String> SYMBOLS = unique(SECTORS);

    private Catalog() {}

    public static List<Sector> sectors() {
        return SECTORS;
    }

    /** Every symbol in the catalog once, in sector order. */
    public static List<String> symbols() {
        return SYMBOLS;
    }

    public static Optional<Sector> sector(String name) {
        for (Sector s : SECTORS) {
            if (s.name().equalsIgnoreCase(name)) return Optional.of(s);
        }
        return Optional.empty();
    }

    private static List<String> unique(List<Sector> sectors) {
        Set<String> all = new LinkedHashSet<>();
        for (Sector s : sectors) all.addAll(s.symbols());
        return List.copyOf(all);
    }

    static List<Sector> load() {
        List<Sector> out = new ArrayList<>();
        try (InputStream in = Catalog.class.getResourceAsStream("catalog.json")) {
            if (in == null) {
                StockMarket.LOG.warn("Built-in stock catalog is missing from the mod jar");
                return out;
            }
            JsonElement json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (JsonElement e : json.getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                List<String> symbols = new ArrayList<>();
                for (JsonElement s : o.getAsJsonArray("symbols")) symbols.add(s.getAsString());
                out.add(new Sector(o.get("name").getAsString(), o.has("about") ? o.get("about").getAsString() : "", symbols));
            }
        } catch (Exception e) {
            StockMarket.LOG.error("Could not read the built-in stock catalog", e);
        }
        return List.copyOf(out);
    }
}
