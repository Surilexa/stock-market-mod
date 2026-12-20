package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * A small window drawn on top of a screen: drag it by the title bar, resize it from the bottom-right
 * corner, close it with the X. Charts and Browse also have a pin that keeps them on the screen.
 */
public abstract class FloatingWindow {
    static final int TITLE_H = 14;
    static final int GRIP = 9;

    protected int x;
    protected int y;
    protected int w;
    protected int h;
    protected final int minW;
    protected final int minH;
    protected final boolean resizable;
    /** A pinned window stays on the screen while the player switches between apps, and opens with the Computer. */
    boolean pinned;
    private boolean closed;
    private boolean dragging;
    private boolean resizing;
    private double grabX;
    private double grabY;
    private int screenW = Integer.MAX_VALUE;
    private int screenH = Integer.MAX_VALUE;

    protected FloatingWindow(int x, int y, int w, int h, int minW, int minH, boolean resizable) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        this.minW = minW;
        this.minH = minH;
        this.resizable = resizable;
    }

    protected abstract String title();

    /** Draws the inside of the window, below the title bar. */
    protected abstract void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY);

    /** A click inside the content area. Return true if it did something. */
    protected boolean contentClicked(double mouseX, double mouseY) {
        return false;
    }

    protected void contentScrolled(double amount) {}

    /** True for windows with a pin in the title bar. */
    protected boolean canPin() {
        return false;
    }

    public boolean isClosed() {
        return closed;
    }

    public void close() {
        closed = true;
    }

    public boolean contains(double mx, double my) {
        return mx >= x - 1 && mx < x + w + 1 && my >= y - 1 && my < y + h + 1;
    }

    void fitTo(int width, int height) {
        screenW = width;
        screenH = height;
        w = Math.max(minW, Math.min(w, width));
        h = Math.max(minH, Math.min(h, height));
        x = Math.max(0, Math.min(x, width - w));
        y = Math.max(0, Math.min(y, height - h));
    }

    private boolean overClose(double mx, double my) {
        return mx >= x + w - TITLE_H && mx < x + w && my >= y && my < y + TITLE_H;
    }

    private boolean overPin(double mx, double my) {
        return canPin() && mx >= x + w - 2 * TITLE_H && mx < x + w - TITLE_H && my >= y && my < y + TITLE_H;
    }

    private boolean overGrip(double mx, double my) {
        return resizable && mx >= x + w - GRIP && mx < x + w && my >= y + h - GRIP && my < y + h;
    }

    void draw(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, Theme.POPUP_BORDER);
        g.fill(x, y, x + w, y + h, Theme.POPUP_BG);
        g.fill(x, y, x + w, y + TITLE_H, Theme.POPUP_TITLE);
        String t = font.plainSubstrByWidth(title(), w - (canPin() ? 2 : 1) * TITLE_H - 8);
        g.text(font, t, x + 5, y + 3, Theme.POPUP_TITLE_TEXT, false);
        boolean hoverClose = overClose(mouseX, mouseY);
        if (hoverClose) g.fill(x + w - TITLE_H, y, x + w, y + TITLE_H, Theme.CLOSE_HOT);
        g.text(font, "\u2715", x + w - TITLE_H + (TITLE_H - font.width("\u2715")) / 2, y + 3, hoverClose ? 0xFFFFFFFF : Theme.CLOSE_GLYPH, false);

        if (canPin()) {
            boolean hoverPin = overPin(mouseX, mouseY);
            if (hoverPin) {
                g.fill(x + w - 2 * TITLE_H, y, x + w - TITLE_H, y + TITLE_H, Theme.MENU_HOVER);
                g.setTooltipForNextFrame(font.split(Component.literal(pinned ? "Pinned: this window stays on the screen, also the next time you open the Computer. "
                        + "Click to let go" : "Pin this window to the screen, so it stays there while you use other windows"), 200), mouseX, mouseY);
            }
            ComputerDesktop.pinIcon(g, x + w - 2 * TITLE_H + 5, y + 3, pinned ? Theme.GOLD : Theme.CLOSE_GLYPH);
        }

        g.enableScissor(x, y + TITLE_H, x + w, y + h);
        drawContent(g, font, x + 6, y + TITLE_H + 4, w - 12, h - TITLE_H - 8, mouseX, mouseY);
        g.disableScissor();

        if (resizable) drawGrip(g, x + w, y + h, overGrip(mouseX, mouseY) || resizing);
    }

    /** The dots in a window's bottom right corner that say it can be resized there. */
    static void drawGrip(GuiGraphicsExtractor g, int right, int bottom, boolean hot) {
        int color = hot ? Theme.GRIP_HOT : Theme.GRIP;
        for (int i = 0; i < 3; i++) {
            int off = 3 + i * 3;
            g.fill(right - off, bottom - 3, right - off + 2, bottom - 1, color);
            g.fill(right - 3, bottom - off, right - 1, bottom - off + 2, color);
        }
    }

    boolean mouseClicked(double mx, double my) {
        if (!contains(mx, my)) return false;
        if (overClose(mx, my)) {
            close();
        } else if (overPin(mx, my)) {
            pinned = !pinned;
        } else if (overGrip(mx, my)) {
            resizing = true;
            grabX = x + w - mx;
            grabY = y + h - my;
        } else if (my < y + TITLE_H) {
            dragging = true;
            grabX = mx - x;
            grabY = my - y;
        } else {
            contentClicked(mx, my);
        }
        return true;
    }

    boolean mouseDragged(double mx, double my) {
        if (dragging) {
            x = (int) Math.round(mx - grabX);
            y = (int) Math.round(my - grabY);
            x = Math.max(0, Math.min(x, screenW - w));
            y = Math.max(0, Math.min(y, screenH - h));
            return true;
        }
        if (resizing) {
            w = Math.max(minW, Math.min((int) Math.round(mx + grabX) - x, screenW - x));
            h = Math.max(minH, Math.min((int) Math.round(my + grabY) - y, screenH - y));
            return true;
        }
        return false;
    }

    boolean mouseReleased() {
        boolean was = dragging || resizing;
        dragging = false;
        resizing = false;
        return was;
    }

    /** The windows open on one screen, last drawn on top. */
    public static final class Stack {
        private static long clock;
        private final List<FloatingWindow> windows = new ArrayList<>();
        /** Counts up with every use of any stack, to tell which one was used last. */
        private long used;

        /** True if a window here was opened or clicked after the last one in {@code other}. */
        boolean usedAfter(Stack other) {
            return used > other.used;
        }

        /** Closes the window on top and returns it, or null when there's none. */
        FloatingWindow closeTop() {
            windows.removeIf(FloatingWindow::isClosed);
            if (windows.isEmpty()) return null;
            FloatingWindow top = windows.removeLast();
            top.close();
            return top;
        }

        public void open(FloatingWindow window) {
            windows.add(window);
            used = ++clock;
        }

        public List<FloatingWindow> all() {
            return windows;
        }

        public void bringToFront(FloatingWindow window) {
            if (windows.remove(window)) windows.add(window);
            used = ++clock;
        }

        public boolean isOver(double mx, double my) {
            for (FloatingWindow wnd : windows) if (wnd.contains(mx, my)) return true;
            return false;
        }

        public void draw(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, int screenW, int screenH) {
            windows.removeIf(FloatingWindow::isClosed);
            for (int i = 0; i < windows.size(); i++) {
                FloatingWindow wnd = windows.get(i);
                wnd.fitTo(screenW, screenH);
                // Only the top window under the mouse gets hover effects.
                boolean coveredAbove = false;
                for (int j = i + 1; j < windows.size(); j++) if (windows.get(j).contains(mouseX, mouseY)) coveredAbove = true;
                g.nextStratum();
                wnd.draw(g, font, coveredAbove ? -1000 : mouseX, coveredAbove ? -1000 : mouseY);
            }
        }

        public boolean mouseClicked(double mx, double my) {
            for (int i = windows.size() - 1; i >= 0; i--) {
                FloatingWindow wnd = windows.get(i);
                long before = clock;
                if (wnd.mouseClicked(mx, my)) {
                    // Unless the click opened another window, which goes over this one.
                    if (clock == before) bringToFront(wnd);
                    windows.removeIf(FloatingWindow::isClosed);
                    return true;
                }
            }
            return false;
        }

        public boolean mouseDragged(double mx, double my) {
            for (FloatingWindow wnd : windows) if (wnd.mouseDragged(mx, my)) return true;
            return false;
        }

        public boolean mouseReleased() {
            boolean any = false;
            for (FloatingWindow wnd : windows) any |= wnd.mouseReleased();
            return any;
        }

        public boolean mouseScrolled(double mx, double my, double amount) {
            for (int i = windows.size() - 1; i >= 0; i--) {
                if (windows.get(i).contains(mx, my)) {
                    windows.get(i).contentScrolled(amount);
                    return true;
                }
            }
            return false;
        }
    }
}
