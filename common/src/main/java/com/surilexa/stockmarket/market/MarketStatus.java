package com.surilexa.stockmarket.market;

/** Whether US equity markets are in their regular session. */
public record MarketStatus(boolean open, String session, long checkedAt) {
    public static final MarketStatus UNKNOWN = new MarketStatus(false, "unknown", 0);

    public boolean extended() {
        return !open && (session.startsWith("pre") || session.startsWith("post"));
    }
}
