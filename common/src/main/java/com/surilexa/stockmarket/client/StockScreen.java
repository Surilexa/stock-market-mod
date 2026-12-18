package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

/** Trading screen: price board on the left, order ticket and emerald bank on the right. */
public class StockScreen extends Screen {
    private static final int PANEL_W = 400;
    private static final int PANEL_H = 232;
    private static final int LIST_W = 170;
    private static final int ROW_H = 12;

    private static final int BG = 0xE0101418;
    private static final int BORDER = 0xFF3A4450;
    private static final int ROW_HOVER = 0x40FFFFFF;
    private static final int ROW_SELECTED = 0x6050A0FF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int GREEN = 0xFF55DD77;
    private static final int RED = 0xFFFF5566;
    private static final int GOLD = 0xFFFFCC44;
    private static final int AQUA = 0xFF66DDFF;

    private static String selected;

    private int left;
    private int top;
    private int scroll;
    private EditBox amountBox;
    private Button buyButton;
    private Button sellButton;
    private Button sellAllButton;
    private Button depositButton;
    private Button withdrawButton;
    private Button withdrawStackButton;

    /** The Computer this screen was opened from, or null when opened by an op command. */
    private final net.minecraft.core.BlockPos computerPos;

    public StockScreen(net.minecraft.core.BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.title"));
        this.computerPos = computerPos;
    }

