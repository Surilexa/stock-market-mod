package com.surilexa.stockmarket;

import net.fabricmc.api.ModInitializer;

public class StockMarketFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        StockMarket.init();
    }
}
