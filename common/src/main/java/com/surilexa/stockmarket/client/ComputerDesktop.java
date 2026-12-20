package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.content.ComputerBlock;
import com.surilexa.stockmarket.network.Payloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * The Computer's desktop look, shared by its screens: a blocky hillside wallpaper, a taskbar with
 * a power button, a button per app, an Apps menu, a Settings gear and a clock, and app windows with a title bar.
 * Switching apps switches screens; each one draws the same desktop and the pinned windows behind its own. Colors come
 * from the {@link Theme} picked in Settings.
 */
public final class ComputerDesktop {
    public enum App { DESKTOP, STOCKS, LEADERBOARD, COMPETITIONS, SETTINGS }

    public static final int TASKBAR_H = 16;
    public static final int TITLE_H = 14;
    private static final int APPS_W = 46;
    private static final int POWER_W = 18;
    private static final int APP_BUTTON_W = 84;
    private static final int GEAR_W = 14;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    /** What a taskbar spot does. */
    public static final int NOTHING = -1;
    public static final int APPS_BUTTON = 0;
    public static final int STOCKS_BUTTON = 1;
    public static final int LEADERBOARD_BUTTON = 2;
    public static final int SETTINGS_BUTTON = 3;
    public static final int COMPETITIONS_BUTTON = 4;
    public static final int POWER_BUTTON = 5;
    /** What a window's title bar button does. */
    public static final int MINIMIZE = 1;
    public static final int CLOSE = 2;
    /** Fills the screen, or makes the window smaller again. */
    public static final int RESIZE = 3;
    /** Keeps the window on the screen, where it is. */
    public static final int PIN = 4;
    private static final int TITLE_BUTTON_W = 14;

    private ComputerDesktop() {}

    /** Room the taskbar takes at the bottom, or 0 when the window is too short to fit both. */
    public static int taskbarRoom(int screenH, int windowH) {
        return screenH >= windowH + TASKBAR_H ? TASKBAR_H : 0;
    }

    // ---------------------------------------------------------------------------------- wallpaper

    /** Sky, a few clouds (or stars, in Dark) and two rows of blocky hills. */
    public static void drawWallpaper(GuiGraphicsExtractor g, int w, int h) {
        Theme.useComputer();
        g.fillGradient(0, 0, w, h, Theme.SKY_TOP, Theme.SKY_BOTTOM);
        if (Theme.STARS) stars(g, w, h * 55 / 100);
        cloud(g, w * 10 / 100, h * 12 / 100, 3);
        cloud(g, w * 55 / 100, h * 7 / 100, 4);
        cloud(g, w * 78 / 100, h * 22 / 100, 2);
        cloud(g, w * 33 / 100, h * 27 / 100, 2);
        hills(g, w, h, h * 52 / 100, h * 9 / 100, 0.011, 1.3, Theme.HILL_FAR, Theme.HILL_FAR_TOP);
        hills(g, w, h, h * 66 / 100, h * 8 / 100, 0.017, 4.1, Theme.HILL_NEAR, Theme.HILL_NEAR_TOP);
    }

    /** Scattered one- and two-pixel stars, the same every frame. */
    private static void stars(GuiGraphicsExtractor g, int w, int h) {
        long seed = 0x5DEECE66DL;
        for (int i = 0; i < w * h / 900; i++) {
            seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
            int x = (int) ((seed >>> 17) % Math.max(1, w));
            seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
            int y = (int) ((seed >>> 17) % Math.max(1, h));
            int size = (seed >>> 40) % 7 == 0 ? 2 : 1;
            g.fill(x, y, x + size, y + size, (seed >>> 30) % 3 == 0 ? 0xFFFFFFFF : 0x99D6E4FF);
        }
    }

    private static void cloud(GuiGraphicsExtractor g, int x, int y, int s) {
        int c = Theme.CLOUD;
        g.fill(x, y, x + 16 * s, y + 3 * s, c);
        g.fill(x + 3 * s, y - 3 * s, x + 11 * s, y, c);
        g.fill(x + 6 * s, y - 5 * s, x + 9 * s, y - 3 * s, c);
    }

