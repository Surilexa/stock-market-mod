package com.surilexa.stockmarket.market.provider;

import com.surilexa.stockmarket.market.MarketStatus;
import com.surilexa.stockmarket.market.Quote;

import java.util.Collection;
import java.util.Map;

/** A source of stock prices. Implementations block and must only be called off the server thread. */
public interface MarketDataProvider {
    String name();

    boolean isConfigured();

    /** Fetches quotes for the given symbols. Symbols the provider doesn't know are left out of the result. */
    Map<String, Quote> fetchQuotes(Collection<String> symbols) throws ProviderException;

    /** Whether this provider fetches many symbols in one request (so polling can batch them). */
    boolean supportsBatch();

    MarketStatus fetchMarketStatus() throws ProviderException;

    class ProviderException extends Exception {
        private final boolean rateLimited;

        public ProviderException(String message) {
            this(message, false);
        }

        public ProviderException(String message, boolean rateLimited) {
            super(message);
            this.rateLimited = rateLimited;
        }

        public ProviderException(String message, Throwable cause) {
            super(message, cause);
            this.rateLimited = false;
        }

        public boolean isRateLimited() {
            return rateLimited;
        }
    }
}
