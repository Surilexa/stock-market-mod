package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.Catalog;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Picks what the Computer's market list shows: every stock, one sector (Tech, Games, Funds...) or
 * one of the player's saved lists. Click a row to show it; click the X on a saved list to delete it.
 */
public class ListsWindow extends FloatingWindow {
    private static final int ROW_H = 12;
    private static final int HEAD_H = 14;

    /** A clickable area drawn this frame. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    private final MarketView view;
    private final Runnable onPick;
    private final List<Hit> hits = new ArrayList<>();
    private int scroll;
    private int maxScroll;

    /** @param onPick called after a pick changed the view; the window closes itself. */
    public ListsWindow(MarketView view, Runnable onPick, int x, int y) {
        super(x, y, 236, 206, 180, 90, true);
        this.view = view;
        this.onPick = onPick;
        // Tall enough for everything, up to a limit; it scrolls past that.
        int lists = SavedLists.all().size();
        int content = ROW_H + 3 + HEAD_H + (Catalog.sectors().size() + 1) / 2 * ROW_H + 3 + HEAD_H + (lists == 0 ? 30 : lists * ROW_H);
        this.h = Math.min(206, TITLE_H + 8 + content + 2);
    }

    @Override
    protected String title() {
        return "Browse stocks";
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        hits.clear();
        List<Catalog.Sector> sectors = Catalog.sectors();
        List<SavedLists.StockList> lists = SavedLists.all();
        int sectorRows = (sectors.size() + 1) / 2;
        int listsH = lists.isEmpty() ? 30 : lists.size() * ROW_H;
        int contentH = ROW_H + 3 + HEAD_H + sectorRows * ROW_H + 3 + HEAD_H + listsH;
        maxScroll = Math.max(0, contentH - ch);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        boolean inside = mouseY >= cy && mouseY < cy + ch;
        int y = cy - scroll;

        // Every stock on the board.
        int all = ClientMarketData.quotes().size();
        row(g, font, cx, y, cw, cy, ch, mouseX, inside ? mouseY : -1000, view.showing(MarketView.Scope.ALL, null),
                view::showAll, null);
        g.text(font, "All stocks", cx + 2, y + 2, Theme.TEXT, false);
        String count = String.valueOf(all);
        g.text(font, count, cx + cw - 2 - font.width(count), y + 2, Theme.LABEL, false);
        y += ROW_H + 3;

        // Sectors, two columns.
        g.text(font, "Sectors", cx, y + 3, Theme.GOLD, false);
        g.fill(cx + font.width("Sectors") + 4, y + 7, cx + cw, y + 8, Theme.BORDER);
        y += HEAD_H;
        int colW = (cw - 4) / 2;
        for (int i = 0; i < sectors.size(); i++) {
            Catalog.Sector s = sectors.get(i);
            int rx = cx + (i % 2) * (colW + 4);
            int ry = y + (i / 2) * ROW_H;
            String tip = s.about();
            row(g, font, rx, ry, colW, cy, ch, mouseX, inside ? mouseY : -1000, view.showing(MarketView.Scope.SECTOR, s.name()),
                    () -> view.showSector(s.name()), tip);
            int n = MarketView.onBoard(s);
            g.text(font, s.name(), rx + 2, ry + 2, n > 0 ? Theme.TEXT : Theme.LABEL, false);
            String c = String.valueOf(n);
            g.text(font, c, rx + colW - 2 - font.width(c), ry + 2, Theme.DIM, false);
        }
        y += sectorRows * ROW_H + 3;

        // The player's saved lists.
        g.text(font, "My lists", cx, y + 3, Theme.GOLD, false);
        g.fill(cx + font.width("My lists") + 4, y + 7, cx + cw, y + 8, Theme.BORDER);
        y += HEAD_H;
        if (lists.isEmpty()) {
            g.textWithWordWrap(font, Component.literal("Click \u2606 next to a stock's name to add it to \u2605 Favorites."),
                    cx + 2, y, cw - 4, Theme.DIM, Theme.SHADOW);
            return;
        }
        for (SavedLists.StockList l : lists) {
            int ry = y;
            boolean overDelete = inside && mouseX >= cx + cw - 12 && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            row(g, font, cx, ry, cw - 12, cy, ch, mouseX, inside ? mouseY : -1000, view.showing(MarketView.Scope.LIST, l.name()),
                    () -> view.showList(l.name()), String.join(", ", l.symbols()));
            g.text(font, font.plainSubstrByWidth("\u2605 " + l.name(), cw / 2), cx + 2, ry + 2, Theme.GOLD, false);
            g.text(font, font.plainSubstrByWidth(String.join(" ", l.symbols()), cw / 2 - 18), cx + cw / 2 + 4, ry + 2, Theme.LABEL, false);
            g.text(font, "\u2715", cx + cw - 9, ry + 2, overDelete ? Theme.RED : Theme.DIM, false);
            if (ry + ROW_H > cy && ry < cy + ch) {
                hits.add(new Hit(cx + cw - 12, Math.max(ry, cy), cx + cw, Math.min(ry + ROW_H, cy + ch), () -> {
                    SavedLists.remove(l.name());
                    view.listRemoved(l.name());
                }));
            }
            y += ROW_H;
        }
    }

    /** Draws a row's highlight and remembers where it can be clicked. */
    private void row(GuiGraphicsExtractor g, Font font, int x, int y, int w, int cy, int ch, int mouseX, int mouseY,
                     boolean picked, Runnable pick, String tip) {
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + ROW_H;
        if (picked) g.fill(x, y, x + w, y + ROW_H, Theme.MENU_CURRENT);
        else if (hover) g.fill(x, y, x + w, y + ROW_H, Theme.MENU_HOVER);
        if (hover && tip != null && !tip.isEmpty()) g.setTooltipForNextFrame(font, Component.literal(tip), mouseX, mouseY);
        if (y + ROW_H > cy && y < cy + ch) {
            hits.add(new Hit(x, Math.max(y, cy), x + w, Math.min(y + ROW_H, cy + ch), () -> {
                pick.run();
                onPick.run();
                close();
            }));
        }
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        for (Hit hit : List.copyOf(hits)) {
            if (hit.contains(mouseX, mouseY)) {
                hit.action().run();
                return true;
            }
        }
        return false;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(amount) * ROW_H));
    }
}
