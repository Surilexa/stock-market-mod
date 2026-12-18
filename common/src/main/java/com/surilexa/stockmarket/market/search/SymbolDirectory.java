package com.surilexa.stockmarket.market.search;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Every stock players can search for by name. Starts with a built-in list of well-known companies
 * (with nicknames like "google" for GOOGL), then adds the full US list from the market data provider,
 * downloaded at most every few days and saved in the world's data folder.
 */
public final class SymbolDirectory {
    private static final Gson GSON = new Gson();
    private static final String FILE_NAME = "symbols.json";
    private static final Duration MAX_AGE = Duration.ofDays(3);

    private static final List<SymbolInfo> SEED = loadSeed();
    private static volatile SymbolSearch.Index index = new SymbolSearch.Index(SEED);
    private static volatile Map<String, String> names = namesOf(SEED);
    private static volatile int downloaded;

    private SymbolDirectory() {}

    public static SymbolSearch.Index index() {
        return index;
    }

    /** The company name for a ticker, if known. */
    public static Optional<String> name(String symbol) {
        return Optional.ofNullable(names.get(symbol));
    }

    /** How many stocks came from the provider's list, 0 if it hasn't been downloaded. */
    public static int downloadedCount() {
        return downloaded;
    }

    /** Loads the saved list from the world's data folder. Call before {@link #refreshIfStale}. */
    public static void load(Path dataDir) {
        Path file = dataDir.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            use(List.of());
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            use(parsePairs(JsonParser.parseReader(reader)));
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read the saved stock list, it will be downloaded again", e);
            use(List.of());
        }
    }

    /** Downloads the full list when the saved one is missing or old. Blocks; run off the server thread. */
    public static void refreshIfStale(Path dataDir, List<MarketDataProvider> providers) {
        Path file = dataDir.resolve(FILE_NAME);
        try {
            if (Files.exists(file) && downloaded > 0
                    && Files.getLastModifiedTime(file).toMillis() > System.currentTimeMillis() - MAX_AGE.toMillis()) {
                return;
            }
        } catch (IOException ignored) {
            // download again
        }
        for (MarketDataProvider provider : providers) {
            if (!provider.isConfigured()) continue;
            try {
                List<SymbolInfo> list = provider.fetchSymbols();
                if (list.isEmpty()) continue;
                use(list);
                save(file, list);
                StockMarket.LOG.info("Loaded {} stock names from {} for search", list.size(), provider.name());
                return;
            } catch (MarketDataProvider.ProviderException e) {
                StockMarket.LOG.warn("Could not download the stock list from {}: {}", provider.name(), e.getMessage());
            }
        }
    }

    private static void use(List<SymbolInfo> fromProvider) {
        List<SymbolInfo> all = new ArrayList<>(SEED.size() + fromProvider.size());
        all.addAll(SEED); // first, so nicknames and popularity win for these
        all.addAll(fromProvider);
        index = new SymbolSearch.Index(all);
        names = namesOf(all);
        downloaded = fromProvider.size();
    }

    private static Map<String, String> namesOf(List<SymbolInfo> infos) {
        Map<String, String> map = new HashMap<>();
        for (SymbolInfo i : infos) map.putIfAbsent(i.symbol(), i.name());
        return map;
    }

    private static void save(Path file, List<SymbolInfo> list) {
        JsonArray array = new JsonArray();
        for (SymbolInfo i : list) {
            JsonArray pair = new JsonArray();
            pair.add(i.symbol());
            pair.add(i.name());
            array.add(pair);
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(array, writer);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save the stock list", e);
        }
    }

    private static List<SymbolInfo> parsePairs(JsonElement json) {
        List<SymbolInfo> out = new ArrayList<>();
        if (!json.isJsonArray()) return out;
        for (JsonElement e : json.getAsJsonArray()) {
            if (!e.isJsonArray() || e.getAsJsonArray().size() < 2) continue;
            JsonArray a = e.getAsJsonArray();
            out.add(new SymbolInfo(a.get(0).getAsString(), a.get(1).getAsString(), null, false));
        }
        return out;
    }

    /** The built-in list: [symbol, name, nickname...] per company. */
    static List<SymbolInfo> loadSeed() {
        List<SymbolInfo> out = new ArrayList<>();
        try (InputStream in = SymbolDirectory.class.getResourceAsStream("symbol_seed.json")) {
            if (in == null) {
                StockMarket.LOG.warn("Built-in stock list is missing from the mod jar");
                return out;
            }
            JsonElement json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (JsonElement e : json.getAsJsonArray()) {
                JsonArray a = e.getAsJsonArray();
                List<String> aliases = new ArrayList<>();
                for (int i = 2; i < a.size(); i++) aliases.add(a.get(i).getAsString());
                out.add(new SymbolInfo(a.get(0).getAsString(), a.get(1).getAsString(), aliases, true));
            }
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read the built-in stock list", e);
        }
        return out;
    }
}
