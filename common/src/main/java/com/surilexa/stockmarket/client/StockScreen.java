package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.content.ComputerBlock;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Computer's split screen. Portfolio and Market show a list on the left and the shared order
 * ticket on the right; Bank shows cash, the emerald exchange and recent activity.
 */
public class StockScreen extends Screen {
    private enum Tab { PORTFOLIO, MARKET, BANK }

    private enum Filter { ALL, UP, DOWN, MINE }

    private static final int W = 420;
    private static final int H = 252;
    private static final int ROW_H = 12;
    private static final int LIST_W = 244;
    private static final int TICKET_W = 152;

    private static final int BG = 0xE0101418;
    private static final int BORDER = 0xFF3A4450;
    private static final int ROW_HOVER = 0x40FFFFFF;
    private static final int ROW_SELECTED = 0x6050A0FF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int DIM = 0xFF5A626C;
    private static final int GREEN = 0xFF55DD77;
    private static final int RED = 0xFFFF5566;
    private static final int GOLD = 0xFFFFCC44;
    private static final int AQUA = 0xFF66DDFF;

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d h:mm a", Locale.US).withZone(ZoneId.systemDefault());

    private static Tab tab = Tab.PORTFOLIO;
    private static Filter filter = Filter.ALL;
    private static String selected;

    /** The Computer this screen was opened from, or null when opened by an op command. */
    private final BlockPos computerPos;
    private int left;
    private int top;
    private int scroll;

    private final List<Button> tabButtons = new ArrayList<>();
    private final List<Button> filterButtons = new ArrayList<>();
    private EditBox searchBox;
    private Button searchButton;
    private EditBox amountBox;
    private Button buyButton;
    private Button sellButton;
    private Button sellAllButton;
    private EditBox emeraldBox;
    private Button depositButton;
    private Button withdrawButton;
    private Button depositAllButton;
    private Button withdrawStackButton;

    public StockScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.title"));
        this.computerPos = computerPos;
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        tabButtons.clear();
        filterButtons.clear();

