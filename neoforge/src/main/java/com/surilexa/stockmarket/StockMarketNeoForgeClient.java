package com.surilexa.stockmarket;

import com.surilexa.stockmarket.client.ClientMarketData;
import com.surilexa.stockmarket.client.RewardsScreen;
import com.surilexa.stockmarket.client.StockClient;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = StockMarket.MOD_ID, dist = Dist.CLIENT)
public class StockMarketNeoForgeClient {
    public StockMarketNeoForgeClient(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.registerCategory(StockClient.CATEGORY);
            e.register(StockClient.OPEN_PHONE);
        });
        modBus.addListener((RegisterMenuScreensEvent e) -> e.register(ModContent.REWARDS.get(), RewardsScreen::new));
        modBus.addListener((RegisterClientPayloadHandlersEvent e) -> {
            e.register(Payloads.MarketSnapshot.TYPE, (p, ctx) -> ClientMarketData.onSnapshot(p));
            e.register(Payloads.Portfolio.TYPE, (p, ctx) -> ClientMarketData.onPortfolio(p));
            e.register(Payloads.TradeFeedback.TYPE, (p, ctx) -> ClientMarketData.onFeedback(p));
            e.register(Payloads.PriceHistory.TYPE, (p, ctx) -> ClientMarketData.onHistory(p));
            e.register(Payloads.SearchResults.TYPE, (p, ctx) -> ClientMarketData.onSearchResults(p));
            e.register(Payloads.ChartData.TYPE, (p, ctx) -> ClientMarketData.onChart(p));
            e.register(Payloads.NewsData.TYPE, (p, ctx) -> ClientMarketData.onNews(p));
            e.register(Payloads.Leaderboard.TYPE, (p, ctx) -> ClientMarketData.onLeaderboard(p));
            e.register(Payloads.KeyStats.TYPE, (p, ctx) -> ClientMarketData.onStats(p));
            e.register(Payloads.WorthData.TYPE, (p, ctx) -> ClientMarketData.onWorth(p));
            e.register(Payloads.SetupStatus.TYPE, (p, ctx) -> ClientMarketData.onSetup(p));
            e.register(PodPayloads.PodsData.TYPE, (p, ctx) -> ClientMarketData.onPods(p));
            e.register(PodPayloads.PodPlayers.TYPE, (p, ctx) -> ClientMarketData.onPodPlayers(p));
            e.register(Payloads.OpenScreen.TYPE, (p, ctx) -> StockClient.onOpenScreen(p));
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> StockClient.tick(Minecraft.getInstance()));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> ClientMarketData.clear());
    }
}
