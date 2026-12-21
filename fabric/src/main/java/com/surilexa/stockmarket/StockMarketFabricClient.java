package com.surilexa.stockmarket;

import com.surilexa.stockmarket.client.ClientMarketData;
import com.surilexa.stockmarket.client.RewardsScreen;
import com.surilexa.stockmarket.client.StockClient;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.MenuScreens;

public class StockMarketFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        KeyMapping.Category.register(StockClient.CATEGORY.id());
        KeyMappingHelper.registerKeyMapping(StockClient.OPEN_PHONE);
        ClientTickEvents.END_CLIENT_TICK.register(StockClient::tick);
        MenuScreens.register(ModContent.REWARDS.get(), RewardsScreen::new);

        ClientPlayNetworking.registerGlobalReceiver(Payloads.MarketSnapshot.TYPE, (p, ctx) -> ClientMarketData.onSnapshot(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Portfolio.TYPE, (p, ctx) -> ClientMarketData.onPortfolio(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.TradeFeedback.TYPE, (p, ctx) -> ClientMarketData.onFeedback(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.PriceHistory.TYPE, (p, ctx) -> ClientMarketData.onHistory(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.SearchResults.TYPE, (p, ctx) -> ClientMarketData.onSearchResults(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.ChartData.TYPE, (p, ctx) -> ClientMarketData.onChart(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.NewsData.TYPE, (p, ctx) -> ClientMarketData.onNews(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Leaderboard.TYPE, (p, ctx) -> ClientMarketData.onLeaderboard(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.KeyStats.TYPE, (p, ctx) -> ClientMarketData.onStats(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.WorthData.TYPE, (p, ctx) -> ClientMarketData.onWorth(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.SetupStatus.TYPE, (p, ctx) -> ClientMarketData.onSetup(p));
        ClientPlayNetworking.registerGlobalReceiver(PodPayloads.PodsData.TYPE, (p, ctx) -> ClientMarketData.onPods(p));
        ClientPlayNetworking.registerGlobalReceiver(PodPayloads.PodPlayers.TYPE, (p, ctx) -> ClientMarketData.onPodPlayers(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.OpenScreen.TYPE, (p, ctx) -> StockClient.onOpenScreen(p));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientMarketData.clear());
    }
}
