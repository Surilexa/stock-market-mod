package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.joml.Vector2i;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * A list of choices that drops down from a button, like a menu on a website. Click a choice to
 * pick it; click anywhere else or press Escape to close it. Up, Down and Enter work too. The
 * screen that opens it draws it last and gives it the mouse and keys first.
 */
public final class DropdownMenu {
    /** One choice: its name, a dim note on the right (may be empty), and a tooltip (may be empty). */
    public record Option(String label, String note, String tip) {}

    private static final int ROW_H = 12;
    private static final int MAX_ROWS = 10;

    private final AbstractWidget anchor;
    private final List<Option> options;
    private final int current;
    private final IntConsumer onPick;
    private final int x;
    private final int y;
    private final int w;
    private final int h;
    private final int rows;
    private int scroll;
    private int highlight;
    private double lastMouseX = Double.NaN;
    private double lastMouseY = Double.NaN;

    /**
     * @param current the choice in use now (marked), or -1
     * @param onPick  called with the index of the picked choice
     */
    public DropdownMenu(AbstractWidget anchor, List<Option> options, int current, IntConsumer onPick, Font font, int screenW, int screenH) {
        this(anchor, anchor.getX(), anchor.getY(), anchor.getWidth(), anchor.getHeight(), options, current, onPick, font, screenW, screenH);
    }

    /** A menu that hangs from a drawn area instead of a widget, like the desktop's Apps button. */
    public DropdownMenu(int ax, int ay, int aw, int ah, List<Option> options, int current, IntConsumer onPick, Font font, int screenW, int screenH) {
        this(null, ax, ay, aw, ah, options, current, onPick, font, screenW, screenH);
    }

    private DropdownMenu(AbstractWidget anchor, int ax, int ay, int aw, int ah, List<Option> options, int current, IntConsumer onPick,
                         Font font, int screenW, int screenH) {
        this.anchor = anchor;
        this.options = List.copyOf(options);
        this.current = current;
        this.onPick = onPick;

        // Below the button when the whole list fits there, otherwise wherever there's more room.
        int below = ay + ah;
        int fitBelow = (screenH - 4 - below) / ROW_H;
        int fitAbove = (ay - 4) / ROW_H;
        int want = Math.min(this.options.size(), MAX_ROWS);
        boolean down = fitBelow >= want || fitBelow >= fitAbove;
        this.rows = Math.max(1, Math.min(want, down ? fitBelow : fitAbove));
        this.h = rows * ROW_H + 2;
        this.y = down ? below : ay - h;

        int widest = 0;
        for (Option o : this.options) {
            widest = Math.max(widest, font.width(o.label()) + (o.note().isEmpty() ? 0 : 12 + font.width(o.note())));
        }
        this.w = Math.max(aw, widest + 10 + (scrollable() ? 4 : 0));
        this.x = Math.max(2, Math.min(ax, screenW - w - 2));
        this.highlight = Math.max(0, Math.min(current, this.options.size() - 1));
        this.scroll = clampScroll(highlight - rows / 2);
    }

    /** True while this menu belongs to {@code widget}, so a second click on the button closes it. */
    public boolean isFor(AbstractWidget widget) {
        return anchor == widget;
    }

    /** False once the button it hangs from is hidden or turned off; the screen should close it then. */
    public boolean anchorShown() {
        return anchor == null || anchor.visible && anchor.active;
    }

    public boolean contains(double mx, double my) {
        return mx >= x - 1 && mx < x + w + 1 && my >= y - 1 && my < y + h + 1;
    }

    private boolean scrollable() {
        return options.size() > rows;
    }

    private int clampScroll(int s) {
        return Math.max(0, Math.min(s, options.size() - rows));
    }

    private int indexAt(double mx, double my) {
        if (mx < x || mx >= x + w || my < y + 1 || my >= y + 1 + rows * ROW_H) return -1;
        int i = scroll + (int) ((my - y - 1) / ROW_H);
        return i < options.size() ? i : -1;
    }

    public void draw(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
        // The mouse only moves the highlight when it moves, so Up and Down aren't undone by a resting mouse.
        if (mouseX != lastMouseX || mouseY != lastMouseY) {
            lastMouseX = mouseX;
            lastMouseY = mouseY;
            int hover = indexAt(mouseX, mouseY);
            if (hover >= 0) highlight = hover;
        }
        g.nextStratum();
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, Theme.POPUP_BORDER);
        g.fill(x, y, x + w, y + h, Theme.POPUP_BG);
        int noteRight = x + w - 4 - (scrollable() ? 4 : 0);
        for (int i = 0; i < rows && scroll + i < options.size(); i++) {
            int index = scroll + i;
            int ry = y + 1 + i * ROW_H;
            if (index == current) g.fill(x, ry, x + w, ry + ROW_H, Theme.MENU_CURRENT);
            if (index == highlight) g.fill(x, ry, x + w, ry + ROW_H, Theme.MENU_HOVER);
            Option o = options.get(index);
            g.text(font, o.label(), x + 4, ry + 2, Theme.TEXT, false);
            if (!o.note().isEmpty()) g.text(font, o.note(), noteRight - font.width(o.note()), ry + 2, Theme.NOTE, false);
        }
        if (scrollable()) {
            int trackH = rows * ROW_H;
            int thumbH = Math.max(8, trackH * rows / options.size());
            int thumbY = y + 1 + (trackH - thumbH) * scroll / Math.max(1, options.size() - rows);
            g.fill(x + w - 3, thumbY, x + w - 1, thumbY + thumbH, Theme.POPUP_BORDER);
        }
        int hover = indexAt(mouseX, mouseY);
        if (hover >= 0 && !options.get(hover).tip().isEmpty()) {
            // Beside the menu when there's room, so the other choices stay readable.
            g.setTooltipForNextFrame(font, font.split(Component.literal(options.get(hover).tip()), 200), (screenW, screenH, mx, my, tipW, tipH) -> {
                int tx = x + w + 5 + tipW <= screenW - 4 ? x + w + 5 : x - 5 - tipW >= 4 ? x - 5 - tipW : Math.max(4, Math.min(mx + 12, screenW - 4 - tipW));
                return new Vector2i(tx, Math.max(4, Math.min(my - 12, screenH - 4 - tipH)));
            }, mouseX, mouseY, true);
        }
    }

    /**
     * A click while the menu is open. Returns true when the menu should close: a choice was picked,
     * or the click was somewhere else. A click on the menu's edge keeps it open.
     */
    public boolean clicked(double mx, double my) {
        int i = indexAt(mx, my);
        if (i >= 0) {
            onPick.accept(i);
            return true;
        }
        return !contains(mx, my);
    }

    /** The mouse wheel over the menu scrolls a long list. */
    public void scrolled(double amount) {
        scroll = clampScroll(scroll - (int) Math.signum(amount));
    }

    /** Up (-1) or Down (+1) moves the highlight. */
    public void move(int by) {
        highlight = Math.max(0, Math.min(options.size() - 1, highlight + by));
        if (highlight < scroll) scroll = highlight;
        if (highlight >= scroll + rows) scroll = highlight - rows + 1;
    }

    /** Enter picks the highlighted choice. */
    public void pickHighlighted() {
        if (highlight >= 0 && highlight < options.size()) onPick.accept(highlight);
    }
}
