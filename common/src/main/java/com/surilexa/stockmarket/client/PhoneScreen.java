package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Phone's simple market: one column, one page at a time. A searchable, filterable list of
 * stocks, search results, saved lists, and a page per stock with Buy and Sell. Charts, news and
 * the bank are on the Computer.
 */
public class PhoneScreen extends Screen implements ClientMarketData.SearchResultsListener {
    private enum Page { LIST, STOCK, RESULTS, LISTS }

    private static final int W = 180;
    private static final int H = 250;
    private static final int ROW_H = 13;

    private static final int BODY = 0xFF1A1D22;
    private static final int SCREEN = 0xFF0E1013;
    private static final int EDGE = 0xFF3A4450;
    private static final int HOVER = 0x30FFFFFF;
    private static final int SELECTED = 0x6050A0FF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A8B0;
    private static final int DIM = 0xFF6A727C;
    private static final int GREEN = 0xFF55DD77;
    private static final int RED = 0xFFFF5566;
    private static final int ACCENT = 0xFF66AAFF;
    private static final int AQUA = 0xFF66DDFF;
    private static final int GOLD = 0xFFFFCC44;

    private static final MarketView view = new MarketView();

    private Page page = Page.LIST;
    private Page backTo = Page.LIST;
    private String selected;
    private int scroll;
    private int left;
    private int top;
    private boolean searching;
    private Payloads.SearchResults results;
    private boolean resultsSaved;

    private EditBox searchBox;
    private Button searchButton;
    private final List<Button> filterButtons = new ArrayList<>();
    private Button backButton;
    private Button saveListButton;
    private Button modeButton;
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
        filterButtons.clear();