    @Override
    protected void init() {
        left = (width - PANEL_W) / 2;
        top = (height - PANEL_H) / 2;
        int rx = left + LIST_W + 16;
        int rw = PANEL_W - LIST_W - 24;

        amountBox = new EditBox(font, rx, top + 118, rw, 16, Component.translatable("screen.stockmarket.amount"));
        amountBox.setMaxLength(16);
        amountBox.setHint(Component.translatable("screen.stockmarket.amount_hint"));
        addRenderableWidget(amountBox);

        int third = (rw - 8) / 3;
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(true, amountBox.getValue()))
                .bounds(rx, top + 138, third, 18).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(false, amountBox.getValue()))
                .bounds(rx + third + 4, top + 138, third, 18).build());
        sellAllButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell_all"), b -> trade(false, "all"))
                .bounds(rx + 2 * (third + 4), top + 138, third, 18).build());

        depositButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.deposit_all"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(true, -1)))
                .bounds(rx, top + 186, third, 18).build());
        withdrawButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.withdraw_one"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(false, 1)))
                .bounds(rx + third + 4, top + 186, third, 18).build());
        withdrawStackButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.withdraw_stack"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(false, 64)))
                .bounds(rx + 2 * (third + 4), top + 186, third, 18).build());

        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
        updateButtons();
    }

    private void trade(boolean buy, String amount) {
        if (selected == null || amount == null || amount.isBlank()) return;
        Services.NETWORK.sendToServer(new Payloads.TradeRequest(selected, buy, amount.trim()));
    }

    @Override
    public void tick() {
        // Like a chest: walking away from the Computer closes the screen.
        if (computerPos != null && minecraft.player != null && minecraft.player.distanceToSqr(
                computerPos.getX() + 0.5, computerPos.getY() + 0.5, computerPos.getZ() + 0.5)
                > com.surilexa.stockmarket.content.ComputerBlock.MAX_DISTANCE * com.surilexa.stockmarket.content.ComputerBlock.MAX_DISTANCE) {
            onClose();
            return;
        }
        updateButtons();
    }

    private void updateButtons() {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean canTrade = snap != null && snap.tradingAllowed() && selected != null && ClientMarketData.quote(selected) != null;
        boolean hasAmount = amountBox != null && !amountBox.getValue().isBlank();
        boolean owns = selected != null && ClientMarketData.holding(selected) != null;
        buyButton.active = canTrade && hasAmount;
        sellButton.active = canTrade && hasAmount && owns;
        sellAllButton.active = canTrade && owns;
        Payloads.Portfolio p = ClientMarketData.portfolio();
        boolean bank = p != null && p.exchangeEnabled();
        depositButton.visible = withdrawButton.visible = withdrawStackButton.visible = bank;
        depositButton.active = bank && p.emeraldsInInventory() > 0;
        BigDecimal rate = bank ? new BigDecimal(p.dollarsPerEmerald()) : BigDecimal.ONE;
        withdrawButton.active = bank && ClientMarketData.cash().compareTo(rate) >= 0;
        withdrawStackButton.active = bank && ClientMarketData.cash().compareTo(rate.multiply(BigDecimal.valueOf(64))) >= 0;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        g.fill(left - 1, top - 1, left + PANEL_W + 1, top + PANEL_H + 1, BORDER);
        g.fill(left, top, left + PANEL_W, top + PANEL_H, BG);
        drawHeader(g);
        drawList(g, mouseX, mouseY);
        drawTicket(g);
        drawBank(g);
        String fb = ClientMarketData.feedback();
        if (!fb.isEmpty()) {
            g.textWithWordWrap(font, Component.literal(fb), left + 8, top + PANEL_H - 20, PANEL_W - 16,
                    ClientMarketData.feedbackSuccess() ? GREEN : RED);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
    }

    private void drawHeader(GuiGraphicsExtractor g) {
        g.text(font, title, left + 8, top + 7, GOLD);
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
        g.text(font, status, left + PANEL_W - 8 - font.width(status), top + 7, color);
        String money = "Cash " + Money.usd(ClientMarketData.cash()) + "   Net worth "
                + Money.usd(ClientMarketData.netWorth().setScale(2, RoundingMode.HALF_UP));
        g.text(font, money, left + 8, top + 20, WHITE);
        g.fill(left + 6, top + 32, left + PANEL_W - 6, top + 33, BORDER);
    }

    private int listTop() {
        return top + 38;
    }

    private int visibleRows() {
        return (PANEL_H - 38 - 28) / ROW_H;
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        List<Payloads.QuoteEntry> quotes = ClientMarketData.quotes();
        int x = left + 6;
        int y = listTop();
        if (quotes.isEmpty()) {
            Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
            String msg = snap != null && !snap.error().isEmpty() ? snap.error()
                    : Component.translatable("screen.stockmarket.no_prices").getString();
            g.textWithWordWrap(font, Component.literal(msg), x + 2, y + 2, LIST_W - 4, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, quotes.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < quotes.size(); i++) {
            Payloads.QuoteEntry q = quotes.get(i + scroll);
            int ry = y + i * ROW_H;
            boolean hover = mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H;
            if (q.symbol().equals(selected)) g.fill(x, ry, x + LIST_W, ry + ROW_H, ROW_SELECTED);
            else if (hover) g.fill(x, ry, x + LIST_W, ry + ROW_H, ROW_HOVER);
            boolean owned = ClientMarketData.holding(q.symbol()) != null;
            g.text(font, (owned ? "\u25CF " : "  ") + q.symbol(), x + 2, ry + 2, owned ? GOLD : AQUA);
            String price = Money.usd(q.price());
            g.text(font, price, x + 100 - font.width(price), ry + 2, WHITE);
            double pct = q.changePercent();
            String change = q.previousClose() > 0 ? Money.percent(pct) : "";
            g.text(font, change, x + LIST_W - 2 - font.width(change), ry + 2, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
        }
        if (quotes.size() > visibleRows()) {
            int trackH = visibleRows() * ROW_H;
            int thumbH = Math.max(10, trackH * visibleRows() / quotes.size());
            int thumbY = y + (trackH - thumbH) * scroll / Math.max(1, quotes.size() - visibleRows());
            g.fill(x + LIST_W + 1, thumbY, x + LIST_W + 3, thumbY + thumbH, BORDER);
        }
    }

    private void drawTicket(GuiGraphicsExtractor g) {
        int x = left + LIST_W + 16;
        int y = top + 40;
        if (selected == null) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.pick"), x, y, PANEL_W - LIST_W - 24, GRAY);
            return;
        }
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, y, AQUA);
        if (q != null) {
            String price = Money.usd(q.price());
            g.text(font, price, x + 50, y, WHITE);
            if (q.previousClose() > 0) {
                double change = q.price() - q.previousClose();
                String c = String.format(Locale.US, "%+.2f (%s)", change, Money.percent(q.changePercent()));
                g.text(font, c, x + 56 + font.width(price), y, change >= 0 ? GREEN : RED);
                g.text(font, "Prev close " + Money.usd(q.previousClose()), x, y + 12, GRAY);
            }
        }
        Payloads.Holding h = ClientMarketData.holding(selected);
        if (h != null) {
            BigDecimal shares = new BigDecimal(h.shares());
            BigDecimal basis = new BigDecimal(h.costBasis());
            g.text(font, "You own " + Money.shares(shares) + " shares", x, y + 30, WHITE);
            g.text(font, "Avg cost " + Money.usd(basis.divide(shares, 2, RoundingMode.HALF_UP)), x, y + 42, GRAY);
            if (q != null) {
                BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
                BigDecimal pnl = value.subtract(basis);
                g.text(font, "Value " + Money.usd(value), x, y + 54, WHITE);
                g.text(font, Money.signedUsd(pnl), x + 100, y + 54, pnl.signum() >= 0 ? GREEN : RED);
            }
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, y + 30, GRAY);
        }
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (snap != null && !snap.tradingAllowed()) {
            g.text(font, Component.translatable("screen.stockmarket.trading_closed"), x, y + 68, RED);
        }
    }

    private void drawBank(GuiGraphicsExtractor g) {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        if (p == null || !p.exchangeEnabled()) return;
        int x = left + LIST_W + 16;
        int y = top + 164;
        g.fill(x, y - 4, left + PANEL_W - 8, y - 3, BORDER);
        g.text(font, "Emerald bank  1 = " + Money.usd(new BigDecimal(p.dollarsPerEmerald())), x, y, GOLD);
        g.text(font, "You carry " + p.emeraldsInInventory() + " emeralds", x, y + 11, GRAY);
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int x = left + 6;
        int y = listTop();
        List<Payloads.QuoteEntry> quotes = ClientMarketData.quotes();
        if (event.x() >= x && event.x() < x + LIST_W && event.y() >= y && event.y() < y + visibleRows() * ROW_H) {
            int index = scroll + (int) ((event.y() - y) / ROW_H);
            if (index >= 0 && index < quotes.size()) {
                selected = quotes.get(index).symbol();
                updateButtons();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= left && mouseX < left + LIST_W + 10) {
            scroll -= (int) Math.signum(scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
