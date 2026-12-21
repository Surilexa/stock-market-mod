package com.surilexa.stockmarket.network;

import com.surilexa.stockmarket.ServerHooks;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import com.surilexa.stockmarket.market.provider.FinnhubProvider;
import com.surilexa.stockmarket.market.provider.MarketDataProvider;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * The Server setup page in the Computer's Settings: admins paste a Finnhub or Alpaca key, the server
 * tries it with one request, and only then saves it and starts using it. Keys never go back to a client.
 */
public final class ServerSetup {
    private static final RequestLimit limit = new RequestLimit(5, 0.1);
    private static String finnhubCheck = "";
    private static String alpacaCheck = "";

    private ServerSetup() {}

    public static void reset() {
        finnhubCheck = "";
        alpacaCheck = "";
        limit.clear();
    }

    public static boolean isAdmin(ServerPlayer player) {
        return Commands.LEVEL_GAMEMASTERS.check(player.permissions()) || player.level().getServer().isSingleplayerOwner(player.nameAndId());
    }

    public static void onJoin(ServerPlayer player) {
        StockConfig c = StockConfig.get();
        if (!isAdmin(player) || c.hasFinnhub() || c.hasAlpaca()) return;
        player.sendSystemMessage(Component.literal("Stock Market: prices are off until the server has a free Finnhub or Alpaca key. "
                + "Add one in a Computer, under Settings > Server setup.").withStyle(ChatFormatting.GOLD));
    }

    public static void handleRequest(ServerPlayer player) {
        send(player, "", true);
    }

    private static void send(ServerPlayer player, String message, boolean ok) {
        boolean admin = isAdmin(player);
        StockConfig c = StockConfig.get();
        Services.NETWORK.sendToPlayer(player, new Payloads.SetupStatus(admin, admin ? state(c.hasFinnhub(), finnhubCheck) : "",
                admin ? state(c.hasAlpaca(), alpacaCheck) : "", message, ok));
    }

    private static String state(boolean set, String check) {
        return !set ? "Not set" : check.isEmpty() ? "Set" : check;
    }

    public static void handleKeys(ServerPlayer player, Payloads.SetupKeys request) {
        boolean finnhub = "finnhub".equals(request.provider());
        if (!finnhub && !"alpaca".equals(request.provider())) return;
        if (!isAdmin(player)) {
            send(player, "Only admins can change the server's keys", false);
            return;
        }
        if (!limit.allow(player.getUUID(), 1, System.currentTimeMillis())) {
            send(player, "Wait a few seconds and try again", false);
            return;
        }
        String name = finnhub ? "Finnhub" : "Alpaca";
        String key = request.key().trim();
        String secret = request.secret().trim();
        MinecraftServer server = player.level().getServer();
        if (key.isEmpty() && secret.isEmpty()) {
            apply(server, finnhub, "", "");
            send(player, "Removed the " + name + " key", true);
            StockMarket.LOG.info("{} removed the {} key", player.getName().getString(), name);
            return;
        }
        if (!finnhub && (key.isEmpty() || secret.isEmpty())) {
            send(player, "Alpaca needs both the key ID and the secret key", false);
            return;
        }
        send(player, "Checking the key with " + name + "...", true);
        CompletableFuture.supplyAsync(() -> {
            try {
                if (finnhub) FinnhubProvider.check(key);
                else AlpacaProvider.check(key, secret);
                return "";
            } catch (MarketDataProvider.ProviderException e) {
                return e.getMessage();
            }
        }).whenComplete((error, thrown) -> server.execute(() -> {
            String problem = thrown != null ? "the check didn't finish" : error;
            if (!problem.isEmpty()) {
                if (!player.hasDisconnected()) send(player, name + " turned the key down: " + problem + ". Nothing was changed", false);
                return;
            }
            apply(server, finnhub, key, secret);
            if (finnhub) finnhubCheck = "Working";
            else alpacaCheck = "Working";
            StockMarket.LOG.info("{} set a new {} key", player.getName().getString(), name);
            if (!player.hasDisconnected()) send(player, name + " works. Prices use it from now on", true);
        }));
    }

    private static void apply(MinecraftServer server, boolean finnhub, String key, String secret) {
        StockConfig c = StockConfig.get();
        if (finnhub) {
            c.finnhubApiKey = key;
            finnhubCheck = "";
        } else {
            c.alpacaApiKeyId = key;
            c.alpacaApiSecretKey = secret;
            alpacaCheck = "";
        }
        try {
            c.save(Services.PLATFORM.getConfigDir());
        } catch (IOException e) {
            StockMarket.LOG.error("Could not save the server's keys", e);
        }
        ServerHooks.reload(server);
    }
}
