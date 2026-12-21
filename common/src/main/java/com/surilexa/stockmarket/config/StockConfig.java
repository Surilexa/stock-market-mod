package com.surilexa.stockmarket.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.surilexa.stockmarket.StockMarket;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Server-side configuration, stored as JSON in {@code config/stockmarket-server.json}.
 * Only the server reads this file; API keys are never sent to clients.
 */
public final class StockConfig {
    public static final int MAX_TICKERS = 100;
    public static final int MAX_TRACKED = 400;
    public static final int MAX_SHORT_PERCENT = 200;

    public int configVersion = 0;
    private static final int CURRENT_VERSION = 2;

    public String primaryProvider = "finnhub";

    public String finnhubApiKey = "";
    public boolean finnhubWebsocket = true;

    public String alpacaApiKeyId = "";
    public String alpacaApiSecretKey = "";
    public String alpacaFeed = "iex";

    public List<String> tickers = new ArrayList<>(List.of(
            "AAPL", "MSFT", "NVDA", "AMZN", "GOOGL", "META", "TSLA", "NFLX", "AMD", "DIS",
            "SPY", "QQQ"));
    public boolean browseCatalog = true;
    public boolean allowUnlistedSymbols = true;

    public int pollIntervalSeconds = 60;
    public int clientSyncIntervalSeconds = 5;

    public BigDecimal startingBalance = new BigDecimal("10000");
    public boolean allowFractionalShares = true;
    public BigDecimal commissionPerTrade = BigDecimal.ZERO;
    public boolean allowTradingWhenMarketClosed = false;
    public int maxQuoteAgeSeconds = 300;

    public boolean allowLimitOrders = true;
    public int maxOpenOrders = 20;
    public int maxOrderHours = 72;
    public boolean allowStopOrders = true;
    public int maxStopDays = 0;
    public int maxTrailPercent = 50;

    public boolean allowShortSelling = true;
    public int maxShortPercent = 100;
    public boolean shortBorrowFees = true;
    public boolean allowPods = true;
    public int maxPodsPerPlayer = 3;

    public boolean dividendsAndSplits = true;
    public boolean allowPriceAlerts = true;
    public int maxPriceAlerts = 20;
    public boolean allowRecurringBuys = true;
    public int maxRecurringBuys = 10;

    public EmeraldExchange emeraldExchange = new EmeraldExchange();

    public static final class EmeraldExchange {
        public boolean enabled = true;
        public BigDecimal dollarsPerEmerald = new BigDecimal("50");
        public boolean allowDeposit = true;
        public boolean allowWithdraw = true;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "stockmarket-server.json";
    private static volatile StockConfig instance = new StockConfig();

    public static StockConfig get() {
        return instance;
    }

    public static StockConfig load(Path configDir) {
        Path file = configDir.resolve(FILE_NAME);
        StockConfig config = new StockConfig();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                StockConfig read = GSON.fromJson(reader, StockConfig.class);
                if (read != null) {
                    config = read;
                }
            } catch (IOException | JsonParseException e) {
                StockMarket.LOG.error("Could not read {}, using defaults until it is fixed", file, e);
                instance = config.sanitize();
                return instance;
            }
        }
        config.sanitize();
        config.migrate();
        try {
            config.save(configDir);
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not write {}", file, e);
        }
        instance = config;
        return config;
    }

    public void save(Path configDir) throws IOException {
        com.surilexa.stockmarket.SafeFiles.write(configDir.resolve(FILE_NAME), GSON.toJson(this));
    }

    private StockConfig sanitize() {
        if (primaryProvider == null) primaryProvider = "finnhub";
        primaryProvider = primaryProvider.toLowerCase(Locale.ROOT).trim();
        if (finnhubApiKey == null) finnhubApiKey = "";
        if (alpacaApiKeyId == null) alpacaApiKeyId = "";
        if (alpacaApiSecretKey == null) alpacaApiSecretKey = "";
        if (alpacaFeed == null || alpacaFeed.isBlank()) alpacaFeed = "iex";
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (tickers != null) {
            for (String t : tickers) {
                String s = normalizeSymbol(t);
                if (s != null) unique.add(s);
            }
        }
        tickers = new ArrayList<>(unique);
        if (tickers.size() > MAX_TICKERS) {
            StockMarket.LOG.warn("Only the first {} tickers are tracked; {} were configured", MAX_TICKERS, tickers.size());
            tickers = new ArrayList<>(tickers.subList(0, MAX_TICKERS));
        }
        pollIntervalSeconds = Math.max(15, pollIntervalSeconds);
        clientSyncIntervalSeconds = Math.max(1, clientSyncIntervalSeconds);
        maxQuoteAgeSeconds = Math.max(30, maxQuoteAgeSeconds);
        maxOpenOrders = Math.max(1, Math.min(100, maxOpenOrders));
        maxOrderHours = Math.max(1, Math.min(24 * 30, maxOrderHours));
        maxStopDays = Math.max(0, Math.min(365, maxStopDays));
        maxTrailPercent = Math.max(1, Math.min(90, maxTrailPercent));
        maxPriceAlerts = Math.max(1, Math.min(100, maxPriceAlerts));
        maxRecurringBuys = Math.max(1, Math.min(50, maxRecurringBuys));
        maxShortPercent = Math.max(1, Math.min(MAX_SHORT_PERCENT, maxShortPercent));
        maxPodsPerPlayer = Math.max(1, Math.min(20, maxPodsPerPlayer));
        if (startingBalance == null || startingBalance.signum() < 0) startingBalance = new BigDecimal("10000");
        if (commissionPerTrade == null || commissionPerTrade.signum() < 0) commissionPerTrade = BigDecimal.ZERO;
        if (emeraldExchange == null) emeraldExchange = new EmeraldExchange();
        if (emeraldExchange.dollarsPerEmerald == null || emeraldExchange.dollarsPerEmerald.signum() <= 0) {
            emeraldExchange.dollarsPerEmerald = new BigDecimal("50");
        }
        return this;
    }

    private void migrate() {
        if (configVersion < 2 && emeraldExchange.dollarsPerEmerald.compareTo(new BigDecimal("100")) == 0) {
            emeraldExchange.dollarsPerEmerald = new BigDecimal("50");
            StockMarket.LOG.info("Emerald exchange: 1 emerald is now worth $50, the new default (it was $100). "
                    + "Set emeraldExchange.dollarsPerEmerald in stockmarket-server.json to choose another rate.");
        }
        configVersion = CURRENT_VERSION;
    }

    public boolean hasFinnhub() {
        return !finnhubApiKey.isBlank();
    }

    public boolean hasAlpaca() {
        return !alpacaApiKeyId.isBlank() && !alpacaApiSecretKey.isBlank();
    }

    public static String normalizeSymbol(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > 10 || !s.matches("[A-Z][A-Z0-9.\\-]*")) return null;
        return s;
    }
}
