package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.Window;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The Computer's Settings app: the theme (Windows XP, Dark or Light, each with a little preview)
 * and the window size, from full screen down to smaller sizes. Admins also get a Server setup page
 * for the server's Finnhub and Alpaca keys.
 */
public class SettingsScreen extends ComputerScreen {
    private static final int W = 300;
    private static final int H = 206;
    private static final int CARD_W = 88;
    private static final int CARD_H = 64;
    private static final int CARD_GAP = 8;

    private static boolean serverPage;

    private ThemedButton sizeButton;
    private EditBox finnhubBox;
    private EditBox alpacaIdBox;
    private EditBox alpacaSecretBox;
    private int seenSetup = -1;
    private int left;
    private int top;

    public SettingsScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.settings"), computerPos);
    }

    @Override
    protected ComputerDesktop.App app() {
        return ComputerDesktop.App.SETTINGS;
    }

    @Override
    protected void windowMoved(int dx, int dy) {
        left += dx;
        top += dy;
    }

    @Override
    public void added() {
        super.added();
        Services.NETWORK.sendToServer(Payloads.SetupRequest.INSTANCE);
    }

    private static boolean admin() {
        return ClientMarketData.setup() != null && ClientMarketData.setup().admin();
    }

    @Override
    protected void init() {
        layoutWindow(W, H, W, H);
        left = frameX + (frameW - W) / 2;
        top = frameY;
        if (!admin()) serverPage = false;
        int x = left + 10;
        int fy = frameY + frameH - 16;
        if (serverPage) {
            finnhubBox = keyBox(x, top + 45, "Paste your Finnhub API key");
            addRenderableWidget(ThemedButton.create(Component.literal("Save"), b -> sendKeys("finnhub", finnhubBox.getValue(), ""))
                    .tooltip(Tooltip.create(Component.literal("Checks the key with Finnhub, then saves it. Save with an empty box to remove the key")))
                    .bounds(x + 186, top + 45, 40, 14).build());
            addRenderableWidget(ThemedButton.create(Component.literal("Get a key"), b -> openLink("https://finnhub.io/register"))
                    .tooltip(Tooltip.create(Component.literal("Opens Finnhub's free sign-up page in your browser")))
                    .bounds(x + 228, top + 45, 52, 14).build());
            alpacaIdBox = keyBox(x, top + 93, "Paste your Alpaca key ID");
            alpacaSecretBox = keyBox(x, top + 111, "Paste your Alpaca secret key");
            addRenderableWidget(ThemedButton.create(Component.literal("Save"), b -> sendKeys("alpaca", alpacaIdBox.getValue(), alpacaSecretBox.getValue()))
                    .tooltip(Tooltip.create(Component.literal("Checks the keys with Alpaca, then saves them. Save with both boxes empty to remove them")))
                    .bounds(x + 186, top + 111, 40, 14).build());
            addRenderableWidget(ThemedButton.create(Component.literal("Get keys"), b -> openLink("https://app.alpaca.markets/signup"))
                    .tooltip(Tooltip.create(Component.literal("Opens Alpaca's free sign-up page. Use paper trading keys")))
                    .bounds(x + 228, top + 111, 52, 14).build());
            addRenderableWidget(ThemedButton.create(Component.literal("\u25C2 Computer"), b -> page(false))
                    .bounds(x + W - 20 - 70, fy, 70, 13).build());
            return;
        }
        sizeButton = addRenderableWidget(ThemedButton.create(Component.literal(sizeText() + " \u25BE"), b -> toggleSizeMenu())
                .tooltip(Tooltip.create(Component.literal("Pick how big the Computer's windows are")))
                .bounds(left + 10, top + 132, 112, 14).build());
        if (admin()) {
            addRenderableWidget(ThemedButton.create(Component.literal("Server setup \u25B8"), b -> page(true))
                    .tooltip(Tooltip.create(Component.literal("Only admins see this: the server's Finnhub and Alpaca keys")))
                    .bounds(x + W - 20 - 84, fy, 84, 13).build());
        }
    }

    private EditBox keyBox(int x, int y, String hint) {
        EditBox box = addRenderableWidget(new ThemedEditBox(font, x, y, 182, 14, Component.literal(hint)));
        box.setMaxLength(200);
        box.setHint(Component.literal(hint));
        return box;
    }

    private void page(boolean server) {
        serverPage = server;
        menu = null;
        clearWidgets();
        init();
    }

    private void sendKeys(String provider, String key, String secret) {
        Services.NETWORK.sendToServer(new Payloads.SetupKeys(provider, key, secret));
    }

    private void openLink(String url) {
        net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, java.net.URI.create(url));
    }

    @Override
    protected void live() {
        if (seenSetup == ClientMarketData.setupVersion()) return;
        seenSetup = ClientMarketData.setupVersion();
        Payloads.SetupStatus s = ClientMarketData.setup();
        if (s == null) return;
        boolean done = s.ok() && (s.message().contains("works") || s.message().startsWith("Removed"));
        if (done && serverPage) {
            for (EditBox box : new EditBox[]{finnhubBox, alpacaIdBox, alpacaSecretBox}) if (box != null) box.setValue("");
        }
        if (!serverPage) page(false);
    }

    private String sizeText() {
        Window window = minecraft.getWindow();
        return ComputerSettings.sizeLabel(ComputerSettings.current(window));
    }

    private void toggleSizeMenu() {
        if (menu != null && menu.isFor(sizeButton)) {
            menu = null;
            return;
        }
        Window window = minecraft.getWindow();
        List<ComputerSettings.Size> sizes = ComputerSettings.sizes(window);
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (ComputerSettings.Size s : sizes) {
            String label = ComputerSettings.sizeLabel(s);
            String tip = s.full() ? "Windows fill the screen above the taskbar"
                    : "The Stock Market window is " + label + " pixels on your screen, and windows can be moved and resized";
            options.add(new DropdownMenu.Option(label, "", tip));
        }
        int current = sizes.indexOf(ComputerSettings.current(window));
        menu = new DropdownMenu(sizeButton, options, current, i -> {
            ComputerSettings.setSize(window, sizes.get(i));
            rescale();
        }, font, width, height);
    }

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
        boolean covered = covered(realMouseX, realMouseY);
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        drawWindow(g, mouseX, mouseY);
        int x = left + 10;
        int w = W - 20;
        if (serverPage) {
            drawServerPage(g, x, w);
            super.extractRenderState(g, mouseX, mouseY, partial);
            drawOnTop(g, realMouseX, realMouseY);
            return;
        }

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
        g.textWithWordWrap(font, Component.literal("Drag a window by its title bar, and resize it from its bottom right corner. The pin in its "
                + "title bar keeps it on the screen beside other windows."), x, top + 152, w, Theme.DIM, false);

        int fy = frameY + frameH - 13;
        g.fill(x, fy - 6, x + w, fy - 5, Theme.BORDER);
        g.text(font, font.plainSubstrByWidth("Saved for every world and server.", admin() ? w - 90 : w), x, fy, Theme.DIM, false);

        super.extractRenderState(g, mouseX, mouseY, partial);
        drawOnTop(g, realMouseX, realMouseY);
    }

    private void drawServerPage(GuiGraphicsExtractor g, int x, int w) {
        Payloads.SetupStatus s = ClientMarketData.setup();
        provider(g, x, w, top + 22, "Finnhub", s == null ? "" : s.finnhub(), "Prices, news and company numbers. Free key.");
        provider(g, x, w, top + 70, "Alpaca", s == null ? "" : s.alpaca(), "Faster prices and full chart history. Free keys.");
        if (s != null && !s.message().isEmpty()) {
            g.textWithWordWrap(font, Component.literal(s.message()), x, top + 133, w, s.ok() ? Theme.GREEN : Theme.RED, false);
        }
        int fy = frameY + frameH - 13;
        g.fill(x, fy - 6, x + w, fy - 5, Theme.BORDER);
        g.text(font, font.plainSubstrByWidth("Keys stay on the server, never shown.", w - 76), x, fy, Theme.DIM, false);
    }

    private void provider(GuiGraphicsExtractor g, int x, int w, int y, String name, String state, String about) {
        g.text(font, name, x, y, Theme.GOLD, Theme.SHADOW);
        int color = state.equals("Working") ? Theme.GREEN : state.equals("Set") ? Theme.TEXT : state.equals("Not set") ? Theme.LABEL : Theme.RED;
        g.text(font, state, x + w - font.width(state), y, color, false);
        g.text(font, font.plainSubstrByWidth(about, w), x, y + 11, Theme.DIM, false);
    }

    private void drawCard(GuiGraphicsExtractor g, Theme.Style style, int x, int y, boolean picked, boolean hover) {
        if (picked) g.fill(x - 1, y - 1, x + CARD_W + 1, y + CARD_H + 1, Theme.ACCENT);
        g.fill(x, y, x + CARD_W, y + CARD_H, picked ? Theme.ACCENT : hover ? Theme.LABEL : Theme.BORDER);
        g.fill(x + 1, y + 1, x + CARD_W - 1, y + CARD_H - 1, Theme.BODY);
        g.fill(x + 1, y + 1, x + CARD_W - 1, y + CARD_H - 1, hover && !picked ? Theme.PANEL_HOT : Theme.PANEL);
        String label = picked ? "\u2714 " + style.label : style.label;
        int labelColor = picked ? Theme.ACCENT : Theme.TEXT;

        Theme.Style before = Theme.use(style);
        try {
            preview(g, x + 4, y + 4, CARD_W - 8, 44);
        } finally {
            Theme.use(before);
        }
        g.text(font, label, x + (CARD_W - font.width(label)) / 2, y + 52, labelColor, false);
    }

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

        int by = y + h - 5;
        g.fillGradient(x, by, x + w, y + h, Theme.BAR_TOP, Theme.BAR_BOTTOM);
        g.fillGradient(x, by, x + 12, y + h, Theme.START_TOP, Theme.START_BOTTOM);
        g.fill(x + 15, by + 1, x + 30, y + h - 1, Theme.APP_ON);
        g.fillGradient(x + w - 14, by, x + w, y + h, Theme.TRAY_TOP, Theme.TRAY_BOTTOM);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (frameClicked(event, doubleClick)) return true;
        int card = serverPage ? -1 : cardAt(event.x(), event.y());
        if (card >= 0) {
            ComputerSettings.setTheme(Theme.Style.values()[card]);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }
}
