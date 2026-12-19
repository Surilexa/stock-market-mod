package com.surilexa.stockmarket;

import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;

/** Loader-independent server lifecycle. Each loader forwards its events here. */
public final class ServerHooks {
    private static boolean running;

    private ServerHooks() {}

    public static Path dataDir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.DATA).resolve(StockMarket.MOD_ID);
    }

    public static void onServerStarting(MinecraftServer server) {
        StockConfig.load(Services.PLATFORM.getConfigDir());
        Path dir = dataDir(server);
        AccountStore.open(dir);
        startPrices(server);
        MarketSync.reset();
        running = true;
    }

    /** Starts price fetching, including every stock someone owns or has an order for. */
    private static void startPrices(MinecraftServer server) {
        PriceService.start(dataDir(server));
        java.util.Set<String> owned = new java.util.LinkedHashSet<>();
        AccountStore.get().all().values().forEach(a -> {
            owned.addAll(a.positions.keySet());
            a.orders.forEach(o -> owned.add(o.symbol));
            a.alerts.forEach(o -> owned.add(o.symbol));
            a.recurring.forEach(o -> owned.add(o.symbol));
        });
        PriceService.get().track(owned);
    }

    public static void onServerStopping(MinecraftServer server) {
        running = false;
        PriceService.stop();
        AccountStore.close();
    }

    public static void onServerTick(MinecraftServer server) {
        if (running) MarketSync.tick(server);
    }

    public static void onPlayerJoin(ServerPlayer player) {
        if (running) MarketSync.onPlayerJoin(player);
    }

    /** Re-reads the config file and restarts price fetching. */
    public static void reload(MinecraftServer server) {
        StockConfig.load(Services.PLATFORM.getConfigDir());
        startPrices(server);
        MarketSync.reset();
    }
}