    /** One row of hills in 4-pixel blocks, with a lighter grass edge on top. */
    private static void hills(GuiGraphicsExtractor g, int w, int h, int base, int amp, double freq, double phase, int body, int grass) {
        for (int x = 0; x < w; x += 4) {
            double wave = Math.sin(x * freq + phase) * 0.65 + Math.sin(x * freq * 2.3 + phase * 1.7) * 0.35;
            int top = base - (int) Math.round(wave * amp);
            top -= Math.floorMod(top, 4);
            g.fill(x, top, x + 4, h, body);
            g.fill(x, top, x + 4, top + 3, grass);
        }
    }

    // ------------------------------------------------------------------------------------ taskbar

    /** The taskbar along the bottom of the screen. {@code active} is the app on screen now. */
    public static void drawTaskbar(GuiGraphicsExtractor g, Font font, int w, int h, App active, boolean appsOpen, int mouseX, int mouseY) {
        int y = h - TASKBAR_H;
        g.fillGradient(0, y, w, h, Theme.BAR_TOP, Theme.BAR_BOTTOM);
        g.fill(0, y, w, y + 1, Theme.BAR_EDGE);

        // Power, in the corner.
        int spot = at(w, h, mouseX, mouseY);
        boolean overPower = spot == POWER_BUTTON;
        g.fill(0, y + 1, POWER_W, h, overPower ? Theme.CLOSE_BUTTON_HOT : Theme.CLOSE);
        g.fill(POWER_W - 1, y + 1, POWER_W, h, Theme.BAR_EDGE);
        powerIcon(g, 4, y + 4, overPower ? 0xFFFFFFFF : Theme.BUTTON_GLYPH);
        if (overPower) g.setTooltipForNextFrame(font, Component.literal("Turn the Computer off. Pinned windows are back next time"), mouseX, mouseY);

        // Apps: a green button with a little emerald, next to the tray.
        int ax = appsX(font, w);
        g.fillGradient(ax, y + 1, ax + APPS_W, h, spot == APPS_BUTTON || appsOpen ? Theme.START_HOT : Theme.START_TOP, Theme.START_BOTTOM);
        g.fill(ax, y + 1, ax + 1, h, Theme.START_EDGE);
        emerald(g, ax + 6, y + 3);
        g.text(font, "Apps", ax + 17, y + 4, Theme.START_TEXT, Theme.SHADOW);

        int bx = POWER_W + 4;
        bx = appButton(g, font, bx, y, h, "Stock Market", App.STOCKS, active, mouseX, mouseY);
        bx = appButton(g, font, bx, y, h, "Leaderboard", App.LEADERBOARD, active, mouseX, mouseY);
        appButton(g, font, bx, y, h, "Competitions", App.COMPETITIONS, active, mouseX, mouseY);
        badge(g, font, bx + APP_BUTTON_W - 3, y + 1, ClientMarketData.podNews());

        // Tray: the Settings gear, market status and the clock.
        int tx = trayX(font, w);
        g.fillGradient(tx, y + 1, w, h, Theme.TRAY_TOP, Theme.TRAY_BOTTOM);
        g.fill(tx, y + 1, tx + 1, h, Theme.TRAY_EDGE);
        boolean overGear = spot == SETTINGS_BUTTON;
        if (overGear || active == App.SETTINGS) g.fill(tx + 2, y + 2, tx + GEAR_W, h - 1, overGear ? Theme.APP_HOT : Theme.APP_ON);
        gear(g, tx + 3, y + 3, 1, Theme.BAR_TEXT);
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean open = snap != null && snap.marketOpen();
        int dx = tx + GEAR_W + 4;
        g.fill(dx, y + 6, dx + 4, y + 10, snap == null ? 0xFFA0A8B0 : open ? 0xFF55DD77 : 0xFFFF5566);
        g.text(font, LocalTime.now().format(CLOCK), dx + 8, y + 4, Theme.BAR_TEXT, Theme.SHADOW);
        if (overGear) {
            g.setTooltipForNextFrame(font, Component.literal("Settings: theme and window size"), mouseX, mouseY);
        } else if (mouseX >= tx + GEAR_W && mouseY >= y) {
            String tip = snap == null ? "Waiting for prices" : open ? "The stock market is open" : "The stock market is closed";
            g.setTooltipForNextFrame(font, Component.literal(tip), mouseX, mouseY);
        }
    }

