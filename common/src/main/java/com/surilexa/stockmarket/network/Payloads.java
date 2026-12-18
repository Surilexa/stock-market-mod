package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.StockMarket;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Every packet the mod sends. Server-to-client packets carry only display data; the server
 * re-checks everything in client-to-server requests before acting on them.
 */
public final class Payloads {
    private Payloads() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, path));
    }

    // ------------------------------------------------------------------------- server -> client

    /** One row of the price board. */
    public record QuoteEntry(String symbol, double price, double previousClose, long timestamp) {
        static QuoteEntry read(FriendlyByteBuf buf) {
            return new QuoteEntry(buf.readUtf(16), buf.readDouble(), buf.readDouble(), buf.readLong());
        }

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(symbol, 16);
            buf.writeDouble(price);
            buf.writeDouble(previousClose);
            buf.writeLong(timestamp);
        }

        public double changePercent() {
            return previousClose > 0 ? (price - previousClose) / previousClose * 100.0 : 0;
        }
    }

    /** All tracked prices plus market status. Sent periodically while prices change. */
    public record MarketSnapshot(boolean marketOpen, boolean tradingAllowed, String session, String provider,
                                 boolean live, String error, List<QuoteEntry> quotes) implements CustomPacketPayload {
        public static final Type<MarketSnapshot> TYPE = id("market_snapshot");
        public static final StreamCodec<FriendlyByteBuf, MarketSnapshot> CODEC = CustomPacketPayload.codec(MarketSnapshot::write, MarketSnapshot::read);

        private static MarketSnapshot read(FriendlyByteBuf buf) {
            boolean open = buf.readBoolean();
            boolean allowed = buf.readBoolean();
            String session = buf.readUtf(64);
            String provider = buf.readUtf(64);
            boolean live = buf.readBoolean();
            String error = buf.readUtf(256);
            int n = buf.readVarInt();
            List<QuoteEntry> quotes = new ArrayList<>(Math.min(n, 256));
            for (int i = 0; i < n && i < 256; i++) quotes.add(QuoteEntry.read(buf));
            return new MarketSnapshot(open, allowed, session, provider, live, error, quotes);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(marketOpen);
            buf.writeBoolean(tradingAllowed);
            buf.writeUtf(session, 64);
            buf.writeUtf(provider, 64);
            buf.writeBoolean(live);
            buf.writeUtf(error.length() > 256 ? error.substring(0, 256) : error, 256);
            buf.writeVarInt(quotes.size());
            quotes.forEach(q -> q.write(buf));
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

    /** The receiving player's own cash and positions. Amounts are decimal strings so no precision is lost. */
    public record Portfolio(String cash, String realizedProfit, boolean exchangeEnabled, String dollarsPerEmerald,
                            int emeraldsInInventory, boolean fractional, List<Holding> holdings,
                            List<Activity> history) implements CustomPacketPayload {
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
            return new Portfolio(cash, realized, exchange, rate, emeralds, fractional, holdings, history);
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
                    buf.writeUtf(p.message, 512);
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
                    buf.writeVarInt(p.points.size());
                    p.points.forEach((symbol, values) -> {
                        buf.writeUtf(symbol, 16);
                        buf.writeVarInt(values.length);
                        for (float v : values) buf.writeFloat(v);
                    });
                },
                buf -> {
                    int n = Math.min(buf.readVarInt(), 256);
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

    /** Buy or sell. {@code amount} uses the same syntax as the command ("10", "$500", "all"). */
    public record TradeRequest(String symbol, boolean buy, String amount) implements CustomPacketPayload {
        public static final Type<TradeRequest> TYPE = id("trade_request");
        public static final StreamCodec<FriendlyByteBuf, TradeRequest> CODEC = CustomPacketPayload.codec(
                (p, buf) -> {
                    buf.writeUtf(p.symbol, 16);
                    buf.writeBoolean(p.buy);
                    buf.writeUtf(p.amount, 32);
                },
                buf -> new TradeRequest(buf.readUtf(16), buf.readBoolean(), buf.readUtf(32)));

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
