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
        PriceService.start(dir);
        MarketSync.reset();
        running = true;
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
        PriceService.start(dataDir(server));
        MarketSync.reset();
    }
}
