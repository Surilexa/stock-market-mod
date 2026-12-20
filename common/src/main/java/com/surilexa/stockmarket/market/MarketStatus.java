package com.surilexa.stockmarket.market;

/**
 * Whether US equity markets are in their regular session.
 *
 * @param session "regular", "pre-market", "post-market" or "closed"
 */
public record MarketStatus(boolean open, String session, long checkedAt) {
    public static final MarketStatus UNKNOWN = new MarketStatus(false, "unknown", 0);

    /** True during pre-market (4 to 9:30 AM New York time) and after-hours (4 to 8 PM) trading. */
    public boolean extended() {
        return !open && (session.startsWith("pre") || session.startsWith("post"));
    }
}
