package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.math.RoundingMode;
import java.util.List;

/**
 * What the Computer shows first: a desktop with an icon per app (Stock Market, Leaderboard,
 * Competitions, Rewards, News, Bank, Settings), a card with the player's net worth, and the taskbar.
 */
public class DesktopScreen extends ComputerScreen {
    private static final int CELL_W = 72;
    private static final int CELL_H = 50;
    /** The kind of the Competitions icon. */
    private static final int COMPETITIONS = 5;
    private static final int REWARDS = 6;

    private record Icon(String label, String tip, int kind, Runnable open) {}

    private final BlockPos computerPos;
    private final List<Icon> icons;
    private DropdownMenu menu;

    public DesktopScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.desktop"));
        this.computerPos = computerPos;
        this.icons = List.of(
                new Icon("Stock Market", "Trade real stocks with virtual money", 0, () -> minecraft.gui.setScreen(StockScreen.at(computerPos, null))),
                new Icon("Leaderboard", "The richest players on this server, and the biggest winners and losers", 1,
                        () -> minecraft.gui.setScreen(new LeaderboardScreen(computerPos))),
                new Icon("Competitions", "Trade a season against your friends, and win rewards", COMPETITIONS,
                        () -> minecraft.gui.setScreen(new CompetitionsScreen(computerPos))),
                new Icon("Rewards", "Items you won in a season, to take out", REWARDS, RewardsScreen::open),
                new Icon("News", "Today's biggest movers and headlines", 2, () -> minecraft.gui.setScreen(StockScreen.at(computerPos, "news"))),
                new Icon("Bank", "Your cash, the emerald exchange and recent activity", 3,
                        () -> minecraft.gui.setScreen(StockScreen.at(computerPos, "bank"))),
                new Icon("Settings", "Theme (Windows XP, Dark or Light) and window size", 4,
                        () -> minecraft.gui.setScreen(new SettingsScreen(computerPos))));
    }

    @Override
    protected void init() {
        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
    }

    @Override
    public void tick() {
        if (ComputerDesktop.tooFar(minecraft, computerPos)) onClose();
    }

    /** Icons go down the left side in columns. */
    private int iconX(int i) {
        int perColumn = Math.max(1, (height - ComputerDesktop.TASKBAR_H - 8) / CELL_H);
        return 6 + (i / perColumn) * CELL_W;
    }

    private int iconY(int i) {
        int perColumn = Math.max(1, (height - ComputerDesktop.TASKBAR_H - 8) / CELL_H);
        return 6 + (i % perColumn) * CELL_H;
    }

    private int iconAt(double mx, double my) {
        for (int i = 0; i < icons.size(); i++) {
            int x = iconX(i);
            int y = iconY(i);
            if (mx >= x && mx < x + CELL_W && my >= y && my < y + CELL_H - 2) return i;
        }
        return -1;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        int mouseX = menu != null ? -1000 : realMouseX;
        int mouseY = menu != null ? -1000 : realMouseY;
        int hover = iconAt(mouseX, mouseY);
        ClientMarketData.livePods(); // keeps the number of new invitations up to date
        for (int i = 0; i < icons.size(); i++) {
            Icon icon = icons.get(i);
            int x = iconX(i);
            int y = iconY(i);
            if (i == hover) {
                g.fill(x, y, x + CELL_W, y + CELL_H - 2, Theme.ICON_HOVER);
                g.outline(x, y, CELL_W, CELL_H - 2, Theme.ICON_HOVER_LINE);
            }
            drawIcon(g, icon.kind(), x + (CELL_W - 24) / 2, y + 4);
            if (icon.kind() == COMPETITIONS) ComputerDesktop.badge(g, font, x + (CELL_W + 24) / 2, y + 2, ClientMarketData.podNews());
            if (icon.kind() == REWARDS) ComputerDesktop.badge(g, font, x + (CELL_W + 24) / 2, y + 2, RewardsScreen.waiting());
            List<FormattedCharSequence> lines = font.split(Component.literal(icon.label()), CELL_W - 4);
            for (int l = 0; l < lines.size() && l < 2; l++) {
                FormattedCharSequence line = lines.get(l);
                g.text(font, line, x + (CELL_W - font.width(line)) / 2, y + 31 + l * 9, Theme.ICON_TEXT, Theme.SHADOW);
            }
        }
        drawWelcome(g);
        if (hover >= 0) g.setTooltipForNextFrame(font, Component.literal(icons.get(hover).tip()), mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, partial);
        ComputerDesktop.drawTaskbar(g, font, width, height, ComputerDesktop.App.DESKTOP, menu != null, mouseX, mouseY);
        if (menu != null) menu.draw(g, font, realMouseX, realMouseY);
    }

    /** A card in the top right corner: who's signed in, their net worth and today's change. */
    private void drawWelcome(GuiGraphicsExtractor g) {
        int w = 150;
        int x = width - w - 8;
        int y = 8;
        String name = minecraft.player != null ? minecraft.player.getName().getString() : "Trader";
        boolean season = AccountMenu.inSeason();
        int h = season ? 61 : 48;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, Theme.CARD_EDGE);
        g.fill(x, y, x + w, y + h, Theme.CARD_BG);
        g.text(font, font.plainSubstrByWidth("Welcome, " + name, w - 10), x + 6, y + 5, Theme.TEXT, Theme.SHADOW);
        Payloads.Portfolio p = ClientMarketData.portfolio();
        if (p == null) {
            g.text(font, "Loading your account...", x + 6, y + 19, Theme.LABEL, false);
            return;
        }
        if (season) {
            // The numbers below are the season account's, not the main one's.
            g.text(font, font.plainSubstrByWidth("In " + AccountMenu.label(), w - 10), x + 6, y + 18, Theme.GOLD, false);
            y += 13;
        }
        g.text(font, "Net worth", x + 6, y + 19, Theme.LABEL, false);
        String net = Money.usd(ClientMarketData.netWorth().setScale(2, RoundingMode.HALF_UP));
        g.text(font, net, x + w - 6 - font.width(net), y + 19, Theme.TEXT, false);
        MarketView.Totals t = MarketView.totals();
        g.text(font, "Today", x + 6, y + 32, Theme.LABEL, false);
        String today = Money.signedUsd(t.today()) + " (" + Money.percent(t.todayPercent()) + ")";
        g.text(font, today, x + w - 6 - font.width(today), y + 32, t.today().signum() >= 0 ? Theme.GREEN : Theme.RED, false);
    }

    /** 24 by 24 pictures drawn with plain rectangles. */
    private void drawIcon(GuiGraphicsExtractor g, int kind, int x, int y) {
        switch (kind) {
            case 0 -> {
                // A monitor with a price chart.
                g.fill(x, y, x + 24, y + 18, 0xFFDDE4EE);
                g.fill(x + 2, y + 2, x + 22, y + 16, 0xFF0F1A26);
                int[] ys = {12, 11, 12, 9, 10, 7, 8, 5, 6, 4};
                for (int i = 0; i < 18; i++) {
                    int py = y + ys[i * ys.length / 18];
                    g.fill(x + 3 + i, py, x + 4 + i, py + 2, 0xFF55DD77);
                }
                g.fill(x + 9, y + 18, x + 15, y + 21, 0xFFB8C2CE);
                g.fill(x + 5, y + 21, x + 19, y + 23, 0xFFDDE4EE);
            }
            case 1 -> {
                // A podium: gold in the middle, silver and bronze beside it.
                g.fill(x, y + 10, x + 8, y + 24, 0xFFC9D1DA);
                g.fill(x + 8, y + 4, x + 16, y + 24, 0xFFFFCC44);
                g.fill(x + 16, y + 14, x + 24, y + 24, 0xFFD98B4E);
                g.fill(x + 8, y + 4, x + 16, y + 5, 0xFFFFE9A0);
                g.text(font, "1", x + 10, y + 7, 0xFF7A5A00, false);
                g.text(font, "2", x + 2, y + 13, 0xFF5A626C, false);
                g.text(font, "3", x + 18, y + 16, 0xFF6E3A12, false);
            }
            case 2 -> {
                // A newspaper.
                g.fill(x + 1, y + 2, x + 23, y + 22, 0xFFF4F1E8);
                g.fill(x + 3, y + 4, x + 21, y + 7, 0xFF2A2A2A);
                for (int i = 0; i < 5; i++) {
                    g.fill(x + 3, y + 9 + i * 2 + i, x + 11, y + 10 + i * 2 + i, 0xFF9A9A9A);
                    g.fill(x + 13, y + 9 + i * 2 + i, x + 21, y + 10 + i * 2 + i, 0xFF9A9A9A);
                }
            }
            case COMPETITIONS -> {
                // A gold cup with two handles on a wooden stand.
                g.outline(x + 2, y + 3, 20, 8, 0xFFD9A520);
                g.fill(x + 6, y + 1, x + 18, y + 11, 0xFFFFCC44);
                g.fill(x + 7, y + 11, x + 17, y + 13, 0xFFFFCC44);
                g.fill(x + 9, y + 13, x + 15, y + 15, 0xFFD9A520);
                g.fill(x + 8, y + 3, x + 10, y + 11, 0xFFFFE9A0);
                g.fill(x + 11, y + 15, x + 13, y + 19, 0xFFB98A16);
                g.fill(x + 7, y + 19, x + 17, y + 21, 0xFF8A5A2B);
                g.fill(x + 5, y + 21, x + 19, y + 23, 0xFF6B431D);
            }
            case REWARDS -> {
                // A red present with a gold ribbon and a bow.
                g.outline(x + 5, y + 1, 7, 6, 0xFFFFCC44);
                g.outline(x + 12, y + 1, 7, 6, 0xFFFFCC44);
                g.fill(x + 1, y + 6, x + 23, y + 11, 0xFFE8505C);
                g.fill(x + 2, y + 11, x + 22, y + 23, 0xFFC7323F);
                g.fill(x + 2, y + 11, x + 22, y + 12, 0xFF94222D);
                g.fill(x + 10, y + 6, x + 14, y + 23, 0xFFFFCC44);
                g.fill(x + 10, y + 6, x + 11, y + 23, 0xFFFFE9A0);
            }
            case 4 -> {
                // A gear, with a soft shadow so it shows on any sky.
                ComputerDesktop.gear(g, x + 2, y + 2, 2, 0x50000000);
                ComputerDesktop.gear(g, x + 1, y + 1, 2, 0xFFC9D1DA);
            }
            default -> {
                // A bank: roof, columns and steps, with an emerald on top.
                g.fill(x + 2, y + 8, x + 22, y + 10, 0xFFE8E2D0);
                g.fill(x + 6, y + 6, x + 18, y + 8, 0xFFE8E2D0);
                g.fill(x + 10, y + 4, x + 14, y + 6, 0xFFE8E2D0);
                for (int i = 0; i < 4; i++) g.fill(x + 4 + i * 5, y + 11, x + 6 + i * 5, y + 19, 0xFFD6CFBA);
                g.fill(x + 2, y + 19, x + 22, y + 21, 0xFFE8E2D0);
                g.fill(x, y + 21, x + 24, y + 23, 0xFFC4BCA4);
                ComputerDesktop.emerald(g, x + 7, y - 4);
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (menu != null) {
            if (menu.clicked(mx, my)) menu = null;
            return true;
        }
        int spot = ComputerDesktop.at(width, height, mx, my);
        if (spot == ComputerDesktop.APPS_BUTTON) {
            menu = ComputerDesktop.appsMenu(font, width, height, minecraft, computerPos, this);
            return true;
        }
        if (ComputerDesktop.openFromTaskbar(spot, minecraft, computerPos, ComputerDesktop.App.DESKTOP)) return true;
        int icon = iconAt(mx, my);
        if (icon >= 0) {
            icons.get(icon).open().run();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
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