        searchBox = addRenderableWidget(new EditBox(font, x, top + 32, inner - 24, 14, Component.translatable("screen.stockmarket.search")));
        searchBox.setMaxLength(100);
        searchBox.setHint(Component.translatable("screen.stockmarket.search_hint"));
        searchButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.go"), b -> search())
                .bounds(x + inner - 22, top + 32, 22, 14).build());
        String[] labels = {"All", "Up", "Down", "Mine", "\u2605"};
        MarketView.Filter[] filters = MarketView.Filter.values();
        for (int i = 0; i < 5; i++) {
            MarketView.Filter f = filters[i];
            filterButtons.add(addRenderableWidget(Button.builder(Component.literal(labels[i]), b -> {
                if (f == MarketView.Filter.LIST) {
                    show(Page.LISTS);
                } else {
                    view.filter = f;
                    scroll = 0;
                }
            }).bounds(x + i * 31, top + 49, 30, 14).build()));
        }

        backButton = addRenderableWidget(Button.builder(Component.literal("< ").append(Component.translatable("screen.stockmarket.back")),
                b -> show(page == Page.STOCK ? backTo : Page.LIST)).bounds(x, top + 18, 50, 14).build());
        saveListButton = addRenderableWidget(Button.builder(Component.literal("\u2605 Save as list"), b -> saveList())
                .bounds(x + inner - 74, top + 18, 74, 14).build());

        modeButton = addRenderableWidget(Button.builder(Component.literal(""), b -> ClientMarketData.dollarMode = !ClientMarketData.dollarMode)
                .bounds(x, top + 140, 40, 16).build());
        amountBox = addRenderableWidget(new EditBox(font, x + 42, top + 140, inner - 42, 16, Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(true))
                .bounds(x, top + 160, inner / 2 - 2, 18).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(false))
                .bounds(x + inner / 2 + 2, top + 160, inner / 2 - 2, 18).build());

        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
        show(page);
    }

    private void show(Page next) {
        if (next == Page.STOCK && page != Page.STOCK) backTo = page == Page.RESULTS ? Page.RESULTS : Page.LIST;
        page = next;
        scroll = 0;
        if (next == Page.STOCK) {
            amountBox.setValue("");
            setFocused(amountBox);
        }
        updateWidgets();
    }

    private void select(String symbol) {
        selected = symbol;
        if (ClientMarketData.quote(symbol) == null) Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
        show(Page.STOCK);
    }

    private void search() {
        String query = searchBox.getValue().trim();
        if (query.isEmpty()) return;
        searching = true;
        Services.NETWORK.sendToServer(new Payloads.SearchRequest(query));
    }

    @Override
    public void onSearchResults(Payloads.SearchResults r) {
        searching = false;
        searchBox.setValue("");
        boolean any = r.groups().stream().anyMatch(g -> !g.matches().isEmpty());
        if (!any) {
            ClientMarketData.onFeedback(new Payloads.TradeFeedback(false, "No stocks match \"" + r.query() + "\""));
            return;
        }
        if (r.groups().size() == 1 && r.groups().get(0).matches().get(0).exact()) {
            backTo = Page.LIST;
            select(r.groups().get(0).matches().get(0).symbol());
            return;
        }
        results = r;
        resultsSaved = false;
        show(Page.RESULTS);
    }

    private void saveList() {
        if (results == null) return;
        List<String> symbols = new ArrayList<>();
        for (Payloads.SearchGroup g : results.groups()) if (!g.matches().isEmpty()) symbols.add(g.matches().get(0).symbol());
        if (symbols.isEmpty()) return;
        SavedLists.StockList list = SavedLists.put(results.query(), symbols);
        resultsSaved = true;
        view.showList(list.name());
        ClientMarketData.onFeedback(new Payloads.TradeFeedback(true, "Saved list \"" + list.name() + "\""));
        show(Page.LIST);
    }

    private void trade(boolean buy) {
        String amount = amountBox.getValue().trim();
        if (selected == null || amount.isEmpty()) return;
        Services.NETWORK.sendToServer(new Payloads.TradeRequest(selected, buy, MarketView.amount(amount, ClientMarketData.dollarMode)));
    }

    @Override
    public void tick() {
        updateWidgets();
    }

    private void updateWidgets() {
        boolean list = page == Page.LIST;
        boolean stock = page == Page.STOCK;
        searchBox.visible = searchButton.visible = list;
        searchButton.active = !searchBox.getValue().isBlank();
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).visible = list;
            filterButtons.get(i).active = i == 4 || view.filter.ordinal() != i;
        }
        backButton.visible = !list;
        long companies = results == null ? 0 : results.groups().stream().filter(g -> !g.matches().isEmpty()).count();
        saveListButton.visible = page == Page.RESULTS && companies > 1;
        saveListButton.active = !resultsSaved;

        boolean dollars = ClientMarketData.dollarMode;
        modeButton.setMessage(Component.literal(dollars ? "In $" : "Shares"));
        amountBox.setHint(Component.literal(dollars ? "Dollars, e.g. 250" : "Shares, e.g. 2.5"));
        modeButton.visible = amountBox.visible = buyButton.visible = sellButton.visible = stock;
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean canTrade = snap != null && snap.tradingAllowed() && selected != null && ClientMarketData.quote(selected) != null;
        boolean hasAmount = !amountBox.getValue().isBlank();
        buyButton.active = canTrade && hasAmount;
        sellButton.active = canTrade && hasAmount && selected != null && ClientMarketData.holding(selected) != null;
    }

    private int listTop() {
        return top + 78;
    }

    private int visibleRows() {
        return (top + H - 30 - listTop()) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        // Phone body and screen
        g.fill(left - 2, top - 2, left + W + 2, top + H + 2, EDGE);
        g.fill(left, top, left + W, top + H, BODY);
        g.fill(left + 6, top + 6, left + W - 6, top + H - 6, SCREEN);
        g.fill(left + W / 2 - 14, top + 9, left + W / 2 + 14, top + 11, EDGE);

        switch (page) {
            case LIST -> drawList(g, mouseX, mouseY);
            case STOCK -> drawStock(g);
            case RESULTS -> drawResults(g, mouseX, mouseY);
            case LISTS -> drawLists(g, mouseX, mouseY);
        }

        g.fill(left + 10, top + H - 26, left + W - 10, top + H - 25, EDGE);
        String fb = ClientMarketData.feedback();
        int fy = top + H - 20;
        if (searching) {
            g.text(font, Component.translatable("screen.stockmarket.searching"), left + 12, fy, GRAY);
        } else if (!fb.isEmpty()) {
            g.text(font, ellipsize(fb, W - 24), left + 12, fy, ClientMarketData.feedbackSuccess() ? GREEN : RED);
        } else if (page == Page.LIST && view.filter == MarketView.Filter.MINE) {
            // Your whole portfolio's gain, not just one stock's.
            MarketView.Totals t = MarketView.totals();
            String text = "Total gain " + Money.signedUsd(t.gain()) + " (" + Money.percent(t.gainPercent()) + ")";
            g.text(font, font.plainSubstrByWidth(text, W - 24), left + 12, fy, t.gain().signum() >= 0 ? GREEN : RED);
        } else {
            g.text(font, "Cash " + Money.usd(ClientMarketData.cash()), left + 12, fy, GRAY);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        String status = snap == null ? Component.translatable("screen.stockmarket.waiting").getString()
                : Component.translatable(snap.marketOpen() ? "screen.stockmarket.open" : "screen.stockmarket.closed").getString();
        int statusColor = snap == null ? GRAY : snap.marketOpen() ? GREEN : RED;
        g.text(font, status, left + W - 12 - font.width(status), top + 20, statusColor);
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        boolean mine = view.filter == MarketView.Filter.MINE;
        String title = switch (view.filter) {
            case MINE -> "My stocks";
            case LIST -> "\u2605 " + view.listName;
            default -> Component.translatable("screen.stockmarket.stocks").getString();
        };
        if (mine) {
            // Today's change across everything the player owns.
            MarketView.Totals t = MarketView.totals();
            String today = "Today " + Money.signedUsd(t.today());
            g.text(font, today, left + W - 12 - font.width(today), top + 20, t.today().signum() >= 0 ? GREEN : RED);
            g.text(font, font.plainSubstrByWidth(title, w - font.width(today) - 4), x, top + 20, WHITE);
        } else {
            drawStatus(g);
            g.text(font, font.plainSubstrByWidth(title, 80), x, top + 20, view.filter == MarketView.Filter.LIST ? GOLD : WHITE);
        }

        int hy = top + 67;
        if (mine) {
            g.text(font, "Stock", x, hy, GRAY);
            right(g, "Shares", x + 70, hy, GRAY);
            right(g, "Gain", x + 122, hy, GRAY);
            right(g, "%", x + w, hy, GRAY);
        } else {
            g.text(font, "Stock" + view.mark(MarketView.Sort.SYMBOL), x, hy, headerColor(MarketView.Sort.SYMBOL, x, x + 50, hy, mouseX, mouseY));
            right(g, "Price" + view.mark(MarketView.Sort.PRICE), x + 100, hy, headerColor(MarketView.Sort.PRICE, x + 50, x + 101, hy, mouseX, mouseY));
            right(g, "Today" + view.mark(MarketView.Sort.CHANGE), x + w, hy, headerColor(MarketView.Sort.CHANGE, x + 101, x + w, hy, mouseX, mouseY));
        }
        g.fill(x, hy + 9, x + w, hy + 10, EDGE);

        List<Payloads.QuoteEntry> rows = view.rows();
        int y = listTop();
        if (rows.isEmpty()) {
            Component msg = mine ? Component.translatable("screen.stockmarket.none_owned")
                    : view.filter == MarketView.Filter.LIST ? Component.literal("Loading the stocks in this list...")
                    : ClientMarketData.quotes().isEmpty() ? Component.translatable("screen.stockmarket.no_prices")
                    : Component.translatable("screen.stockmarket.no_matches");
            g.textWithWordWrap(font, msg, x, y + 2, w, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.QuoteEntry q = rows.get(i + scroll);
            int ry = y + i * ROW_H;
            boolean hover = mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ROW_H;
            if (hover) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, HOVER);
            Payloads.Holding h = ClientMarketData.holding(q.symbol());
            if (mine && h != null) {
                // How many shares, and how much the player has made or lost on them.
                BigDecimal[] gain = MarketView.gain(h);
                int color = gain[0].signum() >= 0 ? GREEN : RED;
                g.text(font, q.symbol(), x, ry + 3, AQUA);
                right(g, Money.shares(new BigDecimal(h.shares())), x + 70, ry + 3, WHITE);
                right(g, Money.signedUsd(gain[0]), x + 122, ry + 3, color);
                right(g, (gain[1].signum() >= 0 ? "+" : "") + gain[1].setScale(1, RoundingMode.HALF_UP).toPlainString() + "%", x + w, ry + 3, color);
                if (hover) {
                    BigDecimal value = new BigDecimal(h.shares()).multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
                    g.setTooltipForNextFrame(font, Component.literal("Worth " + Money.usd(value) + " at " + Money.usd(q.price())), mouseX, mouseY);
                }
            } else {
                if (h != null) g.fill(x - 1, ry + 5, x + 2, ry + 8, ACCENT);
                g.text(font, q.symbol(), x + 4, ry + 3, WHITE);
                right(g, Money.usd(q.price()), x + 100, ry + 3, WHITE);
                double pct = q.changePercent();
                String change = q.previousClose() > 0 ? ChartView.arrow(pct) + " " + Money.percent(pct) : "";
                right(g, change, x + w, ry + 3, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
                if (hover && !q.name().isEmpty()) g.setTooltipForNextFrame(font, Component.literal(q.name()), mouseX, mouseY);
            }
        }
    }

    private void drawStock(GuiGraphicsExtractor g) {
        drawStatus(g);
        int x = left + 12;
        int w = W - 24;
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, top + 38, AQUA);
        if (q == null) {
            g.text(font, Component.translatable("screen.stockmarket.looking_up"), x, top + 50, GRAY);
            return;
        }
        right(g, Money.usd(q.price()), x + w, top + 38, WHITE);
        if (!q.name().isEmpty()) g.text(font, font.plainSubstrByWidth(q.name(), w), x, top + 49, GRAY);
        if (q.previousClose() > 0) {
            double change = q.change();
            g.text(font, ChartView.arrow(change) + " " + String.format(Locale.US, "%+.2f (%s) today", change, Money.percent(q.changePercent())),
                    x, top + 60, change >= 0 ? GREEN : RED);
        }
        g.fill(left + 10, top + 72, left + W - 10, top + 73, EDGE);
        Payloads.Holding h = ClientMarketData.holding(selected);
        if (h != null) {
            BigDecimal shares = new BigDecimal(h.shares());
            BigDecimal basis = new BigDecimal(h.costBasis());
            BigDecimal value = shares.multiply(BigDecimal.valueOf(q.price())).setScale(2, RoundingMode.HALF_UP);
            BigDecimal[] gain = MarketView.gain(h);
            g.text(font, "You own " + Money.shares(shares) + " shares", x, top + 79, WHITE);
            g.text(font, "Paid " + Money.usd(basis) + ", worth " + Money.usd(value), x, top + 90, GRAY);
            g.text(font, "Your gain " + Money.signedUsd(gain[0]) + " (" + Money.percent(gain[1].doubleValue()) + ")",
                    x, top + 101, gain[0].signum() >= 0 ? GREEN : RED);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, top + 79, GRAY);
        }
        // Cash is in the footer; this just says what the box below means.
        g.text(font, ClientMarketData.dollarMode ? "Amount in dollars ($):" : "Amount in shares:", x, top + 128, DIM);
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        if (snap != null && !snap.tradingAllowed()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.trading_closed"), x, top + 184, w, RED);
        } else {
            String estimate = MarketView.estimate(q, amountBox.getValue(), ClientMarketData.dollarMode);
            if (!estimate.isEmpty()) g.text(font, estimate, x, top + 184, GRAY);
        }
    }

    // ----------------------------------------------------------------------- results and lists

    private record Line(String header, Payloads.SearchMatch match) {}

    private List<Line> resultLines() {
        List<Line> lines = new ArrayList<>();
        if (results == null) return lines;
        boolean several = results.groups().size() > 1;
        for (Payloads.SearchGroup group : results.groups()) {
            if (several || group.matches().isEmpty()) {
                lines.add(new Line("\"" + group.term() + "\"" + (group.matches().isEmpty() ? " - no matches" : ""), null));
            }
            for (Payloads.SearchMatch m : group.matches()) lines.add(new Line(null, m));
        }
        return lines;
    }

    private int pageTop() {
        return top + 38;
    }

    private int pageRows() {
        return (top + H - 30 - pageTop()) / ROW_H;
    }

    private void drawResults(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        List<Line> lines = resultLines();
        scroll = Math.max(0, Math.min(scroll, lines.size() - pageRows()));
        for (int i = 0; i < pageRows() && i + scroll < lines.size(); i++) {
            Line line = lines.get(i + scroll);
            int ry = pageTop() + i * ROW_H;
            if (line.header() != null) {
                g.text(font, font.plainSubstrByWidth(line.header(), w), x, ry + 3, GOLD);
                continue;
            }
            Payloads.SearchMatch m = line.match();
            if (mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ROW_H) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, HOVER);
            g.text(font, m.symbol(), x, ry + 3, AQUA);
            String price = m.price() > 0 ? Money.usd(m.price()) : "";
            g.text(font, font.plainSubstrByWidth(m.name(), w - 38 - font.width(price) - 4), x + 36, ry + 3, WHITE);
            right(g, price, x + w, ry + 3, GRAY);
        }
    }

    private void drawLists(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        g.text(font, "My lists", x + 56, top + 21, WHITE);
        List<SavedLists.StockList> lists = SavedLists.all();
        if (lists.isEmpty()) {
            g.textWithWordWrap(font, Component.literal("No lists yet. Search for several stocks, like \"apple nvidia google\", then tap Save as list."),
                    x, pageTop() + 2, w, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, lists.size() - pageRows()));
        for (int i = 0; i < pageRows() && i + scroll < lists.size(); i++) {
            SavedLists.StockList l = lists.get(i + scroll);
            int ry = pageTop() + i * ROW_H;
            boolean hover = mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ROW_H;
            boolean active = view.filter == MarketView.Filter.LIST && l.name().equals(view.listName);
            if (active) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, SELECTED);
            else if (hover) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, HOVER);
            g.text(font, font.plainSubstrByWidth("\u2605 " + l.name(), w - 12), x, ry + 3, GOLD);
            g.text(font, "\u2715", x + w - 7, ry + 3, hover && mouseX >= x + w - 10 ? RED : DIM);
            if (hover && mouseX < x + w - 10) g.setTooltipForNextFrame(font, Component.literal(String.join(", ", l.symbols())), mouseX, mouseY);
        }
    }

    // -------------------------------------------------------------------------------- helpers

    private void right(GuiGraphicsExtractor g, String text, int rightX, int y, int color) {
        g.text(font, text, rightX - font.width(text), y, color);
    }

    private int headerColor(MarketView.Sort column, int x1, int x2, int y, int mouseX, int mouseY) {
        if (mouseX >= x1 && mouseX < x2 && mouseY >= y - 2 && mouseY < y + 9) return WHITE;
        return view.sort == column ? AQUA : GRAY;
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        int x = left + 12;
        int w = W - 24;
        double mx = event.x();
        double my = event.y();
        if (mx < x - 2 || mx >= x + w + 2) return false;
        switch (page) {
            case LIST -> {
                int hy = top + 67;
                if (view.filter != MarketView.Filter.MINE && my >= hy - 2 && my < hy + 9) {
                    view.clickSort(mx < x + 50 ? MarketView.Sort.SYMBOL : mx < x + 101 ? MarketView.Sort.PRICE : MarketView.Sort.CHANGE);
                    return true;
                }
                List<Payloads.QuoteEntry> rows = view.rows();
                int index = rowAt(my, listTop(), visibleRows());
                if (index >= 0 && index < rows.size()) {
                    backTo = Page.LIST;
                    select(rows.get(index).symbol());
                    return true;
                }
            }
            case RESULTS -> {
                List<Line> lines = resultLines();
                int index = rowAt(my, pageTop(), pageRows());
                if (index >= 0 && index < lines.size() && lines.get(index).match() != null) {
                    select(lines.get(index).match().symbol());
                    return true;
                }
            }
            case LISTS -> {
                List<SavedLists.StockList> lists = SavedLists.all();
                int index = rowAt(my, pageTop(), pageRows());
                if (index >= 0 && index < lists.size()) {
                    SavedLists.StockList l = lists.get(index);
                    if (mx >= x + w - 10) {
                        SavedLists.remove(l.name());
                        if (l.name().equals(view.listName) && view.filter == MarketView.Filter.LIST) view.filter = MarketView.Filter.ALL;
                    } else {
                        view.showList(l.name());
                        show(Page.LIST);
                    }
                    return true;
                }
            }
            default -> {
            }
        }
        return false;
    }

    private int rowAt(double my, int listY, int rows) {
        if (my < listY || my >= listY + rows * ROW_H) return -1;
        return scroll + (int) ((my - listY) / ROW_H);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (page == Page.LIST && searchBox.isFocused() && event.isConfirmation()) {
            search();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (page != Page.STOCK) {
            scroll -= (int) Math.signum(scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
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