    /** Where the tray starts: the gear, the market dot and the clock fit to its right. */
    private static int trayX(Font font, int w) {
        return w - (font.width(LocalTime.now().format(CLOCK)) + GEAR_W + 16);
    }

    /** Where the Apps button starts: right before the tray. */
    private static int appsX(Font font, int w) {
        return trayX(font, w) - APPS_W;
    }

    private static int appButton(GuiGraphicsExtractor g, Font font, int x, int y, int h, String label, App app, App active,
                                 int mouseX, int mouseY) {
        boolean on = app == active;
        boolean over = mouseX >= x && mouseX < x + APP_BUTTON_W && mouseY >= y + 2 && mouseY < h - 1;
        g.fill(x, y + 2, x + APP_BUTTON_W, h - 1, on ? Theme.APP_ON : over ? Theme.APP_HOT : Theme.APP_IDLE);
        if (on && Theme.style() != Theme.Style.XP) g.fill(x, h - 2, x + APP_BUTTON_W, h - 1, Theme.APP_ON_EDGE);
        else g.fill(x, y + 2, x + APP_BUTTON_W, y + 3, on ? Theme.APP_ON_EDGE : Theme.APP_IDLE_EDGE);
        // A line under an app that's on screen behind the one in use.
        if (!on && ComputerScreen.onScreen(app) != null) g.fill(x + 3, h - 2, x + APP_BUTTON_W - 3, h - 1, Theme.ACCENT);
        switch (app) {
            case STOCKS -> chartIcon(g, x + 4, y + 4, 10, 8);
            case COMPETITIONS -> trophyIcon(g, x + 4, y + 4);
            default -> podiumIcon(g, x + 4, y + 4, 10, 8);
        }
        g.text(font, label, x + 17, y + 4, Theme.BAR_TEXT, Theme.SHADOW);
        return x + APP_BUTTON_W + 3;
    }

    /**
     * What's under the mouse on the taskbar: {@link #POWER_BUTTON}, an app button,
     * {@link #APPS_BUTTON}, {@link #SETTINGS_BUTTON} or {@link #NOTHING}.
     */
    public static int at(int w, int h, double mx, double my) {
        int y = h - TASKBAR_H;
        if (my < y || my >= h) return NOTHING;
        if (mx >= 0 && mx < POWER_W) return POWER_BUTTON;
        Font font = Minecraft.getInstance().font;
        int ax = appsX(font, w);
        if (mx >= ax && mx < ax + APPS_W) return APPS_BUTTON;
        int bx = POWER_W + 4;
        if (mx >= bx && mx < bx + APP_BUTTON_W) return STOCKS_BUTTON;
        bx += APP_BUTTON_W + 3;
        if (mx >= bx && mx < bx + APP_BUTTON_W) return LEADERBOARD_BUTTON;
        bx += APP_BUTTON_W + 3;
        if (mx >= bx && mx < bx + APP_BUTTON_W) return COMPETITIONS_BUTTON;
        int tx = trayX(font, w);
        if (mx >= tx + 1 && mx < tx + GEAR_W + 1) return SETTINGS_BUTTON;
        return NOTHING;
    }

