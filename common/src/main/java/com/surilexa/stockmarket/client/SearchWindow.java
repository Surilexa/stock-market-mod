package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Search results, best match first. Click a row to open that stock. */
public class SearchWindow extends FloatingWindow {
    private static final int ROW_H = 12;

    private final Payloads.SearchResults results;
    private final Consumer<String> onPick;
    private final String hint;
    private final List<Payloads.SearchMatch> lines;
    private int scroll;
    private String picked;
    private int listX;
    private int listY;
    private int listW;
    private int visible;

    public SearchWindow(Payloads.SearchResults results, Consumer<String> onPick, int x, int y) {
        this(results, onPick, "Click a stock to open it", x, y, 250);
    }

    /**
     * Results that do something else with the stock picked, like show its news.
     *
     * @param hint the line above the results, saying what a click does
     */
    public SearchWindow(Payloads.SearchResults results, Consumer<String> onPick, String hint, int x, int y, int w) {
        super(x, y, w, 40, Math.min(180, w), 44, true);
        this.results = results;
        this.onPick = onPick;
        this.hint = hint;
        this.lines = matches(results);
        this.h = Math.min(TITLE_H + 8 + 12 + lines.size() * ROW_H + 2, 220);
    }

    /** Every match in the results, best first. */
    public static List<Payloads.SearchMatch> matches(Payloads.SearchResults results) {
        List<Payloads.SearchMatch> out = new ArrayList<>();
        for (Payloads.SearchGroup g : results.groups()) out.addAll(g.matches());
        return out;
    }

    @Override
    protected String title() {
        return "Search: " + results.query();
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        g.text(font, font.plainSubstrByWidth(hint, cw), cx, cy, Theme.DIM, false);
        listX = cx;
        listY = cy + 12;
        listW = cw;
        visible = Math.max(1, (cy + ch - listY) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, lines.size() - visible));
        for (int i = 0; i < visible && i + scroll < lines.size(); i++) {
            Payloads.SearchMatch m = lines.get(i + scroll);
            int ry = listY + i * ROW_H;
            boolean hover = mouseX >= cx && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            if (m.symbol().equals(picked)) {
                g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, Theme.MENU_CURRENT);
            } else if (hover) {
                g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, Theme.MENU_HOVER);
            }
            g.text(font, m.symbol(), cx + 2, ry + 2, Theme.ACCENT, false);
            if (SavedLists.isFavorite(m.symbol())) g.text(font, "\u2605", cx + 4 + font.width(m.symbol()), ry + 2, Theme.GOLD, false);
            String price = m.price() > 0 ? Money.usd(m.price()) : "";
            // In a narrow window the name gets the room instead of the price.
            if (cw < 200) price = "";
            int nameX = cx + 46;
            int nameW = cw - 46 - font.width(price) - 6;
            String name = m.name();
            if (font.width(name) > nameW) name = font.plainSubstrByWidth(name, Math.max(0, nameW - font.width("..."))).stripTrailing() + "...";
            g.text(font, name, nameX, ry + 2, Theme.TEXT, false);
            if (!price.isEmpty()) g.text(font, price, cx + cw - font.width(price), ry + 2, Theme.LABEL, false);
        }
        if (lines.size() > visible) {
            int trackH = visible * ROW_H;
            int thumbH = Math.max(8, trackH * visible / lines.size());
            int thumbY = listY + (trackH - thumbH) * scroll / Math.max(1, lines.size() - visible);
            g.fill(cx + cw + 3, thumbY, cx + cw + 5, thumbY + thumbH, Theme.POPUP_BORDER);
        }
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        if (mouseX < listX || mouseX >= listX + listW || mouseY < listY) return false;
        int index = scroll + (int) ((mouseY - listY) / ROW_H);
        if (index < 0 || index >= lines.size() || index - scroll >= visible) return false;
        picked = lines.get(index).symbol();
        onPick.accept(picked);
        return true;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll -= (int) Math.signum(amount);
    }
}
