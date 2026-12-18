package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.content.ComputerBlock;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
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
public class StockScreen extends Screen implements ClientMarketData.SearchResultsListener {
    private enum Tab { PORTFOLIO, MARKET, NEWS, BANK }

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
    private static final MarketView view = new MarketView();
    private static boolean newsForSelected;
    private static String selected;
    private static int ticketRange;

    private final FloatingWindow.Stack windows = new FloatingWindow.Stack();
    private boolean searching;
    private int chartX;
    private int chartY;
    private int chartW;
    private int chartH;
    private int tabsX;
    private int tabsY;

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
    private Button modeButton;
    private Button listsButton;
    private Button marketNewsButton;
    private Button stockNewsButton;
    private int newsScroll;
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
        String[] tabKeys = {"screen.stockmarket.tab.portfolio", "screen.stockmarket.tab.market", "screen.stockmarket.tab.news", "screen.stockmarket.tab.bank"};
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            tabButtons.add(addRenderableWidget(Button.builder(Component.translatable(tabKeys[i]), b -> switchTab(t))
                    .bounds(left + 8 + i * 74, top + 20, 70, 16).build()));
        }

        int lx = left + 8;
        searchBox = addRenderableWidget(new EditBox(font, lx, top + 46, 102, 14, Component.translatable("screen.stockmarket.search")));
        searchBox.setMaxLength(100);
        searchBox.setHint(Component.translatable("screen.stockmarket.search_hint"));
        searchButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.go"), b -> search())
                .bounds(lx + 104, top + 46, 20, 14).build());
        // Filter buttons: All, gaining, falling, mine, then the saved lists.
        MarketView.Filter[] filters = {MarketView.Filter.ALL, MarketView.Filter.UP, MarketView.Filter.DOWN, MarketView.Filter.MINE};
        String[] filterLabels = {"All", "\u25B2", "\u25BC", "Mine"};
        String[] filterTips = {"screen.stockmarket.filter.all.tip", "screen.stockmarket.filter.up.tip",
                "screen.stockmarket.filter.down.tip", "screen.stockmarket.filter.mine.tip"};
        int[] filterWidths = {22, 18, 18, 28};
        int fx = lx + 127;
        for (int i = 0; i < filters.length; i++) {
            MarketView.Filter f = filters[i];
            filterButtons.add(addRenderableWidget(Button.builder(Component.literal(filterLabels[i]), b -> { view.filter = f; scroll = 0; })
                    .tooltip(Tooltip.create(Component.translatable(filterTips[i])))
                    .bounds(fx, top + 46, filterWidths[i], 14).build()));
            fx += filterWidths[i] + 2;
        }
        listsButton = addRenderableWidget(Button.builder(Component.literal("\u2605"), b -> openLists())
                .tooltip(Tooltip.create(Component.translatable("screen.stockmarket.filter.lists.tip")))
                .bounds(fx, top + 46, 20, 14).build());
        marketNewsButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.news.market"), b -> { newsForSelected = false; newsScroll = 0; })
                .bounds(left + 176, top + 46, 70, 14).build());
        stockNewsButton = addRenderableWidget(Button.builder(Component.literal(""), b -> { newsForSelected = true; newsScroll = 0; })
                .bounds(left + 248, top + 46, 70, 14).build());

        int tx = left + W - 8 - TICKET_W;
        modeButton = addRenderableWidget(Button.builder(Component.literal(""), b -> {
            ClientMarketData.dollarMode = !ClientMarketData.dollarMode;
            updateWidgets();
        }).bounds(tx, top + 180, 38, 14).build());
        amountBox = addRenderableWidget(new EditBox(font, tx + 40, top + 180, TICKET_W - 40, 14, Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        int third = (TICKET_W - 4) / 3;
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(true, amountBox.getValue()))
                .bounds(tx, top + 197, third, 16).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(false, amountBox.getValue()))
                .bounds(tx + third + 2, top + 197, third, 16).build());
        sellAllButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell_all"), b -> trade(false, "all"))
                .bounds(tx + 2 * (third + 2), top + 197, third, 16).build());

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
        // Search results and the lists picker belong to the Market tab; charts stay open.
        if (t != Tab.MARKET) windows.all().forEach(w -> { if (w instanceof SearchWindow || w instanceof ListsWindow) w.close(); });
        updateWidgets();
    }

    /** Sends the typed names or tickers to the server; results come back in {@link #onSearchResults}. */
    private void search() {
        String query = searchBox.getValue().trim();
        if (query.isEmpty()) return;
        searching = true;
        Services.NETWORK.sendToServer(new Payloads.SearchRequest(query));
    }

    @Override
    public void onSearchResults(Payloads.SearchResults results) {
        searching = false;
        boolean any = results.groups().stream().anyMatch(g -> !g.matches().isEmpty());
        if (!any) {
            ClientMarketData.onFeedback(new Payloads.TradeFeedback(false, "No stocks match \"" + results.query() + "\""));
            return;
        }
        // One company typed and an exact hit (its ticker, name or nickname): open it right away.
        if (results.groups().size() == 1 && results.groups().get(0).matches().get(0).exact()) {
            pick(results.groups().get(0).matches().get(0).symbol());
            searchBox.setValue("");
            return;
        }
        windows.all().removeIf(w -> w instanceof SearchWindow);
        windows.open(new SearchWindow(results, this::pick, this::saveList, left + 8, top + 62));
        searchBox.setValue("");
    }

    /** Opens a stock in the ticket, asking the server for its price if it isn't on the board yet. */
    private void pick(String symbol) {
        selected = symbol;
        amountBox.setValue("");
        if (ClientMarketData.quote(symbol) == null) {
            Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
        }
        updateWidgets();
    }

    private void openChartWindow() {
        if (selected == null) return;
        for (FloatingWindow w : windows.all()) {
            if (w instanceof ChartWindow c && c.symbol.equals(selected)) {
                windows.bringToFront(w);
                return;
            }
        }
        int w = Math.min(380, width - 20);
        int h = Math.min(230, height - 20);
        int offset = (int) windows.all().stream().filter(c -> c instanceof ChartWindow).count() * 12;
        windows.open(new ChartWindow(selected, ticketRange, (width - w) / 2 + offset, (height - h) / 2 + offset, w, h));
    }

    private void trade(boolean buy, String amount) {
        if (selected == null || amount == null || amount.isBlank()) return;
        String sent = amount.equals("all") ? "all" : MarketView.amount(amount, ClientMarketData.dollarMode);
        Services.NETWORK.sendToServer(new Payloads.TradeRequest(selected, buy, sent));
    }

    private void openLists() {
        windows.all().removeIf(w -> w instanceof ListsWindow);
        windows.open(new ListsWindow(name -> {
            view.showList(name);
            scroll = 0;
        }, () -> view.filter == MarketView.Filter.LIST ? view.listName : null, left + 120, top + 62));
    }

    /** Saves the best match for each company in a search as a list, and shows it. */
    private void saveList(Payloads.SearchResults results) {
        java.util.List<String> symbols = new ArrayList<>();
        for (Payloads.SearchGroup g : results.groups()) {
            if (!g.matches().isEmpty()) symbols.add(g.matches().get(0).symbol());
        }
        if (symbols.isEmpty()) return;
        SavedLists.StockList list = SavedLists.put(results.query(), symbols);
        view.showList(list.name());
        tab = Tab.MARKET;
        scroll = 0;
        ClientMarketData.onFeedback(new Payloads.TradeFeedback(true, "Saved list \"" + list.name() + "\" (" + symbols.size() + " stocks). Open it again with the \u2605 button."));
        updateWidgets();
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
        boolean ticket = tab == Tab.PORTFOLIO || market;

        searchBox.visible = searchButton.visible = listsButton.visible = market;
        searchButton.active = !searchBox.getValue().isBlank();
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).visible = market;
            filterButtons.get(i).active = view.filter.ordinal() != i;
        }
        boolean news = tab == Tab.NEWS;
        marketNewsButton.visible = stockNewsButton.visible = news;
        marketNewsButton.active = newsForSelected;
        stockNewsButton.active = !newsForSelected && selected != null;
        stockNewsButton.setMessage(Component.literal(selected == null ? "Stock news" : selected + " news"));
        if (newsForSelected && selected == null) newsForSelected = false;

        boolean dollars = ClientMarketData.dollarMode;
        modeButton.setMessage(Component.literal(dollars ? "In $" : "Shares"));
        amountBox.setHint(Component.literal(dollars ? "Dollars, e.g. 250" : "Shares, e.g. 2.5"));
        modeButton.visible = amountBox.visible = buyButton.visible = sellButton.visible = sellAllButton.visible = ticket && selected != null;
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
        return view.rows();
    }

    private List<Payloads.Holding> holdings() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.holdings();
    }

    private int listTop() {
        return tab == Tab.MARKET ? top + 78 : top + 88;
    }

    private int visibleRows() {
        return (top + H - 22 - listTop()) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        // Things under a floating window don't react to the mouse.
        boolean covered = windows.isOver(realMouseX, realMouseY);
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        g.fill(left - 1, top - 1, left + W + 1, top + H + 1, BORDER);
        g.fill(left, top, left + W, top + H, BG);
        g.text(font, title, left + 8, top + 7, GOLD);
        drawStatus(g);
        g.fill(left + 6, top + 40, left + W - 6, top + 41, BORDER);

        switch (tab) {
            case PORTFOLIO -> {
                drawPortfolio(g, mouseX, mouseY);
                drawTicket(g, mouseX, mouseY);
            }
            case MARKET -> {
                drawMarket(g, mouseX, mouseY);
                drawTicket(g, mouseX, mouseY);
            }
            case NEWS -> drawNews(g, mouseX, mouseY);
            case BANK -> drawBank(g);
        }

        String fb = ClientMarketData.feedback();
        if (!fb.isEmpty()) {
            g.text(font, font.plainSubstrByWidth(fb, W - 16), left + 8, top + H - 14, ClientMarketData.feedbackSuccess() ? GREEN : RED);
        }
        if (searching && tab == Tab.MARKET) {
            g.text(font, Component.translatable("screen.stockmarket.searching"), left + 8, top + H - 14, GRAY);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
        windows.draw(g, font, realMouseX, realMouseY, width, height);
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
        // How the player's stocks did: today, and since they were bought.
        MarketView.Totals totals = MarketView.totals();
        stat(g, x, "Net worth", Money.usd(ClientMarketData.netWorth().setScale(2, RoundingMode.HALF_UP)), WHITE);
        stat(g, x + 62, "Cash", Money.usd(ClientMarketData.cash()), WHITE);
        stat(g, x + 124, "Today", Money.signedUsd(totals.today()), totals.today().signum() >= 0 ? GREEN : RED);
        stat(g, x + 184, "Stocks gain", Money.signedUsd(totals.gain()), totals.gain().signum() >= 0 ? GREEN : RED);
        if (!holdings().isEmpty()) {
            g.text(font, ChartView.arrow(totals.todayPercent()) + " " + Money.percent(totals.todayPercent()), x + 124, top + 66, DIM, false);
            g.text(font, ChartView.arrow(totals.gainPercent()) + " " + Money.percent(totals.gainPercent()), x + 184, top + 66, DIM, false);
        }

        int hy = top + 76;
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
            if (mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H) {
                BigDecimal[] gain = MarketView.gain(h);
                g.setTooltipForNextFrame(font, Component.literal("Your gain " + Money.signedUsd(gain[0]) + " (" + gain[1].toPlainString() + "%)"), mouseX, mouseY);
            }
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
        // Click a column title to sort by it.
        g.text(font, "Stock" + view.mark(MarketView.Sort.SYMBOL), x + 8, hy, headerColor(MarketView.Sort.SYMBOL, x, x + 56, hy, mouseX, mouseY));
        right(g, "Price" + view.mark(MarketView.Sort.PRICE), x + 100, hy, headerColor(MarketView.Sort.PRICE, x + 56, x + 101, hy, mouseX, mouseY));
        right(g, "Today" + view.mark(MarketView.Sort.CHANGE), x + 150, hy, headerColor(MarketView.Sort.CHANGE, x + 101, x + 151, hy, mouseX, mouseY));
        if (view.filter == MarketView.Filter.LIST && view.listName != null) {
            g.text(font, ellipsize("\u2605 " + view.listName, LIST_W - 162), x + 160, hy, GOLD);
        } else {
            g.text(font, "Chart", x + 160, hy, GRAY);
        }
        g.fill(x, hy + 9, x + LIST_W, hy + 10, BORDER);

        List<Payloads.QuoteEntry> rows = marketRows();
        if (rows.isEmpty()) {
            Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
            String msg = snap != null && !snap.error().isEmpty() && ClientMarketData.quotes().isEmpty() ? snap.error()
                    : view.filter == MarketView.Filter.LIST ? "Loading the stocks in this list..."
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
            right(g, q.previousClose() > 0 ? ChartView.arrow(pct) + " " + Money.percent(pct) : "", x + 150, ry + 2, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
            if (!q.name().isEmpty() && mouseX >= x && mouseX < x + 60 && mouseY >= ry && mouseY < ry + ROW_H) {
                g.setTooltipForNextFrame(font, Component.literal(q.name()), mouseX, mouseY);
            }
            spark(g, ClientMarketData.history(q.symbol()), x + 160, ry + 1, LIST_W - 164, ROW_H - 2, pct >= 0 ? GREEN : RED, false);
        }
        if (rows.size() > visibleRows()) {
            int trackH = visibleRows() * ROW_H;
            int thumbH = Math.max(10, trackH * visibleRows() / rows.size());
            int thumbY = listTop() + (trackH - thumbH) * scroll / Math.max(1, rows.size() - visibleRows());
            g.fill(x + LIST_W + 1, thumbY, x + LIST_W + 3, thumbY + thumbH, BORDER);
        }
    }

    private void drawTicket(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + W - 8 - TICKET_W;
        int y = top + 46;
        chartW = 0;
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
        if (!q.name().isEmpty()) {
            g.text(font, font.plainSubstrByWidth(q.name(), TICKET_W), x, y + 10, GRAY);
        }

        // Change over the chart's range, with an arrow, so up and down read at a glance.
        ChartView.Series series = ChartView.series(selected, ticketRange);
        double change;
        double pct;
        if (ticketRange == 0 && q.previousClose() > 0) {
            change = q.change();
            pct = q.changePercent();
        } else {
            change = series.drawable() ? series.change() : 0;
            pct = series.drawable() ? series.changePercent() : 0;
        }
        g.text(font, ChartView.arrow(change) + " " + String.format(Locale.US, "%+.2f (%s)", change, Money.percent(pct)),
                x, y + 21, change >= 0 ? GREEN : RED);

        tabsX = x;
        tabsY = y + 32;
        ChartView.drawTabs(g, font, tabsX, tabsY, ticketRange, mouseX, mouseY);
        String hint = "\u2922 enlarge";
        g.text(font, hint, x + TICKET_W - font.width(hint), tabsY + 2, DIM, false);

        chartX = x;
        chartY = y + 45;
        chartW = TICKET_W;
        chartH = 44;
        boolean overChart = mouseX >= chartX && mouseX < chartX + chartW && mouseY >= chartY && mouseY < chartY + chartH;
        g.fill(chartX, chartY, chartX + chartW, chartY + chartH, overChart ? 0x30FFFFFF : 0x20FFFFFF);
        if (series.drawable()) {
            ChartView.draw(g, font, chartX + 1, chartY + 1, chartW - 2, chartH - 2, series, mouseX, mouseY, false);
        } else {
            String msg = ClientMarketData.chart(selected, ticketRange) == null && ticketRange != 0
                    ? "Loading..." : Component.translatable("screen.stockmarket.no_chart").getString();
            g.text(font, msg, chartX + 4, chartY + 18, DIM);
        }

        // Today's numbers.
        int sy = chartY + chartH + 3;
        int half = TICKET_W / 2;
        smallStat(g, x, sy, "Open", q.open());
        smallStat(g, x + half, sy, "High", q.high());
        smallStat(g, x, sy + 10, "Low", q.low());
        smallStat(g, x + half, sy + 10, "Prev", q.previousClose());

        Payloads.Holding h = ClientMarketData.holding(selected);
        int oy = sy + 23;
        if (h != null) {
            BigDecimal shares = new BigDecimal(h.shares());
            BigDecimal basis = new BigDecimal(h.costBasis());
            BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnl = value.subtract(basis);
            g.text(font, "You own " + Money.shares(shares) + " @ " + Money.usd(basis.divide(shares, 2, RoundingMode.HALF_UP)), x, oy, WHITE);
            g.text(font, "Value " + Money.usd(value), x, oy + 10, GRAY);
            BigDecimal gainPct = basis.signum() > 0 ? pnl.multiply(BigDecimal.valueOf(100)).divide(basis, 1, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            right(g, Money.signedUsd(pnl) + " (" + (gainPct.signum() >= 0 ? "+" : "") + gainPct.toPlainString() + "%)", x + TICKET_W, oy + 10, pnl.signum() >= 0 ? GREEN : RED);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, oy, GRAY);
            g.text(font, "Cash " + Money.usd(ClientMarketData.cash()), x, oy + 10, GRAY);
        }

        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (snap != null && !snap.tradingAllowed()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.trading_closed"), x, top + 216, TICKET_W, RED);
        } else {
            String estimate = MarketView.estimate(q, amountBox.getValue(), ClientMarketData.dollarMode);
            if (!estimate.isEmpty()) g.text(font, estimate, x, top + 216, GRAY);
        }
    }

    private void smallStat(GuiGraphicsExtractor g, int x, int y, String label, double value) {
        g.text(font, label, x, y, DIM, false);
        g.text(font, value > 0 ? Money.usd(value) : "-", x + 26, y, GRAY, false);
    }

    // ------------------------------------------------------------------------------------- news

    private static final int MOVER_H = 11;
    private static final int NEWS_H = 22;
    private final List<String> moverRows = new ArrayList<>();
    private List<Payloads.NewsItem> shownNews = List.of();

    private int newsListTop() {
        return top + 64;
    }

    private int newsRows() {
        return (top + H - 20 - newsListTop()) / NEWS_H;
    }

    private void drawNews(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        int colW = 156;
        Payloads.NewsData market = ClientMarketData.news("");
        Payloads.NewsData data = newsForSelected && selected != null ? ClientMarketData.news(selected) : market;

        // Left: today's biggest movers.
        moverRows.clear();
        g.text(font, "Top movers today", x, top + 48, WHITE);
        int y = top + 60;
        if (market == null) {
            g.text(font, "Loading...", x, y, DIM);
        } else {
            y = drawMovers(g, "Gainers", market.gainers(), x, y, colW, GREEN, mouseX, mouseY);
            y = drawMovers(g, "Losers", market.losers(), x, y + 3, colW, RED, mouseX, mouseY);
            if (!market.moversNote().isEmpty()) g.text(font, font.plainSubstrByWidth(market.moversNote(), colW), x, top + H - 30, DIM, false);
        }
        g.fill(left + 170, top + 44, left + 171, top + H - 20, BORDER);

        // Right: headlines.
        int nx = left + 176;
        int nw = W - 8 - (nx - left);
        shownNews = data == null ? List.of() : data.items();
        if (data == null) {
            g.text(font, "Loading headlines...", nx, newsListTop() + 4, DIM);
            return;
        }
        if (shownNews.isEmpty()) {
            String msg = !data.error().isEmpty() ? data.error() : "No headlines right now.";
            g.textWithWordWrap(font, Component.literal(msg), nx, newsListTop() + 4, nw, DIM);
            return;
        }
        int rows = newsRows();
        newsScroll = Math.max(0, Math.min(newsScroll, shownNews.size() - rows));
        for (int i = 0; i < rows && i + newsScroll < shownNews.size(); i++) {
            Payloads.NewsItem n = shownNews.get(i + newsScroll);
            int ry = newsListTop() + i * NEWS_H;
            boolean hover = mouseX >= nx && mouseX < nx + nw && mouseY >= ry && mouseY < ry + NEWS_H;
            if (hover) g.fill(nx - 2, ry - 1, nx + nw + 2, ry + NEWS_H - 1, ROW_HOVER);
            g.text(font, ellipsize(n.headline(), nw), nx, ry + 1, WHITE, false);
            String meta = n.source() + "  \u2022  " + ago(n.time()) + (n.related().isEmpty() ? "" : "  \u2022  " + n.related().replace(",", " "));
            g.text(font, font.plainSubstrByWidth(meta, nw), nx, ry + 11, DIM, false);
            if (hover) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>(font.split(Component.literal(n.headline()).withColor(0xFFFFFF), 220));
                if (!n.summary().isEmpty()) tip.addAll(font.split(Component.literal(n.summary()).withColor(0xA0A8B0), 220));
                if (!n.url().isEmpty()) tip.addAll(font.split(Component.literal("Click to open in your browser").withColor(0x66DDFF), 220));
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            }
        }
        if (shownNews.size() > rows) {
            int trackH = rows * NEWS_H;
            int thumbH = Math.max(10, trackH * rows / shownNews.size());
            int thumbY = newsListTop() + (trackH - thumbH) * newsScroll / Math.max(1, shownNews.size() - rows);
            g.fill(nx + nw + 3, thumbY, nx + nw + 5, thumbY + thumbH, BORDER);
        }
    }

    private int drawMovers(GuiGraphicsExtractor g, String title, List<Payloads.Mover> movers, int x, int y, int w, int color,
                           int mouseX, int mouseY) {
        g.text(font, title, x, y, color);
        y += 11;
        if (movers.isEmpty()) {
            g.text(font, "None yet", x + 4, y, DIM, false);
            return y + MOVER_H;
        }
        for (Payloads.Mover m : movers) {
            boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y - 1 && mouseY < y + MOVER_H - 1;
            if (hover) {
                g.fill(x - 2, y - 1, x + w + 2, y + MOVER_H - 1, ROW_HOVER);
                if (!m.name().isEmpty()) g.setTooltipForNextFrame(font, Component.literal(m.name() + " - click to open"), mouseX, mouseY);
            }
            g.text(font, m.symbol(), x + 2, y, AQUA, false);
            right(g, Money.usd(m.price()), x + 100, y, WHITE);
            right(g, ChartView.arrow(m.changePercent()) + " " + Money.percent(m.changePercent()), x + w, y, color);
            moverRows.add(y + ":" + m.symbol());
            y += MOVER_H;
        }
        return y;
    }

    private boolean newsClicked(double mx, double my) {
        int x = left + 8;
        if (mx >= x && mx < x + 156) {
            for (String row : moverRows) {
                int ry = Integer.parseInt(row.substring(0, row.indexOf(':')));
                if (my >= ry - 1 && my < ry + MOVER_H - 1) {
                    pick(row.substring(row.indexOf(':') + 1));
                    switchTab(Tab.MARKET);
                    return true;
                }
            }
        }
        int nx = left + 176;
        int nw = W - 8 - (nx - left);
        if (mx >= nx && mx < nx + nw && my >= newsListTop()) {
            int index = newsScroll + (int) ((my - newsListTop()) / NEWS_H);
            if (index - newsScroll < newsRows() && index < shownNews.size()) {
                String url = shownNews.get(index).url();
                if (url.startsWith("https://")) {
                    try {
                        net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, java.net.URI.create(url));
                    } catch (IllegalArgumentException ignored) {
                        // bad link from the feed
                    }
                }
                return true;
            }
        }
        return false;
    }

    private static String ago(long epochSeconds) {
        if (epochSeconds <= 0) return "";
        long mins = Math.max(0, (System.currentTimeMillis() / 1000 - epochSeconds) / 60);
        if (mins < 60) return mins + "m ago";
        if (mins < 48 * 60) return (mins / 60) + "h ago";
        return (mins / 1440) + "d ago";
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

    private int headerColor(MarketView.Sort column, int x1, int x2, int y, int mouseX, int mouseY) {
        if (mouseX >= x1 && mouseX < x2 && mouseY >= y - 2 && mouseY < y + 9) return WHITE;
        return view.sort == column ? AQUA : GRAY;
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

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (windows.mouseClicked(event.x(), event.y())) return true;
        if (tab != Tab.BANK && selected != null && chartW > 0) {
            int t = ChartView.tabAt(tabsX, tabsY, event.x(), event.y());
            if (t >= 0) {
                ticketRange = t;
                return true;
            }
            if (event.x() >= chartX && event.x() < chartX + chartW && event.y() >= chartY && event.y() < chartY + chartH) {
                openChartWindow();
                return true;
            }
        }
        if (tab == Tab.MARKET) {
            int x = left + 8;
            int hy = top + 66;
            if (event.y() >= hy - 2 && event.y() < hy + 9) {
                double mx = event.x();
                if (mx >= x && mx < x + 56) view.clickSort(MarketView.Sort.SYMBOL);
                else if (mx >= x + 56 && mx < x + 101) view.clickSort(MarketView.Sort.PRICE);
                else if (mx >= x + 101 && mx < x + 151) view.clickSort(MarketView.Sort.CHANGE);
                else return super.mouseClicked(event, doubleClick);
                return true;
            }
        }
        if (tab == Tab.NEWS && newsClicked(event.x(), event.y())) return true;
        if (tab == Tab.PORTFOLIO || tab == Tab.MARKET) {
            int x = left + 8;
            int y = listTop();
            if (event.x() >= x && event.x() < x + LIST_W && event.y() >= y && event.y() < y + visibleRows() * ROW_H) {
                int index = scroll + (int) ((event.y() - y) / ROW_H);
                List<String> symbols = tab == Tab.PORTFOLIO
                        ? holdings().stream().map(Payloads.Holding::symbol).toList()
                        : marketRows().stream().map(Payloads.QuoteEntry::symbol).toList();
                if (index >= 0 && index < symbols.size()) {
                    pick(symbols.get(index));
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (searchBox.isFocused() && searchBox.visible && event.isConfirmation()) {
            search();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (windows.mouseScrolled(mouseX, mouseY, scrollY)) return true;
        if (tab == Tab.NEWS) {
            newsScroll -= (int) Math.signum(scrollY);
            return true;
        }
        scroll -= (int) Math.signum(scrollY);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (windows.mouseDragged(event.x(), event.y())) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (windows.mouseReleased()) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Cuts text to fit a width, ending in "..." when something was cut. */
    private String ellipsize(String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, width - font.width("...")).stripTrailing() + "...";
    }
}
