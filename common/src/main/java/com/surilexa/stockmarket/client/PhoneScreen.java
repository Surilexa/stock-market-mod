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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Phone's simple market: one column, one page at a time. A list of stocks, and a page per
 * stock with Buy and Sell. No bank, history or charts; those are on the Computer.
 */
public class PhoneScreen extends Screen {
    private static final int W = 180;
    private static final int H = 250;
    private static final int ROW_H = 14;

    private static final int BODY = 0xFF1A1D22;
    private static final int SCREEN = 0xFF0E1013;
    private static final int EDGE = 0xFF3A4450;
    private static final int HOVER = 0x30FFFFFF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int GREEN = 0xFF55DD77;
    private static final int RED = 0xFFFF5566;
    private static final int ACCENT = 0xFF66AAFF;

    private static boolean onlyOwned;
    private String selected;
    private int scroll;
    private int left;
    private int top;

    private Button allButton;
    private Button mineButton;
    private Button backButton;
    private Button buyButton;
    private Button sellButton;
    private EditBox amountBox;

    public PhoneScreen() {
        super(Component.translatable("screen.stockmarket.phone"));
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        int x = left + 12;
        int inner = W - 24;

        allButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.all"), b -> onlyOwned = false)
                .bounds(x, top + 34, inner / 2 - 2, 16).build());
        mineButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.my_stocks"), b -> onlyOwned = true)
                .bounds(x + inner / 2 + 2, top + 34, inner / 2 - 2, 16).build());

        backButton = addRenderableWidget(Button.builder(Component.literal("< ").append(Component.translatable("screen.stockmarket.back")),
                b -> select(null)).bounds(x, top + 18, 50, 14).build());
        amountBox = addRenderableWidget(new EditBox(font, x, top + 130, inner, 16, Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        amountBox.setHint(Component.translatable("screen.stockmarket.amount_hint"));
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(true))
                .bounds(x, top + 152, inner / 2 - 2, 18).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(false))
                .bounds(x + inner / 2 + 2, top + 152, inner / 2 - 2, 18).build());

        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
        select(selected);
    }

    private void select(String symbol) {
        selected = symbol;
        boolean detail = symbol != null;
        allButton.visible = mineButton.visible = !detail;
        backButton.visible = amountBox.visible = buyButton.visible = sellButton.visible = detail;
        if (detail) {
            amountBox.setValue("");
            setFocused(amountBox);
        }
        updateButtons();
    }

    private void trade(boolean buy) {
        String amount = amountBox.getValue().trim();
        if (selected == null || amount.isEmpty()) return;
        Services.NETWORK.sendToServer(new Payloads.TradeRequest(selected, buy, amount));
    }

    @Override
    public void tick() {
        updateButtons();
    }

    private void updateButtons() {
        allButton.active = onlyOwned;
        mineButton.active = !onlyOwned;
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean canTrade = snap != null && snap.tradingAllowed() && selected != null && ClientMarketData.quote(selected) != null;
        boolean hasAmount = !amountBox.getValue().isBlank();
        buyButton.active = canTrade && hasAmount;
        sellButton.active = canTrade && hasAmount && ClientMarketData.holding(selected) != null;
    }

    private List<Payloads.QuoteEntry> rows() {
        if (!onlyOwned) return ClientMarketData.quotes();
        List<Payloads.QuoteEntry> owned = new ArrayList<>();
        for (Payloads.QuoteEntry q : ClientMarketData.quotes()) {
            if (ClientMarketData.holding(q.symbol()) != null) owned.add(q);
        }
        return owned;
    }

    private int listTop() {
        return top + 56;
    }

    private int visibleRows() {
        return (H - 56 - 30) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        // Phone body and screen
        g.fill(left - 2, top - 2, left + W + 2, top + H + 2, EDGE);
        g.fill(left, top, left + W, top + H, BODY);
        g.fill(left + 6, top + 6, left + W - 6, top + H - 6, SCREEN);
        g.fill(left + W / 2 - 14, top + 9, left + W / 2 + 14, top + 11, EDGE);

        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        String status = snap == null ? Component.translatable("screen.stockmarket.waiting").getString()
                : Component.translatable(snap.marketOpen() ? "screen.stockmarket.open" : "screen.stockmarket.closed").getString();
        int statusColor = snap == null ? GRAY : snap.marketOpen() ? GREEN : RED;
        g.text(font, status, left + W - 12 - font.width(status), top + 20, statusColor);

        if (selected == null) {
            drawList(g, mouseX, mouseY);
        } else {
            drawStock(g);
        }

        g.fill(left + 10, top + H - 26, left + W - 10, top + H - 25, EDGE);
        String fb = ClientMarketData.feedback();
        if (!fb.isEmpty()) {
            g.text(font, font.plainSubstrByWidth(fb, W - 24), left + 12, top + H - 20, ClientMarketData.feedbackSuccess() ? GREEN : RED);
        } else {
            g.text(font, "Cash " + Money.usd(ClientMarketData.cash()), left + 12, top + H - 20, GRAY);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.text(font, Component.translatable("screen.stockmarket.stocks"), left + 12, top + 20, WHITE);
        List<Payloads.QuoteEntry> rows = rows();
        int x = left + 10;
        int y = listTop();
        int w = W - 20;
        if (rows.isEmpty()) {
            Component msg = onlyOwned ? Component.translatable("screen.stockmarket.none_owned")
                    : Component.translatable("screen.stockmarket.no_prices");
            g.textWithWordWrap(font, msg, x + 2, y + 2, w - 4, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.QuoteEntry q = rows.get(i + scroll);
            int ry = y + i * ROW_H;
            if (mouseX >= x && mouseX < x + w && mouseY >= ry && mouseY < ry + ROW_H) g.fill(x, ry, x + w, ry + ROW_H, HOVER);
            boolean owned = ClientMarketData.holding(q.symbol()) != null;
            if (owned) g.fill(x + 2, ry + 5, x + 5, ry + 8, ACCENT);
            g.text(font, q.symbol(), x + 8, ry + 3, WHITE);
            String price = Money.usd(q.price());
            g.text(font, price, x + 108 - font.width(price), ry + 3, WHITE);
            double pct = q.changePercent();
            String change = q.previousClose() > 0 ? Money.percent(pct) : "";
            g.text(font, change, x + w - 2 - font.width(change), ry + 3, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
        }
    }

    private void drawStock(GuiGraphicsExtractor g) {
        int x = left + 12;
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, top + 40, WHITE);
        if (q != null) {
            g.text(font, Money.usd(q.price()), x, top + 54, WHITE);
            if (q.previousClose() > 0) {
                double change = q.price() - q.previousClose();
                g.text(font, String.format(Locale.US, "%+.2f (%s) today", change, Money.percent(q.changePercent())),
                        x, top + 66, change >= 0 ? GREEN : RED);
            }
        }
        g.fill(left + 10, top + 80, left + W - 10, top + 81, EDGE);
        Payloads.Holding h = ClientMarketData.holding(selected);
        if (h != null) {
            BigDecimal shares = new BigDecimal(h.shares());
            g.text(font, "You own " + Money.shares(shares) + " shares", x, top + 88, WHITE);
            if (q != null) {
                BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
                BigDecimal pnl = value.subtract(new BigDecimal(h.costBasis()));
                g.text(font, Money.usd(value) + " ", x, top + 100, GRAY);
                g.text(font, Money.signedUsd(pnl), x + font.width(Money.usd(value) + " "), top + 100, pnl.signum() >= 0 ? GREEN : RED);
            }
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, top + 88, GRAY);
        }
        g.text(font, "Cash " + Money.usd(ClientMarketData.cash()), x, top + 114, GRAY);
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (snap != null && !snap.tradingAllowed()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.trading_closed"), x, top + 176, W - 24, RED);
        } else if (q != null) {
            String estimate = estimate(q);
            if (!estimate.isEmpty()) g.text(font, estimate, x, top + 176, GRAY);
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
        if (selected == null) {
            int x = left + 10;
            int y = listTop();
            List<Payloads.QuoteEntry> rows = rows();
            if (event.x() >= x && event.x() < x + W - 20 && event.y() >= y && event.y() < y + visibleRows() * ROW_H) {
                int index = scroll + (int) ((event.y() - y) / ROW_H);
                if (index >= 0 && index < rows.size()) {
                    select(rows.get(index).symbol());
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (selected == null) {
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
