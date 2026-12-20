package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Every packet the mod sends, apart from those of the Competitions app in {@link PodPayloads}.
 * Server-to-client packets carry only display data; the server re-checks everything in
 * client-to-server requests before acting on them.
 *
 * <p>Requests that trade name the account the player saw on their screen ("" for the main one, or a
 * pod's number), so nothing happens in the wrong account when a season ends at that moment.
 */
public final class Payloads {
    /** Order kinds in {@link OrderRequest} and {@link OrderEntry}. */
    public static final int KIND_LIMIT = 0, KIND_STOP = 1, KIND_TRAILING_STOP = 2;

    private Payloads() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, path));
    }

    // ------------------------------------------------------------------------- server -> client

    /** One row of the price board. */
    public record QuoteEntry(String symbol, String name, double price, double previousClose, double open, double high,
                             double low, long timestamp) {
        static QuoteEntry read(FriendlyByteBuf buf) {
            return new QuoteEntry(buf.readUtf(16), buf.readUtf(96), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readLong());
        }

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(symbol, 16);
            buf.writeUtf(name.length() > 96 ? name.substring(0, 96) : name, 96);
            buf.writeDouble(price);
            buf.writeDouble(previousClose);
            buf.writeDouble(open);
            buf.writeDouble(high);
            buf.writeDouble(low);
            buf.writeLong(timestamp);
        }

        public double change() {
            return previousClose > 0 ? price - previousClose : 0;
        }

        public double changePercent() {
            return previousClose > 0 ? (price - previousClose) / previousClose * 100.0 : 0;
        }
    }

    /** Most rows one snapshot carries. */
    public static final int MAX_QUOTES = 500;

    /**
     * All tracked prices plus market status. Sent periodically while prices change.
     *
     * @param extendedHours whether pre-market or after-hours trading is on
     */
    public record MarketSnapshot(boolean marketOpen, boolean extendedHours, String session, String provider,
                                 boolean live, String error, List<QuoteEntry> quotes) implements CustomPacketPayload {
        public static final Type<MarketSnapshot> TYPE = id("market_snapshot");
        public static final StreamCodec<FriendlyByteBuf, MarketSnapshot> CODEC = CustomPacketPayload.codec(MarketSnapshot::write, MarketSnapshot::read);

        private static MarketSnapshot read(FriendlyByteBuf buf) {
            boolean open = buf.readBoolean();
            boolean extended = buf.readBoolean();
            String session = buf.readUtf(64);
            String provider = buf.readUtf(64);
            boolean live = buf.readBoolean();
            String error = buf.readUtf(256);
            int n = buf.readVarInt();
            if (n > MAX_QUOTES) throw new IllegalArgumentException("Too many quotes: " + n);
            List<QuoteEntry> quotes = new ArrayList<>(n);
            for (int i = 0; i < n; i++) quotes.add(QuoteEntry.read(buf));
            return new MarketSnapshot(open, extended, session, provider, live, error, quotes);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(marketOpen);
            buf.writeBoolean(extendedHours);
            buf.writeUtf(session, 64);
            buf.writeUtf(provider, 64);
            buf.writeBoolean(live);
            buf.writeUtf(error.length() > 256 ? error.substring(0, 256) : error, 256);
            int n = Math.min(quotes.size(), MAX_QUOTES);
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) quotes.get(i).write(buf);
        }

        @Override
        public Type<MarketSnapshot> type() {
            return TYPE;
        }
    }

    public record Holding(String symbol, String shares, String costBasis) {
        static Holding read(FriendlyByteBuf buf) {
            return new Holding(buf.readUtf(16), buf.readUtf(32), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(symbol, 16);
            buf.writeUtf(shares, 32);
            buf.writeUtf(costBasis, 32);
        }
    }

    /** Shares sold short and not bought back yet. {@code rate} is the yearly borrow fee in percent, {@code fees} what it cost so far. */
    public record ShortEntry(String symbol, String shares, String proceeds, double rate, String fees) {
        static ShortEntry read(FriendlyByteBuf buf) {
            return new ShortEntry(buf.readUtf(16), buf.readUtf(32), buf.readUtf(32), buf.readDouble(), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(symbol, 16);
            buf.writeUtf(shares, 32);
            buf.writeUtf(proceeds, 32);
            buf.writeDouble(rate);
            buf.writeUtf(fees, 32);
        }
    }

    /**
     * An account the player can trade with. {@code id} is "" for the main account, or the pod's
     * number for a season account, which also has an end time and the cash it started with.
     */
    public record AccountEntry(String id, String name, long endsAt, String startCash) {
        static AccountEntry read(FriendlyByteBuf buf) {
            return new AccountEntry(buf.readUtf(16), buf.readUtf(64), buf.readLong(), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(id, 16);
            buf.writeUtf(name, 64);
            buf.writeLong(endsAt);
            buf.writeUtf(startCash, 32);
        }

        public boolean isMain() {
            return id.isEmpty();
        }
    }

    public record Activity(long time, String action, String detail, String amount) {
        static Activity read(FriendlyByteBuf buf) {
            return new Activity(buf.readLong(), buf.readUtf(16), buf.readUtf(64), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeLong(time);
            buf.writeUtf(action, 16);
            buf.writeUtf(detail.length() > 64 ? detail.substring(0, 64) : detail, 64);
            buf.writeUtf(amount, 32);
        }
    }

    /**
     * One open order: a limit order, a stop-loss or a trailing stop. {@code startsAt} is after
     * {@code placedAt} for an order placed while the market was closed.
     *
     * @param amount    shares ("10") or dollars ("$500"); stops always use shares
     * @param limit     a limit order's price per share, buy at or below / sell at or above
     * @param expiresAt when it ends, or {@link Long#MAX_VALUE} for a stop that lasts until cancelled
     * @param held      cash (buys) or shares (sells and stops) set aside for it
     * @param kind      {@link #KIND_LIMIT}, {@link #KIND_STOP} or {@link #KIND_TRAILING_STOP}
     * @param stop      a stop's price: it sells once the price is at or under this; "" for limits
     * @param trail     a trailing stop's distance under the high, in percent; "" otherwise
     * @param high      the highest price a trailing stop has seen; "" otherwise
     */
    public record OrderEntry(int id, String symbol, boolean buy, String amount, String limit, long placedAt, long startsAt,
                             long expiresAt, String held, int kind, String stop, String trail, String high) {
        static OrderEntry read(FriendlyByteBuf buf) {
            return new OrderEntry(buf.readVarInt(), buf.readUtf(16), buf.readBoolean(), buf.readUtf(32), buf.readUtf(32),
                    buf.readLong(), buf.readLong(), buf.readLong(), buf.readUtf(32), buf.readVarInt(), buf.readUtf(32),
                    buf.readUtf(32), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeUtf(symbol, 16);
            buf.writeBoolean(buy);
            buf.writeUtf(amount, 32);
            buf.writeUtf(limit, 32);
            buf.writeLong(placedAt);
            buf.writeLong(startsAt);
            buf.writeLong(expiresAt);
            buf.writeUtf(held, 32);
            buf.writeVarInt(kind);
            buf.writeUtf(stop, 32);
            buf.writeUtf(trail, 32);
            buf.writeUtf(high, 32);
        }

        /** True while the order waits for the market to open. */
        public boolean waiting(long now) {
            return now < startsAt;
        }

        /** A stop-loss or a trailing stop. */
        public boolean isStop() {
            return kind == KIND_STOP || kind == KIND_TRAILING_STOP;
        }

        public boolean trailing() {
            return kind == KIND_TRAILING_STOP;
        }

        /** True for a stop that lasts until it's cancelled. */
        public boolean noEnd() {
            return expiresAt == Long.MAX_VALUE;
        }
    }

    /** A price alert: a price with the direction to wait for, or a percent move in one day ("" for the other). */
    public record AlertEntry(int id, String symbol, String price, boolean above, String percent) {
        static AlertEntry read(FriendlyByteBuf buf) {
            return new AlertEntry(buf.readVarInt(), buf.readUtf(16), buf.readUtf(32), buf.readBoolean(), buf.readUtf(32));
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeUtf(symbol, 16);
            buf.writeUtf(price, 32);
            buf.writeBoolean(above);
            buf.writeUtf(percent, 32);
        }
    }

    /** A recurring buy. {@code schedule} is "daily", "mon" to "fri", or "month-N". */
    public record RecurringEntry(int id, String symbol, String dollars, String schedule, long nextAt) {
        static RecurringEntry read(FriendlyByteBuf buf) {
            return new RecurringEntry(buf.readVarInt(), buf.readUtf(16), buf.readUtf(32), buf.readUtf(16), buf.readLong());
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeUtf(symbol, 16);
            buf.writeUtf(dollars, 32);
            buf.writeUtf(schedule, 16);
            buf.writeLong(nextAt);
        }
    }

    /** Most season accounts in {@link Portfolio#accounts}. */
    private static final int MAX_ACCOUNTS = 50;

    /**
     * The cash, positions and orders in the account the receiving player is using. Amounts are
     * decimal strings so no precision is lost.
     *
     * @param stopOrders      whether players may place stops
     * @param maxStopDays     longest a stop may stay open, in days; 0 means until it's cancelled
     * @param maxTrailPercent widest trailing stop, in percent
     * @param dividends       all dividends received, in dollars (part of the realized profit)
     * @param priceAlerts     whether players may set price alerts
     * @param recurringBuys   whether players may set up recurring buys
     * @param account         the account all of this is about
     * @param accounts        every account the player can switch to, the main one first
     * @param rules           what the account may do
     * @param dayTradesLeft   day trades left under the day trade rule, or -1 when it doesn't apply
     * @param borrowFees      all borrow fees paid, in dollars (taken out of the realized profit)
     */
    public record Portfolio(String cash, String realizedProfit, boolean exchangeEnabled, String dollarsPerEmerald,
                            int emeraldsInInventory, boolean fractional, List<Holding> holdings,
                            List<Activity> history, boolean limitOrders, int maxOrderHours,
                            List<OrderEntry> orders, boolean stopOrders, int maxStopDays,
                            int maxTrailPercent, String dividends, boolean priceAlerts, List<AlertEntry> alerts,
                            boolean recurringBuys, List<RecurringEntry> recurring, AccountEntry account,
                            List<AccountEntry> accounts, TradingRules rules, int dayTradesLeft,
                            List<ShortEntry> shorts, String borrowFees) implements CustomPacketPayload {
        public static final Type<Portfolio> TYPE = id("portfolio");
        public static final StreamCodec<FriendlyByteBuf, Portfolio> CODEC = CustomPacketPayload.codec(Portfolio::write, Portfolio::read);

        private static Portfolio read(FriendlyByteBuf buf) {
            String cash = buf.readUtf(32);
            String realized = buf.readUtf(32);
            boolean exchange = buf.readBoolean();
            String rate = buf.readUtf(32);
            int emeralds = buf.readVarInt();
            boolean fractional = buf.readBoolean();
            int n = buf.readVarInt();
            List<Holding> holdings = new ArrayList<>(Math.min(n, 256));
            for (int i = 0; i < n && i < 256; i++) holdings.add(Holding.read(buf));
            int h = buf.readVarInt();
            List<Activity> history = new ArrayList<>(Math.min(h, 64));
            for (int i = 0; i < h && i < 64; i++) history.add(Activity.read(buf));
            boolean limitOrders = buf.readBoolean();
            int maxHours = buf.readVarInt();
            int o = buf.readVarInt();
            if (o > 200) throw new IllegalArgumentException("Too many orders: " + o);
            List<OrderEntry> orders = new ArrayList<>(o);
            for (int i = 0; i < o; i++) orders.add(OrderEntry.read(buf));
            boolean stopOrders = buf.readBoolean();
            int maxStopDays = buf.readVarInt();
            int maxTrail = buf.readVarInt();
            String dividends = buf.readUtf(32);
            boolean priceAlerts = buf.readBoolean();
            int an = buf.readVarInt();
            if (an > 200) throw new IllegalArgumentException("Too many alerts: " + an);
            List<AlertEntry> alerts = new ArrayList<>(an);
            for (int i = 0; i < an; i++) alerts.add(AlertEntry.read(buf));
            boolean recurringBuys = buf.readBoolean();
            int rn = buf.readVarInt();
            if (rn > 200) throw new IllegalArgumentException("Too many recurring buys: " + rn);
            List<RecurringEntry> recurring = new ArrayList<>(rn);
            for (int i = 0; i < rn; i++) recurring.add(RecurringEntry.read(buf));
            AccountEntry account = AccountEntry.read(buf);
            int cn = buf.readVarInt();
            if (cn > MAX_ACCOUNTS) throw new IllegalArgumentException("Too many accounts: " + cn);
            List<AccountEntry> accounts = new ArrayList<>(cn);
            for (int i = 0; i < cn; i++) accounts.add(AccountEntry.read(buf));
            TradingRules rules = new TradingRules(TradingRules.Hours.byId(buf.readVarInt()), buf.readVarInt(), buf.readBoolean(), buf.readBoolean());
            int dayTrades = buf.readVarInt();
            int sn = buf.readVarInt();
            if (sn > MAX_QUOTES) throw new IllegalArgumentException("Too many shorts: " + sn);
            List<ShortEntry> shorts = new ArrayList<>(sn);
            for (int i = 0; i < sn; i++) shorts.add(ShortEntry.read(buf));
            return new Portfolio(cash, realized, exchange, rate, emeralds, fractional, holdings, history, limitOrders, maxHours, orders,
                    stopOrders, maxStopDays, maxTrail, dividends, priceAlerts, alerts, recurringBuys, recurring, account, accounts, rules,
                    dayTrades, shorts, buf.readUtf(32));
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(cash, 32);
            buf.writeUtf(realizedProfit, 32);
            buf.writeBoolean(exchangeEnabled);
            buf.writeUtf(dollarsPerEmerald, 32);
            buf.writeVarInt(emeraldsInInventory);
            buf.writeBoolean(fractional);
            buf.writeVarInt(holdings.size());
            holdings.forEach(h -> h.write(buf));
            buf.writeVarInt(history.size());
            history.forEach(a -> a.write(buf));
            buf.writeBoolean(limitOrders);
            buf.writeVarInt(maxOrderHours);
            int o = Math.min(orders.size(), 200);
            buf.writeVarInt(o);
            for (int i = 0; i < o; i++) orders.get(i).write(buf);
            buf.writeBoolean(stopOrders);
            buf.writeVarInt(maxStopDays);
            buf.writeVarInt(maxTrailPercent);
            buf.writeUtf(dividends, 32);
            buf.writeBoolean(priceAlerts);
            int an = Math.min(alerts.size(), 200);
            buf.writeVarInt(an);
            for (int i = 0; i < an; i++) alerts.get(i).write(buf);
            buf.writeBoolean(recurringBuys);
            int rn = Math.min(recurring.size(), 200);
            buf.writeVarInt(rn);
            for (int i = 0; i < rn; i++) recurring.get(i).write(buf);
            account.write(buf);
            int cn = Math.min(accounts.size(), MAX_ACCOUNTS);
            buf.writeVarInt(cn);
            for (int i = 0; i < cn; i++) accounts.get(i).write(buf);
            buf.writeVarInt(rules.hours().ordinal());
            buf.writeVarInt(rules.shortPercent());
            buf.writeBoolean(rules.borrowFees());
            buf.writeBoolean(rules.dayTradeLimit());
            buf.writeVarInt(dayTradesLeft);
            int sn = Math.min(shorts.size(), MAX_QUOTES);
            buf.writeVarInt(sn);
            for (int i = 0; i < sn; i++) shorts.get(i).write(buf);
            buf.writeUtf(borrowFees, 32);
        }

        @Override
        public Type<Portfolio> type() {
            return TYPE;
        }
    }

    /** Result of a request made from the trading screen. */
    public record TradeFeedback(boolean success, String message) implements CustomPacketPayload {
        public static final Type<TradeFeedback> TYPE = id("trade_feedback");
        public static final StreamCodec<FriendlyByteBuf, TradeFeedback> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeBoolean(p.success);
                    buf.writeUtf(p.message.length() <= 512 ? p.message : p.message.substring(0, 509) + "...", 512);
                },
                buf -> new TradeFeedback(buf.readBoolean(), buf.readUtf(512)));

        @Override
        public Type<TradeFeedback> type() {
            return TYPE;
        }
    }

    /** Today's price samples per symbol for the Computer's charts. Sent when new samples arrive. */
    public record PriceHistory(java.util.Map<String, float[]> points) implements CustomPacketPayload {
        public static final Type<PriceHistory> TYPE = id("price_history");
        public static final StreamCodec<FriendlyByteBuf, PriceHistory> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    // Never more than the reader accepts, or the rest of the packet would be left unread.
                    int n = Math.min(p.points.size(), MAX_QUOTES);
                    buf.writeVarInt(n);
                    var it = p.points.entrySet().iterator();
                    for (int i = 0; i < n; i++) {
                        var e = it.next();
                        float[] values = e.getValue();
                        int len = Math.min(values.length, 512);
                        buf.writeUtf(e.getKey(), 16);
                        buf.writeVarInt(len);
                        for (int j = 0; j < len; j++) buf.writeFloat(values[j]);
                    }
                },
                buf -> {
                    int n = buf.readVarInt();
                    if (n < 0 || n > MAX_QUOTES) throw new IllegalArgumentException("Too many price histories");
                    java.util.Map<String, float[]> map = new java.util.HashMap<>();
                    for (int i = 0; i < n; i++) {
                        String symbol = buf.readUtf(16);
                        int len = buf.readVarInt();
                        if (len > 512) throw new IllegalArgumentException("Too many price samples");
                        float[] values = new float[len];
                        for (int j = 0; j < len; j++) values[j] = buf.readFloat();
                        map.put(symbol, values);
                    }
                    return new PriceHistory(map);
                });

        @Override
        public Type<PriceHistory> type() {
            return TYPE;
        }
    }

    /** One search result. {@code price} is 0 when the server has no price for it yet. */
    public record SearchMatch(String symbol, String name, double price, boolean exact) {}

    /** The results for one company in a search. */
    public record SearchGroup(String term, List<SearchMatch> matches) {}

    /** Answer to a {@link SearchRequest}: one group per company typed, in order. */
    public record SearchResults(String query, List<SearchGroup> groups) implements CustomPacketPayload {
        public static final Type<SearchResults> TYPE = id("search_results");
        public static final StreamCodec<FriendlyByteBuf, SearchResults> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.query, 128);
                    buf.writeVarInt(p.groups.size());
                    for (SearchGroup g : p.groups) {
                        buf.writeUtf(g.term(), 128);
                        buf.writeVarInt(g.matches().size());
                        for (SearchMatch m : g.matches()) {
                            buf.writeUtf(m.symbol(), 16);
                            buf.writeUtf(m.name().length() > 96 ? m.name().substring(0, 96) : m.name(), 96);
                            buf.writeDouble(m.price());
                            buf.writeBoolean(m.exact());
                        }
                    }
                },
                buf -> {
                    String query = buf.readUtf(128);
                    int n = Math.min(buf.readVarInt(), 8);
                    List<SearchGroup> groups = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        String term = buf.readUtf(128);
                        int m = Math.min(buf.readVarInt(), 10);
                        List<SearchMatch> matches = new ArrayList<>(m);
                        for (int j = 0; j < m; j++) {
                            matches.add(new SearchMatch(buf.readUtf(16), buf.readUtf(96), buf.readDouble(), buf.readBoolean()));
                        }
                        groups.add(new SearchGroup(term, matches));
                    }
                    return new SearchResults(query, groups);
                });

        @Override
        public Type<SearchResults> type() {
            return TYPE;
        }
    }

    /** A price chart for one stock and range (0 = 1 day, 1 = 1 week, 2 = 1 month, 3 = 1 year). */
    public record ChartData(String symbol, int range, double baseline, long[] times, float[] values, String note)
            implements CustomPacketPayload {
        public static final int MAX_POINTS = 1000;
        public static final Type<ChartData> TYPE = id("chart_data");
        public static final StreamCodec<FriendlyByteBuf, ChartData> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.symbol, 16);
                    buf.writeVarInt(p.range);
                    buf.writeDouble(p.baseline);
                    buf.writeVarInt(p.times.length);
                    for (long t : p.times) buf.writeLong(t);
                    buf.writeVarInt(p.values.length);
                    for (float v : p.values) buf.writeFloat(v);
                    buf.writeUtf(p.note, 256);
                },
                buf -> {
                    String symbol = buf.readUtf(16);
                    int range = buf.readVarInt();
                    double baseline = buf.readDouble();
                    int nt = buf.readVarInt();
                    if (nt > MAX_POINTS) throw new IllegalArgumentException("Too many chart points");
                    long[] times = new long[nt];
                    for (int i = 0; i < nt; i++) times[i] = buf.readLong();
                    int nv = buf.readVarInt();
                    if (nv > MAX_POINTS) throw new IllegalArgumentException("Too many chart points");
                    float[] values = new float[nv];
                    for (int i = 0; i < nv; i++) values[i] = buf.readFloat();
                    return new ChartData(symbol, range, baseline, times, values, buf.readUtf(256));
                });

        @Override
        public Type<ChartData> type() {
            return TYPE;
        }
    }

    /**
     * Key numbers about a stock; 0 means unknown. {@code note} says what the server would need to
     * fill in the rest, or "".
     *
     * @param borrowRate   what borrowing its shares costs a year, in percent
     * @param hardToBorrow whether that's more than for most stocks
     */
    public record KeyStats(String symbol, double marketCap, double pe, double yearHigh, double yearLow, double volume,
                           double averageVolume, double dividendYield, String note, double borrowRate, boolean hardToBorrow)
            implements CustomPacketPayload {
        public static final Type<KeyStats> TYPE = id("key_stats");
        public static final StreamCodec<FriendlyByteBuf, KeyStats> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.symbol, 16);
                    buf.writeDouble(p.marketCap);
                    buf.writeDouble(p.pe);
                    buf.writeDouble(p.yearHigh);
                    buf.writeDouble(p.yearLow);
                    buf.writeDouble(p.volume);
                    buf.writeDouble(p.averageVolume);
                    buf.writeDouble(p.dividendYield);
                    buf.writeUtf(p.note, 256);
                    buf.writeDouble(p.borrowRate);
                    buf.writeBoolean(p.hardToBorrow);
                },
                buf -> new KeyStats(buf.readUtf(16), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readUtf(256), buf.readDouble(), buf.readBoolean()));

        @Override
        public Type<KeyStats> type() {
            return TYPE;
        }
    }

    /**
     * An account's net worth over time: a point every half hour for about a week, and one a day for
     * as long as it's there. Times are epoch seconds, oldest first. {@code account} is as in
     * {@link AccountEntry}.
     */
    public record WorthData(String account, long[] recentTimes, float[] recent, long[] dailyTimes, float[] daily)
            implements CustomPacketPayload {
        public static final int MAX_POINTS = 1000;
        public static final Type<WorthData> TYPE = id("worth_data");
        public static final StreamCodec<FriendlyByteBuf, WorthData> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    writePoints(buf, p.recentTimes, p.recent);
                    writePoints(buf, p.dailyTimes, p.daily);
                },
                buf -> {
                    String account = buf.readUtf(16);
                    int n = count(buf);
                    long[] rt = new long[n];
                    float[] rv = new float[n];
                    readPoints(buf, rt, rv);
                    int d = count(buf);
                    long[] dt = new long[d];
                    float[] dv = new float[d];
                    readPoints(buf, dt, dv);
                    return new WorthData(account, rt, rv, dt, dv);
                });

        private static int count(FriendlyByteBuf buf) {
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_POINTS) throw new IllegalArgumentException("Too many chart points");
            return n;
        }

        private static void writePoints(FriendlyByteBuf buf, long[] times, float[] values) {
            // The newest points, if there are ever too many.
            int from = Math.max(0, times.length - MAX_POINTS);
            buf.writeVarInt(times.length - from);
            for (int i = from; i < times.length; i++) {
                buf.writeLong(times[i]);
                buf.writeFloat(values[i]);
            }
        }

        private static void readPoints(FriendlyByteBuf buf, long[] times, float[] values) {
            for (int i = 0; i < times.length; i++) {
                times[i] = buf.readLong();
                values[i] = buf.readFloat();
            }
        }

        @Override
        public Type<WorthData> type() {
            return TYPE;
        }
    }

    /** A news headline. {@code time} is epoch seconds; {@code url} is empty or an https link. */
    public record NewsItem(String headline, String source, String url, long time, String related, String summary) {}

    /** A top gainer or loser of the day. */
    public record Mover(String symbol, String name, double price, double changePercent) {}

    /** Headlines (for {@code symbol}, or the market when empty) and today's movers. */
    public record NewsData(String symbol, List<Mover> gainers, List<Mover> losers, String moversNote, List<NewsItem> items,
                           String error) implements CustomPacketPayload {
        public static final Type<NewsData> TYPE = id("news_data");
        public static final StreamCodec<FriendlyByteBuf, NewsData> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.symbol, 16);
                    writeMovers(buf, p.gainers);
                    writeMovers(buf, p.losers);
                    buf.writeUtf(p.moversNote, 64);
                    buf.writeVarInt(p.items.size());
                    for (NewsItem i : p.items) {
                        buf.writeUtf(i.headline(), 256);
                        buf.writeUtf(i.source(), 64);
                        buf.writeUtf(i.url(), 512);
                        buf.writeLong(i.time());
                        buf.writeUtf(i.related(), 64);
                        buf.writeUtf(i.summary(), 512);
                    }
                    buf.writeUtf(p.error.length() > 200 ? p.error.substring(0, 200) : p.error, 256);
                },
                buf -> {
                    String symbol = buf.readUtf(16);
                    List<Mover> gainers = readMovers(buf);
                    List<Mover> losers = readMovers(buf);
                    String note = buf.readUtf(64);
                    int n = Math.min(buf.readVarInt(), 50);
                    List<NewsItem> items = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        items.add(new NewsItem(buf.readUtf(256), buf.readUtf(64), buf.readUtf(512), buf.readLong(),
                                buf.readUtf(64), buf.readUtf(512)));
                    }
                    return new NewsData(symbol, gainers, losers, note, items, buf.readUtf(256));
                });

        private static void writeMovers(FriendlyByteBuf buf, List<Mover> movers) {
            buf.writeVarInt(movers.size());
            for (Mover m : movers) {
                buf.writeUtf(m.symbol(), 16);
                buf.writeUtf(m.name().length() > 96 ? m.name().substring(0, 96) : m.name(), 96);
                buf.writeDouble(m.price());
                buf.writeDouble(m.changePercent());
            }
        }

        private static List<Mover> readMovers(FriendlyByteBuf buf) {
            int n = Math.min(buf.readVarInt(), 20);
            List<Mover> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) out.add(new Mover(buf.readUtf(16), buf.readUtf(96), buf.readDouble(), buf.readDouble()));
            return out;
        }

        @Override
        public Type<NewsData> type() {
            return TYPE;
        }
    }

    /** Tells the client to open a market screen. {@code pos} is the Computer's position, or null. */
    public record OpenScreen(int kind, java.util.Optional<net.minecraft.core.BlockPos> pos) implements CustomPacketPayload {
        public static final int PHONE = 0;
        public static final int COMPUTER = 1;
        public static final Type<OpenScreen> TYPE = id("open_screen");
        public static final StreamCodec<FriendlyByteBuf, OpenScreen> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeVarInt(p.kind);
                    buf.writeBoolean(p.pos.isPresent());
                    p.pos.ifPresent(buf::writeBlockPos);
                },
                buf -> new OpenScreen(buf.readVarInt(), buf.readBoolean() ? java.util.Optional.of(buf.readBlockPos()) : java.util.Optional.empty()));

        @Override
        public Type<OpenScreen> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------------- client -> server

    /** What a {@link TradeRequest} does. The order is part of the packet, so only add to the end. */
    public enum Side { BUY, SELL, SHORT, COVER }

    /** Buy, sell, sell short or cover. {@code amount} uses the same syntax as the command ("10", "$500", "all"). */
    public record TradeRequest(String account, String symbol, Side side, String amount) implements CustomPacketPayload {
        public static final Type<TradeRequest> TYPE = id("trade_request");
        public static final StreamCodec<FriendlyByteBuf, TradeRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    buf.writeUtf(p.symbol, 16);
                    buf.writeEnum(p.side);
                    buf.writeUtf(p.amount, 32);
                },
                buf -> new TradeRequest(buf.readUtf(16), buf.readUtf(16), buf.readEnum(Side.class), buf.readUtf(32)));

        @Override
        public Type<TradeRequest> type() {
            return TYPE;
        }
    }

    /** Deposit or withdraw emeralds. {@code count} of -1 means as many as possible. */
    public record ExchangeRequest(boolean deposit, int count) implements CustomPacketPayload {
        public static final Type<ExchangeRequest> TYPE = id("exchange_request");
        public static final StreamCodec<FriendlyByteBuf, ExchangeRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeBoolean(p.deposit);
                    buf.writeVarInt(p.count);
                },
                buf -> new ExchangeRequest(buf.readBoolean(), buf.readVarInt()));

        @Override
        public Type<ExchangeRequest> type() {
            return TYPE;
        }
    }

    /** Look up a symbol that isn't on the board yet, from the Computer's search box. */
    public record LookupRequest(String symbol) implements CustomPacketPayload {
        public static final Type<LookupRequest> TYPE = id("lookup_request");
        public static final StreamCodec<FriendlyByteBuf, LookupRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeUtf(p.symbol, 16), buf -> new LookupRequest(buf.readUtf(16)));

        @Override
        public Type<LookupRequest> type() {
            return TYPE;
        }
    }

    /** Search by ticker or company name, for example "nvidia" or "bank of america". */
    public record SearchRequest(String query) implements CustomPacketPayload {
        public static final Type<SearchRequest> TYPE = id("search_request");
        public static final StreamCodec<FriendlyByteBuf, SearchRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeUtf(p.query, 128), buf -> new SearchRequest(buf.readUtf(128)));

        @Override
        public Type<SearchRequest> type() {
            return TYPE;
        }
    }

    /** Ask for a chart. {@code range}: 0 = 1 day, 1 = 1 week, 2 = 1 month, 3 = 1 year. */
    public record ChartRequest(String symbol, int range) implements CustomPacketPayload {
        public static final Type<ChartRequest> TYPE = id("chart_request");
        public static final StreamCodec<FriendlyByteBuf, ChartRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.symbol, 16);
                    buf.writeVarInt(p.range);
                },
                buf -> new ChartRequest(buf.readUtf(16), buf.readVarInt()));

        @Override
        public Type<ChartRequest> type() {
            return TYPE;
        }
    }

    /** Ask for headlines for one stock, or market headlines when {@code symbol} is empty. */
    public record NewsRequest(String symbol) implements CustomPacketPayload {
        public static final Type<NewsRequest> TYPE = id("news_request");
        public static final StreamCodec<FriendlyByteBuf, NewsRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeUtf(p.symbol, 16), buf -> new NewsRequest(buf.readUtf(16)));

        @Override
        public Type<NewsRequest> type() {
            return TYPE;
        }
    }

    /**
     * Place an order. {@code amount} uses the trade syntax ("10", "$500", "all"; stops take shares or
     * "all"). {@code hours} is how long it stays open: 0 means until today's close, and -1 (stops
     * only) until it's cancelled.
     *
     * @param kind  {@link #KIND_LIMIT}, {@link #KIND_STOP} or {@link #KIND_TRAILING_STOP}; stops always sell
     * @param price a limit order's price per share, a stop's stop price, or a trailing stop's percent
     */
    public record OrderRequest(String account, String symbol, boolean buy, String amount, String price, int hours, int kind)
            implements CustomPacketPayload {
        public static final Type<OrderRequest> TYPE = id("order_request");
        public static final StreamCodec<FriendlyByteBuf, OrderRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    buf.writeUtf(p.symbol, 16);
                    buf.writeBoolean(p.buy);
                    buf.writeUtf(p.amount, 32);
                    buf.writeUtf(p.price, 32);
                    buf.writeVarInt(p.hours);
                    buf.writeVarInt(p.kind);
                },
                buf -> new OrderRequest(buf.readUtf(16), buf.readUtf(16), buf.readBoolean(), buf.readUtf(32), buf.readUtf(32),
                        buf.readVarInt(), buf.readVarInt()));

        @Override
        public Type<OrderRequest> type() {
            return TYPE;
        }
    }

    /** Ask for a stock's key numbers. */
    public record StatsRequest(String symbol) implements CustomPacketPayload {
        public static final Type<StatsRequest> TYPE = id("stats_request");
        public static final StreamCodec<FriendlyByteBuf, StatsRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeUtf(p.symbol, 16), buf -> new StatsRequest(buf.readUtf(16)));

        @Override
        public Type<StatsRequest> type() {
            return TYPE;
        }
    }

    /** Ask for your own net worth over time. */
    public record WorthRequest() implements CustomPacketPayload {
        public static final Type<WorthRequest> TYPE = id("worth_request");
        public static final WorthRequest INSTANCE = new WorthRequest();
        public static final StreamCodec<FriendlyByteBuf, WorthRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<WorthRequest> type() {
            return TYPE;
        }
    }

    /** Set a price alert. {@code when} is a price ("200") or a move in one day ("5%"). */
    public record AlertRequest(String account, String symbol, String when) implements CustomPacketPayload {
        public static final Type<AlertRequest> TYPE = id("alert_request");
        public static final StreamCodec<FriendlyByteBuf, AlertRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    buf.writeUtf(p.symbol, 16);
                    buf.writeUtf(p.when, 32);
                },
                buf -> new AlertRequest(buf.readUtf(16), buf.readUtf(16), buf.readUtf(32)));

        @Override
        public Type<AlertRequest> type() {
            return TYPE;
        }
    }

    /** Set up a recurring buy of a dollar amount. {@code schedule} is as in {@link RecurringEntry}. */
    public record RecurringRequest(String account, String symbol, String dollars, String schedule) implements CustomPacketPayload {
        public static final Type<RecurringRequest> TYPE = id("recurring_request");
        public static final StreamCodec<FriendlyByteBuf, RecurringRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    buf.writeUtf(p.symbol, 16);
                    buf.writeUtf(p.dollars, 32);
                    buf.writeUtf(p.schedule, 16);
                },
                buf -> new RecurringRequest(buf.readUtf(16), buf.readUtf(16), buf.readUtf(32), buf.readUtf(16)));

        @Override
        public Type<RecurringRequest> type() {
            return TYPE;
        }
    }

    /** Cancel one of your orders, alerts or recurring buys by number, or all orders and stops with -1. */
    public record CancelOrderRequest(String account, int orderId) implements CustomPacketPayload {
        public static final Type<CancelOrderRequest> TYPE = Payloads.id("cancel_order");
        public static final StreamCodec<FriendlyByteBuf, CancelOrderRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.account, 16);
                    buf.writeVarInt(p.orderId);
                },
                buf -> new CancelOrderRequest(buf.readUtf(16), buf.readVarInt()));

        @Override
        public Type<CancelOrderRequest> type() {
            return TYPE;
        }
    }

    /**
     * The stocks on a player's screen, so the server refreshes those first. {@code selected} is the
     * stock open in the ticket (refreshed every few seconds), or "" when none is.
     */
    public record WatchRequest(String selected, List<String> symbols) implements CustomPacketPayload {
        public static final int MAX = 24;
        public static final Type<WatchRequest> TYPE = id("watch_request");
        public static final StreamCodec<FriendlyByteBuf, WatchRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.selected, 16);
                    int n = Math.min(p.symbols.size(), MAX);
                    buf.writeVarInt(n);
                    for (int i = 0; i < n; i++) buf.writeUtf(p.symbols.get(i), 16);
                },
                buf -> {
                    String selected = buf.readUtf(16);
                    int n = buf.readVarInt();
                    if (n < 0 || n > MAX) throw new IllegalArgumentException("Too many symbols: " + n);
                    List<String> symbols = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) symbols.add(buf.readUtf(16));
                    return new WatchRequest(selected, symbols);
                });

        @Override
        public Type<WatchRequest> type() {
            return TYPE;
        }
    }

    /** Asks for the server's richest players, for the Computer's Leaderboard app. */
    public record LeaderboardRequest() implements CustomPacketPayload {
        public static final Type<LeaderboardRequest> TYPE = id("leaderboard_request");
        public static final LeaderboardRequest INSTANCE = new LeaderboardRequest();
        public static final StreamCodec<FriendlyByteBuf, LeaderboardRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<LeaderboardRequest> type() {
            return TYPE;
        }
    }

    /**
     * One row of a leaderboard. Amounts are decimal strings; {@code percent} is the profit as a
     * percent of what the player put in, or "" when that can't be worked out.
     */
    public record LeaderEntry(int rank, String name, String netWorth, String profit, String percent, boolean you) {}

    /**
     * One board ({@code kind} is a {@link com.surilexa.stockmarket.account.Leaderboard.Board}
     * ordinal): its top rows, plus the asking player's own row when they're on it but not in the top.
     * {@code total} is how many players are on it.
     */
    public record Board(int kind, int total, List<LeaderEntry> entries) {}

    /**
     * Every leaderboard at once (net worth, biggest gains and losses in dollars and percent), so
     * switching tabs is instant. {@code players} counts every player with an account.
     */
    public record Leaderboard(List<Board> boards, int players, long updatedAt) implements CustomPacketPayload {
        public static final int MAX_BOARDS = 8;
        public static final int MAX_ROWS = 30;
        public static final Type<Leaderboard> TYPE = id("leaderboard");
        public static final StreamCodec<FriendlyByteBuf, Leaderboard> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    int boards = Math.min(p.boards.size(), MAX_BOARDS);
                    buf.writeVarInt(boards);
                    for (int b = 0; b < boards; b++) {
                        Board board = p.boards.get(b);
                        buf.writeVarInt(board.kind());
                        buf.writeVarInt(board.total());
                        int n = Math.min(board.entries().size(), MAX_ROWS);
                        buf.writeVarInt(n);
                        for (int i = 0; i < n; i++) {
                            LeaderEntry e = board.entries().get(i);
                            buf.writeVarInt(e.rank());
                            buf.writeUtf(e.name(), 32);
                            buf.writeUtf(e.netWorth(), 32);
                            buf.writeUtf(e.profit(), 32);
                            buf.writeUtf(e.percent(), 32);
                            buf.writeBoolean(e.you());
                        }
                    }
                    buf.writeVarInt(p.players);
                    buf.writeLong(p.updatedAt);
                },
                buf -> {
                    int boards = buf.readVarInt();
                    if (boards < 0 || boards > MAX_BOARDS) throw new IllegalArgumentException("Too many leaderboards: " + boards);
                    List<Board> list = new ArrayList<>(boards);
                    for (int b = 0; b < boards; b++) {
                        int kind = buf.readVarInt();
                        int total = buf.readVarInt();
                        int n = buf.readVarInt();
                        if (n < 0 || n > MAX_ROWS) throw new IllegalArgumentException("Too many leaderboard rows: " + n);
                        List<LeaderEntry> entries = new ArrayList<>(n);
                        for (int i = 0; i < n; i++) {
                            entries.add(new LeaderEntry(buf.readVarInt(), buf.readUtf(32), buf.readUtf(32), buf.readUtf(32),
                                    buf.readUtf(32), buf.readBoolean()));
                        }
                        list.add(new Board(kind, total, entries));
                    }
                    return new Leaderboard(list, buf.readVarInt(), buf.readLong());
                });

        /** The board of this kind, or null if the server didn't send it. */
        public Board board(int kind) {
            for (Board b : boards) if (b.kind() == kind) return b;
            return null;
        }

        @Override
        public Type<Leaderboard> type() {
            return TYPE;
        }
    }

    /** Sent when the trading screen opens, asking for fresh data right away. */
    public record SyncRequest() implements CustomPacketPayload {
        public static final Type<SyncRequest> TYPE = id("sync_request");
        public static final SyncRequest INSTANCE = new SyncRequest();
        public static final StreamCodec<FriendlyByteBuf, SyncRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<SyncRequest> type() {
            return TYPE;
        }
    }
}