        Tab[] tabs = Tab.values();
        String[] tabKeys = {"screen.stockmarket.tab.portfolio", "screen.stockmarket.tab.market", "screen.stockmarket.tab.bank"};
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            tabButtons.add(addRenderableWidget(Button.builder(Component.translatable(tabKeys[i]), b -> switchTab(t))
                    .bounds(left + 8 + i * 74, top + 20, 70, 16).build()));
        }

        int lx = left + 8;
        searchBox = addRenderableWidget(new EditBox(font, lx, top + 46, 100, 14, Component.translatable("screen.stockmarket.search")));
        searchBox.setMaxLength(10);
        searchBox.setHint(Component.translatable("screen.stockmarket.search_hint"));
        searchButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.go"), b -> search())
                .bounds(lx + 102, top + 46, 22, 14).build());
        Filter[] filters = Filter.values();
        String[] filterKeys = {"screen.stockmarket.filter.all", "screen.stockmarket.filter.up", "screen.stockmarket.filter.down", "screen.stockmarket.filter.mine"};
        for (int i = 0; i < filters.length; i++) {
            Filter f = filters[i];
            filterButtons.add(addRenderableWidget(Button.builder(Component.translatable(filterKeys[i]), b -> { filter = f; scroll = 0; })
                    .bounds(lx + 130 + i * 29, top + 46, 27, 14).build()));
        }

        int tx = left + W - 8 - TICKET_W;
        amountBox = addRenderableWidget(new EditBox(font, tx, top + 164, TICKET_W, 14, Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        amountBox.setHint(Component.translatable("screen.stockmarket.amount_hint"));
        int third = (TICKET_W - 4) / 3;
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(true, amountBox.getValue()))
                .bounds(tx, top + 182, third, 16).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(false, amountBox.getValue()))
                .bounds(tx + third + 2, top + 182, third, 16).build());
        sellAllButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell_all"), b -> trade(false, "all"))
                .bounds(tx + 2 * (third + 2), top + 182, third, 16).build());

        emeraldBox = addRenderableWidget(new EditBox(font, lx, top + 124, 156, 14, Component.translatable("screen.stockmarket.emeralds")));
        emeraldBox.setMaxLength(5);
        emeraldBox.setHint(Component.translatable("screen.stockmarket.emeralds_hint"));
        depositButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.deposit"), b -> exchange(true, emeraldBox.getValue()))
                .bounds(lx, top + 142, 77, 16).build());
        withdrawButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.withdraw"), b -> exchange(false, emeraldBox.getValue()))
                .bounds(lx + 79, top + 142, 77, 16).build());
        depositAllButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.deposit_all"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(true, -1)))
                .bounds(lx, top + 160, 77, 16).build());
        withdrawStackButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.withdraw_stack"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(false, 64)))
                .bounds(lx + 79, top + 160, 77, 16).build());

        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
        updateWidgets();
    }

    private void switchTab(Tab t) {
        tab = t;
        scroll = 0;
        updateWidgets();
    }

    private void search() {
        String symbol = searchBox.getValue().trim().toUpperCase(Locale.ROOT);
        if (symbol.isEmpty()) return;
        selected = symbol;
        if (ClientMarketData.quote(symbol) == null) {
            Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
        }
        searchBox.setValue("");
    }

    private void trade(boolean buy, String amount) {
        if (selected == null || amount == null || amount.isBlank()) return;
        Services.NETWORK.sendToServer(new Payloads.TradeRequest(selected, buy, amount.trim()));
    }

    private void exchange(boolean deposit, String raw) {
        try {
            int count = Integer.parseInt(raw.trim());
            if (count > 0) Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(deposit, count));
        } catch (NumberFormatException ignored) {
            // button is disabled for non-numbers anyway
        }
    }

    @Override
    public void tick() {
        // Like a chest: walking away from the Computer closes the screen.
        if (computerPos != null && minecraft.player != null && minecraft.player.distanceToSqr(
                computerPos.getX() + 0.5, computerPos.getY() + 0.5, computerPos.getZ() + 0.5)
                > ComputerBlock.MAX_DISTANCE * ComputerBlock.MAX_DISTANCE) {
            onClose();
            return;
        }
        updateWidgets();
    }

    private void updateWidgets() {
        for (int i = 0; i < tabButtons.size(); i++) tabButtons.get(i).active = tab.ordinal() != i;
        boolean market = tab == Tab.MARKET;
        boolean bank = tab == Tab.BANK;
        boolean ticket = !bank;

        searchBox.visible = searchButton.visible = market;
        searchButton.active = !searchBox.getValue().isBlank();
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).visible = market;
            filterButtons.get(i).active = filter.ordinal() != i;
        }

        amountBox.visible = buyButton.visible = sellButton.visible = sellAllButton.visible = ticket && selected != null;
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean canTrade = snap != null && snap.tradingAllowed() && selected != null && ClientMarketData.quote(selected) != null;
        boolean hasAmount = !amountBox.getValue().isBlank();
        boolean owns = selected != null && ClientMarketData.holding(selected) != null;
        buyButton.active = canTrade && hasAmount;
        sellButton.active = canTrade && hasAmount && owns;
        sellAllButton.active = canTrade && owns;

        Payloads.Portfolio p = ClientMarketData.portfolio();
        boolean exchange = bank && p != null && p.exchangeEnabled();
        emeraldBox.visible = depositButton.visible = withdrawButton.visible = depositAllButton.visible = withdrawStackButton.visible = exchange;
        if (exchange) {
            int typed = parseCount(emeraldBox.getValue());
            BigDecimal rate = new BigDecimal(p.dollarsPerEmerald());
            BigDecimal cash = ClientMarketData.cash();
            depositButton.active = typed > 0 && typed <= p.emeraldsInInventory();
            withdrawButton.active = typed > 0 && cash.compareTo(rate.multiply(BigDecimal.valueOf(typed))) >= 0;
            depositAllButton.active = p.emeraldsInInventory() > 0;
            withdrawStackButton.active = cash.compareTo(rate.multiply(BigDecimal.valueOf(64))) >= 0;
        }
    }

    private static int parseCount(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ----------------------------------------------------------------------------------- rows

    private List<Payloads.QuoteEntry> marketRows() {
        List<Payloads.QuoteEntry> out = new ArrayList<>();
        for (Payloads.QuoteEntry q : ClientMarketData.quotes()) {
            boolean keep = switch (filter) {
                case ALL -> true;
                case UP -> q.previousClose() > 0 && q.price() > q.previousClose();
                case DOWN -> q.previousClose() > 0 && q.price() < q.previousClose();
                case MINE -> ClientMarketData.holding(q.symbol()) != null;
            };
            if (keep) out.add(q);
        }
        return out;
    }

    private List<Payloads.Holding> holdings() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.holdings();
    }

    private int listTop() {
        return tab == Tab.MARKET ? top + 78 : top + 84;
    }

    private int visibleRows() {
        return (top + H - 22 - listTop()) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        g.fill(left - 1, top - 1, left + W + 1, top + H + 1, BORDER);
        g.fill(left, top, left + W, top + H, BG);
        g.text(font, title, left + 8, top + 7, GOLD);
        drawStatus(g);
        g.fill(left + 6, top + 40, left + W - 6, top + 41, BORDER);

        switch (tab) {
            case PORTFOLIO -> {
                drawPortfolio(g, mouseX, mouseY);
                drawTicket(g);
            }
            case MARKET -> {
                drawMarket(g, mouseX, mouseY);
                drawTicket(g);
            }
            case BANK -> drawBank(g);
        }

        String fb = ClientMarketData.feedback();
        if (!fb.isEmpty()) {
            g.text(font, font.plainSubstrByWidth(fb, W - 16), left + 8, top + H - 14, ClientMarketData.feedbackSuccess() ? GREEN : RED);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        String status;
        int color;
        if (snap == null) {
            status = Component.translatable("screen.stockmarket.waiting").getString();
            color = GRAY;
        } else if (snap.marketOpen()) {
            status = Component.translatable("screen.stockmarket.open").getString() + (snap.live() ? " \u2022 LIVE" : "");
            color = GREEN;
        } else {
            status = Component.translatable("screen.stockmarket.closed").getString();
            color = RED;
        }
        g.text(font, status, left + W - 8 - font.width(status), top + 24, color);
    }

    private void drawPortfolio(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        BigDecimal unrealized = BigDecimal.ZERO;
        for (Payloads.Holding h : holdings()) {
            Payloads.QuoteEntry q = ClientMarketData.quote(h.symbol());
            if (q != null) {
                unrealized = unrealized.add(new BigDecimal(h.shares()).multiply(BigDecimal.valueOf(q.price())).subtract(new BigDecimal(h.costBasis())));
            }
        }
        Payloads.Portfolio p = ClientMarketData.portfolio();
        BigDecimal totalProfit = unrealized.add(p == null ? BigDecimal.ZERO : new BigDecimal(p.realizedProfit())).setScale(2, RoundingMode.HALF_UP);
        stat(g, x, "Net worth", Money.usd(ClientMarketData.netWorth().setScale(2, RoundingMode.HALF_UP)), WHITE);
        stat(g, x + 84, "Cash", Money.usd(ClientMarketData.cash()), WHITE);
        stat(g, x + 164, "Total profit", Money.signedUsd(totalProfit), totalProfit.signum() >= 0 ? GREEN : RED);

        int hy = top + 72;
        g.text(font, "Stock", x + 2, hy, GRAY);
        right(g, "Shares", x + 70, hy, GRAY);
        right(g, "Avg", x + 120, hy, GRAY);
        right(g, "Value", x + 182, hy, GRAY);
        right(g, "Profit", x + LIST_W - 2, hy, GRAY);
        g.fill(x, hy + 9, x + LIST_W, hy + 10, BORDER);

        List<Payloads.Holding> rows = holdings();
        if (rows.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.empty_portfolio"), x + 2, listTop() + 2, LIST_W - 4, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.Holding h = rows.get(i + scroll);
            int ry = listTop() + i * ROW_H;
            rowBackground(g, h.symbol(), x, ry, mouseX, mouseY);
            BigDecimal shares = new BigDecimal(h.shares());
            BigDecimal basis = new BigDecimal(h.costBasis());
            Payloads.QuoteEntry q = ClientMarketData.quote(h.symbol());
            g.text(font, h.symbol(), x + 2, ry + 2, AQUA);
            right(g, Money.shares(shares), x + 70, ry + 2, WHITE);
            right(g, Money.usd(basis.divide(shares, 2, RoundingMode.HALF_UP)), x + 120, ry + 2, WHITE);
            if (q != null) {
                BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
                BigDecimal pnl = value.subtract(basis);
                right(g, Money.usd(value), x + 182, ry + 2, WHITE);
                right(g, Money.signedUsd(pnl), x + LIST_W - 2, ry + 2, pnl.signum() >= 0 ? GREEN : RED);
            }
        }
    }

    private void drawMarket(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        int hy = top + 66;
        g.text(font, "Stock", x + 8, hy, GRAY);
        right(g, "Price", x + 100, hy, GRAY);
        right(g, "Today", x + 150, hy, GRAY);
        g.text(font, "Chart", x + 160, hy, GRAY);
        g.fill(x, hy + 9, x + LIST_W, hy + 10, BORDER);

        List<Payloads.QuoteEntry> rows = marketRows();
        if (rows.isEmpty()) {
            Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
            String msg = snap != null && !snap.error().isEmpty() && ClientMarketData.quotes().isEmpty() ? snap.error()
                    : Component.translatable(ClientMarketData.quotes().isEmpty() ? "screen.stockmarket.no_prices" : "screen.stockmarket.no_matches").getString();
            g.textWithWordWrap(font, Component.literal(msg), x + 2, listTop() + 2, LIST_W - 4, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.QuoteEntry q = rows.get(i + scroll);
            int ry = listTop() + i * ROW_H;
            rowBackground(g, q.symbol(), x, ry, mouseX, mouseY);
            if (ClientMarketData.holding(q.symbol()) != null) g.fill(x + 2, ry + 4, x + 5, ry + 7, GOLD);
            g.text(font, q.symbol(), x + 8, ry + 2, AQUA);
            right(g, Money.usd(q.price()), x + 100, ry + 2, WHITE);
            double pct = q.changePercent();
            right(g, q.previousClose() > 0 ? Money.percent(pct) : "", x + 150, ry + 2, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
            spark(g, ClientMarketData.history(q.symbol()), x + 160, ry + 1, LIST_W - 164, ROW_H - 2, pct >= 0 ? GREEN : RED, false);
        }
        if (rows.size() > visibleRows()) {
            int trackH = visibleRows() * ROW_H;
            int thumbH = Math.max(10, trackH * visibleRows() / rows.size());
            int thumbY = listTop() + (trackH - thumbH) * scroll / Math.max(1, rows.size() - visibleRows());
            g.fill(x + LIST_W + 1, thumbY, x + LIST_W + 3, thumbY + thumbH, BORDER);
        }
    }

    private void drawTicket(GuiGraphicsExtractor g) {
        int x = left + W - 8 - TICKET_W;
        int y = top + 46;
        g.fill(x - 5, y - 2, x - 4, top + H - 20, BORDER);
        if (selected == null) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.pick"), x, y + 2, TICKET_W, GRAY);
            return;
        }
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, y, AQUA);
        if (q == null) {
            g.text(font, Component.translatable("screen.stockmarket.looking_up"), x, y + 12, GRAY);
            return;
        }
        right(g, Money.usd(q.price()), x + TICKET_W, y, WHITE);
        if (q.previousClose() > 0) {
            double change = q.price() - q.previousClose();
            g.text(font, String.format(Locale.US, "%+.2f (%s) today", change, Money.percent(q.changePercent())), x, y + 11, change >= 0 ? GREEN : RED);
        }
        float[] points = ClientMarketData.history(selected);
        int chartY = y + 24;
        g.fill(x, chartY, x + TICKET_W, chartY + 44, 0x20FFFFFF);
        if (points.length >= 2) {
            spark(g, points, x + 2, chartY + 3, TICKET_W - 4, 38, q.changePercent() >= 0 ? GREEN : RED, true);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.no_chart"), x + 4, chartY + 18, DIM);
        }

        Payloads.Holding h = ClientMarketData.holding(selected);
        int oy = chartY + 50;
        if (h != null) {
            BigDecimal shares = new BigDecimal(h.shares());
            BigDecimal basis = new BigDecimal(h.costBasis());
            BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnl = value.subtract(basis);
            g.text(font, "You own " + Money.shares(shares), x, oy, WHITE);
            g.text(font, "Avg " + Money.usd(basis.divide(shares, 2, RoundingMode.HALF_UP)), x, oy + 11, GRAY);
            right(g, Money.signedUsd(pnl), x + TICKET_W, oy + 11, pnl.signum() >= 0 ? GREEN : RED);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, oy, GRAY);
            g.text(font, "Cash " + Money.usd(ClientMarketData.cash()), x, oy + 11, GRAY);
        }

        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (snap != null && !snap.tradingAllowed()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.trading_closed"), x, top + 202, TICKET_W, RED);
        } else {
            String estimate = estimate(q);
            if (!estimate.isEmpty()) g.text(font, estimate, x, top + 202, GRAY);
        }
    }

    private void drawBank(GuiGraphicsExtractor g) {
        int x = left + 8;
        Payloads.Portfolio p = ClientMarketData.portfolio();
        g.text(font, "Cash balance", x, top + 48, GRAY);
        g.text(font, Money.usd(ClientMarketData.cash()), x, top + 60, WHITE);
        if (p != null) {
            BigDecimal realized = new BigDecimal(p.realizedProfit());
            g.text(font, "Realized profit ", x, top + 74, GRAY);
            g.text(font, Money.signedUsd(realized), x + font.width("Realized profit "), top + 74, realized.signum() >= 0 ? GREEN : RED);
        }
        g.fill(x, top + 88, x + 156, top + 89, BORDER);
        if (p != null && p.exchangeEnabled()) {
            g.text(font, "Emerald exchange", x, top + 94, GOLD);
            g.text(font, "1 = " + Money.usd(new BigDecimal(p.dollarsPerEmerald())) + "  \u2022  you carry " + p.emeraldsInInventory(), x, top + 108, GRAY);
            int typed = parseCount(emeraldBox.getValue());
            if (typed > 0) {
                String preview = typed + " = " + Money.usd(new BigDecimal(p.dollarsPerEmerald()).multiply(BigDecimal.valueOf(typed)));
                g.text(font, preview, x, top + 182, GRAY);
            }
        } else {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.exchange_off"), x, top + 94, 156, GRAY);
        }

        int hx = left + 176;
        int hw = W - 8 - (hx - left);
        g.fill(hx - 6, top + 46, hx - 5, top + H - 20, BORDER);
        g.text(font, "Recent activity", hx, top + 48, WHITE);
        g.text(font, "When", hx, top + 62, GRAY);
        g.text(font, "Action", hx + 74, top + 62, GRAY);
        g.text(font, "Detail", hx + 116, top + 62, GRAY);
        right(g, "Amount", hx + hw, top + 62, GRAY);
        g.fill(hx, top + 71, hx + hw, top + 72, BORDER);
        List<Payloads.Activity> history = ClientMarketData.activity();
        if (history.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.no_activity"), hx, top + 76, hw, GRAY);
            return;
        }
        int rows = (top + H - 22 - (top + 76)) / ROW_H;
        scroll = Math.max(0, Math.min(scroll, history.size() - rows));
        for (int i = 0; i < rows && i + scroll < history.size(); i++) {
            Payloads.Activity a = history.get(i + scroll);
            int ry = top + 76 + i * ROW_H;
            BigDecimal amount = new BigDecimal(a.amount());
            g.text(font, WHEN.format(Instant.ofEpochMilli(a.time())), hx, ry, GRAY);
            g.text(font, a.action(), hx + 74, ry, WHITE);
            String amountText = Money.signedUsd(amount);
            int detailW = hw - 116 - font.width(amountText) - 4;
            g.text(font, font.plainSubstrByWidth(a.detail(), detailW), hx + 116, ry, WHITE);
            right(g, amountText, hx + hw, ry, amount.signum() >= 0 ? GREEN : RED);
        }
    }

    // -------------------------------------------------------------------------------- helpers

    private void stat(GuiGraphicsExtractor g, int x, String label, String value, int color) {
        g.text(font, label, x, top + 46, GRAY);
        g.text(font, value, x, top + 57, color);
    }

    private void right(GuiGraphicsExtractor g, String text, int rightX, int y, int color) {
        g.text(font, text, rightX - font.width(text), y, color);
    }

    private void rowBackground(GuiGraphicsExtractor g, String symbol, int x, int ry, int mouseX, int mouseY) {
        if (symbol.equals(selected)) {
            g.fill(x, ry, x + LIST_W, ry + ROW_H, ROW_SELECTED);
        } else if (mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H) {
            g.fill(x, ry, x + LIST_W, ry + ROW_H, ROW_HOVER);
        }
    }

    /** Draws a line chart of {@code points} in the box. With {@code baseline}, the first point (previous close) is drawn as a dashed line. */
    private static void spark(GuiGraphicsExtractor g, float[] points, int x, int y, int w, int h, int color, boolean baseline) {
        if (points.length < 2) return;
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (float p : points) {
            min = Math.min(min, p);
            max = Math.max(max, p);
        }
        float range = Math.max(max - min, max * 0.002f);
        int n = points.length;
        if (baseline) {
            int by = y + h - 1 - Math.round((points[0] - min) / range * (h - 1));
            for (int px = x; px < x + w; px += 4) g.fill(px, by, px + 2, by + 1, DIM);
        }
        int prevX = x;
        int prevY = y + h - 1 - Math.round((points[0] - min) / range * (h - 1));
        for (int i = 1; i < n; i++) {
            int cx = x + Math.round((float) i / (n - 1) * (w - 1));
            int cy = y + h - 1 - Math.round((points[i] - min) / range * (h - 1));
            for (int px = prevX; px <= cx; px++) {
                float t = cx == prevX ? 1 : (float) (px - prevX) / (cx - prevX);
                int py = Math.round(prevY + (cy - prevY) * t);
                int lastY = px == prevX ? prevY : Math.round(prevY + (cy - prevY) * ((float) (px - 1 - prevX) / Math.max(1, cx - prevX)));
                g.fill(px, Math.min(py, lastY), px + 1, Math.max(py, lastY) + 1, color);
            }
            prevX = cx;
            prevY = cy;
        }
    }

    /** "About 3.5871 shares" or "About $500.00" for the typed amount. */
    private String estimate(Payloads.QuoteEntry q) {
        String raw = amountBox.getValue().trim().toLowerCase(Locale.ROOT).replace(",", "");
        if (raw.isEmpty() || raw.equals("all") || raw.equals("max") || q.price() <= 0) return "";
        try {
            if (raw.startsWith("$")) {
                BigDecimal dollars = new BigDecimal(raw.substring(1));
                return "About " + Money.shares(dollars.divide(BigDecimal.valueOf(q.price()), 4, RoundingMode.DOWN)) + " shares";
            }
            return "About " + Money.usd(new BigDecimal(raw).multiply(BigDecimal.valueOf(q.price())));
        } catch (NumberFormatException | ArithmeticException e) {
            return "";
        }
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (tab != Tab.BANK) {
            int x = left + 8;
            int y = listTop();
            if (event.x() >= x && event.x() < x + LIST_W && event.y() >= y && event.y() < y + visibleRows() * ROW_H) {
                int index = scroll + (int) ((event.y() - y) / ROW_H);
                List<String> symbols = tab == Tab.PORTFOLIO
                        ? holdings().stream().map(Payloads.Holding::symbol).toList()
                        : marketRows().stream().map(Payloads.QuoteEntry::symbol).toList();
                if (index >= 0 && index < symbols.size()) {
                    selected = symbols.get(index);
                    amountBox.setValue("");
                    updateWidgets();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (searchBox.isFocused() && searchBox.visible && (event.key() == 257 || event.key() == 335)) {
            search();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll -= (int) Math.signum(scrollY);
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
