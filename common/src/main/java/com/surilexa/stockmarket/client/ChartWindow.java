package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/** A large chart for one stock, opened by clicking the small chart. Movable, resizable and pinnable, with 1D/1W/1M/1Y tabs. */
public class ChartWindow extends FloatingWindow {

    final String symbol;
    private int range;
    private int tabsX;
    private int tabsY;

    public ChartWindow(String symbol, int range, int x, int y, int w, int h) {
        super(x, y, w, h, 220, 150, true);
        this.symbol = symbol;
        this.range = range;
    }

    @Override
    protected boolean canPin() {
        return true;
    }

    int range() {
        return range;
    }

    @Override
    protected String title() {
        Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
        return q != null && !q.name().isEmpty() ? symbol + "  \u2022  " + q.name() : symbol;
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
        ChartView.Series s = ChartView.series(symbol, range);

        // Big price, then the change over the selected range.
        double price = q != null ? q.price() : s.drawable() ? s.last() : 0;
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(1.5f, 1.5f);
        g.text(font, price > 0 ? Money.usd(price) : "...", 0, 0, Theme.TEXT, false);
        g.pose().popMatrix();

        double change;
        double pct;
        if (range == 0 && q != null && q.previousClose() > 0) {
            change = q.change();
            pct = q.changePercent();
        } else {
            change = s.drawable() ? s.change() : 0;
            pct = s.drawable() ? s.changePercent() : 0;
        }
        int color = change >= 0 ? Theme.GREEN : Theme.RED;
        String changeText = ChartView.arrow(change) + " " + String.format(Locale.US, "%+.2f (%s)", change, Money.percent(pct))
                + " " + ChartView.rangeWords(range);
        int py = cy + 15;
        g.text(font, changeText, cx, py, color, false);

        tabsX = cx + cw - ChartView.tabsWidth();
        tabsY = cy;
        ChartView.drawTabs(g, font, tabsX, tabsY, range, mouseX, mouseY);

        // Stats: today's numbers on 1D, the range's high and low otherwise.
        int sy = py + 13;
        if (range == 0 && q != null) {
            int col = Math.max(60, cw / 4);
            stat(g, font, cx, sy, "Open", q.open());
            stat(g, font, cx + col, sy, "High", q.high());
            stat(g, font, cx + col * 2, sy, "Low", q.low());
            stat(g, font, cx + col * 3, sy, "Prev close", q.previousClose());
        } else if (s.drawable()) {
            int col = Math.max(60, cw / 4);
            stat(g, font, cx, sy, "Start", (float) s.baseline());
            stat(g, font, cx + col, sy, "High", s.high());
            stat(g, font, cx + col * 2, sy, "Low", s.low());
            stat(g, font, cx + col * 3, sy, "Last", s.last());
        }

        // Key numbers about the company, when there's room for them and the chart.
        boolean room = ch >= 150;
        if (room) {
            Payloads.KeyStats k = ClientMarketData.stats(symbol);
            int col = Math.max(60, cw / 4);
            int ky = sy + 22;
            text(g, font, cx, ky, "Market cap", k == null ? "..." : k.marketCap() > 0 ? "$" + Money.compact(k.marketCap()) : "-");
            text(g, font, cx + col, ky, "P/E", k == null ? "..." : k.pe() > 0 ? String.format(Locale.US, "%.1f", k.pe()) : "-");
            text(g, font, cx + col * 2, ky, "Volume", k == null ? "..." : Money.compact(k.volume() > 0 ? k.volume() : k.averageVolume())
                    + (k.volume() <= 0 && k.averageVolume() > 0 ? " avg" : ""));
            text(g, font, cx + col * 3, ky, "52 weeks", k == null ? "..." : k.yearHigh() > 0
                    ? ChartView.priceLabel((float) k.yearLow()) + "-" + ChartView.priceLabel((float) k.yearHigh()) : "-");
            if (k != null && mouseX >= cx && mouseX < cx + cw && mouseY >= ky && mouseY < ky + 20) {
                g.setComponentTooltipForNextFrame(font, KeyStatsTip.lines(k), mouseX, mouseY);
            }
        }

        String note = ChartView.note(symbol, range);
        int noteH = note.isEmpty() ? 0 : 11;
        int chartY = sy + (room ? 44 : 22);
        int chartH = cy + ch - chartY - noteH;
        if (s.drawable()) {
            ChartView.draw(g, font, cx, chartY, cw, chartH, s, mouseX, mouseY, true);
        } else {
            String msg = ClientMarketData.chart(symbol, range) == null ? "Loading chart..." : "No chart data for this range yet";
            g.text(font, msg, cx + (cw - font.width(msg)) / 2, chartY + chartH / 2 - 4, Theme.DIM, false);
        }
        if (!note.isEmpty()) {
            g.text(font, font.plainSubstrByWidth(note, cw), cx, cy + ch - 9, Theme.DIM, false);
        }
    }

    private static void stat(GuiGraphicsExtractor g, Font font, int x, int y, String label, double value) {
        text(g, font, x, y, label, value > 0 ? Money.usd(value) : "-");
    }

    private static void text(GuiGraphicsExtractor g, Font font, int x, int y, String label, String value) {
        g.text(font, label, x, y, Theme.DIM, false);
        g.text(font, value, x, y + 10, Theme.LABEL, false);
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        int tab = ChartView.tabAt(tabsX, tabsY, mouseX, mouseY);
        if (tab >= 0) {
            range = tab;
            return true;
        }
        return false;
    }
}
