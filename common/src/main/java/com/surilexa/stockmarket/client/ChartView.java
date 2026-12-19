package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Draws a price chart: a shaded area under the line, green when the price is above where the range
 * started and red when below, a dashed line at the starting price, and a hover readout.
 */
public final class ChartView {
    public static final String[] RANGE_LABELS = {"1D", "1W", "1M", "1Y"};
    private static final String[] RANGE_WORDS = {"today", "this week", "this month", "this year"};

    private static final DateTimeFormatter[] TIME_FORMATS = {
            DateTimeFormatter.ofPattern("h:mm a", Locale.US),
            DateTimeFormatter.ofPattern("EEE h a", Locale.US),
            DateTimeFormatter.ofPattern("MMM d", Locale.US),
            DateTimeFormatter.ofPattern("MMM d ''yy", Locale.US)};
    private static final DateTimeFormatter[] AXIS_FORMATS = {
            DateTimeFormatter.ofPattern("h:mm", Locale.US),
            DateTimeFormatter.ofPattern("EEE", Locale.US),
            DateTimeFormatter.ofPattern("MMM d", Locale.US),
            DateTimeFormatter.ofPattern("MMM ''yy", Locale.US)};

    /** What to draw. {@code times} may be empty when only the order of points is known. */
    public record Series(float[] values, long[] times, double baseline, int range) {
        public boolean drawable() {
            return values.length >= 2;
        }

        public float last() {
            return values[values.length - 1];
        }

        public double change() {
            return baseline > 0 ? last() - baseline : 0;
        }

        public double changePercent() {
            return baseline > 0 ? (last() - baseline) / baseline * 100.0 : 0;
        }

        public float high() {
            float m = -Float.MAX_VALUE;
            for (float v : values) m = Math.max(m, v);
            return m;
        }

        public float low() {
            float m = Float.MAX_VALUE;
            for (float v : values) m = Math.min(m, v);
            return m;
        }
    }

    private ChartView() {}

    public static String rangeWords(int range) {
        return RANGE_WORDS[Math.max(0, Math.min(3, range))];
    }

