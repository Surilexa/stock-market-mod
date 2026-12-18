package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The player's saved lists. Click one to show just those stocks; click the X on a row to delete it. */
public class ListsWindow extends FloatingWindow {
    private static final int ROW_H = 13;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int DIM = 0xFF6A727C;
    private static final int GOLD = 0xFFFFCC44;

    private final Consumer<String> onPick;
    private final Supplier<String> active;
    private int scroll;
    private int listX;
    private int listY;
    private int listW;
    private int visible;

    public ListsWindow(Consumer<String> onPick, Supplier<String> active, int x, int y) {
        super(x, y, 220, 150, 170, 70, true);
        this.onPick = onPick;
        this.active = active;
    }

    @Override
    protected String title() {
        return "My lists";
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        List<SavedLists.StockList> lists = SavedLists.all();
        listX = cx;
        listY = cy;
        listW = cw;
        if (lists.isEmpty()) {
            g.textWithWordWrap(font, net.minecraft.network.chat.Component.literal(
                    "No lists yet. Search for several stocks, like \"apple nvidia google\", then press Save as list."), cx, cy, cw, GRAY);
            visible = 0;
            return;
        }
        visible = Math.max(1, (ch - 11) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, lists.size() - visible));
        String current = active.get();
        for (int i = 0; i < visible && i + scroll < lists.size(); i++) {
            SavedLists.StockList l = lists.get(i + scroll);
            int ry = cy + i * ROW_H;
            boolean hoverRow = mouseX >= cx && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            boolean hoverDelete = hoverRow && mouseX >= cx + cw - 10;
            if (l.name().equals(current)) g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, 0x6050A0FF);
            else if (hoverRow) g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, 0x40FFFFFF);
            g.text(font, font.plainSubstrByWidth("\u2605 " + l.name(), cw / 2), cx, ry + 2, GOLD, false);
            String symbols = String.join(" ", l.symbols());
            g.text(font, font.plainSubstrByWidth(symbols, cw / 2 - 14), cx + cw / 2 + 2, ry + 2, GRAY, false);
            g.text(font, "\u2715", cx + cw - 8, ry + 2, hoverDelete ? 0xFFFF5566 : DIM, false);
        }
        g.text(font, "Click a list to show only its stocks", cx, cy + ch - 9, DIM, false);
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        List<SavedLists.StockList> lists = SavedLists.all();
        if (mouseX < listX || mouseX >= listX + listW || mouseY < listY) return false;
        int index = scroll + (int) ((mouseY - listY) / ROW_H);
        if (index - scroll >= visible || index >= lists.size()) return false;
        SavedLists.StockList l = lists.get(index);
        if (mouseX >= listX + listW - 10) {
            SavedLists.remove(l.name());
        } else {
            onPick.accept(l.name());
        }
        return true;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll -= (int) Math.signum(amount);
    }
}