    /** The Apps menu: every app, then Shut down. Opens above the Apps button. */
    public static DropdownMenu appsMenu(Font font, int w, int h, Minecraft mc, BlockPos pos, ComputerScreen from) {
        int news = ClientMarketData.podNews();
        int rewards = RewardsScreen.waiting();
        List<DropdownMenu.Option> options = List.of(
                new DropdownMenu.Option("Stock Market", "", "Trade stocks with virtual money"),
                new DropdownMenu.Option("Browse Stocks", "", "Every stock, by sector, and your own filters"),
                new DropdownMenu.Option("Leaderboard", "", "The richest players, and the biggest winners and losers"),
                new DropdownMenu.Option("Competitions", news == 0 ? "" : news + " new", "Trade a season against your friends, and win rewards"),
                new DropdownMenu.Option("Rewards", rewards == 0 ? "" : rewards + " waiting", "Items you won, to take out"),
                new DropdownMenu.Option("News", "", "Top movers and headlines"),
                new DropdownMenu.Option("Bank", "", "Your cash, the emerald exchange and recent activity"),
                new DropdownMenu.Option("Settings", "", "Theme and window size"),
                new DropdownMenu.Option("Desktop", "", "Show the desktop. Pinned windows stay"),
                new DropdownMenu.Option("Shut down", "", "Close the Computer"));
        return new DropdownMenu(appsX(font, w), h - TASKBAR_H, APPS_W, TASKBAR_H, options, -1, i -> {
            switch (i) {
                case 0 -> mc.gui.setScreen(StockScreen.at(pos, null));
                case 1 -> from.openBrowse();
                case 2 -> mc.gui.setScreen(ComputerScreen.app(App.LEADERBOARD, pos));
                case 3 -> mc.gui.setScreen(ComputerScreen.app(App.COMPETITIONS, pos));
                case 4 -> RewardsScreen.open();
                case 5 -> mc.gui.setScreen(StockScreen.at(pos, "news"));
                case 6 -> mc.gui.setScreen(StockScreen.at(pos, "bank"));
                case 7 -> mc.gui.setScreen(ComputerScreen.app(App.SETTINGS, pos));
                case 8 -> from.showDesktop();
                default -> from.onClose();
            }
        }, font, w, h);
    }

    // ------------------------------------------------------------------------------------ windows

    /** The title bar's buttons from right to left. A window that fills the screen can't be anchored. */
    private static int[] titleButtons() {
        if (!ComputerSettings.fullScreen()) return new int[]{CLOSE, RESIZE, MINIMIZE, PIN};
        return ComputerSettings.canShrink() ? new int[]{CLOSE, RESIZE, MINIMIZE} : new int[]{CLOSE, MINIMIZE};
    }

    /** An app window's frame and title bar, with its buttons on the right. {@code pinned} is whether it's anchored. */
    public static void drawWindowFrame(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String title, boolean pinned, int mouseX, int mouseY) {
        int[] buttons = titleButtons();
        g.outline(x - 1, y - 1, w + 2, h + 2, Theme.FRAME);
        g.fillGradient(x, y, x + w, y + TITLE_H, Theme.TITLE_TOP, Theme.TITLE_BOTTOM);
        g.fill(x, y, x + w, y + 1, Theme.TITLE_SHINE);
        if (Theme.style() != Theme.Style.XP) g.fill(x, y + TITLE_H - 1, x + w, y + TITLE_H, Theme.BORDER);
        g.text(font, font.plainSubstrByWidth(title, w - 12 - buttons.length * TITLE_BUTTON_W), x + 6, y + 3, Theme.TITLE_TEXT, Theme.SHADOW);
        int button = windowButtonAt(x, y, w, mouseX, mouseY);
        boolean full = ComputerSettings.fullScreen();
        for (int i = 0; i < buttons.length; i++) {
            int bx = x + w - 15 - i * TITLE_BUTTON_W;
            boolean hover = button == buttons[i];
            titleButton(g, font, bx, y + 2, buttons[i] == MINIMIZE ? "_" : buttons[i] == CLOSE ? "\u2715" : "", hover, buttons[i] == CLOSE);
            if (buttons[i] == RESIZE) {
                // One square for filling the screen, two for going back to a window.
                if (full) {
                    g.outline(bx + 5, y + 4, 5, 4, Theme.BUTTON_GLYPH);
                    g.fill(bx + 3, y + 6, bx + 8, y + 10, hover ? Theme.BUTTON_HOT : Theme.BUTTON);
                    g.outline(bx + 3, y + 6, 5, 4, Theme.BUTTON_GLYPH);
                } else {
                    g.outline(bx + 3, y + 4, 7, 6, Theme.BUTTON_GLYPH);
                    g.fill(bx + 3, y + 4, bx + 10, y + 6, Theme.BUTTON_GLYPH);
                }
                if (hover) g.setTooltipForNextFrame(font, Component.literal(full ? "Make the window smaller, so you can move it" : "Fill the screen"), mouseX, mouseY);
            } else if (buttons[i] == PIN) {
                // A pushpin, gold while it holds the window.
                pinIcon(g, bx + 4, y + 4, pinned ? Theme.GOLD : Theme.BUTTON_GLYPH);
                if (hover) {
                    g.setTooltipForNextFrame(font.split(Component.literal(pinned ? "Pinned: this window stays on the screen beside others, and always opens here. "
                            + "Drag it to pin it somewhere else, or click to let go"
                            : "Pin the window here, so it stays on the screen while you open others, and always opens in this spot"), 200), mouseX, mouseY);
                }
            }
        }
    }

