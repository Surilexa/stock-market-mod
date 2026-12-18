package com.surilexa.stockmarket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StockMarket {
    public static final String MOD_ID = "stockmarket";
    public static final String MOD_NAME = "Stock Market";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_NAME);

    private StockMarket() {}

    /** Called once by each loader's entrypoint. */
    public static void init() {
        LOG.info("{} loading on {}", MOD_NAME, com.surilexa.stockmarket.platform.Services.PLATFORM.getPlatformName());
    }
}
