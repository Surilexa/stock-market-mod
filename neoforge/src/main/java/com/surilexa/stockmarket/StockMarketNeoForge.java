package com.surilexa.stockmarket;

import com.surilexa.stockmarket.command.StockCommands;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.platform.NeoForgeRegistryHelper;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredRegister;
import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.network.PodSync;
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
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, StockMarket.MOD_ID);

    public StockMarketNeoForge(IEventBus modBus) {
        StockMarket.init();
        ModContent.register();
        NeoForgeRegistryHelper.attach(modBus);
        modBus.addListener(StockMarketNeoForge::registerPayloads);
        TABS.register(StockMarket.MOD_ID, () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.stockmarket"))
                .icon(() -> new ItemStack(ModContent.PHONE.get()))
                .displayItems((params, out) -> ModContent.tabItems().forEach(out::accept))
                .build());
        TABS.register(modBus);

        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> StockCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent e) -> ServerHooks.onServerStarting(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> ServerHooks.onServerStopping(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> ServerHooks.onServerTick(e.getServer()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) ServerHooks.onPlayerJoin(player);
        });
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("13");
        registrar.playToClient(Payloads.MarketSnapshot.TYPE, Payloads.MarketSnapshot.CODEC);
        registrar.playToClient(Payloads.Portfolio.TYPE, Payloads.Portfolio.CODEC);
        registrar.playToClient(Payloads.TradeFeedback.TYPE, Payloads.TradeFeedback.CODEC);
        registrar.playToClient(Payloads.OpenScreen.TYPE, Payloads.OpenScreen.CODEC);
        registrar.playToClient(Payloads.PriceHistory.TYPE, Payloads.PriceHistory.CODEC);
        registrar.playToClient(Payloads.SearchResults.TYPE, Payloads.SearchResults.CODEC);
        registrar.playToClient(Payloads.ChartData.TYPE, Payloads.ChartData.CODEC);
        registrar.playToClient(Payloads.NewsData.TYPE, Payloads.NewsData.CODEC);
        registrar.playToClient(Payloads.Leaderboard.TYPE, Payloads.Leaderboard.CODEC);
        registrar.playToClient(Payloads.KeyStats.TYPE, Payloads.KeyStats.CODEC);
        registrar.playToClient(Payloads.WorthData.TYPE, Payloads.WorthData.CODEC);
        registrar.playToClient(Payloads.SetupStatus.TYPE, Payloads.SetupStatus.CODEC);
        registrar.playToClient(PodPayloads.PodsData.TYPE, PodPayloads.PodsData.CODEC);
        registrar.playToClient(PodPayloads.PodPlayers.TYPE, PodPayloads.PodPlayers.CODEC);
        registrar.playToServer(Payloads.NewsRequest.TYPE, Payloads.NewsRequest.CODEC,
                (p, ctx) -> MarketSync.handleNews((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.SearchRequest.TYPE, Payloads.SearchRequest.CODEC,
                (p, ctx) -> MarketSync.handleSearch((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.ChartRequest.TYPE, Payloads.ChartRequest.CODEC,
                (p, ctx) -> MarketSync.handleChart((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.LookupRequest.TYPE, Payloads.LookupRequest.CODEC,
                (p, ctx) -> MarketSync.handleLookup((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.TradeRequest.TYPE, Payloads.TradeRequest.CODEC,
                (p, ctx) -> MarketSync.handleTrade((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.ExchangeRequest.TYPE, Payloads.ExchangeRequest.CODEC,
                (p, ctx) -> MarketSync.handleExchange((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.SyncRequest.TYPE, Payloads.SyncRequest.CODEC,
                (p, ctx) -> MarketSync.handleSyncRequest((ServerPlayer) ctx.player()));
        registrar.playToServer(Payloads.OrderRequest.TYPE, Payloads.OrderRequest.CODEC,
                (p, ctx) -> MarketSync.handleOrder((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.CancelOrderRequest.TYPE, Payloads.CancelOrderRequest.CODEC,
                (p, ctx) -> MarketSync.handleCancelOrder((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.WatchRequest.TYPE, Payloads.WatchRequest.CODEC,
                (p, ctx) -> MarketSync.handleWatch((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.LeaderboardRequest.TYPE, Payloads.LeaderboardRequest.CODEC,
                (p, ctx) -> MarketSync.handleLeaderboard((ServerPlayer) ctx.player()));
        registrar.playToServer(Payloads.StatsRequest.TYPE, Payloads.StatsRequest.CODEC,
                (p, ctx) -> MarketSync.handleStats((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.WorthRequest.TYPE, Payloads.WorthRequest.CODEC,
                (p, ctx) -> MarketSync.handleWorth((ServerPlayer) ctx.player()));
        registrar.playToServer(Payloads.SetupRequest.TYPE, Payloads.SetupRequest.CODEC,
                (p, ctx) -> com.surilexa.stockmarket.network.ServerSetup.handleRequest((ServerPlayer) ctx.player()));
        registrar.playToServer(Payloads.SetupKeys.TYPE, Payloads.SetupKeys.CODEC,
                (p, ctx) -> com.surilexa.stockmarket.network.ServerSetup.handleKeys((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.AlertRequest.TYPE, Payloads.AlertRequest.CODEC,
                (p, ctx) -> MarketSync.handleAlert((ServerPlayer) ctx.player(), p));
        registrar.playToServer(Payloads.RecurringRequest.TYPE, Payloads.RecurringRequest.CODEC,
                (p, ctx) -> MarketSync.handleRecurring((ServerPlayer) ctx.player(), p));
        registrar.playToServer(PodPayloads.PodsRequest.TYPE, PodPayloads.PodsRequest.CODEC,
                (p, ctx) -> PodSync.handleRequest((ServerPlayer) ctx.player()));
        registrar.playToServer(PodPayloads.PodEdit.TYPE, PodPayloads.PodEdit.CODEC,
                (p, ctx) -> PodSync.handleEdit((ServerPlayer) ctx.player(), p));
        registrar.playToServer(PodPayloads.PodAction.TYPE, PodPayloads.PodAction.CODEC,
                (p, ctx) -> PodSync.handleAction((ServerPlayer) ctx.player(), p));
        registrar.playToServer(PodPayloads.PrizeItem.TYPE, PodPayloads.PrizeItem.CODEC,
                (p, ctx) -> PodSync.handlePrizeItem((ServerPlayer) ctx.player(), p));
    }
}