    private static void titleButton(GuiGraphicsExtractor g, Font font, int x, int y, String label, boolean hover, boolean close) {
        int fill = close ? (hover ? Theme.CLOSE_BUTTON_HOT : Theme.CLOSE) : (hover ? Theme.BUTTON_HOT : Theme.BUTTON);
        g.fill(x, y, x + 13, y + 10, Theme.BUTTON_EDGE);
        g.fill(x + 1, y + 1, x + 12, y + 9, fill);
        int glyph = close && hover ? 0xFFFFFFFF : Theme.BUTTON_GLYPH;
        g.text(font, label, x + 7 - font.width(label) / 2, y + (label.equals("_") ? 0 : 1), glyph, false);
    }

    /** {@link #MINIMIZE}, {@link #CLOSE}, {@link #RESIZE}, {@link #PIN} or 0 for a window whose frame starts at x, y. */
    public static int windowButtonAt(int x, int y, int w, double mx, double my) {
        if (my < y + 2 || my >= y + 12) return 0;
        int[] buttons = titleButtons();
        for (int i = 0; i < buttons.length; i++) {
            int bx = x + w - 15 - i * TITLE_BUTTON_W;
            if (mx >= bx && mx < bx + 13) return buttons[i];
        }
        return 0;
    }

    // -------------------------------------------------------------------------------------- icons

