package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Search results, grouped by the company typed. Click a row to open that stock. */
public class SearchWindow extends FloatingWindow {
    private static final int ROW_H = 12;
    private static final int HEADER_H = 12;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int AQUA = 0xFF66DDFF;
    private static final int GOLD = 0xFFFFCC44;
    private static final int DIM = 0xFF6A727C;

    private record Line(String header, Payloads.SearchMatch match) {}

    private final Payloads.SearchResults results;
    private final Consumer<String> onPick;
    private final Consumer<Payloads.SearchResults> onSave;
    private boolean saved;
    private int saveX;
    private int saveY;
    private int saveW;
    private final List<Line> lines = new ArrayList<>();
    private int scroll;
    private String picked;
    private int listX;
    private int listY;
    private int listW;
    private int visible;

    public SearchWindow(Payloads.SearchResults results, Consumer<String> onPick, Consumer<Payloads.SearchResults> onSave, int x, int y) {
        super(x, y, 250, 40, 180, 44, true);
        this.results = results;
        this.onPick = onPick;
        this.onSave = onSave;
        boolean several = results.groups().size() > 1;
        int rows = 0;
        for (Payloads.SearchGroup g : results.groups()) {
            if (several || g.matches().isEmpty()) {
                lines.add(new Line("\"" + g.term() + "\"" + (g.matches().isEmpty() ? "  no matches" : ""), null));
                rows++;
            }
            for (Payloads.SearchMatch m : g.matches()) {
                lines.add(new Line(null, m));
                rows++;
            }
        }
        this.h = Math.min(TITLE_H + 8 + 12 + rows * ROW_H + 2, 220);
    }

    @Override
    protected String title() {
        return "Search: " + results.query();
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        g.text(font, "Click a stock to open it", cx, cy, DIM, false);
        // Save the top match of each company as a list, for one-click filtering later.
        long companies = results.groups().stream().filter(gr -> !gr.matches().isEmpty()).count();
        if (companies > 1) {
            String label = saved ? "\u2714 Saved" : "\u2605 Save as list";
            saveW = font.width(label) + 8;
            saveX = cx + cw - saveW;
            saveY = cy - 2;
            boolean hover = !saved && mouseX >= saveX && mouseX < saveX + saveW && mouseY >= saveY && mouseY < saveY + 11;
            g.fill(saveX, saveY, saveX + saveW, saveY + 11, saved ? 0x3055DD77 : hover ? 0xFF3A6EA5 : 0xFF2A4A6E);
            g.text(font, label, saveX + 4, saveY + 2, saved ? 0xFF55DD77 : WHITE, false);
        } else {
            saveW = 0;
        }
        listX = cx;
        listY = cy + 12;
        listW = cw;
        visible = Math.max(1, (cy + ch - listY) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, lines.size() - visible));
        for (int i = 0; i < visible && i + scroll < lines.size(); i++) {
            Line line = lines.get(i + scroll);
            int ry = listY + i * ROW_H;
            if (line.header() != null) {
                g.text(font, font.plainSubstrByWidth(line.header(), cw), cx, ry + 2, GOLD, false);
                continue;
            }
            Payloads.SearchMatch m = line.match();
            boolean hover = mouseX >= cx && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            if (m.symbol().equals(picked)) {
                g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, 0x6050A0FF);
            } else if (hover) {
                g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, 0x40FFFFFF);
            }
            g.text(font, m.symbol(), cx + 2, ry + 2, AQUA, false);
            String price = m.price() > 0 ? Money.usd(m.price()) : "";
            int nameX = cx + 46;
            int nameW = cw - 46 - font.width(price) - 6;
            g.text(font, font.plainSubstrByWidth(m.name(), nameW), nameX, ry + 2, WHITE, false);
            if (!price.isEmpty()) g.text(font, price, cx + cw - font.width(price), ry + 2, GRAY, false);
        }
        if (lines.size() > visible) {
            int trackH = visible * ROW_H;
            int thumbH = Math.max(8, trackH * visible / lines.size());
            int thumbY = listY + (trackH - thumbH) * scroll / Math.max(1, lines.size() - visible);
            g.fill(cx + cw + 3, thumbY, cx + cw + 5, thumbY + thumbH, 0xFF5A6878);
        }
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        if (saveW > 0 && !saved && mouseX >= saveX && mouseX < saveX + saveW && mouseY >= saveY && mouseY < saveY + 11) {
            saved = true;
            onSave.accept(results);
            close(); // the saved list is now showing on the board behind this window
            return true;
        }
        if (mouseX < listX || mouseX >= listX + listW || mouseY < listY) return false;
        int index = scroll + (int) ((mouseY - listY) / ROW_H);
        if (index < 0 || index >= lines.size() || index - scroll >= visible) return false;
        Line line = lines.get(index);
        if (line.match() == null) return false;
        picked = line.match().symbol();
        onPick.accept(picked);
        return true;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll -= (int) Math.signum(amount);
    }
}
