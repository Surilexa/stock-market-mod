package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.account.Leaderboard;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The Computer's Leaderboard app. Three boards on tabs: Net worth (everyone, richest first),
 * Winners (players who are up) and Losers (players who are down). Winners and Losers rank by
 * dollars or by percent return.
 */
public class LeaderboardScreen extends ComputerScreen {
    private static final int W = 340;
    private static final int H = 232;
    /** The smallest the window gets: the tabs and a few rows, which scroll. */
    private static final int MIN_W = 310;
    private static final int MIN_H = 120;
    private static final int ROW_H = 12;
    private static final int TAB_H = 13;
    private static final int[] MEDALS = {0xFFFFCC44, 0xFFD0D8E0, 0xFFE0915A};
    /** Medal numbers on the Light theme, where the medal colors themselves would be too pale to read. */
    private static final int[] MEDALS_ON_LIGHT = {0xFF9A6700, 0xFF6E7781, 0xFFB5591F};
    private static final String PROFIT_TIP = "What trading made: gains locked in by selling, plus the gain on stocks still held.";
    private static final String RETURN_TIP = "Profit as a percent of what the player put in: starting cash plus emeralds deposited, "
            + "minus emeralds taken out.";

    private enum Tab {
        NET_WORTH("Net worth", "Everyone on the server, by net worth"),
        WINNERS("Winners", "The players who are up the most"),
        LOSERS("Losers", "The players who are down the most");

        final String label;
        final String tip;

        Tab(String label, String tip) {
            this.label = label;
            this.tip = tip;
        }
    }

    /** Kept while the game runs, so the app opens where the player left it. */
    private static Tab tab = Tab.NET_WORTH;
    /** Winners and Losers rank by percent return instead of dollars. */
    private static boolean byPercent;
    /** The first row in view, when the window is too small for all of them. */
    private int scroll;


