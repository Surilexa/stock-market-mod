package com.surilexa.stockmarket.account;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.pod.Pods;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Every player's account, saved as JSON in {@code <world>/data/stockmarket/accounts.json}, and every
 * pod with its season accounts, in {@code pods.json} next to it. Accessed only from the server
 * thread; file writes happen on a background thread.
 */
public final class AccountStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Gson COMPACT = new Gson();
    private static AccountStore instance;

    private final Path dir;
    private final Map<UUID, Account> accounts = new HashMap<>();
    /** Net worth over time, in its own file because it grows with every day played. */
    private final Map<UUID, WorthHistory> worth = new HashMap<>();
    private boolean worthDirty;
    private Pods pods = new Pods();
    private boolean podsDirty;
    private final Set<UUID> changedSinceSync = new java.util.HashSet<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "StockMarket-Save");
        t.setDaemon(true);
        return t;
    });
    private boolean dirty;

    private AccountStore(Path dir) {
        this.dir = dir;
    }

    public static AccountStore get() {
        if (instance == null) throw new IllegalStateException("AccountStore is only available while a server is running");
        return instance;
    }

    public static void open(Path dir) {
        close();
        AccountStore store = new AccountStore(dir);
        store.load();
        instance = store;
    }

    public static void close() {
        if (instance != null) {
            instance.saveNow();
            instance.io.shutdown();
            try {
                instance.io.awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            instance = null;
        }
    }

    public Account getOrCreate(UUID id, String name) {
        Account account = accounts.computeIfAbsent(id, k -> {
            Account a = new Account();
            a.cash = StockConfig.get().startingBalance.setScale(2, java.math.RoundingMode.HALF_UP);
            markChanged(k);
            return a;
        });
        if (name != null && !name.equals(account.name)) {
            account.name = name;
            dirty = true;
        }
        return account;
    }

    public Account find(UUID id) {
        return accounts.get(id);
    }

    public Map<UUID, Account> all() {
        return Collections.unmodifiableMap(accounts);
    }

    public void markChanged(UUID id) {
        dirty = true;
        changedSinceSync.add(id);
    }

    public Pods pods() {
        return pods;
    }

    /** Call after changing anything about a pod, so it's saved. */
    public void markPodsChanged() {
        podsDirty = true;
    }

    /** Call after changing a season account: it's saved, and the player gets their portfolio again. */
    public void markSeasonChanged(UUID id) {
        podsDirty = true;
        changedSinceSync.add(id);
    }

    /** Returns and clears the players whose portfolio changed since the last call. */
    public Set<UUID> drainChanged() {
        Set<UUID> copy = Set.copyOf(changedSinceSync);
        changedSinceSync.clear();
        return copy;
    }

    public void reset(UUID id) {
        Account removed = accounts.remove(id);
        if (worth.remove(id) != null) worthDirty = true;
        if (removed != null) {
            getOrCreate(id, removed.name);
        }
        markChanged(id);
    }

    /** Notes a player's net worth now, for their portfolio chart. */
    public void recordWorth(UUID id, long now, java.math.BigDecimal netWorth) {
        worthDirty |= worth.computeIfAbsent(id, k -> new WorthHistory()).record(now, netWorth.doubleValue());
    }

    /** A player's net worth over time, or an empty history. */
    public WorthHistory worth(UUID id) {
        return worth.getOrDefault(id, new WorthHistory());
    }

    // -------------------------------------------------------------------------------- persistence

    private Path worthFile() {
        return dir.resolve("net-worth.json");
    }

    private void loadWorth() {
        if (!Files.exists(worthFile())) return;
        try (Reader reader = Files.newBufferedReader(worthFile())) {
            Map<UUID, WorthHistory> saved = COMPACT.fromJson(reader, new TypeToken<Map<UUID, WorthHistory>>() {}.getType());
            if (saved != null) {
                saved.forEach((id, h) -> {
                    if (id == null || h == null) return;
                    h.sanitize();
                    worth.put(id, h);
                });
            }
        } catch (IOException | RuntimeException e) {
            StockMarket.LOG.warn("Could not read net worth history; charts start over", e);
        }
    }

    private Path podsFile() {
        return dir.resolve("pods.json");
    }

    private void loadPods() {
        if (!Files.exists(podsFile())) return;
        try (Reader reader = Files.newBufferedReader(podsFile())) {
            Pods saved = COMPACT.fromJson(reader, Pods.class);
            if (saved != null) {
                saved.sanitize();
                pods = saved;
            }
        } catch (IOException | RuntimeException e) {
            keepCorrupt(podsFile(), e);
        }
    }

    private Path file() {
        return dir.resolve("accounts.json");
    }

    private void keepCorrupt(Path file, Exception e) {
        StockMarket.LOG.error("Could not read {}; a backup copy will be kept", file, e);
        try {
            Files.copy(file, dir.resolve(file.getFileName() + ".corrupt-" + System.currentTimeMillis()));
        } catch (IOException ignored) {
            // nothing more to do
        }
    }

    private void load() {
        Path file = file();
        loadWorth();
        loadPods();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            Map<UUID, Account> saved = GSON.fromJson(reader, new TypeToken<Map<UUID, Account>>() {}.getType());
            if (saved != null) {
                saved.forEach((id, a) -> {
                    if (id != null && a != null) {
                        a.sanitize();
                        accounts.put(id, a);
                    }
                });
            }
            StockMarket.LOG.info("Loaded {} stock market accounts", accounts.size());
        } catch (IOException | RuntimeException e) {
            keepCorrupt(file, e);
        }
    }

    /** Saves in the background if anything changed. Call from the server thread. */
    public void saveIfDirty() {
        saveWorth();
        savePods();
        if (!dirty) return;
        dirty = false;
        String json = GSON.toJson(accounts);
        io.execute(() -> write(file(), json));
    }

    private void saveWorth() {
        if (!worthDirty) return;
        worthDirty = false;
        String json = COMPACT.toJson(worth);
        io.execute(() -> write(worthFile(), json));
    }

    private void savePods() {
        if (!podsDirty) return;
        podsDirty = false;
        String json = COMPACT.toJson(pods);
        io.execute(() -> write(podsFile(), json));
    }

    private void saveNow() {
        saveWorth();
        savePods();
        String json = GSON.toJson(accounts);
        dirty = false;
        io.execute(() -> write(file(), json));
    }

    private void write(Path file, String json) {
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(file.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            StockMarket.LOG.error("Could not save {}", file, e);
        }
    }

    private static final String LOG_COLUMNS = "time,player,uuid,action,symbol,shares,price,total,cash_after";

    /** Appends one line to the trade log, {@code trades.csv}. */
    public void logTrade(String line) {
        log("trades.csv", LOG_COLUMNS, line);
    }

    /** Appends one line to the log of trades in season accounts, {@code season-trades.csv}. It starts with the pod's name. */
    public void logSeasonTrade(String line) {
        log("season-trades.csv", "pod," + LOG_COLUMNS, line);
    }

    private void log(String name, String columns, String line) {
        io.execute(() -> {
            try {
                Files.createDirectories(dir);
                Path log = dir.resolve(name);
                boolean fresh = !Files.exists(log);
                String text = (fresh ? columns + "\n" : "") + line + "\n";
                Files.writeString(log, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                StockMarket.LOG.warn("Could not write trade log", e);
            }
        });
    }
}
