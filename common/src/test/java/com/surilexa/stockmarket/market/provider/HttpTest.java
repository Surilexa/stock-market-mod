package com.surilexa.stockmarket.market.provider;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mod must never be able to reach real trading or account endpoints. */
class HttpTest {
    private static boolean ok(String url) {
        return Http.isReadOnlyMarketData(URI.create(url));
    }

    @Test
    void allowsPriceFeeds() {
        assertTrue(ok("https://finnhub.io/api/v1/quote?symbol=AAPL"));
        assertTrue(ok("https://finnhub.io/api/v1/stock/market-status?exchange=US"));
        assertTrue(ok("https://data.alpaca.markets/v2/stocks/snapshots?symbols=AAPL&feed=iex"));
        assertTrue(ok("https://paper-api.alpaca.markets/v2/clock"));
    }

    @Test
    void refusesTradingAndAccountEndpoints() {
        assertFalse(ok("https://paper-api.alpaca.markets/v2/orders"));
        assertFalse(ok("https://api.alpaca.markets/v2/orders"));
        assertFalse(ok("https://api.alpaca.markets/v2/account"));
        assertFalse(ok("https://paper-api.alpaca.markets/v2/positions"));
        assertFalse(ok("https://broker-api.alpaca.markets/v1/accounts"));
        assertFalse(ok("https://finnhub.io/api/v1/anything-else"));
        assertFalse(ok("http://finnhub.io/api/v1/quote?symbol=AAPL"));
        assertFalse(ok("https://example.com/api/v1/quote"));
    }
}
