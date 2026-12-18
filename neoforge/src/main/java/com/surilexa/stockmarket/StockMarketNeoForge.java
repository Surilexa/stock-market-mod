package com.surilexa.stockmarket;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod(StockMarket.MOD_ID)
public class StockMarketNeoForge {
    public StockMarketNeoForge(IEventBus modBus) {
        StockMarket.init();
    }
}
