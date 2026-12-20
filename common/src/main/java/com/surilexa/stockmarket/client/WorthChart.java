package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Arrays;
import java.util.Locale;

/** The player's net worth over the last week, month, or since they started. */
public final class WorthChart {
    private static final String[] LABELS = {"1W", "1M", "All"};
    private static final String[] WORDS = {"this week", "this month", "since you started"};
    private static final long DAY_S = 24 * 3600L;

    /** The range picked last: 0 = 1 week, 1 = 1 month, 2 = all. Shared by the small chart and the window. */
    private static int range;

    private WorthChart() {}

    /** The chart's points for a range, ending at the net worth right now. */
    static ChartView.Series series(int range) {
        Payloads.WorthData data = ClientMarketData.worth();
        if (data == null) return new ChartView.Series(new float[0], new long[0], 0, range + 1);
        long now = System.currentTimeMillis() / 1000L;
        long from = range == 0 ? now - 7 * DAY_S : range == 1 ? now - 31 * DAY_S : 0;
        ChartView.Series s = range == 0 ? null : cut(data.dailyTimes(), data.daily(), from, now, range);
        // Until there are a few days of history, the half-hour points say more.
        if (s == null || s.values().length < 5) s = cut(data.recentTimes(), data.recent(), from, now, range);
        return s;
    }

    private static ChartView.Series cut(long[] times, float[] values, long from, long now, int range) {
        int start = 0;
        while (start < times.length && times[start] < from) start++;
        int end = times.length;
        // Today's point is dated 4 PM; before then the live value takes its place.
        while (end > start && times[end - 1] >= now) end--;
        long[] t = Arrays.copyOfRange(times, start, end + 1);
        float[] v = Arrays.copyOfRange(values, start, end + 1);
        t[t.length - 1] = now;
        v[v.length - 1] = ClientMarketData.netWorth().floatValue();
        return new ChartView.Series(v, t, v[0], range + 1);
    }

    /** "▲ +$125.40 (+1.25%) this week", without the last words when they don't fit. */
    private static String change(Font font, ChartView.Series s, int range, int w) {
        String change = ChartView.arrow(s.change()) + " " + Money.signedUsd(java.math.BigDecimal.valueOf(s.change()).setScale(2, java.math.RoundingMode.HALF_UP))
                + " (" + Money.percent(s.changePercent()) + ")";
        String full = change + " " + WORDS[range];
        return font.width(full) <= w ? full : font.plainSubstrByWidth(change, w);
    }

    /** Draws the range tabs, the change over the range and the chart. */
    static void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, int mouseX, int mouseY, boolean detailed) {
        ChartView.drawTabs(g, font, x, y, LABELS, range, mouseX, mouseY);
        ChartView.Series s = series(range);
        int cy = y + 26;
        int ch = h - 26;
        if (!s.drawable()) {
            String text = ClientMarketData.worth() == null ? "Loading..." : "Your chart starts now. Check back in a while.";
            g.textWithWordWrap(font, net.minecraft.network.chat.Component.literal(text), x, cy, w, Theme.DIM, Theme.SHADOW);
            return;
        }
        g.text(font, change(font, s, range, w), x, y + 14, s.change() >= 0 ? Theme.GREEN : Theme.RED, false);
        if (!detailed) g.fill(x, cy, x + w, cy + ch, Theme.PANEL);
        ChartView.draw(g, font, x, cy, w, ch, s, mouseX, mouseY, detailed);
    }

    /** Picks the range under the mouse. True when there was one. */
    static boolean clicked(int x, int y, double mouseX, double mouseY) {
        int t = ChartView.tabAt(x, y, LABELS.length, mouseX, mouseY);
        if (t < 0) return false;
        range = t;
        return true;
    }

    /** The big version, opened from the Portfolio tab's net worth. */
    static final class Window extends FloatingWindow {
        private int tabsX;
        private int tabsY;

        Window(int x, int y, int w, int h) {
            super(x, y, w, h, 220, 130, true);
        }

        @Override
        protected boolean canPin() {
            return true;
        }

        @Override
        protected String title() {
            return String.format(Locale.US, "Net worth  \u2022  %s", Money.usd(ClientMarketData.netWorth()));
        }

        @Override
        protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
            tabsX = cx;
            tabsY = cy;
            WorthChart.draw(g, font, cx, cy, cw, ch, mouseX, mouseY, true);
        }

        @Override
        protected boolean contentClicked(double mouseX, double mouseY) {
            return clicked(tabsX, tabsY, mouseX, mouseY);
        }
    }
}