    /** A pushpin, 5 by 7. */
    static void pinIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x + 1, y, x + 4, y + 3, color);
        g.fill(x, y + 3, x + 5, y + 4, color);
        g.fill(x + 2, y + 4, x + 3, y + 7, color);
    }

    /** A power sign, 9 by 9: an open ring with a line in the gap. */
    private static void powerIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x + 4, y, x + 5, y + 5, color);
        g.fill(x + 1, y + 1, x + 3, y + 2, color);
        g.fill(x + 6, y + 1, x + 8, y + 2, color);
        g.fill(x, y + 2, x + 1, y + 7, color);
        g.fill(x + 8, y + 2, x + 9, y + 7, color);
        g.fill(x + 1, y + 7, x + 2, y + 8, color);
        g.fill(x + 7, y + 7, x + 8, y + 8, color);
        g.fill(x + 2, y + 8, x + 7, y + 9, color);
    }

    /** A green gem, five rows tall. */
    static void emerald(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x + 3, y, x + 7, y + 1, 0xFF9CFFB0);
        g.fill(x + 1, y + 1, x + 9, y + 3, 0xFF3DDB6A);
        g.fill(x, y + 3, x + 10, y + 6, 0xFF17B34A);
        g.fill(x + 2, y + 6, x + 8, y + 8, 0xFF0E8A37);
        g.fill(x + 4, y + 8, x + 6, y + 9, 0xFF0B6E2C);
        g.fill(x + 2, y + 2, x + 4, y + 4, 0xFFC8FFD6);
    }

    /** A little screen with a rising price line. */
    static void chartIcon(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFFE8EEF6);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF14202C);
        int[] ys = {h - 3, h - 4, h - 3, h - 5, h - 6, h - 5, h - 7};
        for (int i = 0; i < w - 2; i++) {
            int py = y + Math.max(1, ys[i * ys.length / (w - 2)]);
            g.fill(x + 1 + i, py, x + 2 + i, py + 1, 0xFF55DD77);
        }
    }

    /** A gear for Settings: eight teeth around a hole, 11 cells across, each {@code s} pixels. */
    static void gear(GuiGraphicsExtractor g, int x, int y, int s, int color) {
        String[] rows = {
                "....###....",
                ".##.###.##.",
                ".#########.",
                "..#######..",
                "#####.#####",
                "####...####",
                "#####.#####",
                "..#######..",
                ".#########.",
                ".##.###.##.",
                "....###....",
        };
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            int c = 0;
            while (c < row.length()) {
                if (row.charAt(c) != '#') {
                    c++;
                    continue;
                }
                int start = c;
                while (c < row.length() && row.charAt(c) == '#') c++;
                g.fill(x + start * s, y + r * s, x + c * s, y + (r + 1) * s, color);
            }
        }
    }

    /** Gold, silver and bronze steps. */
    static void podiumIcon(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        int third = w / 3;
        g.fill(x, y + h * 2 / 5, x + third, y + h, 0xFFC9D1DA);
        g.fill(x + third, y, x + w - third, y + h, 0xFFFFCC44);
        g.fill(x + w - third, y + h * 3 / 5, x + w, y + h, 0xFFD98B4E);
    }

    /** A small gold cup, 10 by 8. */
    static void trophyIcon(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x, y + 1, x + 10, y + 3, 0xFFD9A520);
        g.fill(x + 2, y, x + 8, y + 4, 0xFFFFCC44);
        g.fill(x + 3, y, x + 4, y + 3, 0xFFFFE9A0);
        g.fill(x + 4, y + 4, x + 6, y + 6, 0xFFD9A520);
        g.fill(x + 2, y + 6, x + 8, y + 8, 0xFFB98A16);
    }

    /** A small red present with a gold ribbon, 10 by 9. */
    static void giftIcon(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x + 2, y, x + 4, y + 2, 0xFFFFCC44);
        g.fill(x + 6, y, x + 8, y + 2, 0xFFFFCC44);
        g.fill(x, y + 2, x + 10, y + 4, 0xFFE8505C);
        g.fill(x + 1, y + 4, x + 9, y + 9, 0xFFC7323F);
        g.fill(x + 4, y + 1, x + 6, y + 9, 0xFFFFCC44);
    }

    /** How many new things wait in an app, on a red spot whose middle is at {@code x}. Nothing for 0. */
    static void badge(GuiGraphicsExtractor g, Font font, int x, int y, int count) {
        if (count <= 0) return;
        String text = count > 9 ? "9+" : String.valueOf(count);
        int w = Math.max(9, font.width(text) + 4);
        g.fill(x - w / 2, y, x - w / 2 + w, y + 9, 0xFFE0303E);
        g.text(font, text, x - w / 2 + (w - font.width(text) + 1) / 2, y + 1, 0xFFFFFFFF, false);
    }

    /** True once the player walks too far from the Computer (like walking away from a chest). */
    public static boolean tooFar(Minecraft mc, BlockPos pos) {
        return pos != null && mc.player != null && mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                > ComputerBlock.MAX_DISTANCE * ComputerBlock.MAX_DISTANCE;
    }
}
