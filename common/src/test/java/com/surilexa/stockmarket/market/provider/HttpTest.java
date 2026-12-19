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
    void allowsHistoryAndSymbolLists() {
        assertTrue(ok("https://finnhub.io/api/v1/stock/symbol?exchange=US"));
        assertTrue(ok("https://data.alpaca.markets/v2/stocks/bars?symbols=AAPL&timeframe=1Day"));
        assertTrue(ok("https://paper-api.alpaca.markets/v2/assets?status=active"));
        assertFalse(ok("https://paper-api.alpaca.markets/v2/assets/AAPL/orders"));
        assertFalse(ok("https://api.alpaca.markets/v2/assets"));
    }

    @Test
    void allowsNewsAndMovers() {
        assertTrue(ok("https://finnhub.io/api/v1/news?category=general"));
        assertTrue(ok("https://finnhub.io/api/v1/company-news?symbol=NVDA&from=2026-12-01&to=2026-12-18"));
        assertTrue(ok("https://data.alpaca.markets/v1beta1/news?symbols=NVDA&limit=20"));
        assertTrue(ok("https://data.alpaca.markets/v1beta1/screener/stocks/movers?top=10"));
        assertFalse(ok("https://paper-api.alpaca.markets/v1beta1/news"));
        assertFalse(ok("https://data.alpaca.markets/v1beta1/screener/stocks/most-actives/orders"));
    }

    @Test
    void allowsCompanyNumbersDividendsAndSplits() {
        assertTrue(ok("https://finnhub.io/api/v1/stock/metric?symbol=AAPL&metric=all"));
        assertTrue(ok("https://data.alpaca.markets/v1/corporate-actions?symbols=AAPL&types=cash_dividend"));
        assertFalse(ok("https://paper-api.alpaca.markets/v2/corporate_actions/announcements"));
        assertFalse(ok("https://broker-api.alpaca.markets/v1/corporate-actions"));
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
