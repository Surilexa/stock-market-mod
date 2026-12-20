package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.MarketHours;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Picks an exact date and time, for when a season starts or ends: a month to click a day in, an hour
 * and minute to click or scroll, and shortcuts to the market's open and close. Times are in the
 * player's own time zone, with New York's below, since that's where the market is. Every change
 * counts right away; Done only closes the window.
 */
final class DateTimeWindow extends FloatingWindow {
    static final int WIDTH = 190;
    static final int HEIGHT = 201;
    private static final int CELL_W = 25;
    private static final int CELL_H = 12;
    private static final int BUTTON_H = 13;
    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60 * MINUTE;
    private static final String[] WEEKDAYS = {"Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"};
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US);
    private static final DateTimeFormatter NEW_YORK = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US).withZone(MarketHours.NEW_YORK);

    /** A clickable area drawn this frame. The mouse wheel over it runs {@code scroll} with 1 or -1, when it has one. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable click, IntConsumer scroll) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    private final String title;
    private final LongSupplier time;
    private final LongConsumer change;
    private final List<Hit> hits = new ArrayList<>();
    private YearMonth month;
    private int mouseX;
    private int mouseY;

    /**
     * @param time   the time that's picked now, in epoch millis
     * @param change called with every new pick
     */
    DateTimeWindow(String title, LongSupplier time, LongConsumer change, int x, int y) {
        super(x, y, WIDTH, HEIGHT, WIDTH, HEIGHT, false);
        this.title = title;
        this.time = time;
        this.change = change;
        this.month = YearMonth.from(picked());
    }

    @Override
    protected String title() {
        return title;
    }

    private ZonedDateTime picked() {
        return Instant.ofEpochMilli(time.getAsLong()).atZone(ZoneId.systemDefault());
    }

    private void pick(long epochMs) {
        change.accept(Math.floorDiv(epochMs, MINUTE) * MINUTE);
        month = YearMonth.from(picked());
    }

    private void pick(ZonedDateTime at) {
        pick(at.toInstant().toEpochMilli());
    }

    /**
     * The market's open or close on the picked day. Far from New York those can fall on the day
     * before or after there, so this looks for the one that's on the picked day here.
     */
    private void pickMarket(boolean open) {
        LocalDate day = picked().toLocalDate();
        for (int i = -1; i <= 1; i++) {
            String date = day.plusDays(i).toString();
            ZonedDateTime at = Instant.ofEpochMilli(open ? MarketHours.openOn(date) : MarketHours.closeOn(date)).atZone(ZoneId.systemDefault());
            if (at.toLocalDate().equals(day)) {
                pick(at);
                return;
            }
        }
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        hits.clear();
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        ZonedDateTime at = picked();
        LocalDate today = LocalDate.now();

        // The month, with arrows to the ones before and after it.
        int y = cy;
        boolean past = !month.isAfter(YearMonth.from(today));
        button(g, font, cx, y, 14, "<", past ? null : () -> month = month.minusMonths(1), null, false);
        button(g, font, cx + cw - 14, y, 14, ">", () -> month = month.plusMonths(1), null, false);
        String name = MONTH.format(month);
        g.text(font, name, cx + (cw - font.width(name)) / 2, y + 3, Theme.TEXT, false);
        y += BUTTON_H + 3;

        int gx = cx + (cw - 7 * CELL_W) / 2;
        for (int i = 0; i < 7; i++) {
            g.text(font, WEEKDAYS[i], gx + i * CELL_W + (CELL_W - font.width(WEEKDAYS[i])) / 2, y, Theme.NOTE, false);
        }
        y += 10;
        LocalDate first = month.atDay(1);
        LocalDate corner = first.minusDays(first.getDayOfWeek().getValue() % 7);
        for (int i = 0; i < 42; i++) {
            LocalDate day = corner.plusDays(i);
            int dx = gx + i % 7 * CELL_W;
            int dy = y + i / 7 * CELL_H;
            boolean gone = day.isBefore(today);
            boolean on = day.equals(at.toLocalDate());
            boolean hover = !gone && over(dx, dy, CELL_W, CELL_H);
            if (on) g.fill(dx, dy, dx + CELL_W, dy + CELL_H, Theme.TAB_ON);
            else if (hover) g.fill(dx, dy, dx + CELL_W, dy + CELL_H, Theme.MENU_HOVER);
            if (day.equals(today)) g.outline(dx, dy, CELL_W, CELL_H, Theme.POPUP_BORDER);
            String number = String.valueOf(day.getDayOfMonth());
            boolean weekend = i % 7 == 0 || i % 7 == 6;
            int color = on ? Theme.TAB_ON_TEXT : gone || !YearMonth.from(day).equals(month) ? Theme.DIM : weekend ? Theme.LABEL : Theme.TEXT;
            g.text(font, number, dx + (CELL_W - font.width(number) + 1) / 2, dy + 2, color, false);
            if (!gone) hits.add(new Hit(dx, dy, dx + CELL_W, dy + CELL_H, () -> pick(picked().with(day)), null));
        }
        y += 6 * CELL_H + 5;

        // The time. Clicks move the minutes to the next multiple of five; the wheel moves them one at a time.
        IntConsumer hours = by -> pick(time.getAsLong() + by * HOUR);
        IntConsumer minutes = by -> pick(time.getAsLong() + by * MINUTE);
        int minute = at.getMinute();
        int x = cx + 2;
        g.text(font, "Time", x, y + 3, Theme.NOTE, false);
        x += font.width("Time") + 6;
        x = number(g, font, x, y, String.valueOf((at.getHour() + 11) % 12 + 1), () -> hours.accept(-1), () -> hours.accept(1), hours);
        g.text(font, ":", x + 3, y + 3, Theme.TEXT, false);
        int mx = x + 8;
        x = number(g, font, mx, y, String.format(Locale.ROOT, "%02d", minute), () -> minutes.accept(minute % 5 == 0 ? -5 : -(minute % 5)),
                () -> minutes.accept(5 - minute % 5), minutes);
        if (over(mx, y, x - mx, BUTTON_H)) tip(g, font, "Click for steps of 5 minutes, or scroll to go one minute at a time");
        button(g, font, x + 6, y, 24, at.getHour() < 12 ? "AM" : "PM", () -> pick(picked().withHour((picked().getHour() + 12) % 24)), null, false);
        y += BUTTON_H + 5;

        int half = (cw - 2) / 2;
        button(g, font, cx, y, half, "Market open", () -> pickMarket(true), null, false);
        if (over(cx, y, half, BUTTON_H)) tip(g, font, "9:30 AM in New York on the picked day");
        button(g, font, cx + half + 2, y, cw - half - 2, "Market close", () -> pickMarket(false), null, false);
        if (over(cx + half + 2, y, cw - half - 2, BUTTON_H)) tip(g, font, "4:00 PM in New York on the picked day");
        y += BUTTON_H + 5;

        long ms = time.getAsLong();
        g.text(font, font.plainSubstrByWidth("New York: " + NEW_YORK.format(Instant.ofEpochMilli(ms)), cw), cx, y, Theme.LABEL, false);
        g.text(font, market(ms), cx, y + 10, Theme.DIM, false);
        y += 23;

        button(g, font, cx + cw - 50, y, 50, "Done", this::close, null, true);
    }

    /** What the market is doing at that time. Holidays aren't known. */
    private static String market(long ms) {
        String date = MarketHours.dateOf(ms);
        if (ms == MarketHours.closeOn(date) && !MarketHours.session(ms).equals("closed")) return "The market closes then";
        return switch (MarketHours.session(ms)) {
            case "regular" -> ms == MarketHours.openOn(date) ? "The market opens then" : "The market is open then";
            case "pre-market" -> "That's before the market opens";
            case "post-market" -> "That's after the market closes";
            default -> "The market is closed then";
        };
    }

    /** "- 9 +", where the wheel works on all of it. Returns where it ends. */
    private int number(GuiGraphicsExtractor g, Font font, int x, int y, String value, Runnable less, Runnable more, IntConsumer scroll) {
        button(g, font, x, y, 12, "-", less, scroll, false);
        g.fill(x + 12, y, x + 32, y + BUTTON_H, Theme.FIELD);
        g.text(font, value, x + 22 - font.width(value) / 2, y + 3, Theme.TEXT, false);
        hits.add(new Hit(x + 12, y, x + 32, y + BUTTON_H, () -> {}, scroll));
        button(g, font, x + 32, y, 12, "+", more, scroll, false);
        return x + 44;
    }

    private void button(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, Runnable click, IntConsumer scroll, boolean strong) {
        boolean hover = click != null && over(x, y, w, BUTTON_H);
        g.fill(x, y, x + w, y + BUTTON_H, hover ? Theme.ACCENT : Theme.BUTTON_LINE);
        g.fill(x + 1, y + 1, x + w - 1, y + BUTTON_H - 1, strong ? Theme.TAB_ON : click == null ? Theme.BUTTON_OFF : hover ? Theme.BUTTON_FACE_HOT
                : Theme.BUTTON_FACE);
        g.text(font, label, x + (w - font.width(label) + 1) / 2, y + 3, strong ? Theme.TAB_ON_TEXT : click == null ? Theme.DIM : Theme.TEXT, false);
        if (click != null) hits.add(new Hit(x, y, x + w, y + BUTTON_H, click, scroll));
    }

    private boolean over(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void tip(GuiGraphicsExtractor g, Font font, String text) {
        g.setTooltipForNextFrame(font.split(Component.literal(text), 180), mouseX, mouseY);
    }

    @Override
    protected boolean contentClicked(double mx, double my) {
        for (Hit hit : List.copyOf(hits)) {
            if (hit.contains(mx, my)) {
                hit.click().run();
                return true;
            }
        }
        return false;
    }

    /** Over the hour or minute the wheel changes it; anywhere else it turns the month. */
    @Override
    protected void contentScrolled(double amount) {
        int by = (int) Math.signum(amount);
        if (by == 0) return;
        for (Hit hit : hits) {
            if (hit.scroll() != null && hit.contains(mouseX, mouseY)) {
                hit.scroll().accept(by);
                return;
            }
        }
        YearMonth next = month.plusMonths(-by);
        if (!next.isBefore(YearMonth.now())) month = next;
    }
}
