package com.surilexa.stockmarket;

import com.surilexa.stockmarket.command.StockCommands;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.network.Payloads;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.world.item.CreativeModeTabs;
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
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(out -> out.accept(ModContent.PHONE.get()));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(out -> out.accept(ModContent.COMPUTER_ITEM.get()));

        PayloadTypeRegistry.clientboundPlay().register(Payloads.MarketSnapshot.TYPE, Payloads.MarketSnapshot.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Portfolio.TYPE, Payloads.Portfolio.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.TradeFeedback.TYPE, Payloads.TradeFeedback.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.OpenScreen.TYPE, Payloads.OpenScreen.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.PriceHistory.TYPE, Payloads.PriceHistory.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.LookupRequest.TYPE, Payloads.LookupRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.TradeRequest.TYPE, Payloads.TradeRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.ExchangeRequest.TYPE, Payloads.ExchangeRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.SyncRequest.TYPE, Payloads.SyncRequest.CODEC);

        // Fabric runs play payload handlers on the server thread.
        ServerPlayNetworking.registerGlobalReceiver(Payloads.TradeRequest.TYPE, (p, ctx) -> MarketSync.handleTrade(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.ExchangeRequest.TYPE, (p, ctx) -> MarketSync.handleExchange(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.LookupRequest.TYPE, (p, ctx) -> MarketSync.handleLookup(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SyncRequest.TYPE, (p, ctx) -> MarketSync.handleSyncRequest(ctx.player()));

        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> StockCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTING.register(ServerHooks::onServerStarting);
        ServerLifecycleEvents.SERVER_STOPPING.register(ServerHooks::onServerStopping);
        ServerTickEvents.END_SERVER_TICK.register(ServerHooks::onServerTick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> ServerHooks.onPlayerJoin(handler.getPlayer()));
    }
}