    public LeaderboardScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.leaderboard"), computerPos);
    }

    @Override
    protected ComputerDesktop.App app() {
        return ComputerDesktop.App.LEADERBOARD;
    }

    @Override
    protected void init() {
        layoutWindow(MIN_W, MIN_H, W, H);
    }

    @Override
    public void added() {
        super.added();
        ClientMarketData.requestLeaderboard();
    }

    private Leaderboard.Board board() {
        return switch (tab) {
            case NET_WORTH -> Leaderboard.Board.NET_WORTH;
            case WINNERS -> byPercent ? Leaderboard.Board.GAIN_PERCENT : Leaderboard.Board.GAIN_DOLLARS;
            case LOSERS -> byPercent ? Leaderboard.Board.LOSS_PERCENT : Leaderboard.Board.LOSS_DOLLARS;
        };
    }

    private String about() {
        return switch (board()) {
            case NET_WORTH -> "Net worth is cash plus stocks at the latest prices.";
            case GAIN_DOLLARS -> "Players who are up, by dollars made.";
            case GAIN_PERCENT -> "Players who are up, by percent return.";
            case LOSS_DOLLARS -> "Players who are down, by dollars lost.";
            case LOSS_PERCENT -> "Players who are down, by percent lost.";
        };
    }

    private String emptyMessage() {
        return switch (tab) {
            case NET_WORTH -> "Nobody has an account yet.";
            case WINNERS -> "Nobody is up yet.";
            case LOSERS -> "Nobody is down right now.";
        };
    }

    // -------------------------------------------------------------------------------- layout

    private int contentX() {
        return frameX + 10;
    }

    private int contentW() {
        return frameW - 20;
    }

    private int tabsY() {
        return frameY + ComputerDesktop.TITLE_H + 6;
    }

    private int tabW(Tab t) {
        return font.width(t.label) + 14;
    }

    private int tabX(Tab t) {
        int x = contentX();
        for (Tab other : Tab.values()) {
            if (other == t) return x;
            x += tabW(other) + 2;
        }
        return x;
    }

    /** The Dollars and Percent switch on the right of the tabs: {x of Dollars, x of Percent, its width}. */
    private int[] unitSwitch() {
        int w = Math.max(font.width("Dollars"), font.width("Percent")) + 12;
        int right = contentX() + contentW();
        return new int[]{right - 2 * w - 2, right - w, w};
    }

    private boolean showsUnits() {
        return tab != Tab.NET_WORTH;
    }

    private int headerY() {
        return tabsY() + TAB_H + 19;
    }

    private int returnRight() {
        return contentX() + contentW();
    }

    private int profitRight() {
        return returnRight() - 58;
    }

    private int netRight() {
        return returnRight() - 128;
    }

    // -------------------------------------------------------------------------------- drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        boolean covered = covered(realMouseX, realMouseY);
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        drawWindow(g, mouseX, mouseY);

        int x = contentX();
        int w = contentW();
        drawTabs(g, mouseX, mouseY);

        Payloads.Leaderboard data = ClientMarketData.leaderboard();
        Payloads.Board board = data == null ? null : data.board(board().ordinal());
        int sy = tabsY() + TAB_H + 5;
        String count = "";
        if (data != null) {
            int players = data.players();
            count = tab == Tab.NET_WORTH || board == null ? plural(players, "player")
                    : board.total() + " of " + plural(players, "player");
        }
        g.text(font, count, x + w - font.width(count), sy, Theme.LABEL, Theme.SHADOW);
        g.text(font, font.plainSubstrByWidth(about(), w - font.width(count) - 6), x, sy, Theme.DIM, false);

        int hy = headerY();
        Leaderboard.Board kind = board();
        boolean byNet = kind == Leaderboard.Board.NET_WORTH;
        boolean byProfit = kind == Leaderboard.Board.GAIN_DOLLARS || kind == Leaderboard.Board.LOSS_DOLLARS;
        boolean byReturn = !byNet && !byProfit;
        g.text(font, "#", x + 6, hy, Theme.LABEL, Theme.SHADOW);
        g.text(font, "Player", x + 22, hy, Theme.LABEL, Theme.SHADOW);
        right(g, "Net worth", netRight(), hy, byNet ? Theme.ACCENT : Theme.LABEL);
        boolean overProfit = overHeader(profitRight(), "Profit", hy, mouseX, mouseY);
        boolean overReturn = overHeader(returnRight(), "Return", hy, mouseX, mouseY);
        right(g, "Profit", profitRight(), hy, byProfit ? Theme.ACCENT : overProfit && showsUnits() ? Theme.TEXT : Theme.LABEL);
        right(g, "Return", returnRight(), hy, byReturn ? Theme.ACCENT : overReturn && showsUnits() ? Theme.TEXT : Theme.LABEL);
        g.fill(x, hy + 9, x + w, hy + 10, Theme.BORDER);
        if (overProfit) tooltip(g, PROFIT_TIP + (showsUnits() && byReturn ? " Click to rank by dollars." : ""), mouseX, mouseY);
        if (overReturn) tooltip(g, RETURN_TIP + (showsUnits() && byProfit ? " Click to rank by percent." : ""), mouseX, mouseY);

        int ry = hy + 13;
        if (data == null) {
            g.text(font, "Loading...", x + 2, ry + 2, Theme.DIM, Theme.SHADOW);
        } else if (board == null || board.entries().isEmpty()) {
            g.textWithWordWrap(font, Component.literal(emptyMessage()), x + 2, ry + 2, w - 4, Theme.DIM, Theme.SHADOW);
        } else {
            // Null stands for the gap before the player's own row, below the top ten.
            List<Payloads.LeaderEntry> lines = new ArrayList<>();
            int previousRank = 0;
            for (Payloads.LeaderEntry e : board.entries()) {
                if (previousRank > 0 && e.rank() > previousRank + 1) lines.add(null);
                previousRank = e.rank();
                lines.add(e);
            }
            int rows = Math.max(1, (frameY + frameH - 18 - ry) / ROW_H);
            scroll = Math.max(0, Math.min(scroll, lines.size() - rows));
            for (int i = 0; i < rows && i + scroll < lines.size(); i++) {
                Payloads.LeaderEntry e = lines.get(i + scroll);
                if (e == null) g.text(font, "\u22EE", x + 7, ry + i * ROW_H + 2, Theme.DIM, false);
                else drawRow(g, e, kind, x, ry + i * ROW_H, w, mouseX, mouseY);
            }
            if (lines.size() > rows) {
                int track = rows * ROW_H;
                int thumb = Math.max(8, track * rows / lines.size());
                int ty = ry + (track - thumb) * scroll / (lines.size() - rows);
                g.fill(x + w + 2, ry, x + w + 4, ry + track, Theme.TRACK);
                g.fill(x + w + 2, ty, x + w + 4, ty + thumb, Theme.THUMB);
            }
        }

        int fy = frameY + frameH - 13;
        g.fill(x, fy - 4, x + w, fy - 3, Theme.BORDER);
        String footer = data == null ? "" : "Updated " + ago(data.updatedAt());
        g.text(font, font.plainSubstrByWidth(footer, w), x, fy, Theme.DIM, false);

        super.extractRenderState(g, mouseX, mouseY, partial);
        drawOnTop(g, realMouseX, realMouseY);
    }

    private void drawTabs(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int y = tabsY();
        for (Tab t : Tab.values()) {
            int tx = tabX(t);
            int tw = tabW(t);
            boolean hover = mouseX >= tx && mouseX < tx + tw && mouseY >= y && mouseY < y + TAB_H;
            g.fill(tx, y, tx + tw, y + TAB_H, t == tab ? Theme.TAB_ON : hover ? Theme.TAB_HOVER : Theme.TAB_IDLE);
            g.text(font, t.label, tx + (tw - font.width(t.label)) / 2, y + 3, t == tab ? Theme.TAB_ON_TEXT : Theme.LABEL, false);
            if (hover) tooltip(g, t.tip, mouseX, mouseY);
        }
        if (!showsUnits()) return;
        int[] s = unitSwitch();
        String[] labels = {"Dollars", "Percent"};
        String[] tips = {"Rank by dollars made or lost", "Rank by percent return, so smaller accounts can win too"};
        for (int i = 0; i < 2; i++) {
            int sx = s[i];
            boolean on = (i == 1) == byPercent;
            boolean hover = mouseX >= sx && mouseX < sx + s[2] && mouseY >= y && mouseY < y + TAB_H;
            g.fill(sx, y, sx + s[2], y + TAB_H, on ? Theme.TAB_ON : hover ? Theme.TAB_HOVER : Theme.TAB_IDLE);
            g.text(font, labels[i], sx + (s[2] - font.width(labels[i])) / 2, y + 3, on ? Theme.TAB_ON_TEXT : Theme.LABEL, false);
            if (hover) tooltip(g, tips[i], mouseX, mouseY);
        }
    }

    private void drawRow(GuiGraphicsExtractor g, Payloads.LeaderEntry e, Leaderboard.Board kind, int x, int ry, int w,
                         int mouseX, int mouseY) {
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= ry && mouseY < ry + ROW_H;
        if (e.you()) g.fill(x, ry, x + w, ry + ROW_H, Theme.SELECTED);
        else if (hover) g.fill(x, ry, x + w, ry + ROW_H, Theme.HOVER);
        drawRank(g, font, e.rank(), x, ry);

        String you = e.you() ? " (you)" : "";
        int nameW = netRight() - 76 - (x + 22);
        String name = font.plainSubstrByWidth(e.name(), Math.max(0, nameW - font.width(you))) + you;
        g.text(font, name, x + 22, ry + 2, e.you() ? Theme.ACCENT : Theme.TEXT, false);

        BigDecimal net = parse(e.netWorth());
        BigDecimal profit = parse(e.profit());
        right(g, Money.usd(net), netRight(), ry + 2, Theme.TEXT);
        right(g, Money.signedUsd(profit), profitRight(), ry + 2, signColor(profit.signum()));
        if (e.percent().isEmpty()) {
            right(g, "-", returnRight(), ry + 2, Theme.DIM);
        } else {
            BigDecimal pct = parse(e.percent());
            right(g, Money.percent(pct.doubleValue()), returnRight(), ry + 2, signColor(pct.signum()));
        }
        if (hover && kind != Leaderboard.Board.NET_WORTH && mouseX < netRight() - 76) {
            tooltip(g, e.name() + ": " + Money.signedUsd(profit) + (e.percent().isEmpty() ? "" : " (" + Money.percent(parse(e.percent()).doubleValue()) + ")")
                    + " from trading, now worth " + Money.usd(net), mouseX, mouseY);
        }
    }

    /** A place's number at the start of a row, on gold, silver or bronze for the first three. */
    static void drawRank(GuiGraphicsExtractor g, Font font, int rank, int x, int ry) {
        boolean medal = rank <= 3;
        int[] medals = Theme.style() == Theme.Style.LIGHT ? MEDALS_ON_LIGHT : MEDALS;
        if (medal) g.fill(x + 1, ry + 1, x + 16, ry + ROW_H - 1, (MEDALS[rank - 1] & 0x00FFFFFF) | 0x40000000);
        String text = String.valueOf(rank);
        g.text(font, text, x + 9 - font.width(text) / 2, ry + 2, medal ? medals[rank - 1] : Theme.LABEL, false);
    }

    private static int signColor(int signum) {
        return signum > 0 ? Theme.GREEN : signum < 0 ? Theme.RED : Theme.LABEL;
    }

    private boolean overHeader(int rightX, String label, int hy, int mouseX, int mouseY) {
        return mouseX >= rightX - font.width(label) - 2 && mouseX < rightX + 1 && mouseY >= hy - 2 && mouseY < hy + 9;
    }

    private void tooltip(GuiGraphicsExtractor g, String text, int mouseX, int mouseY) {
        g.setTooltipForNextFrame(font.split(Component.literal(text), 220), mouseX, mouseY);
    }

    private static String plural(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private static BigDecimal parse(String s) {
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static String ago(long at) {
        long secs = Math.max(0, (System.currentTimeMillis() - at) / 1000);
        if (secs < 5) return "just now";
        if (secs < 60) return secs + " seconds ago";
        return (secs / 60) + (secs < 120 ? " minute ago" : " minutes ago");
    }

    private void right(GuiGraphicsExtractor g, String text, int rightX, int y, int color) {
        g.text(font, text, rightX - font.width(text), y, color, Theme.SHADOW);
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (frameClicked(event, doubleClick)) return true;
        int y = tabsY();
        if (my >= y && my < y + TAB_H) {
            for (Tab t : Tab.values()) {
                if (mx >= tabX(t) && mx < tabX(t) + tabW(t)) {
                    tab = t;
                    scroll = 0;
                    return true;
                }
            }
            if (showsUnits()) {
                int[] s = unitSwitch();
                if (mx >= s[0] && mx < s[0] + s[2]) {
                    byPercent = false;
                    return true;
                }
                if (mx >= s[1] && mx < s[1] + s[2]) {
                    byPercent = true;
                    return true;
                }
            }
        }
        // On Winners and Losers, the Profit and Return headers pick what to rank by.
        int hy = headerY();
        if (showsUnits() && overHeader(profitRight(), "Profit", hy, (int) mx, (int) my)) {
            byPercent = false;
            return true;
        }
        if (showsUnits() && overHeader(returnRight(), "Return", hy, (int) mx, (int) my)) {
            byPercent = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (frameScrolled(mouseX, mouseY, scrollX, scrollY)) return true;
        scroll -= (int) Math.signum(scrollY);
        return true;
    }
}
