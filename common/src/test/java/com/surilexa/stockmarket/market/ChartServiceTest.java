package com.surilexa.stockmarket.market;

import com.surilexa.stockmarket.market.provider.AlpacaProvider;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ChartServiceTest {
    private static final ZoneId NY = ZoneId.of("America/New_York");

    private static long at(int month, int day, int hour, int minute) {
        return ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, NY).toInstant().toEpochMilli();
    }

    @Test
    void smallChartsShowTheLatestSession() {
        LocalDate friday = LocalDate.of(2026, 12, 18);
        assertEquals(friday, ChartService.lastSession(at(12, 18, 20, 30), false), "Friday night shows Friday");
        assertEquals(friday, ChartService.lastSession(at(12, 19, 12, 0), false), "Saturday shows Friday");
        assertEquals(friday, ChartService.lastSession(at(12, 21, 8, 0), false), "Monday before the open shows Friday");
        assertEquals(LocalDate.of(2026, 12, 21), ChartService.lastSession(at(12, 21, 10, 0), true), "while open, today");
        assertEquals(LocalDate.of(2026, 12, 15), ChartService.lastSession(at(12, 16, 9, 0), false), "Wednesday early shows Tuesday");
    }

    @Test
    void sessionLineKeepsTimeEvenAcrossQuietMinutes() {
        LocalDate day = LocalDate.of(2026, 12, 18);
        List<AlpacaProvider.Bar> bars = new ArrayList<>();
        bars.add(new AlpacaProvider.Bar(at(12, 18, 9, 0) / 1000, 99));   // pre-market: left out
        bars.add(new AlpacaProvider.Bar(at(12, 18, 9, 30) / 1000, 100));
        bars.add(new AlpacaProvider.Bar(at(12, 18, 9, 35) / 1000, 101));
        // no trades 9:40 and 9:45
        bars.add(new AlpacaProvider.Bar(at(12, 18, 9, 50) / 1000, 104));
        bars.add(new AlpacaProvider.Bar(at(12, 17, 15, 55) / 1000, 50)); // the day before: left out
        bars.add(new AlpacaProvider.Bar(at(12, 18, 16, 30) / 1000, 120)); // after hours: left out
        assertArrayEquals(new float[]{100, 101, 101, 101, 104}, ChartService.sessionLine(bars, day));
    }

    @Test
    void aFullSessionIsCutDownToTheChartsSize() {
        LocalDate day = LocalDate.of(2026, 12, 18);
        List<AlpacaProvider.Bar> bars = new ArrayList<>();
        for (int i = 0; i < 78; i++) bars.add(new AlpacaProvider.Bar(at(12, 18, 9, 30) / 1000 + i * 300L, 100 + i));
        float[] line = ChartService.sessionLine(bars, day);
        assertEquals(ChartService.LINE_POINTS, line.length);
        assertEquals(100, line[0]);
        assertEquals(177, line[line.length - 1], "the last price is kept");
    }
}
