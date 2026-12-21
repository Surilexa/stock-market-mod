package com.surilexa.stockmarket;

import com.surilexa.stockmarket.command.StockCommands;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.network.PodSync;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

public class StockMarketFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        StockMarket.init();
        ModContent.register();
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, StockMarket.MOD_ID),
                FabricCreativeModeTab.builder()
                        .title(Component.translatable("itemGroup.stockmarket"))
                        .icon(() -> new ItemStack(ModContent.PHONE.get()))
                        .displayItems((params, out) -> ModContent.tabItems().forEach(out::accept))
                        .build());

        PayloadTypeRegistry.clientboundPlay().register(Payloads.MarketSnapshot.TYPE, Payloads.MarketSnapshot.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Portfolio.TYPE, Payloads.Portfolio.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.TradeFeedback.TYPE, Payloads.TradeFeedback.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.OpenScreen.TYPE, Payloads.OpenScreen.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.PriceHistory.TYPE, Payloads.PriceHistory.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.SearchResults.TYPE, Payloads.SearchResults.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.ChartData.TYPE, Payloads.ChartData.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.NewsData.TYPE, Payloads.NewsData.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Leaderboard.TYPE, Payloads.Leaderboard.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.KeyStats.TYPE, Payloads.KeyStats.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.WorthData.TYPE, Payloads.WorthData.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.SetupStatus.TYPE, Payloads.SetupStatus.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PodPayloads.PodsData.TYPE, PodPayloads.PodsData.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PodPayloads.PodPlayers.TYPE, PodPayloads.PodPlayers.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.NewsRequest.TYPE, Payloads.NewsRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.SearchRequest.TYPE, Payloads.SearchRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.ChartRequest.TYPE, Payloads.ChartRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.LookupRequest.TYPE, Payloads.LookupRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.TradeRequest.TYPE, Payloads.TradeRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.ExchangeRequest.TYPE, Payloads.ExchangeRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.SyncRequest.TYPE, Payloads.SyncRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.OrderRequest.TYPE, Payloads.OrderRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.CancelOrderRequest.TYPE, Payloads.CancelOrderRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.WatchRequest.TYPE, Payloads.WatchRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.LeaderboardRequest.TYPE, Payloads.LeaderboardRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.StatsRequest.TYPE, Payloads.StatsRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.WorthRequest.TYPE, Payloads.WorthRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.SetupRequest.TYPE, Payloads.SetupRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.SetupKeys.TYPE, Payloads.SetupKeys.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.AlertRequest.TYPE, Payloads.AlertRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.RecurringRequest.TYPE, Payloads.RecurringRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PodPayloads.PodsRequest.TYPE, PodPayloads.PodsRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PodPayloads.PodEdit.TYPE, PodPayloads.PodEdit.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PodPayloads.PodAction.TYPE, PodPayloads.PodAction.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PodPayloads.PrizeItem.TYPE, PodPayloads.PrizeItem.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(Payloads.TradeRequest.TYPE, (p, ctx) -> MarketSync.handleTrade(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.ExchangeRequest.TYPE, (p, ctx) -> MarketSync.handleExchange(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.LookupRequest.TYPE, (p, ctx) -> MarketSync.handleLookup(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SearchRequest.TYPE, (p, ctx) -> MarketSync.handleSearch(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.ChartRequest.TYPE, (p, ctx) -> MarketSync.handleChart(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.NewsRequest.TYPE, (p, ctx) -> MarketSync.handleNews(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SyncRequest.TYPE, (p, ctx) -> MarketSync.handleSyncRequest(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.OrderRequest.TYPE, (p, ctx) -> MarketSync.handleOrder(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.CancelOrderRequest.TYPE, (p, ctx) -> MarketSync.handleCancelOrder(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.WatchRequest.TYPE, (p, ctx) -> MarketSync.handleWatch(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.LeaderboardRequest.TYPE, (p, ctx) -> MarketSync.handleLeaderboard(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.StatsRequest.TYPE, (p, ctx) -> MarketSync.handleStats(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.WorthRequest.TYPE, (p, ctx) -> MarketSync.handleWorth(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SetupRequest.TYPE, (p, ctx) -> com.surilexa.stockmarket.network.ServerSetup.handleRequest(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SetupKeys.TYPE, (p, ctx) -> com.surilexa.stockmarket.network.ServerSetup.handleKeys(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.AlertRequest.TYPE, (p, ctx) -> MarketSync.handleAlert(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.RecurringRequest.TYPE, (p, ctx) -> MarketSync.handleRecurring(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(PodPayloads.PodsRequest.TYPE, (p, ctx) -> PodSync.handleRequest(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(PodPayloads.PodEdit.TYPE, (p, ctx) -> PodSync.handleEdit(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(PodPayloads.PodAction.TYPE, (p, ctx) -> PodSync.handleAction(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(PodPayloads.PrizeItem.TYPE, (p, ctx) -> PodSync.handlePrizeItem(ctx.player(), p));

        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> StockCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTING.register(ServerHooks::onServerStarting);
        ServerLifecycleEvents.SERVER_STOPPING.register(ServerHooks::onServerStopping);
        ServerTickEvents.END_SERVER_TICK.register(ServerHooks::onServerTick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> ServerHooks.onPlayerJoin(handler.getPlayer()));
    }
}
