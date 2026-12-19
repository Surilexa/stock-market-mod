package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The Computer's Settings app: the theme (Windows XP, Dark or Light, each with a little preview)
 * and the window size, from full screen down to smaller sizes.
 */
public class SettingsScreen extends ComputerScreen {
    private static final int W = 300;
    private static final int H = 206;
    private static final int CARD_W = 88;
    private static final int CARD_H = 64;
    private static final int CARD_GAP = 8;

    private final BlockPos computerPos;
    private DropdownMenu menu;
    private ThemedButton sizeButton;
    private int left;
    private int top;

    public SettingsScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.settings"));
        this.computerPos = computerPos;
    }

    @Override
    protected void init() {
        layoutWindow(W, H);
        left = frameX + (frameW - W) / 2;
        top = frameY;
        sizeButton = addRenderableWidget(ThemedButton.create(Component.literal(sizeText() + " \u25BE"), b -> toggleSizeMenu())
                .tooltip(Tooltip.create(Component.literal("Pick how big the Computer's windows are")))
                .bounds(left + 10, top + 132, 112, 14).build());
    }

    @Override
    public void tick() {
        if (ComputerDesktop.tooFar(minecraft, computerPos)) onClose();
    }

    private String sizeText() {
        Window window = minecraft.getWindow();
        return ComputerSettings.sizeLabel(window, ComputerSettings.scale(window));
    }

    private void toggleSizeMenu() {
        if (menu != null && menu.isFor(sizeButton)) {
            menu = null;
            return;
        }
        Window window = minecraft.getWindow();
        List<Integer> scales = ComputerSettings.scales(window);
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (int s : scales) {
            String label = ComputerSettings.sizeLabel(window, s);
            String tip = s == scales.get(0) ? "Windows fill the screen above the taskbar"
                    : "The Stock Market window is " + label + " pixels on your screen";
            options.add(new DropdownMenu.Option(label, "", tip));
        }
        int current = scales.indexOf(ComputerSettings.scale(window));
        menu = new DropdownMenu(sizeButton, options, current, i -> {
            ComputerSettings.setWindowSize(i);
            // Lays this screen out again at the new size (the menu closes as the click ends).
            rescale();
        }, font, width, height);
    }

    // -------------------------------------------------------------------------------- drawing

    private int cardX(int i) {
        return left + 10 + i * (CARD_W + CARD_GAP);
    }

    private int cardY() {
        return top + 46;
    }

    private int cardAt(double mx, double my) {
        if (my < cardY() || my >= cardY() + CARD_H) return -1;
        for (int i = 0; i < Theme.Style.values().length; i++) {
            if (mx >= cardX(i) && mx < cardX(i) + CARD_W) return i;
        }
        return -1;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        int mouseX = menu != null ? -1000 : realMouseX;
        int mouseY = menu != null ? -1000 : realMouseY;
        drawWindow(g, mouseX, mouseY);
        int x = left + 10;
        int w = W - 20;

        g.text(font, "Theme", x, top + 22, Theme.GOLD, Theme.SHADOW);
        g.text(font, font.plainSubstrByWidth("The Computer's colors. The Phone keeps its own look.", w), x, top + 33, Theme.DIM, false);
        Theme.Style current = Theme.style();
        int hover = cardAt(mouseX, mouseY);
        Theme.Style[] styles = Theme.Style.values();
        for (int i = 0; i < styles.length; i++) {
            drawCard(g, styles[i], cardX(i), cardY(), styles[i] == current, i == hover);
        }
        if (hover >= 0) {
            Theme.Style s = styles[hover];
            g.setTooltipForNextFrame(font.split(Component.literal(s.label + ": " + s.about), 200), mouseX, mouseY);
        }

        int sy = top + 120;
        g.text(font, "Window size", x, sy, Theme.GOLD, Theme.SHADOW);
        Window window = minecraft.getWindow();
        String screen = "Game window " + window.getScreenWidth() + " \u00D7 " + window.getScreenHeight();
        g.text(font, font.plainSubstrByWidth(screen, w - 118), x + 118, top + 135, Theme.LABEL, false);
        g.textWithWordWrap(font, Component.literal("Smaller sizes make the Computer's windows smaller, like a lower screen resolution. "
                + "Text stays sharp at every size."), x, top + 152, w, Theme.DIM, false);

        int fy = top + H - 13;
        g.fill(x, fy - 4, x + w, fy - 3, Theme.BORDER);
        g.text(font, font.plainSubstrByWidth("Saved on this computer, for every world and server.", w), x, fy, Theme.DIM, false);

        super.extractRenderState(g, mouseX, mouseY, partial);
        ComputerDesktop.drawTaskbar(g, font, width, height, ComputerDesktop.App.SETTINGS, menu != null && !menu.isFor(sizeButton),
                mouseX, mouseY);
        if (menu != null) menu.draw(g, font, realMouseX, realMouseY);
    }

    /** One theme to pick: a little desktop in its colors, with its name under it. */
    private void drawCard(GuiGraphicsExtractor g, Theme.Style style, int x, int y, boolean picked, boolean hover) {
        // The theme in use gets a thick accent ring; the one under the mouse a lighter edge.
        if (picked) g.fill(x - 1, y - 1, x + CARD_W + 1, y + CARD_H + 1, Theme.ACCENT);
        g.fill(x, y, x + CARD_W, y + CARD_H, picked ? Theme.ACCENT : hover ? Theme.LABEL : Theme.BORDER);
        g.fill(x + 1, y + 1, x + CARD_W - 1, y + CARD_H - 1, Theme.BODY);
        g.fill(x + 1, y + 1, x + CARD_W - 1, y + CARD_H - 1, hover && !picked ? Theme.PANEL_HOT : Theme.PANEL);
        String label = picked ? "\u2714 " + style.label : style.label;
        int labelColor = picked ? Theme.ACCENT : Theme.TEXT;

        // The preview is drawn in the card's own colors, then the screen's colors come back.
        Theme.Style before = Theme.use(style);
        try {
            preview(g, x + 4, y + 4, CARD_W - 8, 44);
        } finally {
            Theme.use(before);
        }
        g.text(font, label, x + (CARD_W - font.width(label)) / 2, y + 52, labelColor, false);
    }

    /** A tiny desktop: sky, hills, a window with a chart, and the taskbar. */
    private void preview(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fillGradient(x, y, x + w, y + h, Theme.SKY_TOP, Theme.SKY_BOTTOM);
        if (Theme.STARS) {
            int[][] stars = {{6, 3}, {19, 8}, {31, 2}, {47, 6}, {58, 3}, {71, 9}, {12, 14}, {66, 15}};
            for (int[] s : stars) g.fill(x + s[0], y + s[1], x + s[0] + 1, y + s[1] + 1, 0xFFFFFFFF);
        } else {
            g.fill(x + 6, y + 6, x + 16, y + 8, Theme.CLOUD);
            g.fill(x + 8, y + 4, x + 13, y + 6, Theme.CLOUD);
            g.fill(x + 58, y + 10, x + 70, y + 12, Theme.CLOUD);
        }
        for (int i = 0; i < w; i += 4) {
            int far = y + 24 - (int) Math.round(Math.sin(i * 0.09 + 1.3) * 3);
            g.fill(x + i, far, x + Math.min(w, i + 4), y + h, Theme.HILL_FAR);
            g.fill(x + i, far, x + Math.min(w, i + 4), far + 1, Theme.HILL_FAR_TOP);
        }
        for (int i = 0; i < w; i += 4) {
            int near = y + 31 - (int) Math.round(Math.sin(i * 0.13 + 4.1) * 2);
            g.fill(x + i, near, x + Math.min(w, i + 4), y + h, Theme.HILL_NEAR);
            g.fill(x + i, near, x + Math.min(w, i + 4), near + 1, Theme.HILL_NEAR_TOP);
        }

        // A window with a title bar and a rising line.
        int wx = x + 14;
        int wy = y + 5;
        int ww = w - 28;
        int wh = 29;
        g.fill(wx - 1, wy - 1, wx + ww + 1, wy + wh + 1, Theme.FRAME);
        g.fill(wx, wy, wx + ww, wy + wh, Theme.BODY);
        g.fillGradient(wx, wy, wx + ww, wy + 5, Theme.TITLE_TOP, Theme.TITLE_BOTTOM);
        g.fill(wx + ww - 5, wy + 1, wx + ww - 1, wy + 4, Theme.style() == Theme.Style.XP ? Theme.CLOSE : Theme.BUTTON_GLYPH);
        g.fill(wx + 3, wy + 8, wx + 18, wy + 9, Theme.TEXT);
        g.fill(wx + 3, wy + 11, wx + 13, wy + 12, Theme.LABEL);
        g.fill(wx + 3, wy + 15, wx + 16, wy + 16, Theme.LABEL);
        g.fill(wx + 3, wy + 19, wx + 11, wy + 20, Theme.LABEL);
        int[] line = {12, 11, 12, 9, 10, 8, 9, 6, 7, 5, 6, 4};
        int cx = wx + 22;
        int cw = ww - 26;
        g.fill(cx - 1, wy + 7, cx + cw + 1, wy + wh - 2, Theme.PANEL);
        for (int i = 0; i < cw; i++) {
            int py = wy + 7 + line[i * line.length / cw] + 2;
            g.fill(cx + i, py, cx + i + 1, py + 1, Theme.GREEN);
        }

        // The taskbar.
        int by = y + h - 5;
        g.fillGradient(x, by, x + w, y + h, Theme.BAR_TOP, Theme.BAR_BOTTOM);
        g.fillGradient(x, by, x + 12, y + h, Theme.START_TOP, Theme.START_BOTTOM);
        g.fill(x + 15, by + 1, x + 30, y + h - 1, Theme.APP_ON);
        g.fillGradient(x + w - 14, by, x + w, y + h, Theme.TRAY_TOP, Theme.TRAY_BOTTOM);
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (menu != null) {
            if (menu.clicked(mx, my)) menu = null;
            return true;
        }
        if (windowButtonAt(mx, my) != 0) {
            minecraft.gui.setScreen(new DesktopScreen(computerPos));
            return true;
        }
        int spot = ComputerDesktop.at(width, height, mx, my);
        if (spot == ComputerDesktop.APPS_BUTTON) {
            menu = ComputerDesktop.appsMenu(font, width, height, minecraft, computerPos, this);
            return true;
        }
        if (ComputerDesktop.openFromTaskbar(spot, minecraft, computerPos, ComputerDesktop.App.SETTINGS)) return true;
        int card = cardAt(mx, my);
        if (card >= 0) {
            ComputerSettings.setTheme(Theme.Style.values()[card]);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (menu != null && menu.contains(mouseX, mouseY)) {
            menu.scrolled(scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menu != null) {
            if (event.isEscape()) {
                menu = null;
                return true;
            }
            if (event.isUp() || event.isDown()) {
                menu.move(event.isUp() ? -1 : 1);
                return true;
            }
            if (event.isSelection()) {
                DropdownMenu picked = menu;
                menu = null;
                picked.pickHighlighted();
                return true;
            }
        }
        return super.keyPressed(event);
    }
}
