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
    /** Most symbols ops can list in {@link #tickers}. */
    public static final int MAX_TICKERS = 100;
    /** Most symbols the server tracks at once: tickers, the built-in catalog, and stocks players own or look up. */
    public static final int MAX_TRACKED = 400;
    /** The highest short limit. Much more, and an account would be bought out right after opening a short. */
    public static final int MAX_SHORT_PERCENT = 200;

    /**
     * Which defaults this file has been updated for. Files from before a default changed get the
     * new value once, if they still had the old default. Don't edit it.
     */
    public int configVersion = 0;
    private static final int CURRENT_VERSION = 2;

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

    /** Stocks shown first on the board, in this order (max 100). */
    public List<String> tickers = new ArrayList<>(List.of(
            "AAPL", "MSFT", "NVDA", "AMZN", "GOOGL", "META", "TSLA", "NFLX", "AMD", "DIS",
            "SPY", "QQQ"));
    /**
     * Also track the built-in catalog of about 260 popular stocks and funds, grouped by sector, so
     * players have plenty to browse. Turn off to track only {@link #tickers}.
     */
    public boolean browseCatalog = true;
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

    /** Let players place limit orders: buy at or below a price, or sell at or above one. */
    public boolean allowLimitOrders = true;
    /** Most open limit orders one player can have. */
    public int maxOpenOrders = 20;
    /** Longest a limit order can stay open, in hours. */
    public int maxOrderHours = 72;
    /**
     * Let players place stop-loss and trailing stop orders, which sell shares they own if the price
     * falls. They count toward {@link #maxOpenOrders}.
     */
    public boolean allowStopOrders = true;
    /** Longest a stop can stay open, in days. 0 lets stops stay until the player cancels them. */
    public int maxStopDays = 0;
    /** Widest trailing stop, in percent under the highest price. The tightest is 1%. */
    public int maxTrailPercent = 50;

    /**
     * Let players sell short: sell borrowed shares and buy them back later, hoping the price falls.
     * This and the next two options are for main accounts; pods have settings of their own.
     */
    public boolean allowShortSelling = true;
    /** Most a player can be short when they sell short, in percent of their net worth (max 200). */
    public int maxShortPercent = 100;
    /** Charge a small fee every night for borrowed shares: about 0.3% a year, or far more for hard-to-borrow stocks. */
    public boolean shortBorrowFees = true;
    /** Let players create pods: private competitions with a season account, equal starting cash and an end date. */
    public boolean allowPods = true;
    /** Most pods one player can have open or running at a time. */
    public int maxPodsPerPlayer = 3;

    /** Pay real dividends on shares players hold, and adjust shares when a stock splits. Needs Alpaca keys. */
    public boolean dividendsAndSplits = true;
    /** Let players set price alerts, which tell them when a stock reaches a price or moves a percent in a day. */
    public boolean allowPriceAlerts = true;
    /** Most price alerts one player can have. */
    public int maxPriceAlerts = 20;
    /** Let players set up recurring buys, like $100 of SPY every Monday. */
    public boolean allowRecurringBuys = true;
    /** Most recurring buys one player can have. */
    public int maxRecurringBuys = 10;

    public EmeraldExchange emeraldExchange = new EmeraldExchange();

    public static final class EmeraldExchange {
        public boolean enabled = true;
        /** Virtual dollars one emerald is worth. */
        public BigDecimal dollarsPerEmerald = new BigDecimal("50");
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
        config.migrate();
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

    /** Moves files written by older versions to new defaults they hadn't changed. */
    private void migrate() {
        if (configVersion < 2 && emeraldExchange.dollarsPerEmerald.compareTo(new BigDecimal("100")) == 0) {
            // Version 1 defaulted to $100 an emerald; the default is now $50.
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

    /** Uppercases and validates a ticker symbol. Returns null if it is not a plausible US symbol. */
    public static String normalizeSymbol(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > 10 || !s.matches("[A-Z][A-Z0-9.\\-]*")) return null;
        return s;
    }
}
