package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.DayTrades;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.Shorts;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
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
 * The Computer's split screen. Portfolio, Market and Orders show a list on the left and the shared
 * order ticket on the right; News shows today's movers and the headlines for the market or one
 * stock; Bank shows cash, the emerald exchange and recent activity.
 */
public class StockScreen extends ComputerScreen implements ClientMarketData.SearchResultsListener {
    private enum Tab { PORTFOLIO, MARKET, ORDERS, NEWS, BANK }

    /** Which orders the Orders tab lists. */
    private enum OrderFilter { ALL, LIMITS, STOPS, ALERTS, REPEAT }

    /** The smallest the window gets, and its size until the player resizes it. */
    private static final int MIN_W = 420;
    private static final int MIN_H = 252;
    private static final int MIN_TICKET_W = 152;
    private static final int MAX_TICKET_W = 220;
    /** The list's width in the smallest window, which its columns are laid out for. */
    private static final int MIN_LIST_W = 244;
    private static final int ROW_H = 12;
    /** The window's size now. The list, the ticket and their charts share the room. */
    private int W = MIN_W;
    private int H = MIN_H;
    private int TICKET_W = MIN_TICKET_W;
    private int LIST_W = MIN_LIST_W;
    /** Width of the order type dropdown button (Market, Limit, Stop or Trail). */
    private static final int KIND_W = 48;
    /** Width of the In $ / Shares button: wide enough for "Shares". */
    private static final int MODE_W = 40;
    /** Height of the ticket's small chart in the smallest window. */
    private static final int CHART_H = 28;
    /** How far (in GUI pixels) a press on a list must move before it scrolls instead of clicking. */
    private static final int DRAG_START = 3;


    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter WHEN_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter WHEN_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US).withZone(ZoneId.systemDefault());

    private static Tab tab = Tab.PORTFOLIO;
    private static OrderFilter orderFilter = OrderFilter.ALL;
    static final MarketView view = new MarketView();
    /** The stock whose headlines the News tab shows, or "" for market news. */
    private static String newsSymbol = "";
    private static String selected;
    private static int ticketRange;
    /** Whether the ticket shows the company's key numbers instead of today's prices. */
    private static boolean keyStats;
    private int worthX = -1;
    private int worthY;

    /** Where the account button in the title bar is: x and width, or null when it isn't shown. */
    private int[] accountChip;
    /** What the ticket's buttons do, as their labels say. Kept together, so a click never does anything else. */
    private Payloads.Side buySide = Payloads.Side.BUY;
    private Payloads.Side sellSide = Payloads.Side.SELL;
    private Payloads.Side sellAllSide = Payloads.Side.SELL;
    /** A press on a list: it clicks the row when the button comes up, unless the mouse moved far enough to scroll. */
    private boolean pressedList;
    private boolean dragScrolling;
    private boolean draggingBar;
    private double pressY;
    private int pressScroll;
    private Runnable pressAction;
    /** The star next to the ticket's symbol, for clicks. */
    private int starX = -1;
    private int starY;

    /** A spot drawn this frame that does something when clicked, like the ticket's stop line. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    private final List<Hit> hits = new ArrayList<>();
    private boolean searching;
    /** The tab whose search box sent the search being waited for. */
    private Tab searchTab;
    private int chartX;
    private int chartY;
    private int chartW;
    private int chartH;
    private int tabsX;
    private int tabsY;

    private int left;
    private int top;
    int scroll;

    private final List<Button> tabButtons = new ArrayList<>();
    private final List<Button> filterButtons = new ArrayList<>();
    private final List<Button> orderFilterButtons = new ArrayList<>();
    private EditBox searchBox;
    private Button searchButton;
    private EditBox amountBox;
    private Button modeButton;
    private Button kindButton;
    private EditBox limitBox;
    private Button durationButton;
    /** The stock and order type whose starting value was last put in the price box, so it's filled in once for each. */
    private String limitFilledFor;
    private Button scopeButton;
    private Button filtersButton;
    /** Stocks in the list's visible rows, for {@link #sendWatch}. */
    private final List<String> shownSymbols = new ArrayList<>();
    private EditBox newsSearchBox;
    private Button newsSearchButton;
    private Button marketNewsButton;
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
        super(Component.translatable("screen.stockmarket.title"), computerPos);
    }

    /** The Stock Market app, opened on the Market, News or Bank tab when {@code tabName} says so. */
    public static StockScreen at(BlockPos computerPos, String tabName) {
        Tab want = "news".equals(tabName) ? Tab.NEWS : "bank".equals(tabName) ? Tab.BANK : "market".equals(tabName) ? Tab.MARKET : null;
        if (onScreen(ComputerDesktop.App.STOCKS) instanceof StockScreen open) {
            if (want != null && want != tab) open.switchTab(want);
            return open;
        }
        if (want != null) tab = want;
        else if (tab == Tab.NEWS || tab == Tab.BANK) tab = Tab.MARKET;
        return new StockScreen(computerPos);
    }

    /** Brings the Stock Market app to the front on its Market tab, for a pick in the Browse window. */
    static StockScreen market() {
        Minecraft mc = Minecraft.getInstance();
        StockScreen market = at(mc.gui.screen() instanceof ComputerScreen open ? open.computerPos : null, "market");
        if (mc.gui.screen() != market) mc.gui.setScreen(market);
        return market;
    }

    @Override
    protected ComputerDesktop.App app() {
        return ComputerDesktop.App.STOCKS;
    }

    @Override
    protected void windowMoved(int dx, int dy) {
        left += dx;
        top += dy;
    }

    @Override
    public void added() {
        super.added();
        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
    }

    /** A y position near the bottom of the ticket, as it is in the smallest window. */
    private int low(int y) {
        return top + H - MIN_H + y;
    }

    /** A column of the list, as it is in the smallest window. Columns spread out when the list gets wider. */
    private int col(int x) {
        return x * LIST_W / MIN_LIST_W;
    }

    @Override
    protected void init() {
        layoutWindow(MIN_W, MIN_H, MIN_W, MIN_H);
        left = frameX;
        top = frameY;
        W = frameW;
        H = frameH;
        TICKET_W = Math.min(MAX_TICKET_W, MIN_TICKET_W + (W - MIN_W) / 3);
        LIST_W = W - TICKET_W - 24;
        tips.clear();
        tabButtons.clear();
        filterButtons.clear();
        orderFilterButtons.clear();

        Tab[] tabs = Tab.values();
        String[] tabKeys = {"screen.stockmarket.tab.portfolio", "screen.stockmarket.tab.market", "screen.stockmarket.tab.orders",
                "screen.stockmarket.tab.news", "screen.stockmarket.tab.bank"};
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            tabButtons.add(addRenderableWidget(ThemedButton.create(Component.translatable(tabKeys[i]), b -> switchTab(t))
                    .bounds(left + 8 + i * 61, top + 20, 58, 16).tab().build()));
        }

        // Market tab: search, what to browse (all, a sector or one of the player's filters), then quick filters.
        int lx = left + 8;
        searchBox = addRenderableWidget(new ThemedEditBox(font, lx, top + 46, 58, 14, Component.translatable("screen.stockmarket.search")));
        searchBox.setMaxLength(100);
        searchBox.setHint(Component.translatable("screen.stockmarket.search_hint_short"));
        searchButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.go"), b -> search(searchBox))
                .tooltip(Tooltip.create(Component.translatable("screen.stockmarket.search.tip")))
                .bounds(lx + 60, top + 46, 18, 14).build());
        scopeButton = addRenderableWidget(ThemedButton.create(Component.literal(""), b -> openLists())
                .bounds(lx + 80, top + 46, 52, 14).build());
        filtersButton = addRenderableWidget(ThemedButton.create(Component.literal("\u2605"), b -> toggleFilters())
                .tooltip(Tooltip.create(Component.literal("My filters: make your own, like \"Chips\", and pick the stocks in each")))
                .bounds(lx + 134, top + 46, 16, 14).build());
        MarketView.Filter[] filters = MarketView.Filter.values();
        String[] filterLabels = {"All", "\u25B2", "\u25BC", "Mine"};
        String[] filterTips = {"screen.stockmarket.filter.all.tip", "screen.stockmarket.filter.up.tip",
                "screen.stockmarket.filter.down.tip", "screen.stockmarket.filter.mine.tip"};
        int[] filterWidths = {22, 18, 18, 28};
        int fx = lx + 152;
        for (int i = 0; i < filters.length; i++) {
            MarketView.Filter f = filters[i];
            filterButtons.add(addRenderableWidget(ThemedButton.create(Component.literal(filterLabels[i]), b -> { view.filter = f; scroll = 0; })
                    .tooltip(Tooltip.create(Component.translatable(filterTips[i])))
                    .bounds(fx, top + 46, filterWidths[i], 14).tab().build()));
            fx += filterWidths[i] + 2;
        }
        // News tab: find a stock's headlines with the same smart search as the Market tab, or go
        // back to the market's.
        int nx = left + 176;
        newsSearchBox = addRenderableWidget(new ThemedEditBox(font, nx, top + 46, W - 274, 14, Component.translatable("screen.stockmarket.news.search")));
        newsSearchBox.setMaxLength(100);
        newsSearchBox.setHint(Component.translatable("screen.stockmarket.news.search_hint"));
        newsSearchButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.go"), b -> search(newsSearchBox))
                .tooltip(Tooltip.create(Component.translatable("screen.stockmarket.news.search.tip")))
                .bounds(left + W - 96, top + 46, 18, 14).build());
        marketNewsButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.news.market"), b -> showNews(""))
                .tooltip(Tooltip.create(Component.translatable("screen.stockmarket.news.market.tip")))
                .bounds(left + W - 74, top + 46, 66, 14).tab().build());

        // Orders tab: show every order, only limit orders, or only stops.
        OrderFilter[] orderFilters = OrderFilter.values();
        String[] orderFilterTips = {"Every open order", "Limit orders: buy or sell when the price gets to yours",
                "Stops: sell shares you own if the price falls", "Price alerts: a message when a stock gets to your price",
                "Recurring buys: the same dollar amount on a schedule"};
        int[] orderFilterWidths = {36, 50, 50, 48, 52};
        int ox = lx;
        for (int i = 0; i < orderFilters.length; i++) {
            OrderFilter f = orderFilters[i];
            int bw = orderFilterWidths[i];
            orderFilterButtons.add(addRenderableWidget(ThemedButton.create(Component.literal(""), b -> { orderFilter = f; scroll = 0; })
                    .tooltip(Tooltip.create(Component.literal(orderFilterTips[i])))
                    .bounds(ox, top + 46, bw, 14).tab().build()));
            ox += bw + 2;
        }

        // The ticket: the order type (a dropdown), dollars or shares, the amount; for Limit and the
        // stops also the price (or trail) and how long the order lasts (another dropdown).
        int tx = left + W - 8 - TICKET_W;
        kindButton = addRenderableWidget(ThemedButton.create(Component.literal(""), b -> toggleMenu(b, LimitTicket.kindOptions(false),
                        LimitTicket.kindIndex(false), this::setKind))
                .bounds(tx, low(175), KIND_W, 14).build());
        modeButton = addRenderableWidget(ThemedButton.create(Component.literal(""), b -> {
            ClientMarketData.dollarMode = !ClientMarketData.dollarMode;
            updateWidgets();
        }).bounds(tx + KIND_W + 2, low(175), MODE_W, 14).build());
        amountBox = addRenderableWidget(new ThemedEditBox(font, tx + KIND_W + MODE_W + 4, low(175), TICKET_W - KIND_W - MODE_W - 4, 14,
                Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        limitBox = addRenderableWidget(new ThemedEditBox(font, tx + 44, low(191), 46, 14, Component.translatable("screen.stockmarket.limit_price")));
        limitBox.setMaxLength(12);
        limitBox.setHint(Component.literal("Price"));
        durationButton = addRenderableWidget(ThemedButton.create(Component.literal(""), b -> {
            if (LimitTicket.current(false) == LimitTicket.Kind.REPEAT) {
                toggleMenu(b, LimitTicket.scheduleOptions(), LimitTicket.scheduleIndex(), LimitTicket::pickSchedule);
            } else if (LimitTicket.isStop(LimitTicket.current(false))) {
                toggleMenu(b, LimitTicket.stopDurationOptions(), LimitTicket.stopDurationIndex(), LimitTicket::pickStopDuration);
            } else {
                toggleMenu(b, LimitTicket.durationOptions(), LimitTicket.durationIndex(), LimitTicket::pickDuration);
            }
        }).bounds(tx + 92, low(191), TICKET_W - 92, 14).build());
        int third = (TICKET_W - 4) / 3;
        buyButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.buy"), b -> trade(buySide, amountBox.getValue()))
                .bounds(tx, low(207), third, 16).build());
        sellButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.sell"), b -> trade(sellSide, amountBox.getValue()))
                .bounds(tx + third + 2, low(207), third, 16).build());
        sellAllButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.sell_all"), b -> trade(sellAllSide, "all"))
                .bounds(tx + 2 * (third + 2), low(207), third, 16).build());

        emeraldBox = addRenderableWidget(new ThemedEditBox(font, lx, top + 124, 156, 14, Component.translatable("screen.stockmarket.emeralds")));
        emeraldBox.setMaxLength(5);
        emeraldBox.setHint(Component.translatable("screen.stockmarket.emeralds_hint"));
        depositButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.deposit"), b -> exchange(true, emeraldBox.getValue()))
                .bounds(lx, top + 142, 77, 16).build());
        withdrawButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.withdraw"), b -> exchange(false, emeraldBox.getValue()))
                .bounds(lx + 79, top + 142, 77, 16).build());
        depositAllButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.deposit_all"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(true, -1)))
                .bounds(lx, top + 160, 77, 16).build());
        withdrawStackButton = addRenderableWidget(ThemedButton.create(Component.translatable("screen.stockmarket.withdraw_stack"),
                        b -> Services.NETWORK.sendToServer(new Payloads.ExchangeRequest(false, 64)))
                .bounds(lx + 79, top + 160, 77, 16).build());

        updateWidgets();
    }

    private void switchTab(Tab t) {
        tab = t;
        scroll = 0;
        menu = null;
        pressedList = dragScrolling = draggingBar = false;
        // Search results belong to the tab they were searched on, and the browse picker to the
        // Market tab unless it's pinned; charts stay open.
        windows.all().forEach(w -> { if (w instanceof SearchWindow || (t != Tab.MARKET && w instanceof FiltersWindow)) w.close(); });
        if (t != Tab.MARKET && browse() != null && !browse().pinned) browse().close();
        updateWidgets();
    }

    /**
     * Sends the names or tickers typed in a search box (the Market tab's or the News tab's) to the
     * server; results come back in {@link #onSearchResults}.
     */
    private void search(EditBox box) {
        String query = box.getValue().trim();
        if (query.isEmpty()) return;
        searching = true;
        searchTab = tab;
        Services.NETWORK.sendToServer(new Payloads.SearchRequest(query));
    }

    @Override
    public void onSearchResults(Payloads.SearchResults results) {
        for (FloatingWindow w : windows.all()) if (w instanceof FiltersWindow f && f.onResults(results)) return;
        searching = false;
        // Searched on a tab that's no longer showing: the results have nowhere to go.
        if (searchTab != tab) return;
        boolean news = tab == Tab.NEWS;
        EditBox box = news ? newsSearchBox : searchBox;
        List<Payloads.SearchMatch> matches = SearchWindow.matches(results);
        if (matches.isEmpty()) {
            ClientMarketData.onFeedback(new Payloads.TradeFeedback(false, "No stocks match \"" + results.query() + "\""));
            return;
        }
        // An exact hit (its ticker, name or nickname): open it, or its news, right away.
        if (matches.get(0).exact()) {
            if (news) showNews(matches.get(0).symbol());
            else pick(matches.get(0).symbol());
            box.setValue("");
            return;
        }
        windows.all().removeIf(w -> w instanceof SearchWindow);
        // News results cover the movers, so the headlines stay in view while picking between them.
        windows.open(news ? new SearchWindow(results, this::showNews, "Click a stock for its news", left + 4, top + 62, 166)
                : new SearchWindow(results, this::pick, left + 8, top + 62));
        box.setValue("");
    }

    /** Shows a stock's headlines on the News tab, or the market's for "". */
    private void showNews(String symbol) {
        newsSymbol = symbol;
        newsScroll = 0;
        if (!symbol.isEmpty() && ClientMarketData.quote(symbol) == null) {
            // For its name and price over the headlines.
            Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
        }
        updateWidgets();
    }

    /** Opens a stock in the ticket, asking the server for its price if it isn't on the board yet. */
    private void pick(String symbol) {
        menu = null;
        if (!symbol.equals(selected)) {
            amountBox.setValue("");
            limitBox.setValue("");
            limitFilledFor = null;
        }
        selected = symbol;
        if (ClientMarketData.quote(symbol) == null) {
            Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol));
        }
        updateWidgets();
    }

    private void openChartWindow() {
        if (selected == null) return;
        for (FloatingWindow w : graphs.all()) {
            if (w instanceof ChartWindow c && c.symbol.equals(selected)) {
                graphs.bringToFront(w);
                return;
            }
        }
        int w = Math.min(380, width - 20);
        int h = Math.min(230, height - 20);
        int offset = (int) graphs.all().stream().filter(c -> c instanceof ChartWindow).count() * 12;
        openGraph(new ChartWindow(selected, ticketRange, (width - w) / 2 + offset, (height - h) / 2 + offset, w, h));
    }

    /** Opens a dropdown under a button, or closes it when it's already open there. */
    private void toggleMenu(Button anchor, List<DropdownMenu.Option> options, int current, java.util.function.IntConsumer onPick) {
        if (menu != null && menu.isFor(anchor)) {
            menu = null;
            return;
        }
        menu = new DropdownMenu(anchor, options, current, i -> {
            onPick.accept(i);
            updateWidgets();
        }, font, width, height);
    }

    /** Picks the ticket's order type from the dropdown. {@link #updateWidgets} fills in a starting price for it. */
    private void setKind(int index) {
        LimitTicket.pickKind(false, index);
        updateWidgets();
    }

    /** Opens a stock in the ticket, set to place a stop: the "+ Add stop" links. A trailing stop it has keeps the ticket on Trail. */
    private void openStop(String symbol) {
        pick(symbol);
        List<Payloads.OrderEntry> stops = LimitTicket.stopsFor(symbol);
        LimitTicket.kind = !stops.isEmpty() && stops.get(0).trailing() ? LimitTicket.Kind.TRAILING : LimitTicket.Kind.STOP;
        updateWidgets();
    }

    /** Adds the stock to the player's Favorites, or takes it off. */
    private void toggleFavorite(String symbol) {
        ClientMarketData.onFeedback(SavedLists.toggle(SavedLists.FAVORITES, symbol));
    }

    private List<net.minecraft.util.FormattedCharSequence> starTip(boolean favorite) {
        return font.split(Component.literal((favorite ? "Remove from" : "Add to") + " \u2605 Favorites. Right-click for your other filters."), 180);
    }

    /** The star's right-click menu: every filter, to put the stock in or take it out, and a new one. */
    private void openStarMenu(String symbol, int x, int y) {
        List<String> names = new ArrayList<>(List.of(SavedLists.FAVORITES));
        for (SavedLists.StockList l : SavedLists.all()) if (!l.name().equals(SavedLists.FAVORITES)) names.add(l.name());
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (String name : names) {
            boolean in = SavedLists.has(name, symbol);
            options.add(new DropdownMenu.Option("\u2605 " + name, in ? "\u2714" : "", (in ? "Take " + symbol + " out of " : "Add " + symbol + " to ") + name));
        }
        if (!SavedLists.full()) options.add(new DropdownMenu.Option("+ New filter", "", "Make a filter with " + symbol + " in it"));
        menu = new DropdownMenu(x, y, 10, 10, options, -1, i -> {
            if (i < names.size()) {
                ClientMarketData.onFeedback(SavedLists.toggle(names.get(i), symbol));
                return;
            }
            String name = SavedLists.create();
            if (name == null) return;
            SavedLists.toggle(name, symbol);
            openFilters().edit(name, true);
        }, font, width, height);
    }

    /** The stock whose star is at this spot (in the Market list or the ticket), or null. */
    private String starAt(double mx, double my) {
        if (ticketTab() && selected != null && starX >= 0 && mx >= starX - 1 && mx < starX + 10 && my >= starY - 2 && my < starY + 9) return selected;
        ListArea area = tab == Tab.MARKET ? listArea() : null;
        if (area == null || !area.contains(mx, my) || mx < left + 8 + LIST_W - STAR_W || mx >= left + 8 + LIST_W) return null;
        int index = scroll + (int) ((my - listTop()) / ROW_H);
        List<Payloads.QuoteEntry> rows = marketRows();
        return index >= 0 && index < rows.size() ? rows.get(index).symbol() : null;
    }

    FiltersWindow openFilters() {
        windows.all().removeIf(w -> w instanceof FiltersWindow);
        setFocused(null);
        // Over the ticket and the small charts, so the stocks and prices stay in view.
        FiltersWindow window = new FiltersWindow(font, view, () -> scroll = 0, left + W - 224, top + 62);
        windows.open(window);
        return window;
    }

    private void toggleFilters() {
        if (!windows.all().removeIf(w -> w instanceof FiltersWindow)) openFilters();
    }

    /** The filters window while one of its boxes has the keyboard, or null. */
    private FiltersWindow typingFilters() {
        for (FloatingWindow w : windows.all()) if (w instanceof FiltersWindow f && f.typing()) return f;
        return null;
    }

    /** Trades now, places a limit order, or sets a stop, depending on the ticket's order type. */
    private void trade(Payloads.Side side, String amount) {
        if (selected == null || amount == null) return;
        if (amount.isBlank() && LimitTicket.current(false) != LimitTicket.Kind.ALERT) return;
        LimitTicket.Kind kind = LimitTicket.current(false);
        String account = ClientMarketData.accountId();
        if (kind == LimitTicket.Kind.ALERT) {
            Services.NETWORK.sendToServer(new Payloads.AlertRequest(account, selected, limitBox.getValue().trim()));
            limitBox.setValue("");
            return;
        }
        if (kind == LimitTicket.Kind.REPEAT) {
            Services.NETWORK.sendToServer(new Payloads.RecurringRequest(account, selected, amount.trim(), LimitTicket.schedule()));
            return;
        }
        if (LimitTicket.isStop(kind)) {
            // Stops always sell shares, whatever the In $ button says.
            String value = LimitTicket.stopText(limitBox.getValue());
            if (value.isEmpty()) return;
            String shares = amount.equals("all") ? "all" : MarketView.amount(amount, false);
            Services.NETWORK.sendToServer(new Payloads.OrderRequest(account, selected, false, shares, value, LimitTicket.stopHours(),
                    kind == LimitTicket.Kind.TRAILING ? Payloads.KIND_TRAILING_STOP : Payloads.KIND_STOP));
            return;
        }
        String sent = amount.equals("all") ? "all" : MarketView.amount(amount, ClientMarketData.dollarMode);
        if (LimitTicket.active()) {
            String limit = LimitTicket.limitText(limitBox.getValue());
            if (limit.isEmpty()) return;
            Services.NETWORK.sendToServer(new Payloads.OrderRequest(account, selected, side == Payloads.Side.BUY, sent, limit, LimitTicket.hours(),
                    Payloads.KIND_LIMIT));
        } else {
            Services.NETWORK.sendToServer(new Payloads.TradeRequest(account, selected, side, sent));
        }
    }

    /** Opens the picker for what the market list shows: all stocks, a sector, or one of the player's filters. */
    private void openLists() {
        // The button toggles it, but a pinned one only comes to the front.
        if (browse() != null && !browse().pinned) browse().close();
        else openBrowse(left + 106, top + 62);
    }

    /** The selected stock, the visible rows, and a sector's or list's stocks that have no price yet. */
    @Override
    protected String watched(java.util.Set<String> symbols) {
        if (selected != null) symbols.add(selected);
        symbols.addAll(shownSymbols);
        if (tab == Tab.MARKET) symbols.addAll(view.missing());
        return selected != null && ticketTab() ? selected : "";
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
    protected void live() {
        updateWidgets();
    }

    private void updateWidgets() {
        for (int i = 0; i < tabButtons.size(); i++) tabButtons.get(i).active = tab.ordinal() != i;
        int orderCount = LimitTicket.orders().size();
        // "Orders (3)", or "Orders 12" so two digits still fit on the tab.
        tabButtons.get(Tab.ORDERS.ordinal()).setMessage(orderCount == 0 ? Component.translatable("screen.stockmarket.tab.orders")
                : Component.translatable("screen.stockmarket.tab.orders").append(orderCount < 10 ? " (" + orderCount + ")" : " " + orderCount));
        boolean market = tab == Tab.MARKET;
        boolean bank = tab == Tab.BANK;
        boolean ticket = tab == Tab.PORTFOLIO || market || tab == Tab.ORDERS;

        searchBox.visible = searchButton.visible = scopeButton.visible = filtersButton.visible = market;
        searchButton.active = !searchBox.getValue().isBlank();
        String scopeText = view.scope == MarketView.Scope.ALL ? "Browse" : view.scopeLabel();
        scopeButton.setMessage(Component.literal(ellipsize(scopeText, 36) + " \u25BE"));
        tip(scopeButton, view.scope == MarketView.Scope.ALL
                ? "Browse by sector (Tech, Games, Funds...) or open one of your own filters"
                : "Showing " + view.scopeLabel() + scopeAbout() + ". Click to browse something else.");
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).visible = market;
            filterButtons.get(i).active = view.filter.ordinal() != i;
        }
        // The Orders tab's filters, with how many orders each shows.
        List<Payloads.OrderEntry> allOrders = LimitTicket.orders();
        int stopCount = (int) allOrders.stream().filter(Payloads.OrderEntry::isStop).count();
        int[] counts = {allOrders.size(), allOrders.size() - stopCount, stopCount, LimitTicket.alerts().size(), LimitTicket.recurring().size()};
        String[] names = {"All", "Limits", "Stops", "Alerts", "Repeat"};
        boolean[] allowed = {true, true, true, LimitTicket.alertsAllowed() || counts[3] > 0, LimitTicket.recurringAllowed() || counts[4] > 0};
        boolean ordersShown = tab == Tab.ORDERS && (LimitTicket.allowed() || LimitTicket.stopsAllowed() || allowed[3] || allowed[4]
                || !allOrders.isEmpty());
        if (!allowed[orderFilter.ordinal()]) orderFilter = OrderFilter.ALL;
        for (int i = 0; i < orderFilterButtons.size(); i++) {
            Button b = orderFilterButtons.get(i);
            b.visible = ordersShown && allowed[i];
            b.active = orderFilter.ordinal() != i;
            b.setMessage(Component.literal(names[i] + " " + counts[i]));
        }
        boolean news = tab == Tab.NEWS;
        newsSearchBox.visible = newsSearchButton.visible = marketNewsButton.visible = news;
        newsSearchButton.active = !newsSearchBox.getValue().isBlank();
        marketNewsButton.active = !newsSymbol.isEmpty();

        LimitTicket.Kind kind = LimitTicket.current(false);
        boolean stop = LimitTicket.isStop(kind);
        boolean limit = kind == LimitTicket.Kind.LIMIT;
        boolean alert = kind == LimitTicket.Kind.ALERT;
        boolean repeat = kind == LimitTicket.Kind.REPEAT;
        // Stops always sell a number of shares, and recurring buys always spend dollars.
        boolean dollars = (ClientMarketData.dollarMode || repeat) && !stop;
        boolean showTicket = ticket && selected != null;
        Payloads.QuoteEntry quote = selected == null ? null : ClientMarketData.quote(selected);
        // Fill in a starting value once per stock and order type: the price for a limit, 5% under
        // it for a stop, or a 10% trail.
        String fillKey = selected + "|" + kind;
        if ((limit || stop || alert) && quote != null && !fillKey.equals(limitFilledFor) && !limitBox.isFocused()) {
            limitBox.setValue(LimitTicket.startingValue(kind, quote));
            limitFilledFor = fillKey;
        }
        tip(kindButton, LimitTicket.kindsTip(false));
        kindButton.setMessage(Component.literal(LimitTicket.kindLabel(kind) + " \u25BE"));
        modeButton.setMessage(Component.literal(dollars ? "In $" : "Shares"));
        modeButton.active = !stop && !repeat;
        tip(modeButton, stop ? "Stops sell a number of shares, or all of them with Stop all"
                : repeat ? "Recurring buys spend the same number of dollars each time" : null);
        amountBox.setHint(Component.literal(dollars ? "Dollars" : "Shares"));
        durationButton.setMessage(Component.literal((repeat ? LimitTicket.scheduleLabel(LimitTicket.schedule()) : stop ? LimitTicket.shortStopDurationLabel() : LimitTicket.shortDurationLabel()) + " \u25BE"));
        tip(durationButton, repeat ? "How often to buy. Click to change it." : stop ? LimitTicket.stopDurationTip() : LimitTicket.durationTip());
        int boxX = left + W - 8 - TICKET_W + 44;
        limitBox.setWidth(alert ? TICKET_W - 44 : 46);
        durationButton.setX(repeat ? boxX : boxX + 48);
        durationButton.setWidth(repeat ? TICKET_W - 44 : TICKET_W - 92);
        limitBox.setHint(Component.literal(alert ? "200 or 5%" : kind == LimitTicket.Kind.TRAILING ? "Percent" : "Price"));
        tip(limitBox, alert ? "A price, like 200, or a move in one day, like 5%. You get one message when it happens." : stop ? (kind == LimitTicket.Kind.TRAILING
                ? "How far under its highest price the stock can fall before your shares sell, in percent. 10 means 10%."
                : "Your stop price: if the stock falls to it, your shares sell at the market price.")
                : Component.translatable("screen.stockmarket.limit_price.tip").getString());
        kindButton.visible = showTicket && LimitTicket.kinds(false).size() > 1;
        // Without limit orders or stops the amount row starts at the left edge, like before.
        modeButton.setX(kindButton.visible ? kindButton.getX() + KIND_W + 2 : kindButton.getX());
        amountBox.setX(modeButton.getX() + MODE_W + 2);
        amountBox.setWidth(left + W - 8 - amountBox.getX());
        modeButton.visible = amountBox.visible = showTicket && !alert;
        sellButton.visible = showTicket;
        // Stops only sell, so Buy steps aside and Sell and Sell all become Set stop and Stop all.
        // Alerts and recurring buys have one wide button.
        boolean single = alert || repeat;
        // Trading now, a stock the player doesn't own can be sold short, and one they're short can be
        // shorted more or bought back. Limit orders and stops are only for shares to keep.
        MarketView.Stake stake = selected == null ? null : MarketView.stake(selected);
        boolean owns = stake != null && !stake.owed();
        boolean now = kind == LimitTicket.Kind.MARKET;
        boolean owed = now && stake != null && stake.owed();
        boolean canShort = ClientMarketData.rules().allowsShorts();
        boolean offerShort = now && stake == null && canShort;
        buySide = owed ? Payloads.Side.SHORT : Payloads.Side.BUY;
        sellSide = owed ? Payloads.Side.COVER : offerShort ? Payloads.Side.SHORT : Payloads.Side.SELL;
        sellAllSide = owed ? Payloads.Side.COVER : Payloads.Side.SELL;
        sellAllButton.visible = showTicket && !single && !offerShort;
        buyButton.visible = showTicket && !stop && !single;
        int tx = left + W - 8 - TICKET_W;
        int half = (TICKET_W - 2) / 2;
        // "Cover all" needs a little more room than "Sell all".
        int third = owed ? 46 : (TICKET_W - 4) / 3;
        buyButton.setWidth(offerShort ? half : third);
        sellButton.setX(stop || single ? tx : tx + buyButton.getWidth() + 2);
        sellButton.setWidth(single ? TICKET_W : stop || offerShort ? half : third);
        sellAllButton.setX(stop ? tx + half + 2 : tx + 2 * (third + 2));
        sellAllButton.setWidth(tx + TICKET_W - sellAllButton.getX());
        buyButton.setMessage(Component.translatable(owed ? "screen.stockmarket.short" : "screen.stockmarket.buy"));
        sellButton.setMessage(Component.translatable(alert ? "screen.stockmarket.set_alert" : repeat ? "screen.stockmarket.start_recurring"
                : stop ? "screen.stockmarket.set_stop" : owed ? "screen.stockmarket.cover" : offerShort ? "screen.stockmarket.short"
                : "screen.stockmarket.sell"));
        sellAllButton.setMessage(Component.translatable(stop ? "screen.stockmarket.stop_all" : owed ? "screen.stockmarket.cover_all"
                : "screen.stockmarket.sell_all"));
        limitBox.visible = showTicket && (limit || stop || alert);
        durationButton.visible = showTicket && (limit || stop || repeat);
        if (menu != null && !menu.anchorShown()) menu = null;
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        // Limit orders and stops can be placed any time; they wait for the market to open.
        boolean canTrade = snap != null && (limit || stop || ClientMarketData.tradingAllowed()) && quote != null && !ClientMarketData.seasonOver();
        boolean hasAmount = !amountBox.getValue().isBlank();
        boolean hasLimit = stop ? LimitTicket.stopProblem(kind, limitBox.getValue(), quote) == null
                : !limit || !LimitTicket.limitText(limitBox.getValue()).isEmpty();
        // A stop needs shares that no other order holds yet.
        String blocked = stop ? LimitTicket.stopBlocked(selected) : null;
        boolean shortStake = stake != null && stake.owed();
        buyButton.active = canTrade && hasAmount && hasLimit && (owed ? canShort : !shortStake);
        sellButton.active = canTrade && hasAmount && hasLimit && (owns || owed || offerShort) && blocked == null;
        sellAllButton.active = canTrade && hasLimit && (owns || owed) && blocked == null;
        tip(buyButton, owed ? canShort ? shortTip(buyButton) : "Selling short is turned off for this account"
                : limit ? shortStake ? "You're short " + selected + ". Cover it before you place an order to buy shares"
                : "Place an order to buy when the price is at or below your limit" : null);
        if (single) {
            sellButton.active = quote != null && (alert ? !limitBox.getValue().isBlank() : hasAmount);
            tip(sellButton, null);
        } else if (stop) {
            String what = kind == LimitTicket.Kind.TRAILING ? "falls that far from its high" : "falls to your stop";
            tip(sellButton, blocked != null ? blocked : "Sell these shares at the market price if " + selected + " " + what);
            tip(sellAllButton, blocked != null ? blocked
                    : "Protect all your free shares (" + Money.shares(LimitTicket.freeShares(selected))
                    + "): they sell at the market price if " + selected + " " + what);
        } else if (owed) {
            tip(sellButton, "Buy back shares you owe at the current price. The money set aside from selling them pays for it, and the difference is "
                    + "your gain or loss.");
            tip(sellAllButton, "Buy back all " + Money.shares(stake.shares()) + " " + selected + " you owe, for about " + Money.usd(stake.value()));
        } else if (offerShort) {
            tip(sellButton, shortTip(sellButton));
        } else {
            tip(sellButton, limit ? "Place an order to sell when the price is at or above your limit" : null);
            BigDecimal held = owns ? LimitTicket.heldShares(selected) : BigDecimal.ZERO;
            tip(sellAllButton, limit ? "Place an order to sell all your free shares at or above your limit"
                    : held.signum() > 0 ? Money.shares(held) + " of your shares are held by open orders and can't be sold now. "
                    + "Cancel the order to sell them." : null);
        }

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

    /** What selling the stock short means, how much more the account may, and what it costs. */
    private String shortTip(Button button) {
        String fee = "";
        if (ClientMarketData.rules().borrowFees()) {
            // Looking the fee up takes the server a moment, so it's only asked for when someone wants to know.
            Payloads.KeyStats k = button.isHovered() ? ClientMarketData.stats(selected) : null;
            fee = k == null ? " Borrowing the shares costs a small fee every night."
                    : " Borrowing " + selected + " costs " + Shorts.rateText(k.borrowRate()) + " of its value a year, charged every night.";
        }
        return "Sell borrowed shares now and buy them back later. You gain if the price falls and lose if it rises." + fee
                + " You can short up to " + Money.usd(ClientMarketData.shortRoom()) + " more.";
    }

    private final java.util.Map<net.minecraft.client.gui.components.AbstractWidget, String> tips = new java.util.HashMap<>();

    /** Sets a widget's tooltip when its text changed (this runs every tick). */
    private void tip(net.minecraft.client.gui.components.AbstractWidget button, String text) {
        if (java.util.Objects.equals(tips.get(button), text)) return;
        tips.put(button, text);
        button.setTooltip(text == null ? null : Tooltip.create(Component.literal(text)));
    }

    /** ": Software, cloud, gadgets and the internet" for a sector, "" otherwise. */
    private static String scopeAbout() {
        if (view.scope != MarketView.Scope.SECTOR) return "";
        return com.surilexa.stockmarket.market.Catalog.sector(view.scopeName).map(s -> ": " + s.about()).orElse("");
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
        return tab == Tab.MARKET || tab == Tab.ORDERS ? top + 78 : top + 88;
    }

    private boolean ticketTab() {
        return tab == Tab.PORTFOLIO || tab == Tab.MARKET || tab == Tab.ORDERS;
    }

    private int visibleRows() {
        return (top + H - 22 - listTop()) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        // Things under a floating window or an open dropdown don't react to the mouse, and nothing
        // lights up while a list is being dragged.
        boolean covered = covered(realMouseX, realMouseY) || dragScrolling;
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        drawWindow(g, mouseX, mouseY);
        drawAccountChip(g, mouseX, mouseY);
        drawStatus(g);
        g.fill(left + 6, top + 40, left + W - 6, top + 41, Theme.BORDER);

        shownSymbols.clear();
        hits.clear();
        chartW = 0;
        switch (tab) {
            case PORTFOLIO -> {
                drawPortfolio(g, mouseX, mouseY);
                drawTicket(g, mouseX, mouseY);
            }
            case MARKET -> {
                drawMarket(g, mouseX, mouseY);
                drawTicket(g, mouseX, mouseY);
            }
            case ORDERS -> {
                drawOrders(g, mouseX, mouseY);
                drawTicket(g, mouseX, mouseY);
            }
            case NEWS -> drawNews(g, mouseX, mouseY);
            case BANK -> drawBank(g, mouseX, mouseY);
        }

        // Answers from the server show in the window that's in use.
        String fb = isBehind() ? "" : ClientMarketData.feedback();
        if (!fb.isEmpty()) {
            int fy = top + H - 14;
            g.text(font, ellipsize(fb, W - 16), left + 8, fy, ClientMarketData.feedbackSuccess() ? Theme.GREEN : Theme.RED, Theme.SHADOW);
            // Long replies (like a placed order) are cut; hover to read all of it.
            if (font.width(fb) > W - 16 && mouseX >= left + 8 && mouseX < left + W - 8 && mouseY >= fy - 2 && mouseY < fy + 10) {
                g.setTooltipForNextFrame(font.split(Component.literal(fb), 260), mouseX, mouseY);
            }
        }
        if (searching && tab == searchTab) {
            g.text(font, Component.translatable("screen.stockmarket.searching"), left + 8, top + H - 14, Theme.LABEL, Theme.SHADOW);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
        drawOnTop(g, realMouseX, realMouseY);
    }

    /**
     * The account button beside the window's title: which account the whole app is about, gold while
     * it's a season's. It only shows on servers with pods.
     */
    private void drawAccountChip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        accountChip = null;
        if (!AccountMenu.hasChoice() && (ClientMarketData.pods() == null || !ClientMarketData.pods().enabled())) return;
        String label = AccountMenu.label() + " \u25BE";
        int x = frameX + 14 + font.width(title);
        int y = frameY + 2;
        int w = font.width(label) + 7;
        accountChip = new int[]{x, w};
        boolean hover = overAccountChip(mouseX, mouseY);
        g.fill(x, y, x + w, y + 10, Theme.BUTTON_EDGE);
        g.fill(x + 1, y + 1, x + w - 1, y + 9, hover ? Theme.BUTTON_HOT : Theme.BUTTON);
        g.text(font, label, x + 4, y + 1, AccountMenu.inSeason() ? Theme.GOLD : Theme.BUTTON_GLYPH, false);
        // Below the title bar: beside the mouse, its first lines would be off the top of the screen.
        if (hover) g.setTooltipForNextFrame(font.split(Component.literal(AccountMenu.tip()), 200), mouseX, frameY + 28);
    }

    private boolean overAccountChip(double mx, double my) {
        return accountChip != null && mx >= accountChip[0] && mx < accountChip[0] + accountChip[1] && my >= frameY + 1 && my < frameY + 13;
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        String status;
        int color;
        if (snap == null) {
            status = Component.translatable("screen.stockmarket.waiting").getString();
            color = Theme.LABEL;
        } else if (snap.marketOpen()) {
            status = Component.translatable("screen.stockmarket.open").getString() + (snap.live() ? " \u2022 LIVE" : "");
            color = Theme.GREEN;
        } else if (snap.extendedHours() && ClientMarketData.rules().hours() == TradingRules.Hours.EXTENDED) {
            // Only season accounts with this setting can trade now; for the others the market is closed.
            status = Component.translatable(snap.session().startsWith("pre") ? "screen.stockmarket.pre_market" : "screen.stockmarket.after_hours")
                    .getString();
            color = Theme.GOLD;
        } else {
            status = Component.translatable("screen.stockmarket.closed").getString();
            color = Theme.RED;
        }
        g.text(font, status, left + W - 8 - font.width(status), top + 24, color, Theme.SHADOW);
    }

    private void drawPortfolio(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        List<MarketView.Stake> rows = MarketView.stakes();
        // How the player's stocks did: today, and since they were bought.
        MarketView.Totals totals = MarketView.totals();
        boolean overWorth = mouseX >= x && mouseX < x + 58 && mouseY >= top + 44 && mouseY < top + 66;
        stat(g, x, "Net worth", Money.usd(ClientMarketData.netWorth().setScale(2, RoundingMode.HALF_UP)), overWorth ? Theme.ACCENT : Theme.TEXT);
        hits.add(new Hit(x, top + 44, x + 58, top + 66, this::openWorthWindow));
        if (overWorth) g.setTooltipForNextFrame(font, Component.literal("Click for a chart of your net worth"), mouseX, mouseY);
        stat(g, x + col(62), "Cash", Money.usd(ClientMarketData.cash()), Theme.TEXT);
        stat(g, x + col(124), "Today", Money.signedUsd(totals.today()), totals.today().signum() >= 0 ? Theme.GREEN : Theme.RED);
        stat(g, x + col(184), "Stocks gain", Money.signedUsd(totals.gain()), totals.gain().signum() >= 0 ? Theme.GREEN : Theme.RED);
        if (!rows.isEmpty()) {
            g.text(font, ChartView.arrow(totals.todayPercent()) + " " + Money.percent(totals.todayPercent()), x + col(124), top + 66, Theme.DIM, false);
            g.text(font, ChartView.arrow(totals.gainPercent()) + " " + Money.percent(totals.gainPercent()), x + col(184), top + 66, Theme.DIM, false);
        }
        if (!holdings().isEmpty()) {
            // How many of the player's stocks have a stop-loss on every share.
            if (LimitTicket.stopsAllowed() || LimitTicket.orders().stream().anyMatch(Payloads.OrderEntry::isStop)) {
                int owned = holdings().size();
                int safe = (int) holdings().stream().filter(hd -> LimitTicket.fullyProtected(hd.symbol())).count();
                List<String> partly = holdings().stream().map(Payloads.Holding::symbol)
                        .filter(s -> LimitTicket.protectedStock(s) && !LimitTicket.fullyProtected(s)).toList();
                boolean any = safe > 0 || !partly.isEmpty();
                drawShield(g, x, top + 67, any ? Theme.GOLD : Theme.DIM);
                String text = safe + " of " + owned + " protected";
                g.text(font, text, x + 8, top + 66, any ? Theme.LABEL : Theme.DIM, false);
                if (mouseX >= x && mouseX < x + 10 + font.width(text) && mouseY >= top + 64 && mouseY < top + 75) {
                    String some = partly.isEmpty() ? "" : " " + String.join(", ", partly) + (partly.size() == 1 ? " has" : " have")
                            + " shares with no stop yet.";
                    g.setTooltipForNextFrame(font.split(Component.literal(safe + " of your " + owned + (owned == 1 ? " stock has" : " stocks have")
                            + " a stop-loss on every share that isn't in another sell order. A stop sells if the price falls to it."
                            + some + " Click a stock's Stop cell to add or change one."), 200), mouseX, mouseY);
                }
            }
        }

        int hy = top + 76;
        g.text(font, "Stock", x + 2, hy, Theme.LABEL, Theme.SHADOW);
        right(g, "Shares", x + col(72), hy, Theme.LABEL);
        right(g, "Value", x + col(128), hy, Theme.LABEL);
        right(g, "Profit", x + col(186), hy, Theme.LABEL);
        right(g, "Stop", x + LIST_W - 2, hy, Theme.LABEL);
        g.fill(x, hy + 9, x + LIST_W, hy + 10, Theme.BORDER);

        if (rows.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.empty_portfolio"), x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            MarketView.Stake h = rows.get(i + scroll);
            int ry = listTop() + i * ROW_H;
            shownSymbols.add(h.symbol());
            rowBackground(g, h.symbol(), x, ry, mouseX, mouseY);
            BigDecimal shares = h.shares();
            g.text(font, h.symbol(), x + 2, ry + 2, Theme.ACCENT, Theme.SHADOW);
            // Borrowed shares the player owes show as a negative number, like at a broker.
            right(g, (h.owed() ? "-" : "") + Money.shares(shares), x + col(72), ry + 2, h.owed() ? Theme.GOLD : Theme.TEXT);
            if (h.priced()) {
                right(g, Money.usd(h.value()), x + col(128), ry + 2, Theme.TEXT);
                right(g, Money.signedUsd(h.gain()), x + col(186), ry + 2, h.gain().signum() >= 0 ? Theme.GREEN : Theme.RED);
            }
            boolean overRow = mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H;
            if (h.owed()) {
                right(g, "short", x + LIST_W - 2, ry + 2, Theme.DIM);
                if (overRow) {
                    g.setTooltipForNextFrame(font.split(Component.literal("You sold " + Money.shares(shares) + " " + h.symbol() + " short at "
                            + Money.usd(h.averagePrice()) + " and owe them. Buying them back costs " + Money.usd(h.value()) + " now  \u2022  Your gain "
                            + Money.signedUsd(h.gain()) + " (" + Money.percent(h.gainPercent()) + ")"), 220), mouseX, mouseY);
                }
                continue;
            }
            // The Stop cell: the highest stop, or a link to add one. A click opens the ticket set to Stop.
            List<Payloads.OrderEntry> stops = LimitTicket.stopsFor(h.symbol());
            boolean overStop = overRow && mouseX >= x + col(STOP_CELL);
            if (!stops.isEmpty()) {
                String cell = LimitTicket.stopCell(stops.get(0)) + (stops.size() > 1 ? "+" : "");
                right(g, cell, x + LIST_W - 2, ry + 2, overStop ? Theme.TEXT : Theme.GOLD);
            } else if (LimitTicket.stopsAllowed()) {
                right(g, "+ Add", x + LIST_W - 2, ry + 2, overStop ? Theme.ACCENT : Theme.DIM);
            }
            if (overStop && (!stops.isEmpty() || LimitTicket.stopsAllowed())) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
                for (Payloads.OrderEntry o : stops) tip.addAll(font.split(Component.literal(LimitTicket.describe(o)), 200));
                if (!stops.isEmpty() && !LimitTicket.fullyProtected(h.symbol())) {
                    BigDecimal free = LimitTicket.freeShares(h.symbol());
                    tip.addAll(font.split(Component.literal(Money.shares(free) + " of your " + Money.shares(shares) + " shares "
                            + (free.compareTo(BigDecimal.ONE) == 0 ? "has" : "have") + " no stop yet").withColor(0xFFD866), 200));
                }
                tip.addAll(font.split(Component.literal(stops.isEmpty() ? "No stop-loss. Click to add one in the ticket."
                        : "Click to see it in the ticket, where you can cancel it or add another.").withColor(0xA0A8B0), 200));
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            } else if (overRow) {
                // Average cost moved here from its own column to make room for stops.
                g.setTooltipForNextFrame(font, Component.literal("Avg cost " + Money.usd(h.averagePrice())
                        + "  \u2022  Your gain " + Money.signedUsd(h.gain()) + " (" + Money.percent(h.gainPercent()) + ")"), mouseX, mouseY);
            }
        }
        drawScrollbar(g, listArea(), scroll, mouseX, mouseY);
    }

    private void drawMarket(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        int hy = top + 66;
        // Click a column title to sort by it.
        g.text(font, "Stock" + view.mark(MarketView.Sort.SYMBOL), x + 8, hy, headerColor(MarketView.Sort.SYMBOL, x, x + col(56), hy, mouseX, mouseY), Theme.SHADOW);
        right(g, "Price" + view.mark(MarketView.Sort.PRICE), x + col(100), hy, headerColor(MarketView.Sort.PRICE, x + col(56), x + col(101), hy, mouseX, mouseY));
        right(g, "Today" + view.mark(MarketView.Sort.CHANGE), x + col(150), hy, headerColor(MarketView.Sort.CHANGE, x + col(101), x + col(151), hy, mouseX, mouseY));
        List<Payloads.QuoteEntry> rows = marketRows();
        // Over the chart column: what's being browsed and how many stocks it has.
        String scopeTitle = view.scope == MarketView.Scope.ALL ? "All stocks" : view.scopeLabel();
        String count = " " + rows.size();
        String head = ellipsize(scopeTitle, LIST_W - 2 - col(160) - font.width(count)) + count;
        g.text(font, head, x + col(160), hy, view.scope == MarketView.Scope.ALL ? Theme.LABEL : Theme.GOLD, Theme.SHADOW);
        if (mouseX >= x + col(160) && mouseX < x + LIST_W && mouseY >= hy - 2 && mouseY < hy + 9 && view.scope == MarketView.Scope.SECTOR) {
            g.setTooltipForNextFrame(font, Component.literal(view.scopeLabel() + scopeAbout()), mouseX, mouseY);
        }
        g.fill(x, hy + 9, x + LIST_W, hy + 10, Theme.BORDER);

        if (rows.isEmpty()) {
            g.textWithWordWrap(font, Component.literal(view.emptyMessage()), x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.QuoteEntry q = rows.get(i + scroll);
            int ry = listTop() + i * ROW_H;
            shownSymbols.add(q.symbol());
            rowBackground(g, q.symbol(), x, ry, mouseX, mouseY);
            // Owned stocks get a gold dot, or a gold shield when a stop-loss protects them. Stocks the
            // player is short get a red one.
            MarketView.Stake stake = MarketView.stake(q.symbol());
            if (stake != null) {
                if (LimitTicket.protectedStock(q.symbol())) drawShield(g, x + 1, ry + 3, Theme.GOLD);
                else g.fill(x + 2, ry + 4, x + 5, ry + 7, stake.owed() ? Theme.RED : Theme.GOLD);
            }
            g.text(font, q.symbol(), x + 8, ry + 2, Theme.ACCENT, Theme.SHADOW);
            right(g, Money.usd(q.price()), x + col(100), ry + 2, Theme.TEXT);
            double pct = q.changePercent();
            right(g, q.previousClose() > 0 ? ChartView.arrow(pct) + " " + Money.percent(pct) : "", x + col(150), ry + 2, pct > 0 ? Theme.GREEN : pct < 0 ? Theme.RED : Theme.LABEL);
            if (!q.name().isEmpty() && mouseX >= x && mouseX < x + 60 && mouseY >= ry && mouseY < ry + ROW_H) {
                g.setTooltipForNextFrame(font, Component.literal(q.name()), mouseX, mouseY);
            }
            spark(g, ChartView.withLive(ClientMarketData.history(q.symbol()), q), x + col(160), ry + 1, LIST_W - 14 - col(160), ROW_H - 2, pct >= 0 ? Theme.GREEN : Theme.RED, false);
            // Every row has a star to click, like the one beside the ticket's symbol: gold for
            // Favorites, hollow for the rest.
            boolean favorite = SavedLists.isFavorite(q.symbol());
            boolean overRow = mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H;
            boolean overStar = overRow && mouseX >= x + LIST_W - STAR_W;
            g.text(font, favorite ? "\u2605" : "\u2606", x + LIST_W - 9, ry + 2, favorite || overStar ? Theme.GOLD : Theme.DIM, false);
            if (overStar) {
                g.setTooltipForNextFrame(starTip(favorite), mouseX, mouseY);
            }
        }
        drawScrollbar(g, listArea(), scroll, mouseX, mouseY);
    }

    // ----------------------------------------------------------------------------------- orders

    /** The orders the Orders tab lists: all of them, only limit orders, or only stops. */
    private static List<Payloads.OrderEntry> shownOrders() {
        List<Payloads.OrderEntry> out = new ArrayList<>();
        for (Payloads.OrderEntry o : LimitTicket.orders()) {
            if (switch (orderFilter) {
                case ALL -> true;
                case LIMITS -> !o.isStop();
                case STOPS -> o.isStop();
                case ALERTS, REPEAT -> false; // those have lists of their own
            }) out.add(o);
        }
        return out;
    }

    /**
     * The player's open orders: type, stock, amount, price, how far the price has to move to reach
     * it, and time left, with an X to cancel. Filters above show all of them, limits or stops.
     */
    private void drawOrders(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        BigDecimal held = LimitTicket.heldCash();
        if (held.signum() > 0 && ClientMarketData.feedback().isEmpty() && !searching) {
            g.text(font, "Cash held for orders " + Money.usd(held), x, top + H - 14, Theme.LABEL, Theme.SHADOW);
        }
        if (orderFilter == OrderFilter.ALERTS) {
            drawAlerts(g, x, mouseX, mouseY);
            return;
        }
        if (orderFilter == OrderFilter.REPEAT) {
            drawRecurring(g, x, mouseX, mouseY);
            return;
        }
        List<Payloads.OrderEntry> orders = shownOrders();

        int hy = top + 66;
        g.text(font, "Type", x + 2, hy, Theme.LABEL, Theme.SHADOW);
        g.text(font, "Stock", x + col(31), hy, Theme.LABEL, Theme.SHADOW);
        right(g, "Amount", x + col(108), hy, Theme.LABEL);
        right(g, "Price", x + col(158), hy, Theme.LABEL);
        right(g, "Away", x + col(192), hy, Theme.LABEL);
        right(g, "Ends", x + col(230), hy, Theme.LABEL);
        if (mouseX >= x + col(162) && mouseX < x + col(193) && mouseY >= hy - 2 && mouseY < hy + 9) {
            g.setTooltipForNextFrame(font.split(Component.literal("How far the price has to move to reach the order: "
                    + "-5% means it has to fall 5%. Gold when it's there already."), 200), mouseX, mouseY);
        }
        g.fill(x, hy + 9, x + LIST_W, hy + 10, Theme.BORDER);

        if (!LimitTicket.allowed() && !LimitTicket.stopsAllowed() && LimitTicket.orders().isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.limit_off"), x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        if (orders.isEmpty()) {
            Component empty = switch (orderFilter) {
                case STOPS -> Component.translatable("screen.stockmarket.no_stops");
                case LIMITS -> Component.translatable("screen.stockmarket.no_limits", LimitTicket.maxHours());
                default -> Component.translatable("screen.stockmarket.no_orders", LimitTicket.maxHours());
            };
            g.textWithWordWrap(font, empty, x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, orders.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < orders.size(); i++) {
            Payloads.OrderEntry o = orders.get(i + scroll);
            int ry = listTop() + i * ROW_H;
            shownSymbols.add(o.symbol());
            rowBackground(g, o.symbol(), x, ry, mouseX, mouseY);
            Payloads.QuoteEntry q = ClientMarketData.quote(o.symbol());
            boolean overCancel = mouseX >= x + LIST_W - 12 && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H;
            int typeColor = o.isStop() ? Theme.GOLD : o.buy() ? Theme.GREEN : Theme.RED;
            // Tight columns: the type says buy or sell, so prices go without \u2264 and \u2265, and
            // amounts without "sh" (dollar amounts have a $). The tooltip spells it all out.
            g.text(font, LimitTicket.typeLabel(o), x + 2, ry + 2, typeColor, Theme.SHADOW);
            g.text(font, o.symbol(), x + col(31), ry + 2, Theme.ACCENT, Theme.SHADOW);
            right(g, o.amount().startsWith("$") ? LimitTicket.amount(o) : Money.shares(new BigDecimal(o.amount())), x + col(108), ry + 2, Theme.TEXT);
            right(g, Money.usd(o.isStop() ? LimitTicket.stopPrice(o) : new BigDecimal(o.limit())), x + col(158), ry + 2, Theme.TEXT);
            double away = LimitTicket.away(o, q);
            if (!Double.isNaN(away)) {
                boolean there = LimitTicket.reached(o, q);
                String pct = String.format(Locale.US, Math.abs(away) < 10 ? "%+.1f%%" : "%+.0f%%", away);
                right(g, there ? "now" : pct, x + col(192), ry + 2, there ? Theme.GOLD : Theme.DIM);
            }
            right(g, LimitTicket.shortTimeLeft(o.expiresAt()), x + col(230), ry + 2, Theme.LABEL);
            g.text(font, "\u2715", x + LIST_W - 9, ry + 2, overCancel ? Theme.RED : Theme.DIM, Theme.SHADOW);
            if (overCancel) {
                g.setTooltipForNextFrame(font, Component.literal("Cancel " + LimitTicket.noun(o) + " #" + o.id()), mouseX, mouseY);
            } else if (mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
                for (String line : LimitTicket.details(o, q)) {
                    tip.addAll(font.split(Component.literal(line), 240));
                }
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            }
        }
        drawScrollbar(g, listArea(), scroll, mouseX, mouseY);
    }

    private void listHeader(GuiGraphicsExtractor g, int x, String first, String second, String third, String fourth) {
        int hy = top + 66;
        g.text(font, first, x + 2, hy, Theme.LABEL, Theme.SHADOW);
        g.text(font, second, x + col(46), hy, Theme.LABEL, Theme.SHADOW);
        right(g, third, x + col(182), hy, Theme.LABEL);
        right(g, fourth, x + col(230), hy, Theme.LABEL);
        g.fill(x, hy + 9, x + LIST_W, hy + 10, Theme.BORDER);
    }

    /** One row of the alerts or recurring buys, with an X to cancel it. */
    private void listRow(GuiGraphicsExtractor g, int x, int ry, int id, String symbol, String second, String third, String fourth,
                         String what, String tip, int mouseX, int mouseY) {
        rowBackground(g, symbol, x, ry, mouseX, mouseY);
        boolean overRow = mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H;
        boolean overCancel = overRow && mouseX >= x + LIST_W - 12;
        g.text(font, symbol, x + 2, ry + 2, Theme.ACCENT, Theme.SHADOW);
        g.text(font, second, x + col(46), ry + 2, Theme.TEXT, Theme.SHADOW);
        right(g, third, x + col(182), ry + 2, Theme.LABEL);
        right(g, fourth, x + col(230), ry + 2, Theme.LABEL);
        g.text(font, "\u2715", x + LIST_W - 9, ry + 2, overCancel ? Theme.RED : Theme.DIM, Theme.SHADOW);
        if (overCancel) g.setTooltipForNextFrame(font, Component.literal("Cancel " + what + " #" + id), mouseX, mouseY);
        else if (overRow) g.setTooltipForNextFrame(font.split(Component.literal(tip), 220), mouseX, mouseY);
    }

    private void drawAlerts(GuiGraphicsExtractor g, int x, int mouseX, int mouseY) {
        listHeader(g, x, "Stock", "Tells you when it", "Price", "Away");
        List<Payloads.AlertEntry> alerts = LimitTicket.alerts();
        if (alerts.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.no_alerts"), x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, alerts.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < alerts.size(); i++) {
            Payloads.AlertEntry a = alerts.get(i + scroll);
            shownSymbols.add(a.symbol());
            Payloads.QuoteEntry q = ClientMarketData.quote(a.symbol());
            boolean move = a.price().isEmpty();
            String when = move ? "moves " + new BigDecimal(a.percent()).stripTrailingZeros().toPlainString() + "% in a day"
                    : (a.above() ? "rises to " : "falls to ") + Money.usd(new BigDecimal(a.price()));
            double away = LimitTicket.alertAway(a, q);
            // For a move: how far it has moved today.
            String fourth = move ? (q == null ? "" : Money.percent(q.changePercent())) : Double.isNaN(away) ? "" : String.format(Locale.US, "%+.1f%%", away);
            listRow(g, x, listTop() + i * ROW_H, a.id(), a.symbol(), when, q == null ? "" : Money.usd(q.price()), fourth, "alert",
                    "You get one message when " + a.symbol() + " " + when + ", in chat or when you next join." + (move ? " Away shows today's move." : ""),
                    mouseX, mouseY);
        }
        drawScrollbar(g, listArea(), scroll, mouseX, mouseY);
    }

    private void drawRecurring(GuiGraphicsExtractor g, int x, int mouseX, int mouseY) {
        listHeader(g, x, "Stock", "Buys", "Every", "Next");
        List<Payloads.RecurringEntry> all = LimitTicket.recurring();
        if (all.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.no_recurring"), x + 2, listTop() + 2, LIST_W - 4, Theme.LABEL, Theme.SHADOW);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, all.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < all.size(); i++) {
            Payloads.RecurringEntry r = all.get(i + scroll);
            shownSymbols.add(r.symbol());
            String dollars = Money.usd(new BigDecimal(r.dollars()));
            listRow(g, x, listTop() + i * ROW_H, r.id(), r.symbol(), dollars, LimitTicket.shortSchedule(r.schedule()),
                    LimitTicket.nextDate(r.nextAt()), "recurring buy", "Buys " + dollars + " of " + r.symbol() + " "
                            + com.surilexa.stockmarket.trade.RecurringBuys.describeSchedule(r.schedule())
                            + ", a few minutes after the market opens. If you don't have the cash that day, it's skipped.", mouseX, mouseY);
        }
        drawScrollbar(g, listArea(), scroll, mouseX, mouseY);
    }

    private void openWorthWindow() {
        for (FloatingWindow w : graphs.all()) {
            if (w instanceof WorthChart.Window) {
                graphs.bringToFront(w);
                return;
            }
        }
        int w = Math.min(340, width - 20);
        int h = Math.min(190, height - 20);
        openGraph(new WorthChart.Window((width - w) / 2, (height - h) / 2, w, h));
    }

    private void drawTicket(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + W - 8 - TICKET_W;
        int y = top + 46;
        g.fill(x - 5, y - 2, x - 4, top + H - 20, Theme.BORDER);
        starX = -1;
        worthX = -1;
        if (selected == null && tab == Tab.PORTFOLIO) {
            // With no stock picked, the space shows how the player is doing.
            g.text(font, "Your net worth", x, y, Theme.TEXT, Theme.SHADOW);
            worthX = x;
            worthY = y + 13;
            WorthChart.draw(g, font, worthX, worthY, TICKET_W, 110 + H - MIN_H, mouseX, mouseY, false);
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.pick"), x, y + 132 + H - MIN_H, TICKET_W, Theme.DIM, Theme.SHADOW);
            return;
        }
        if (selected == null) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.pick"), x, y + 2, TICKET_W, Theme.LABEL, Theme.SHADOW);
            return;
        }
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, y, Theme.ACCENT, Theme.SHADOW);
        // The star adds the stock to the player's Favorites list.
        starX = x + font.width(selected) + 3;
        starY = y;
        boolean favorite = SavedLists.isFavorite(selected);
        boolean overStar = mouseX >= starX - 1 && mouseX < starX + 10 && mouseY >= starY - 2 && mouseY < starY + 9;
        g.text(font, favorite ? "\u2605" : "\u2606", starX, starY, favorite || overStar ? Theme.GOLD : Theme.DIM, false);
        if (overStar) {
            g.setTooltipForNextFrame(starTip(favorite), mouseX, mouseY);
        }
        if (q == null) {
            g.text(font, Component.translatable("screen.stockmarket.looking_up"), x, y + 12, Theme.LABEL, Theme.SHADOW);
            return;
        }
        right(g, Money.usd(q.price()), x + TICKET_W, y, Theme.TEXT);
        if (!q.name().isEmpty()) {
            g.text(font, font.plainSubstrByWidth(q.name(), TICKET_W), x, y + 10, Theme.LABEL, Theme.SHADOW);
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
        String changeText = ChartView.arrow(change) + " " + String.format(Locale.US, "%+.2f (%s)", change, Money.percent(pct));
        g.text(font, changeText, x, y + 21, change >= 0 ? Theme.GREEN : Theme.RED, Theme.SHADOW);

        tabsX = x;
        tabsY = y + 32;
        ChartView.drawTabs(g, font, tabsX, tabsY, ticketRange, mouseX, mouseY);
        String hint = "\u2922 enlarge";
        g.text(font, hint, x + TICKET_W - font.width(hint), tabsY + 2, Theme.DIM, false);

        chartX = x;
        chartY = y + 45;
        chartW = TICKET_W;
        chartH = CHART_H + H - MIN_H;
        boolean overChart = mouseX >= chartX && mouseX < chartX + chartW && mouseY >= chartY && mouseY < chartY + chartH;
        g.fill(chartX, chartY, chartX + chartW, chartY + chartH, overChart ? Theme.PANEL_HOT : Theme.PANEL);
        if (series.drawable()) {
            ChartView.draw(g, font, chartX + 1, chartY + 1, chartW - 2, chartH - 2, series, mouseX, mouseY, false);
        } else {
            String msg = ClientMarketData.chart(selected, ticketRange) == null && ticketRange != 0
                    ? "Loading..." : Component.translatable("screen.stockmarket.no_chart").getString();
            g.text(font, msg, chartX + 4, chartY + 14, Theme.DIM, Theme.SHADOW);
        }

        // Today's numbers, or the company's: a link over the chart switches between them.
        int sy = chartY + chartH + 3;
        int half = TICKET_W / 2;
        String link = keyStats ? "Today's prices" : "Key stats";
        int linkX = x + TICKET_W - font.width(link);
        if (x + font.width(changeText) + 4 <= linkX) {
            boolean overLink = mouseX >= linkX - 2 && mouseX < x + TICKET_W && mouseY >= y + 19 && mouseY < y + 31;
            g.text(font, link, linkX, y + 21, overLink ? Theme.TEXT : Theme.ACCENT, false);
            hits.add(new Hit(linkX - 2, y + 19, x + TICKET_W, y + 31, () -> keyStats = !keyStats));
        }
        // Clicking the numbers switches too, for when there's no room for the link.
        boolean overStats = mouseX >= x && mouseX < x + TICKET_W && mouseY >= sy - 1 && mouseY < sy + 19;
        hits.add(new Hit(x, sy - 1, x + TICKET_W, sy + 19, () -> keyStats = !keyStats));
        if (keyStats) {
            Payloads.KeyStats k = ClientMarketData.stats(selected);
            smallText(g, x, sy, "Cap", k == null ? "..." : k.marketCap() > 0 ? "$" + Money.compact(k.marketCap()) : "-");
            smallText(g, x + half, sy, "P/E", k == null ? "..." : k.pe() > 0 ? String.format(Locale.US, "%.1f", k.pe()) : "-");
            smallText(g, x, sy + 10, "Vol", k == null ? "..." : Money.compact(k.volume() > 0 ? k.volume() : k.averageVolume()));
            smallText(g, x + half, sy + 10, "52w", k == null ? "..." : k.yearHigh() > 0 ? yearRange(k) : "-");
            if (overStats && k != null) g.setComponentTooltipForNextFrame(font, KeyStatsTip.lines(k), mouseX, mouseY);
        } else {
            smallStat(g, x, sy, "Open", q.open());
            smallStat(g, x + half, sy, "High", q.high());
            smallStat(g, x, sy + 10, "Low", q.low());
            smallStat(g, x + half, sy + 10, "Prev", q.previousClose());
            if (overStats) g.setTooltipForNextFrame(font, Component.literal("Click for market cap, P/E, volume and the year's range"), mouseX, mouseY);
        }

        MarketView.Stake stake = MarketView.stake(selected);
        boolean owns = stake != null && !stake.owed();
        int oy = sy + 23;
        if (stake != null) {
            g.text(font, (owns ? "You own " : "Short ") + Money.shares(stake.shares()) + " @ " + Money.usd(stake.averagePrice()), x, oy,
                    Theme.TEXT, Theme.SHADOW);
            BigDecimal gainPct = BigDecimal.valueOf(stake.gainPercent()).setScale(1, RoundingMode.HALF_UP);
            String valueText = (owns ? "Value " : "Owe ") + Money.usd(stake.value());
            String gainText = Money.signedUsd(stake.gain());
            String withPercent = gainText + " (" + (gainPct.signum() >= 0 ? "+" : "") + gainPct.toPlainString() + "%)";
            // Big amounts don't fit beside each other: first the percent goes, then the cents.
            if (font.width(valueText) + font.width(withPercent) + 4 <= TICKET_W) {
                gainText = withPercent;
            } else if (font.width(valueText) + font.width(gainText) + 4 > TICKET_W) {
                valueText = valueText.substring(0, valueText.length() - 3);
                gainText = gainText.substring(0, gainText.length() - 3);
            }
            g.text(font, valueText, x, oy + 10, Theme.LABEL, Theme.SHADOW);
            right(g, gainText, x + TICKET_W, oy + 10, stake.gain().signum() >= 0 ? Theme.GREEN : Theme.RED);
            if (owns) drawProtection(g, x, oy + 20, q, mouseX, mouseY);
            else drawBorrowing(g, x, oy + 20, mouseX, mouseY);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, oy, Theme.LABEL, Theme.SHADOW);
            // Cash held for limit buys can't be spent, so show what's free.
            boolean held = LimitTicket.heldCash().signum() > 0;
            g.text(font, (held ? "Free cash " : "Cash ") + Money.usd(LimitTicket.freeCash()), x, oy + 10, Theme.LABEL, Theme.SHADOW);
            if (ClientMarketData.rules().allowsShorts()) {
                g.text(font, font.plainSubstrByWidth("Can short " + Money.usd(ClientMarketData.shortRoom()), TICKET_W), x, oy + 20, Theme.DIM, Theme.SHADOW);
                if (mouseX >= x && mouseX < x + TICKET_W && mouseY >= oy + 19 && mouseY < oy + 29) {
                    g.setTooltipForNextFrame(font.split(Component.literal("How much stock you can still sell short: this account's limit is "
                            + ClientMarketData.rules().shortPercent() + "% of its net worth."), 200), mouseX, mouseY);
                }
            }
        }

        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        List<Payloads.OrderEntry> open = LimitTicket.ordersFor(selected);
        String ordersNote = open.isEmpty() ? "" : open.size() + (open.size() == 1 ? " open order" : " open orders") + " for " + selected;
        LimitTicket.Kind kind = LimitTicket.current(false);
        if (kind == LimitTicket.Kind.ALERT) {
            g.text(font, "Tell me", x, low(194), Theme.LABEL, Theme.SHADOW);
            long count = LimitTicket.alerts().stream().filter(a -> a.symbol().equals(selected)).count();
            String note = count > 0 ? count + (count == 1 ? " alert" : " alerts") + " for " + selected : "A price, or a move like 5%";
            g.text(font, font.plainSubstrByWidth(note, TICKET_W), x, low(226), count > 0 ? Theme.GOLD : Theme.DIM, Theme.SHADOW);
        } else if (kind == LimitTicket.Kind.REPEAT) {
            g.text(font, "Buy it", x, low(194), Theme.LABEL, Theme.SHADOW);
            long count = LimitTicket.recurring().stream().filter(r -> r.symbol().equals(selected)).count();
            String estimate = MarketView.estimate(q, amountBox.getValue(), true);
            String note = !estimate.isEmpty() ? estimate + " each time" : count > 0 ? count + (count == 1 ? " recurring buy" : " recurring buys")
                    : "Skipped if you're short on cash";
            g.text(font, font.plainSubstrByWidth(note, TICKET_W), x, low(226), estimate.isEmpty() && count > 0 ? Theme.GOLD : Theme.DIM, Theme.SHADOW);
        } else if (LimitTicket.isStop(kind)) {
            // Row B holds the stop price (or trail) and how long the stop lasts; what it would do goes under the buttons.
            g.text(font, kind == LimitTicket.Kind.TRAILING ? "Trail %" : "Stop at", x, low(194), Theme.LABEL, Theme.SHADOW);
            String problem = !owns ? "You don't own any " + selected : LimitTicket.stopProblem(kind, limitBox.getValue(), q);
            String note = problem != null ? problem : LimitTicket.stopEstimate(kind, limitBox.getValue(), q);
            g.text(font, font.plainSubstrByWidth(note, TICKET_W), x, low(226), problem != null ? Theme.RED : Theme.LABEL, Theme.SHADOW);
            if (problem == null && mouseX >= x && mouseX < x + TICKET_W && mouseY >= low(224) && mouseY < low(236)) {
                String tip = kind == LimitTicket.Kind.TRAILING
                        ? "The stop starts this far under the price and rises with every new high, never down. If " + selected
                        + " falls that far from its high, your shares sell at the market price."
                        : "If " + selected + " falls to your stop, your shares sell at the market price then. After a sudden drop "
                        + "(like overnight) that can be under the stop.";
                g.setTooltipForNextFrame(font.split(Component.literal(tip + " Stops work while you're offline."), 220), mouseX, mouseY);
            }
        } else if (LimitTicket.active()) {
            // Row B holds the price per share and how long the order lasts; the estimate goes under the buttons.
            g.text(font, "$/share", x, low(194), Theme.LABEL, Theme.SHADOW);
            String estimate = LimitTicket.estimate(amountBox.getValue(), ClientMarketData.dollarMode, limitBox.getValue());
            if (!estimate.isEmpty()) {
                g.text(font, font.plainSubstrByWidth(estimate, TICKET_W), x, low(226), Theme.LABEL, Theme.SHADOW);
            } else if (!ordersNote.isEmpty()) {
                g.text(font, ordersNote, x, low(226), Theme.GOLD, Theme.SHADOW);
            } else {
                g.text(font, font.plainSubstrByWidth("Fills at your price or better", TICKET_W), x, low(226), Theme.DIM, Theme.SHADOW);
            }
        } else {
            if (ClientMarketData.seasonOver()) {
                g.text(font, "The season is over.", x, low(194), Theme.RED, Theme.SHADOW);
            } else if (snap != null && !ClientMarketData.tradingAllowed()) {
                String closed = LimitTicket.allowed() ? "Closed. Use a Limit order." : "Market closed for now.";
                g.text(font, closed, x, low(194), Theme.RED, Theme.SHADOW);
                if (mouseX >= x && mouseX < x + TICKET_W && mouseY >= low(192) && mouseY < low(204)) {
                    g.setTooltipForNextFrame(font, Component.translatable(LimitTicket.allowed() ? "screen.stockmarket.closed_limit.tip"
                            : "screen.stockmarket.trading_closed"), mouseX, mouseY);
                }
            } else {
                String estimate = MarketView.estimate(q, amountBox.getValue(), ClientMarketData.dollarMode);
                if (!estimate.isEmpty()) g.text(font, font.plainSubstrByWidth(estimate, TICKET_W), x, low(194), Theme.LABEL, Theme.SHADOW);
            }
            int dayTrades = ClientMarketData.portfolio() == null ? -1 : ClientMarketData.portfolio().dayTradesLeft();
            if (!ordersNote.isEmpty()) {
                g.text(font, ordersNote, x, low(226), Theme.GOLD, Theme.SHADOW);
            } else if (dayTrades >= 0) {
                g.text(font, dayTrades + " of " + DayTrades.MAX + " day trades left", x, low(226), dayTrades > 0 ? Theme.DIM : Theme.RED, Theme.SHADOW);
                if (mouseX >= x && mouseX < x + TICKET_W && mouseY >= low(224) && mouseY < low(236)) {
                    g.setTooltipForNextFrame(font.split(Component.literal("This season uses the day trade rule: under " + Money.usd(DayTrades.MIN_WORTH)
                            + ", an account can get into a stock and out of it on the same day " + DayTrades.MAX + " times in "
                            + DayTrades.BUSINESS_DAYS + " business days."), 200), mouseX, mouseY);
                }
            }
        }
    }

    /** The line under a short: its borrow fee, or a warning when the account is close to an automatic buyback. */
    private void drawBorrowing(GuiGraphicsExtractor g, int x, int y, int mouseX, int mouseY) {
        Payloads.ShortEntry s = ClientMarketData.shortOf(selected);
        if (s == null) return;
        boolean over = mouseX >= x && mouseX < x + TICKET_W && mouseY >= y - 1 && mouseY < y + 9;
        double safety = ClientMarketData.shortSafety();
        boolean warn = safety < Shorts.WARN_PERCENT;
        boolean free = s.rate() <= 0 || !ClientMarketData.rules().borrowFees();
        String line = warn ? String.format(Locale.US, "Buyback under %d%% (now %.0f%%)", Shorts.CALL_PERCENT, Math.max(0, safety))
                : free ? "No borrow fee" : "Fee " + Shorts.rateText(s.rate()) + "/yr, paid " + Money.usd(new BigDecimal(s.fees()));
        g.text(font, font.plainSubstrByWidth(line, TICKET_W), x, y, warn ? Theme.RED : Theme.DIM, Theme.SHADOW);
        if (!over) return;
        String fee = free ? "" : "Borrowing these shares costs " + Shorts.rateText(s.rate()) + " of their value a year, about "
                + Money.usd(Shorts.nightly(MarketView.stake(selected).value(), s.rate()).setScale(2, RoundingMode.HALF_UP))
                + " a night, taken from your cash. ";
        g.setTooltipForNextFrame(font.split(Component.literal(fee + "If your net worth falls under " + Shorts.CALL_PERCENT
                + "% of what you're short, shares are bought back automatically. You're at "
                + (safety > 999 ? "over 999" : String.format(Locale.US, "%.0f", Math.max(0, safety))) + "% now."), 220), mouseX, mouseY);
    }

    /**
     * The ticket's protection line under what the player owns: their highest stop with an X to
     * cancel it, or a link to add one.
     */
    private void drawProtection(GuiGraphicsExtractor g, int x, int y, Payloads.QuoteEntry q, int mouseX, int mouseY) {
        if (!LimitTicket.stopsAllowed() && LimitTicket.stopsFor(selected).isEmpty()) return;
        List<Payloads.OrderEntry> stops = LimitTicket.stopsFor(selected);
        String symbol = selected;
        if (stops.isEmpty()) {
            drawShield(g, x, y + 1, Theme.DIM);
            g.text(font, "No stop-loss", x + 8, y, Theme.DIM, Theme.SHADOW);
            if (LimitTicket.stopsAllowed()) {
                String add = "+ Add stop";
                int ax = x + TICKET_W - font.width(add);
                boolean over = mouseX >= ax - 2 && mouseX < x + TICKET_W && mouseY >= y - 1 && mouseY < y + 9;
                g.text(font, add, ax, y, over ? Theme.TEXT : Theme.ACCENT, Theme.SHADOW);
                hits.add(new Hit(ax - 2, y - 1, x + TICKET_W, y + 9, () -> openStop(symbol)));
                if (over) {
                    g.setTooltipForNextFrame(font.split(Component.literal("Set a stop-loss: your shares sell if " + symbol
                            + " falls to a price you pick, even while you're offline."), 200), mouseX, mouseY);
                }
            }
            return;
        }
        Payloads.OrderEntry first = stops.get(0);
        // One stop: its price and how far under the price it is. More: the highest, which sells first.
        String line = stops.size() == 1 ? LimitTicket.stopLine(first, q)
                : "Stops " + Money.usd(LimitTicket.stopPrice(first)) + " +" + (stops.size() - 1) + " more";
        boolean overX = mouseX >= x + TICKET_W - 10 && mouseX < x + TICKET_W && mouseY >= y - 1 && mouseY < y + 9;
        drawShield(g, x, y + 1, Theme.GOLD);
        g.text(font, font.plainSubstrByWidth(line, TICKET_W - 20), x + 8, y, Theme.GOLD, Theme.SHADOW);
        g.text(font, "\u2715", x + TICKET_W - 7, y, overX ? Theme.RED : Theme.DIM, Theme.SHADOW);
        hits.add(new Hit(x + TICKET_W - 10, y - 1, x + TICKET_W, y + 9,
                () -> LimitTicket.cancel(first.id())));
        if (overX) {
            g.setTooltipForNextFrame(font, Component.literal("Cancel " + LimitTicket.noun(first) + " #" + first.id()), mouseX, mouseY);
        } else if (mouseX >= x && mouseX < x + TICKET_W - 10 && mouseY >= y - 1 && mouseY < y + 9) {
            List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
            for (Payloads.OrderEntry o : stops) {
                tip.addAll(font.split(Component.literal(LimitTicket.noun(o).substring(0, 1).toUpperCase(Locale.ROOT)
                        + LimitTicket.noun(o).substring(1) + " #" + o.id() + ": " + LimitTicket.describe(o)), 220));
            }
            tip.addAll(font.split(Component.literal("Held shares can't be sold until the stop is cancelled.").withColor(0xA0A8B0), 220));
            g.setTooltipForNextFrame(tip, mouseX, mouseY);
        }
    }

    /** A small shield, 5 pixels wide: a stock with a stop-loss. */
    static void drawShield(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x, y, x + 5, y + 4, color);
        g.fill(x + 1, y + 4, x + 4, y + 5, color);
        g.fill(x + 2, y + 5, x + 3, y + 6, color);
    }

    private void smallStat(GuiGraphicsExtractor g, int x, int y, String label, double value) {
        smallText(g, x, y, label, value > 0 ? Money.usd(value) : "-");
    }

    private void smallText(GuiGraphicsExtractor g, int x, int y, String label, String value) {
        g.text(font, label, x, y, Theme.DIM, false);
        g.text(font, value, x + 26, y, Theme.LABEL, false);
    }

    /** "164-260", whole dollars unless the stock is cheap, to fit half the ticket. */
    private static String yearRange(Payloads.KeyStats k) {
        String format = k.yearHigh() < 10 ? "%.2f-%.2f" : "%.0f-%.0f";
        return String.format(Locale.US, format, k.yearLow(), k.yearHigh());
    }

    // ------------------------------------------------------------------------------------- news

    private static final int MOVER_H = 11;
    private static final int NEWS_H = 22;
    private final List<String> moverRows = new ArrayList<>();
    private List<Payloads.NewsItem> shownNews = List.of();

    private int newsListTop() {
        return top + 76;
    }

    private int newsRows() {
        return (top + H - 20 - newsListTop()) / NEWS_H;
    }

    private void drawNews(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        int colW = 156;
        Payloads.NewsData market = ClientMarketData.news("");
        Payloads.NewsData data = newsSymbol.isEmpty() ? market : ClientMarketData.news(newsSymbol);

        // Left: today's biggest movers.
        moverRows.clear();
        g.text(font, "Top movers today", x, top + 48, Theme.TEXT, Theme.SHADOW);
        int y = top + 60;
        if (market == null) {
            g.text(font, "Loading...", x, y, Theme.DIM, Theme.SHADOW);
        } else {
            y = drawMovers(g, "Gainers", market.gainers(), x, y, colW, Theme.GREEN, mouseX, mouseY);
            y = drawMovers(g, "Losers", market.losers(), x, y + 3, colW, Theme.RED, mouseX, mouseY);
            if (!market.moversNote().isEmpty()) g.text(font, font.plainSubstrByWidth(market.moversNote(), colW), x, top + H - 30, Theme.DIM, false);
        }
        g.fill(left + 170, top + 44, left + 171, top + H - 20, Theme.BORDER);

        // Right: whose headlines these are, then the headlines.
        int nx = left + 176;
        int nw = W - 8 - (nx - left);
        drawNewsTitle(g, market, nx, top + 64, nw);
        shownNews = data == null ? List.of() : data.items();
        if (data == null) {
            g.text(font, "Loading headlines...", nx, newsListTop() + 4, Theme.DIM, Theme.SHADOW);
            return;
        }
        if (shownNews.isEmpty()) {
            String msg = !data.error().isEmpty() ? data.error()
                    : newsSymbol.isEmpty() ? "No headlines right now." : "No recent headlines for " + newsSymbol + ".";
            g.textWithWordWrap(font, Component.literal(msg), nx, newsListTop() + 4, nw, Theme.DIM, Theme.SHADOW);
            return;
        }
        int rows = newsRows();
        newsScroll = Math.max(0, Math.min(newsScroll, shownNews.size() - rows));
        for (int i = 0; i < rows && i + newsScroll < shownNews.size(); i++) {
            Payloads.NewsItem n = shownNews.get(i + newsScroll);
            int ry = newsListTop() + i * NEWS_H;
            boolean hover = mouseX >= nx && mouseX < nx + nw && mouseY >= ry && mouseY < ry + NEWS_H;
            if (hover) g.fill(nx - 2, ry - 1, nx + nw + 2, ry + NEWS_H - 1, Theme.HOVER);
            g.text(font, ellipsize(n.headline(), nw), nx, ry + 1, Theme.TEXT, false);
            String meta = n.source() + "  \u2022  " + ago(n.time()) + (n.related().isEmpty() ? "" : "  \u2022  " + n.related().replace(",", " "));
            g.text(font, font.plainSubstrByWidth(meta, nw), nx, ry + 11, Theme.DIM, false);
            if (hover) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>(font.split(Component.literal(n.headline()).withColor(0xFFFFFF), 220));
                if (!n.summary().isEmpty()) tip.addAll(font.split(Component.literal(n.summary()).withColor(0xA0A8B0), 220));
                if (!n.url().isEmpty()) tip.addAll(font.split(Component.literal("Click to open in your browser").withColor(0x66DDFF), 220));
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            }
        }
        drawScrollbar(g, listArea(), newsScroll, mouseX, mouseY);
    }

    /**
     * The line over the headlines: "Market headlines", or the stock's ticker, name and move today,
     * with the name taken from its price or from today's movers.
     */
    private void drawNewsTitle(GuiGraphicsExtractor g, Payloads.NewsData market, int x, int y, int w) {
        if (newsSymbol.isEmpty()) {
            g.text(font, "Market headlines", x, y, Theme.TEXT, Theme.SHADOW);
            return;
        }
        Payloads.QuoteEntry q = ClientMarketData.quote(newsSymbol);
        String name = q != null ? q.name() : "";
        if (name.isEmpty() && market != null) {
            for (List<Payloads.Mover> list : List.of(market.gainers(), market.losers())) {
                for (Payloads.Mover m : list) if (m.symbol().equals(newsSymbol)) name = m.name();
            }
        }
        String move = q != null && q.previousClose() > 0 ? ChartView.arrow(q.changePercent()) + " " + Money.percent(q.changePercent()) : "";
        if (!move.isEmpty()) right(g, move, x + w, y, q.changePercent() > 0 ? Theme.GREEN : q.changePercent() < 0 ? Theme.RED : Theme.LABEL);
        g.text(font, newsSymbol, x, y, Theme.ACCENT, Theme.SHADOW);
        int nameX = x + font.width(newsSymbol) + 5;
        int room = x + w - nameX - (move.isEmpty() ? 0 : font.width(move) + 6);
        g.text(font, ellipsize(name.isEmpty() ? "news" : name, room), nameX, y, Theme.LABEL, Theme.SHADOW);
    }

    private int drawMovers(GuiGraphicsExtractor g, String title, List<Payloads.Mover> movers, int x, int y, int w, int color,
                           int mouseX, int mouseY) {
        g.text(font, title, x, y, color, Theme.SHADOW);
        y += 11;
        if (movers.isEmpty()) {
            g.text(font, "None yet", x + 4, y, Theme.DIM, false);
            return y + MOVER_H;
        }
        for (Payloads.Mover m : movers) {
            boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y - 1 && mouseY < y + MOVER_H - 1;
            // The stock whose headlines are showing stays lit.
            if (m.symbol().equals(newsSymbol)) {
                g.fill(x - 2, y - 1, x + w + 2, y + MOVER_H - 1, Theme.SELECTED);
            } else if (hover) {
                g.fill(x - 2, y - 1, x + w + 2, y + MOVER_H - 1, Theme.HOVER);
            }
            if (hover) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
                if (!m.name().isEmpty()) tip.addAll(font.split(Component.literal(m.name()), 200));
                tip.addAll(font.split(Component.literal("Click for its news. Right-click to open it on the Market tab.").withColor(0xA0A8B0), 200));
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            }
            g.text(font, m.symbol(), x + 2, y, Theme.ACCENT, false);
            right(g, Money.usd(m.price()), x + 100, y, Theme.TEXT);
            right(g, ChartView.arrow(m.changePercent()) + " " + Money.percent(m.changePercent()), x + w, y, color);
            moverRows.add(y + ":" + m.symbol());
            y += MOVER_H;
        }
        return y;
    }

    /**
     * A click on one of today's movers shows that stock's headlines; a right-click opens the stock
     * on the Market tab.
     */
    private boolean moverClicked(double mx, double my, int button) {
        int x = left + 8;
        if (mx >= x && mx < x + 156) {
            for (String row : moverRows) {
                int ry = Integer.parseInt(row.substring(0, row.indexOf(':')));
                if (my >= ry - 1 && my < ry + MOVER_H - 1) {
                    String symbol = row.substring(row.indexOf(':') + 1);
                    if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                        pick(symbol);
                        switchTab(Tab.MARKET);
                    } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                        showNews(symbol);
                    } else {
                        return false;
                    }
                    return true;
                }
            }
        }
        return false;
    }

    /** Opens a headline's story in the browser, after Minecraft's usual "open this link?" check. */
    private void openHeadline(Payloads.NewsItem item) {
        String url = item.url();
        if (!url.startsWith("https://")) return;
        try {
            net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, java.net.URI.create(url));
        } catch (IllegalArgumentException ignored) {
            // bad link from the feed
        }
    }

    private static String ago(long epochSeconds) {
        if (epochSeconds <= 0) return "";
        long mins = Math.max(0, (System.currentTimeMillis() / 1000 - epochSeconds) / 60);
        if (mins < 60) return mins + "m ago";
        if (mins < 48 * 60) return (mins / 60) + "h ago";
        return (mins / 1440) + "d ago";
    }

    private void drawBank(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 8;
        Payloads.Portfolio p = ClientMarketData.portfolio();
        g.text(font, "Cash balance", x, top + 48, Theme.LABEL, Theme.SHADOW);
        g.text(font, Money.usd(ClientMarketData.cash()), x, top + 60, Theme.TEXT, Theme.SHADOW);
        if (p != null) {
            BigDecimal realized = new BigDecimal(p.realizedProfit());
            g.text(font, "Realized profit ", x, top + 74, Theme.LABEL, Theme.SHADOW);
            g.text(font, Money.signedUsd(realized), x + font.width("Realized profit "), top + 74, realized.signum() >= 0 ? Theme.GREEN : Theme.RED, Theme.SHADOW);
            BigDecimal dividends = new BigDecimal(p.dividends());
            BigDecimal fees = new BigDecimal(p.borrowFees());
            if (mouseX >= x && mouseX < x + 156 && mouseY >= top + 72 && mouseY < top + 84) {
                g.setTooltipForNextFrame(font.split(Component.literal("What you've locked in by selling"
                        + (fees.signum() > 0 ? ", after " + Money.usd(fees) + " in borrow fees for shorts" : "")
                        + (dividends.signum() != 0 ? ". Dividends are part of it" : "") + "."), 200), mouseX, mouseY);
            }
            if (dividends.signum() > 0) {
                right(g, "Dividends", x + 156, top + 48, Theme.LABEL);
                right(g, Money.signedUsd(dividends), x + 156, top + 60, Theme.GREEN);
            }
        }
        g.fill(x, top + 88, x + 156, top + 89, Theme.BORDER);
        if (p != null && p.exchangeEnabled()) {
            g.text(font, "Emerald exchange", x, top + 94, Theme.GOLD, Theme.SHADOW);
            g.text(font, "1 = " + Money.usd(new BigDecimal(p.dollarsPerEmerald())) + "  \u2022  you carry " + p.emeraldsInInventory(), x, top + 108, Theme.LABEL, Theme.SHADOW);
            int typed = parseCount(emeraldBox.getValue());
            if (typed > 0) {
                String preview = typed + " = " + Money.usd(new BigDecimal(p.dollarsPerEmerald()).multiply(BigDecimal.valueOf(typed)));
                g.text(font, preview, x, top + 182, Theme.LABEL, Theme.SHADOW);
            }
        } else {
            g.textWithWordWrap(font, Component.translatable(AccountMenu.inSeason() ? "screen.stockmarket.exchange_season"
                    : "screen.stockmarket.exchange_off"), x, top + 94, 156, Theme.LABEL, Theme.SHADOW);
        }

        int hx = left + 176;
        int hw = W - 8 - (hx - left);
        g.fill(hx - 6, top + 46, hx - 5, top + H - 20, Theme.BORDER);
        g.text(font, "Recent activity", hx, top + 48, Theme.TEXT, Theme.SHADOW);
        g.text(font, "When", hx, top + 62, Theme.LABEL, Theme.SHADOW);
        g.text(font, "Action", hx + 48, top + 62, Theme.LABEL, Theme.SHADOW);
        g.text(font, "Detail", hx + 98, top + 62, Theme.LABEL, Theme.SHADOW);
        right(g, "Amount", hx + hw, top + 62, Theme.LABEL);
        g.fill(hx, top + 71, hx + hw, top + 72, Theme.BORDER);
        List<Payloads.Activity> history = ClientMarketData.activity();
        if (history.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.no_activity"), hx, top + 76, hw, Theme.LABEL, Theme.SHADOW);
            return;
        }
        int rows = bankRows();
        scroll = Math.max(0, Math.min(scroll, history.size() - rows));
        for (int i = 0; i < rows && i + scroll < history.size(); i++) {
            Payloads.Activity a = history.get(i + scroll);
            int ry = top + 76 + i * ROW_H;
            BigDecimal amount = new BigDecimal(a.amount());
            Instant when = Instant.ofEpochMilli(a.time());
            g.text(font, shortWhen(when), hx, ry, Theme.LABEL, Theme.SHADOW);
            g.text(font, font.plainSubstrByWidth(a.action(), 46), hx + 48, ry, Theme.TEXT, Theme.SHADOW);
            String amountText = amount.signum() == 0 ? "" : Money.signedUsd(amount); // a split moves no money
            int detailW = hw - 98 - font.width(amountText) - 4;
            g.text(font, ellipsize(a.detail(), detailW), hx + 98, ry, Theme.TEXT, Theme.SHADOW);
            right(g, amountText, hx + hw, ry, amount.signum() >= 0 ? Theme.GREEN : Theme.RED);
            if (mouseX >= hx && mouseX < hx + hw && mouseY >= ry - 1 && mouseY < ry + ROW_H - 1) {
                g.setTooltipForNextFrame(font, Component.literal(WHEN.format(when) + ": " + a.action() + " "
                        + a.detail() + " (" + amountText + ")"), mouseX, mouseY);
            }
        }
        drawScrollbar(g, listArea(), scroll, -1000, -1000);
    }

    /** The time for today's entries, otherwise the date. The row's tooltip has both. */
    private static String shortWhen(Instant when) {
        ZoneId zone = ZoneId.systemDefault();
        boolean today = when.atZone(zone).toLocalDate().equals(java.time.LocalDate.now(zone));
        return (today ? WHEN_TIME : WHEN_DAY).format(when);
    }

    private int bankRows() {
        return (top + H - 22 - (top + 76)) / ROW_H;
    }

    // -------------------------------------------------------------------------------- helpers

    private void stat(GuiGraphicsExtractor g, int x, String label, String value, int color) {
        g.text(font, label, x, top + 46, Theme.LABEL, Theme.SHADOW);
        g.text(font, value, x, top + 57, color, Theme.SHADOW);
    }

    private void right(GuiGraphicsExtractor g, String text, int rightX, int y, int color) {
        g.text(font, text, rightX - font.width(text), y, color, Theme.SHADOW);
    }

    private int headerColor(MarketView.Sort column, int x1, int x2, int y, int mouseX, int mouseY) {
        if (mouseX >= x1 && mouseX < x2 && mouseY >= y - 2 && mouseY < y + 9) return Theme.TEXT;
        return view.sort == column ? Theme.ACCENT : Theme.LABEL;
    }

    private void rowBackground(GuiGraphicsExtractor g, String symbol, int x, int ry, int mouseX, int mouseY) {
        if (symbol.equals(selected)) {
            g.fill(x, ry, x + LIST_W, ry + ROW_H, Theme.SELECTED);
        } else if (mouseX >= x && mouseX < x + LIST_W && mouseY >= ry && mouseY < ry + ROW_H) {
            g.fill(x, ry, x + LIST_W, ry + ROW_H, Theme.HOVER);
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
            for (int px = x; px < x + w; px += 4) g.fill(px, by, px + 2, by + 1, Theme.DIM);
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

    /** Width of the star column at the right end of each market row. */
    private static final int STAR_W = 12;
    /** Where the Portfolio list's Stop cell starts, from the list's left edge. */
    private static final int STOP_CELL = 190;

    /**
     * One list on screen: {@code rows} visible rows of {@code unit} pixels each, out of {@code total}.
     * The list scrolls by whole rows.
     */
    private record ListArea(int x, int y, int w, int rows, int unit, int total) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + rows * unit;
        }

        boolean scrollable() {
            return total > rows;
        }

        int maxScroll() {
            return Math.max(0, total - rows);
        }

        int trackH() {
            return rows * unit;
        }

        int thumbH() {
            return Math.max(10, trackH() * rows / Math.max(1, total));
        }

        int thumbY(int scroll) {
            return y + (trackH() - thumbH()) * Math.max(0, Math.min(scroll, maxScroll())) / Math.max(1, maxScroll());
        }

        /** Where the scroll bar can be grabbed: a little wider than the bar, so it's easy to hit. */
        boolean overBar(double mx, double my) {
            return scrollable() && mx >= x + w - 1 && mx < x + w + 6 && my >= y && my < y + trackH();
        }

        /** The scroll position that puts the top of the thumb at {@code thumbTop}. */
        int scrollForThumb(double thumbTop) {
            int range = trackH() - thumbH();
            if (range <= 0) return 0;
            return (int) Math.round((thumbTop - y) * maxScroll() / range);
        }
    }

    /** The list on the current tab, or null when it has none. */
    private ListArea listArea() {
        int x = left + 8;
        return switch (tab) {
            case PORTFOLIO -> new ListArea(x, listTop(), LIST_W, visibleRows(), ROW_H, MarketView.stakes().size());
            case MARKET -> new ListArea(x, listTop(), LIST_W, visibleRows(), ROW_H, marketRows().size());
            case ORDERS -> new ListArea(x, listTop(), LIST_W, visibleRows(), ROW_H, orderFilter == OrderFilter.ALERTS ? LimitTicket.alerts().size()
                    : orderFilter == OrderFilter.REPEAT ? LimitTicket.recurring().size() : shownOrders().size());
            case NEWS -> new ListArea(left + 176, newsListTop(), W - 8 - 176, newsRows(), NEWS_H, shownNews.size());
            case BANK -> new ListArea(left + 176, top + 76, W - 8 - 176, bankRows(), ROW_H, ClientMarketData.activity().size());
        };
    }

    private int listScroll() {
        return tab == Tab.NEWS ? newsScroll : scroll;
    }

    private void setListScroll(ListArea area, int value) {
        int v = Math.max(0, Math.min(value, area.maxScroll()));
        if (tab == Tab.NEWS) newsScroll = v;
        else scroll = v;
    }

    /** A thin bar beside a list that can be dragged, or clicked to jump. Lights up under the mouse. */
    private void drawScrollbar(GuiGraphicsExtractor g, ListArea area, int scroll, int mouseX, int mouseY) {
        if (area == null || !area.scrollable()) return;
        int bx = area.x() + area.w() + 1;
        g.fill(bx, area.y(), bx + 2, area.y() + area.trackH(), Theme.TRACK);
        int ty = area.thumbY(scroll);
        boolean hot = draggingBar || area.overBar(mouseX, mouseY);
        g.fill(bx, ty, bx + 2, ty + area.thumbH(), hot ? Theme.THUMB_HOT : Theme.THUMB);
    }

    /** What a click on this spot of the current list does (pick a stock, cancel an order, open a story), or null. */
    private Runnable listClickAction(ListArea area, double mx, double my) {
        int index = listScroll() + (int) ((my - area.y()) / area.unit());
        int x = left + 8;
        switch (tab) {
            case ORDERS -> {
                if (orderFilter == OrderFilter.ALERTS || orderFilter == OrderFilter.REPEAT) {
                    boolean alerts = orderFilter == OrderFilter.ALERTS;
                    if (index < 0 || index >= (alerts ? LimitTicket.alerts().size() : LimitTicket.recurring().size())) return null;
                    int id = alerts ? LimitTicket.alerts().get(index).id() : LimitTicket.recurring().get(index).id();
                    String symbol = alerts ? LimitTicket.alerts().get(index).symbol() : LimitTicket.recurring().get(index).symbol();
                    if (mx >= x + LIST_W - 12) return () -> LimitTicket.cancel(id);
                    return () -> pick(symbol);
                }
                List<Payloads.OrderEntry> orders = shownOrders();
                if (index < 0 || index >= orders.size()) return null;
                Payloads.OrderEntry o = orders.get(index);
                if (mx >= x + LIST_W - 12) return () -> LimitTicket.cancel(o.id());
                return o.isStop() ? () -> openStop(o.symbol()) : () -> pick(o.symbol());
            }
            case PORTFOLIO -> {
                List<MarketView.Stake> rows = MarketView.stakes();
                if (index < 0 || index >= rows.size()) return null;
                String symbol = rows.get(index).symbol();
                boolean stopCell = mx >= x + col(STOP_CELL) && !rows.get(index).owed() && (LimitTicket.stopsAllowed() || LimitTicket.protectedStock(symbol));
                return stopCell ? () -> openStop(symbol) : () -> pick(symbol);
            }
            case MARKET -> {
                List<Payloads.QuoteEntry> rows = marketRows();
                if (index < 0 || index >= rows.size()) return null;
                String symbol = rows.get(index).symbol();
                if (mx >= x + LIST_W - STAR_W) return () -> toggleFavorite(symbol);
                return () -> pick(symbol);
            }
            case NEWS -> {
                if (index < 0 || index >= shownNews.size()) return null;
                Payloads.NewsItem item = shownNews.get(index);
                return () -> openHeadline(item);
            }
            default -> {
                return null;
            }
        }
    }

    @Override
    protected void leaveWindows() {
        if (typingFilters() != null) typingFilters().stopTyping();
    }

    @Override
    protected boolean titleExtra(double mx, double my) {
        if (!overAccountChip(mx, my)) return false;
        menu = AccountMenu.open(accountChip[0], frameY + 2, accountChip[1], 10,
                () -> minecraft.gui.setScreen(app(ComputerDesktop.App.COMPETITIONS, computerPos)), font, width, height);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (frameClicked(event, doubleClick)) {
            if (typingFilters() != null) setFocused(null);
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && starAt(mx, my) != null) {
            openStarMenu(starAt(mx, my), (int) mx, (int) my - 5);
            return true;
        }
        if (ticketTab() && selected != null && starX >= 0 && mx >= starX - 1 && mx < starX + 10 && my >= starY - 2 && my < starY + 9) {
            toggleFavorite(selected);
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            for (Hit hit : hits) {
                if (hit.contains(mx, my)) {
                    hit.action().run();
                    return true;
                }
            }
        }
        if (tab == Tab.PORTFOLIO && worthX >= 0 && WorthChart.clicked(worthX, worthY, mx, my)) return true;
        if (ticketTab() && selected != null && chartW > 0) {
            int t = ChartView.tabAt(tabsX, tabsY, mx, my);
            if (t >= 0) {
                ticketRange = t;
                return true;
            }
            if (mx >= chartX && mx < chartX + chartW && my >= chartY && my < chartY + chartH) {
                openChartWindow();
                return true;
            }
        }
        if (tab == Tab.MARKET) {
            int x = left + 8;
            int hy = top + 66;
            if (my >= hy - 2 && my < hy + 9) {
                if (mx >= x && mx < x + col(56)) view.clickSort(MarketView.Sort.SYMBOL);
                else if (mx >= x + col(56) && mx < x + col(101)) view.clickSort(MarketView.Sort.PRICE);
                else if (mx >= x + col(101) && mx < x + col(151)) view.clickSort(MarketView.Sort.CHANGE);
                else return super.mouseClicked(event, doubleClick);
                return true;
            }
        }
        if (tab == Tab.NEWS && moverClicked(mx, my, event.button())) return true;
        // Lists: grab the scroll bar, or press a row. The row is clicked when the button comes up,
        // unless the mouse moved enough to drag the list instead.
        ListArea area = listArea();
        if (area != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (area.overBar(mx, my)) {
                draggingBar = true;
                int thumbY = area.thumbY(listScroll());
                if (my < thumbY || my >= thumbY + area.thumbH()) {
                    setListScroll(area, area.scrollForThumb(my - area.thumbH() / 2.0));
                }
                pressY = my;
                pressScroll = listScroll();
                return true;
            }
            if (area.contains(mx, my)) {
                pressedList = true;
                dragScrolling = false;
                pressY = my;
                pressScroll = listScroll();
                pressAction = listClickAction(area, mx, my);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menuKey(event)) return true;
        if (!event.isEscape() && typingFilters() != null) return typingFilters().keyPressed(event);
        for (EditBox box : List.of(searchBox, newsSearchBox)) {
            if (box.isFocused() && box.visible && event.isConfirmation()) {
                search(box);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        FiltersWindow open = typingFilters();
        return open != null ? menu == null && open.charTyped(event) : super.charTyped(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (frameScrolled(mouseX, mouseY, scrollX, scrollY)) return true;
        if (tab == Tab.NEWS) {
            newsScroll -= (int) Math.signum(scrollY);
            return true;
        }
        scroll -= (int) Math.signum(scrollY);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingBar || pressedList) {
            ListArea area = listArea();
            if (area == null) return true;
            if (draggingBar) {
                int range = area.trackH() - area.thumbH();
                if (range > 0) setListScroll(area, pressScroll + (int) Math.round((event.y() - pressY) * area.maxScroll() / range));
            } else {
                // Like a phone: the rows follow the mouse.
                if (!dragScrolling && Math.abs(event.y() - pressY) >= DRAG_START) dragScrolling = true;
                if (dragScrolling) setListScroll(area, pressScroll - (int) Math.round((event.y() - pressY) / area.unit()));
            }
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingBar) {
            draggingBar = false;
            return true;
        }
        if (pressedList) {
            Runnable action = dragScrolling ? null : pressAction;
            pressedList = false;
            dragScrolling = false;
            pressAction = null;
            if (action != null) action.run();
            return true;
        }
        return super.mouseReleased(event);
    }

    /** Cuts text to fit a width, ending in "..." when something was cut. */
    private String ellipsize(String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, width - font.width("...")).stripTrailing() + "...";
    }
}
