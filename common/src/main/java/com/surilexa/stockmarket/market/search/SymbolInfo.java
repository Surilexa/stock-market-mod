package com.surilexa.stockmarket.market.search;

import java.util.List;

/**
 * One searchable stock.
 *
 * @param symbol  ticker, e.g. "NVDA"
 * @param name    company name as the data source writes it, e.g. "NVIDIA Corp"
 * @param aliases extra lowercase names people search for, e.g. "google" for GOOGL
 * @param popular true for well-known companies, which rank first when names tie
 */
public record SymbolInfo(String symbol, String name, List<String> aliases, boolean popular) {
    public SymbolInfo {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
    }

    /** Lowercase name without punctuation or endings like "Inc" and "Corp". Computed once per search index. */
    public String cleanName() {
        return SymbolSearch.cleanName(name);
    }
}
