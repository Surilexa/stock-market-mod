package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/**
 * A small window drawn on top of a screen: drag it by the title bar, resize it from the bottom-right
 * corner, close it with the X.
 */
public abstract class FloatingWindow {
    static final int TITLE_H = 14;
    static final int GRIP = 9;
    private static final int BORDER = 0xFF5A6878;
    private static final int BG = 0xF2121619;
    private static final int TITLE_BG = 0xFF26303A;
    private static final int TITLE_TEXT = 0xFFFFCC44;

    protected int x;
    protected int y;
    protected int w;
    protected int h;
    protected final int minW;
    protected final int minH;
    protected final boolean resizable;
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

    private boolean overGrip(double mx, double my) {
        return resizable && mx >= x + w - GRIP && mx < x + w && my >= y + h - GRIP && my < y + h;
    }

    void draw(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, BORDER);
        g.fill(x, y, x + w, y + h, BG);
        g.fill(x, y, x + w, y + TITLE_H, TITLE_BG);
        String t = font.plainSubstrByWidth(title(), w - TITLE_H - 8);
        g.text(font, t, x + 5, y + 3, TITLE_TEXT, false);
        boolean hoverClose = overClose(mouseX, mouseY);
        if (hoverClose) g.fill(x + w - TITLE_H, y, x + w, y + TITLE_H, 0xFFB03040);
        g.text(font, "\u2715", x + w - TITLE_H + (TITLE_H - font.width("\u2715")) / 2, y + 3, hoverClose ? 0xFFFFFFFF : 0xFFC0C8D0, false);

        g.enableScissor(x, y + TITLE_H, x + w, y + h);
        drawContent(g, font, x + 6, y + TITLE_H + 4, w - 12, h - TITLE_H - 8, mouseX, mouseY);
        g.disableScissor();

        if (resizable) {
            int gc = overGrip(mouseX, mouseY) || resizing ? 0xFFFFFFFF : 0xFF8A949E;
            for (int i = 0; i < 3; i++) {
                int off = 3 + i * 3;
                g.fill(x + w - off, y + h - 3, x + w - off + 2, y + h - 1, gc);
                g.fill(x + w - 3, y + h - off, x + w - 1, y + h - off + 2, gc);
            }
        }
    }

    boolean mouseClicked(double mx, double my) {
        if (!contains(mx, my)) return false;
        if (overClose(mx, my)) {
            closed = true;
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
        private final List<FloatingWindow> windows = new ArrayList<>();

        public void open(FloatingWindow window) {
            windows.add(window);
        }

        public List<FloatingWindow> all() {
            return windows;
        }

        public void bringToFront(FloatingWindow window) {
            if (windows.remove(window)) windows.add(window);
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
                if (wnd.mouseClicked(mx, my)) {
                    bringToFront(wnd);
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
