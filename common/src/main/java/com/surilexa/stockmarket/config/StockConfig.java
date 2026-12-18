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
    public static final int MAX_TICKERS = 50;

    /** "finnhub" or "alpaca". The other provider, if it has keys, is used as a fallback. */
    public String primaryProvider = "finnhub";

    /** Free key from https://finnhub.io/register */
    public String finnhubApiKey = "";
    /** Stream live trades over Finnhub's websocket instead of only polling. */
    public boolean finnhubWebsocket = true;

    /** Free paper-trading keys from https://alpaca.markets (used for market data only). */
    public String alpacaApiKeyId = "";
    public String alpacaApiSecretKey = "";
    /** "iex" works with free accounts; "sip" needs a paid data plan. */
    public String alpacaFeed = "iex";

    /** Symbols the server tracks and shows in the trading screen (max 50). */
    public List<String> tickers = new ArrayList<>(List.of(
            "AAPL", "MSFT", "NVDA", "AMZN", "GOOGL", "META", "TSLA", "NFLX", "AMD", "DIS",
            "SPY", "QQQ"));
    /** Let players quote and trade symbols that aren't in the list. They are added to the watch list while room remains. */
    public boolean allowUnlistedSymbols = true;

    /** Seconds between full refreshes of every ticker over REST. Requests are spread out to respect free-tier rate limits. */
    public int pollIntervalSeconds = 60;
    /** Seconds between price updates sent to clients. */
    public int clientSyncIntervalSeconds = 5;

    /** Cash each player starts with, in virtual US dollars. */
    public BigDecimal startingBalance = new BigDecimal("10000");
    /** Allow buying and selling fractions of a share. */
    public boolean allowFractionalShares = true;
    /** Flat fee in dollars charged on every trade. */
    public BigDecimal commissionPerTrade = BigDecimal.ZERO;
    /** If false, trading is blocked while the US market is closed (prices still show the last trade). */
    public boolean allowTradingWhenMarketClosed = false;
    /** Refuse trades when the cached price is older than this many seconds while the market is open. */
    public int maxQuoteAgeSeconds = 300;

    public EmeraldExchange emeraldExchange = new EmeraldExchange();

    public static final class EmeraldExchange {
        public boolean enabled = true;
        /** Virtual dollars one emerald is worth. */
        public BigDecimal dollarsPerEmerald = new BigDecimal("100");
        /** Allow turning emeralds into dollars. */
        public boolean allowDeposit = true;
        /** Allow turning dollars into emeralds. */
        public boolean allowWithdraw = true;
    }

    // ---------------------------------------------------------------------------------------------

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
        // Write back so new options appear in existing files.
        try {
            config.save(configDir);
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not write {}", file, e);
        }
        instance = config;
        return config;
    }

    /** Writes this config to {@code config/stockmarket-server.json}. */
    public void save(Path configDir) throws IOException {
        Files.createDirectories(configDir);
        try (Writer writer = Files.newBufferedWriter(configDir.resolve(FILE_NAME))) {
            GSON.toJson(this, writer);
        }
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
        if (startingBalance == null || startingBalance.signum() < 0) startingBalance = new BigDecimal("10000");
        if (commissionPerTrade == null || commissionPerTrade.signum() < 0) commissionPerTrade = BigDecimal.ZERO;
        if (emeraldExchange == null) emeraldExchange = new EmeraldExchange();
        if (emeraldExchange.dollarsPerEmerald == null || emeraldExchange.dollarsPerEmerald.signum() <= 0) {
            emeraldExchange.dollarsPerEmerald = new BigDecimal("100");
        }
        return this;
    }

    public boolean hasFinnhub() {
        return !finnhubApiKey.isBlank();
    }

    public boolean hasAlpaca() {
        return !alpacaApiKeyId.isBlank() && !alpacaApiSecretKey.isBlank();
    }

    /** Uppercases and validates a ticker symbol. Returns null if it is not a plausible US symbol. */
    public static String normalizeSymbol(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > 10 || !s.matches("[A-Z][A-Z0-9.\\-]*")) return null;
        return s;
    }
}