    /**
     * Draws the chart in the box. {@code detailed} adds price labels on the right, time labels along
     * the bottom and a thicker line, for the large window.
     */
    public static void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, Series s,
                            int mouseX, int mouseY, boolean detailed) {
        if (!s.drawable()) return;
        int axisW = detailed ? axisWidth(font, s) + 4 : 0;
        int timeH = detailed && s.times().length == s.values().length ? 11 : 0;
        int px = x;
        int py = y + (detailed ? 4 : 2);
        int pw = w - axisW;
        int ph = h - timeH - (detailed ? (timeH > 0 ? 6 : 10) : 3);
        if (pw < 10 || ph < 8) return;

        float min = Math.min(s.low(), (float) (s.baseline() > 0 ? s.baseline() : s.low()));
        float max = Math.max(s.high(), (float) (s.baseline() > 0 ? s.baseline() : s.high()));
        float pad = Math.max((max - min) * 0.08f, max * 0.001f);
        min -= pad;
        max += pad;
        float span = max - min;
        boolean up = s.change() >= 0;
        int line = up ? Theme.GREEN : Theme.RED;
        int area = (line & 0x00FFFFFF) | (detailed ? 0x30000000 : 0x26000000);

        if (detailed) {
            for (int i = 0; i <= 4; i++) {
                int gy = py + Math.round(ph * i / 4f);
                g.fill(px, gy, px + pw, gy + 1, Theme.GRID);
                float price = max - span * i / 4f;
                g.text(font, priceLabel(price), px + pw + 4, gy - 4, Theme.CHART_LABEL, false);
            }
        }

        int n = s.values().length;
        int[] ys = new int[pw];
        for (int col = 0; col < pw; col++) {
            float t = pw == 1 ? 0 : col / (float) (pw - 1) * (n - 1);
            int i0 = (int) Math.floor(t);
            int i1 = Math.min(n - 1, i0 + 1);
            float v = s.values()[i0] + (s.values()[i1] - s.values()[i0]) * (t - i0);
            ys[col] = py + ph - 1 - Math.round((v - min) / span * (ph - 1));
        }
        int bottom = py + ph;
        for (int col = 0; col < pw; col++) {
            g.fill(px + col, ys[col], px + col + 1, bottom, area);
        }
        if (s.baseline() > 0) {
            int by = py + ph - 1 - Math.round(((float) s.baseline() - min) / span * (ph - 1));
            for (int dx = 0; dx < pw; dx += 4) g.fill(px + dx, by, px + Math.min(pw, dx + 2), by + 1, Theme.DASH);
        }
        int thick = detailed && ph > 60 ? 2 : 1;
        for (int col = 0; col < pw; col++) {
            int a = ys[col];
            int b = col > 0 ? ys[col - 1] : a;
            g.fill(px + col, Math.min(a, b), px + col + 1, Math.max(a, b) + thick, line);
        }

        if (timeH > 0) {
            DateTimeFormatter f = AXIS_FORMATS[Math.max(0, Math.min(3, s.range()))].withZone(ZoneId.systemDefault());
            int labels = Math.max(2, Math.min(5, pw / 60));
            for (int i = 0; i < labels; i++) {
                int idx = Math.round(i / (float) (labels - 1) * (n - 1));
                String text = f.format(Instant.ofEpochSecond(s.times()[idx]));
                int lx = px + Math.round(idx / (float) (n - 1) * (pw - 1)) - font.width(text) / 2;
                lx = Math.max(px, Math.min(px + pw - font.width(text), lx));
                g.text(font, text, lx, bottom + 3, Theme.CHART_LABEL, false);
            }
        }

        if (mouseX >= px && mouseX < px + pw && mouseY >= y && mouseY < y + h) {
            int col = mouseX - px;
            int idx = Math.round(col / (float) Math.max(1, pw - 1) * (n - 1));
            int cx = px + Math.round(idx / (float) (n - 1) * (pw - 1));
            float v = s.values()[idx];
            int cy = py + ph - 1 - Math.round((v - min) / span * (ph - 1));
            g.fill(cx, py, cx + 1, bottom, Theme.CROSSHAIR);
            g.fill(cx - 1, cy - 1, cx + 2, cy + 2, Theme.DOT);
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(Money.usd(v)).withColor(0xFFFFFF));
            if (s.baseline() > 0) {
                double d = v - s.baseline();
                tip.add(Component.literal(arrow(d) + " " + String.format(Locale.US, "%+.2f (%s)", d, Money.percent(d / s.baseline() * 100.0)))
                        .withColor(d >= 0 ? 0x55DD77 : 0xFF5566));
            }
            if (s.times().length == n) {
                tip.add(Component.literal(TIME_FORMATS[Math.max(0, Math.min(3, s.range()))].withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochSecond(s.times()[idx]))).withColor(0x8A929C));
            }
            g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
        }
    }

    public static String arrow(double change) {
        return change > 0 ? "\u25B2" : change < 0 ? "\u25BC" : "\u25C6";
    }

    private static int axisWidth(Font font, Series s) {
        return Math.max(font.width(priceLabel(s.high() * 1.1f)), font.width(priceLabel(s.low())));
    }

    static String priceLabel(float price) {
        if (price >= 1000) return String.format(Locale.US, "%,.0f", price);
        if (price >= 10) return String.format(Locale.US, "%.2f", price);
        return String.format(Locale.US, "%.3f", price);
    }

    // ------------------------------------------------------------------------------ range tabs

    private static final int TAB_W = 18;
    private static final int TAB_H = 11;

    /** Width of the four range tabs. */
    public static int tabsWidth() {
        return TAB_W * 4 + 6;
    }

    public static void drawTabs(GuiGraphicsExtractor g, Font font, int x, int y, int selected, int mouseX, int mouseY) {
        drawTabs(g, font, x, y, RANGE_LABELS, selected, mouseX, mouseY);
    }

    static void drawTabs(GuiGraphicsExtractor g, Font font, int x, int y, String[] labels, int selected, int mouseX, int mouseY) {
        for (int i = 0; i < labels.length; i++) {
            int tx = x + i * (TAB_W + 2);
            boolean hover = mouseX >= tx && mouseX < tx + TAB_W && mouseY >= y && mouseY < y + TAB_H;
            int bg = i == selected ? Theme.TAB_ON : hover ? Theme.TAB_HOVER : Theme.TAB_IDLE;
            g.fill(tx, y, tx + TAB_W, y + TAB_H, bg);
            String label = labels[i];
            g.text(font, label, tx + (TAB_W - font.width(label)) / 2, y + 2, i == selected ? Theme.TAB_ON_TEXT : Theme.CHART_LABEL, false);
        }
    }

    /** The tab under the mouse, or -1. */
    public static int tabAt(int x, int y, double mouseX, double mouseY) {
        return tabAt(x, y, RANGE_LABELS.length, mouseX, mouseY);
    }

    static int tabAt(int x, int y, int count, double mouseX, double mouseY) {
        if (mouseY < y || mouseY >= y + TAB_H) return -1;
        for (int i = 0; i < count; i++) {
            int tx = x + i * (TAB_W + 2);
            if (mouseX >= tx && mouseX < tx + TAB_W) return i;
        }
        return -1;
    }

    /** The chart to show for a symbol and range: the server's chart, or today's samples while 1D loads. */
    public static Series series(String symbol, int range) {
        var data = ClientMarketData.chart(symbol, range);
        var q = ClientMarketData.quote(symbol);
        if (data != null && data.values().length >= 2) {
            long[] times = data.times().length == data.values().length ? data.times() : new long[0];
            float[] values = data.values();
            if (range == 0 && marketOpen() && q != null && q.price() > 0 && values[values.length - 1] != (float) q.price()) {
                // Today's line runs up to the latest price, which arrives more often than chart points.
                values = java.util.Arrays.copyOf(values, values.length + 1);
                values[values.length - 1] = (float) q.price();
                if (times.length > 0) {
                    times = java.util.Arrays.copyOf(times, times.length + 1);
                    times[times.length - 1] = Math.max(System.currentTimeMillis() / 1000L, times[times.length - 2] + 1);
                }
            }
            return new Series(values, times, data.baseline(), range);
        }
        if (range == 0) {
            float[] today = withLive(ClientMarketData.history(symbol), q);
            double base = q != null && q.previousClose() > 0 ? q.previousClose() : today.length > 0 ? today[0] : 0;
            return new Series(today, new long[0], base, 0);
        }
        return new Series(new float[0], new long[0], 0, range);
    }

    /**
     * Today's points with the latest price added at the end while the market is open, so the line
     * reaches the newest price instead of stopping at the last sample.
     */
    public static float[] withLive(float[] points, com.surilexa.stockmarket.network.Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0 || points.length == 0 || !marketOpen()) return points;
        float live = (float) q.price();
        if (points[points.length - 1] == live) return points;
        float[] out = java.util.Arrays.copyOf(points, points.length + 1);
        out[points.length] = live;
        return out;
    }

    private static boolean marketOpen() {
        var snap = ClientMarketData.snapshot();
        return snap != null && snap.marketOpen();
    }

    /** The server's note for this chart (for example, that history fills in over time), or "". */
    public static String note(String symbol, int range) {
        var data = ClientMarketData.chart(symbol, range);
        return data == null ? "" : data.note();
    }
}
