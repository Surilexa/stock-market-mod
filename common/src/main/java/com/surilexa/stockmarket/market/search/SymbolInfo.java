package com.surilexa.stockmarket.market.search;

import java.util.List;

/** One searchable stock. */
public record SymbolInfo(String symbol, String name, List<String> aliases, boolean popular) {
    public SymbolInfo {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
    }

    public String cleanName() {
        return SymbolSearch.cleanName(name);
    }
}
