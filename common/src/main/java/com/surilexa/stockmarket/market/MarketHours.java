package com.surilexa.stockmarket.market;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Clock-based guess at the NYSE regular session, used only when no provider can report market status. Ignores holidays. */
public final class MarketHours {
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalTime OPEN = LocalTime.of(9, 30);
    private static final LocalTime CLOSE = LocalTime.of(16, 0);

    private MarketHours() {}

    public static boolean isRegularSession() {
        ZonedDateTime now = ZonedDateTime.now(NEW_YORK);
        DayOfWeek day = now.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false;
        LocalTime t = now.toLocalTime();
        return !t.isBefore(OPEN) && t.isBefore(CLOSE);
    }

    /** Today's date in New York, as yyyy-MM-dd. */
    public static String today() {
        return java.time.LocalDate.now(NEW_YORK).toString();
    }
}
