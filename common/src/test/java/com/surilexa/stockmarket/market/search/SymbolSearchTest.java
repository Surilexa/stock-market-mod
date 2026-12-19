package com.surilexa.stockmarket.market.search;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SymbolSearchTest {
    private static final SymbolSearch.Index INDEX = buildIndex();

    private static SymbolSearch.Index buildIndex() {
        List<SymbolInfo> all = new ArrayList<>(SymbolDirectory.loadSeed());
        // Lookalikes from the full US list, written the way Finnhub writes them.
        all.add(new SymbolInfo("APLE", "Apple Hospitality Reit Inc", null, false));
        all.add(new SymbolInfo("NVDL", "Graniteshares 2x Long Nvda Daily ETF", null, false));
        all.add(new SymbolInfo("BOH", "Bank Of Hawaii Corp", null, false));
        all.add(new SymbolInfo("AMZA", "Infracap Mlp ETF", null, false));
        all.add(new SymbolInfo("NVDS", "Tradr 1.5x Short Nvda Daily ETF", null, false));
        all.add(new SymbolInfo("TSLL", "Direxion Daily Tsla Bull 2x Shares", null, false));
        return new SymbolSearch.Index(all);
    }

    private static String top(String query) {
        List<SymbolSearch.Match> m = SymbolSearch.best(INDEX, query, 5);
        return m.isEmpty() ? null : m.get(0).info().symbol();
    }

    @Test
    void seedLoads() {
        assertTrue(SymbolDirectory.loadSeed().size() > 100);
    }

    @Test
    void tickerFindsItself() {
        assertEquals("NVDA", top("NVDA"));
        assertEquals("NVDA", top("nvda"));
        assertEquals("BRK.B", top("brk.b"));
        assertEquals("F", top("F"));
    }

    @Test
    void companyNameFindsTicker() {
        assertEquals("NVDA", top("nvidia"));
        assertEquals("AAPL", top("apple"));
        assertEquals("MSFT", top("Microsoft"));
        assertEquals("BAC", top("bank of america"));
        assertEquals("KO", top("coca cola"));
        assertEquals("JNJ", top("johnson & johnson"));
    }

    @Test
    void nicknamesFindTicker() {
        assertEquals("GOOGL", top("google"));
        assertEquals("META", top("facebook"));
        assertEquals("KO", top("coke"));
    }

    @Test
    void typosStillFindTheCompany() {
        assertEquals("NVDA", top("nvidai"));
        assertEquals("NVDA", top("nvida"));
        assertEquals("AAPL", top("appel"));
        // "aple" is also a real ticker, so it comes first, but Apple is still offered.
        assertTrue(SymbolSearch.best(INDEX, "aple", 5).stream().anyMatch(m -> m.info().symbol().equals("AAPL")));
        assertEquals("MSFT", top("microsfot"));
        assertEquals("GOOGL", top("gogle"));
        assertEquals("TSLA", top("tesal"));
        assertEquals("AMZN", top("amazn"));
    }

    @Test
    void exactMatchesAreMarkedExact() {
        assertTrue(SymbolSearch.best(INDEX, "nvidia", 5).get(0).exact());
        assertTrue(SymbolSearch.best(INDEX, "NVDA", 5).get(0).exact());
        assertFalse(SymbolSearch.best(INDEX, "nvidai", 5).get(0).exact());
    }

    @Test
    void oneQueryIsOneCompany() {
        List<SymbolSearch.Group> groups = SymbolSearch.search(INDEX, "nvidia", 10);
        assertEquals(1, groups.size());
        assertEquals("NVDA", groups.get(0).matches().get(0).info().symbol());
        // Several companies in one search are no longer split up.
        List<SymbolSearch.Group> several = SymbolSearch.search(INDEX, "nvidia apple google", 10);
        assertEquals(1, several.size());
        assertTrue(several.get(0).matches().isEmpty());
    }

    @Test
    void fullNamesAndExtraWordsStillMatch() {
        assertEquals("NVDA", top("nvidia corp"));
        assertEquals("NVDA", top("NVIDIA Corporation"));
        assertEquals("AAPL", top("apple inc"));
        assertEquals("NVDA", top("nvidia stock"));
        assertEquals("HD", top("the home depot"));
        assertEquals("JPM", top("jp morgan"));
    }

    @Test
    void wordsCanBeShortOrMisspelled() {
        assertEquals("BAC", top("bank amer"));
        assertEquals("BAC", top("bank of amercia"));
        assertEquals("BAC", top("bnak of america"));
        assertEquals("HD", top("home depto"));
        assertEquals("KO", top("coca cloa"));
    }

    @Test
    void nonsenseFindsNothing() {
        assertTrue(SymbolSearch.best(INDEX, "zzqxv", 5).isEmpty());
    }

    @Test
    void cleanNameDropsEndings() {
        assertEquals("nvidia", SymbolSearch.cleanName("NVIDIA CORP"));
        assertEquals("alphabet", SymbolSearch.cleanName("Alphabet Inc-Cl A"));
        assertEquals("walt disney", SymbolSearch.cleanName("The Walt Disney Co"));
    }

    @Test
    void distanceCountsSwapsAsOne() {
        assertEquals(1, SymbolSearch.distance("nvidai", "nvidia", 2));
        assertEquals(1, SymbolSearch.distance("aple", "apple", 1));
        assertEquals(3, SymbolSearch.distance("abc", "xyz12", 2));
    }
}
