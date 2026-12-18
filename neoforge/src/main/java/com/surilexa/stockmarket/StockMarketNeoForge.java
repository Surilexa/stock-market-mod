package com.surilexa.stockmarket;

import com.surilexa.stockmarket.command.StockCommands;
import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.network.Payloads;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@Mod(StockMarket.MOD_ID)
public class StockMarketNeoForge {
    public StockMarketNeoForge(IEventBus modBus) {
        StockMarket.init();
        modBus.addListener(StockMarketNeoForge::registerPayloads);

        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> StockCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent e) -> ServerHooks.onServerStarting(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> ServerHooks.onServerStopping(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> ServerHooks.onServerTick(e.getServer()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) ServerHooks.onPlayerJoin(player);
        });
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // optional(): players without the mod can still join and use the /stock commands.
        PayloadRegistrar registrar = event.registrar("1").optional();
        registrar.playToClient(Payloads.MarketSnapshot.TYPE, Payloads.MarketSnapshot.CODEC);
        registrar.playToClient(Payloads.Portfolio.TYPE, Payloads.Portfolio.CODEC);
        registrar.playToClient(Payloads.TradeFeedback.TYPE, Payloads.TradeFeedback.CODEC);
        // Handlers run on the server thread by default.
        registrar.playToServer(Payloads.TradeRequest.TYPE, Payloads.TradeRequest.CODEC,
                (p, ctx) -> MarketSync.handleTrade((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.ExchangeRequest.TYPE, Payloads.ExchangeRequest.CODEC,
                (p, ctx) -> MarketSync.handleExchange((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.SyncRequest.TYPE, Payloads.SyncRequest.CODEC,
                (p, ctx) -> MarketSync.handleSyncRequest((ServerPlayer) ctx.player()));
    }
}
