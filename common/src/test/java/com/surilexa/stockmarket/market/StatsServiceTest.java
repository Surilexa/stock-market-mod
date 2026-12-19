package com.surilexa.stockmarket.market;

import com.google.gson.JsonParser;
import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StatsServiceTest {
    @Test
    void readsCompanyNumbers() {
        var c = StatsService.parseCompany(JsonParser.parseString("""
                {"metric": {"marketCapitalization": 2800000.5, "peTTM": null, "peBasicExclExtraTTM": 31.2, "52WeekHigh": 260.1,
                 "52WeekLow": 164.08, "10DayAverageTradingVolume": 45.5, "dividendYieldIndicatedAnnual": 0.44}, "symbol": "AAPL"}
                """).getAsJsonObject());
        assertEquals(2.8000005e12, c.marketCap(), 1);
        assertEquals(31.2, c.pe());
        assertEquals(260.1, c.yearHigh());
        assertEquals(45_500_000, c.averageVolume(), 1);
        assertEquals(0.44, c.dividendYield());
    }

    @Test
    void missingNumbersAreZero() {
        assertEquals(StatsService.Company.NONE, StatsService.parseCompany(JsonParser.parseString("{\"metric\": {}}").getAsJsonObject()));
        assertEquals(StatsService.Company.NONE, StatsService.parseCompany(JsonParser.parseString("{}").getAsJsonObject()));
        assertEquals(0, StatsService.parseCompany(JsonParser.parseString("{\"metric\": {\"peTTM\": -12}}").getAsJsonObject()).pe(),
                "a company that lost money has no P/E");
        assertEquals(StatsService.Year.NONE, StatsService.summarize(List.of()));
    }

    @Test
    void summarizesAYearOfBars() {
        StatsService.Year y = StatsService.summarize(List.of(
                new AlpacaProvider.DayBar(1, 110, 90, 100, 1000),
                new AlpacaProvider.DayBar(2, 130, 95, 120, 3000),
                new AlpacaProvider.DayBar(3, 125, 100, 110, 500)));
        assertEquals(130, y.high());
        assertEquals(90, y.low());
        assertEquals(500, y.volume());
        assertEquals(2000, y.averageVolume(), "today isn't over, so it doesn't count");
    }

    @Test
    void eachSourceFillsInWhatTheOtherLacks() {
        var s = StatsService.merge("SPY", StatsService.Company.NONE, new StatsService.Year(700, 480, 5, 50));
        assertEquals(700, s.yearHigh());
        assertEquals(50, s.averageVolume());
        var t = StatsService.merge("SPY", new StatsService.Company(1, 2, 710, 470, 60, 1.1), StatsService.Year.NONE);
        assertEquals(710, t.yearHigh());
        assertEquals(60, t.averageVolume());
        assertEquals(0, t.volume());
    }
}
