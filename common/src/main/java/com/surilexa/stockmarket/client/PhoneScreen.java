package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.market.Catalog;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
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
 * stocks you can browse by sector or saved list, search results, your open orders and stops, and
 * a page per stock with Buy and Sell (now or at a limit price) or a stop-loss. Charts, news, the
 * bank and trailing stops are on the Computer.
 */
public class PhoneScreen extends Screen implements ClientMarketData.SearchResultsListener {
    private enum Page { LIST, STOCK, RESULTS, BROWSE, ORDERS }

    private static final int W = 180;
    private static final int H = 250;
    private static final int ROW_H = 13;
    private static final int ORDER_H = 24;
    /** How far (in GUI pixels) a press on a list must move before it scrolls instead of tapping. */
    private static final int DRAG_START = 3;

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
    /** The open dropdown (Market/Limit or the order length); null when closed. */
    private DropdownMenu menu;
    /** A press on a list: it taps the row when the button comes up, unless the mouse moved far enough to scroll. */
    private boolean pressedList;
    private boolean dragScrolling;
    private boolean draggingBar;
    private double pressY;
    private int pressScroll;
    private Runnable pressAction;
    /** Height of the Browse page's content, for scrolling it. */
    private int browseContentH;

    private EditBox searchBox;
    private Button searchButton;
    private Button scopeButton;
    private Button rewardsButton;
    private final List<Button> filterButtons = new ArrayList<>();
    private Button ordersButton;
    private Button backButton;
    private Button kindButton;
    private Button modeButton;
    private Button buyButton;
    private Button sellButton;
    private Button stopAllButton;
    /** What Buy and Sell do, as their labels say. Kept together, so a tap never does anything else. */
    private Payloads.Side buySide = Payloads.Side.BUY;
    private Payloads.Side sellSide = Payloads.Side.SELL;
    private EditBox amountBox;
    private EditBox limitBox;
    private Button durationButton;
    private String limitFilledFor;
    private String shownDurationTip;
    private String shownPriceTip;

    /** Clickable areas drawn this frame on the Browse and stock pages. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    private final List<Hit> hits = new ArrayList<>();
    private final List<String> shownSymbols = new ArrayList<>();
    private List<String> lastWatch = List.of();
    private long lastWatchAt;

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

        // List page: what to browse, search, quick filters and the orders page.
        scopeButton = addRenderableWidget(Button.builder(Component.literal(""), b -> show(Page.BROWSE))
                .tooltip(Tooltip.create(Component.literal("Browse by sector (Tech, Games, Funds...) or open a saved list")))
                .bounds(x, top + 17, 74, 14).build());
        // A present is drawn on it.
        rewardsButton = addRenderableWidget(Button.builder(Component.literal(""), b -> RewardsScreen.open())
                .tooltip(Tooltip.create(Component.literal("Rewards: items you won in a season, to take out")))
                .bounds(x + 76, top + 17, 14, 14).build());
        searchBox = addRenderableWidget(new EditBox(font, x, top + 33, inner - 24, 14, Component.translatable("screen.stockmarket.search")));
        searchBox.setMaxLength(100);
        searchBox.setHint(Component.translatable("screen.stockmarket.search_hint"));
        searchButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.go"), b -> search())
                .bounds(x + inner - 22, top + 33, 22, 14).build());
        String[] labels = {"All", "\u25B2", "\u25BC", "Mine"};
        String[] tips = {"screen.stockmarket.filter.all.tip", "screen.stockmarket.filter.up.tip",
                "screen.stockmarket.filter.down.tip", "screen.stockmarket.filter.mine.tip"};
        int[] widths = {28, 24, 24, 30};
        MarketView.Filter[] filters = MarketView.Filter.values();
        int fx = x;
        for (int i = 0; i < filters.length; i++) {
            MarketView.Filter f = filters[i];
            filterButtons.add(addRenderableWidget(Button.builder(Component.literal(labels[i]), b -> {
                view.filter = f;
                scroll = 0;
            }).tooltip(Tooltip.create(Component.translatable(tips[i]))).bounds(fx, top + 50, widths[i], 14).build()));
            fx += widths[i] + 2;
        }
        ordersButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.tab.orders"), b -> show(Page.ORDERS))
                .tooltip(Tooltip.create(Component.literal("Your open orders and stops")))
                .bounds(fx, top + 50, x + inner - fx, 14).build());

        backButton = addRenderableWidget(Button.builder(Component.literal("< ").append(Component.translatable("screen.stockmarket.back")),
                b -> show(page == Page.STOCK ? backTo : Page.LIST)).bounds(x, top + 17, 50, 14).build());

        // Stock page: Market, Limit or Stop-loss (a dropdown), dollars or shares, amount; for Limit
        // and Stop-loss also the price and how long the order lasts (another dropdown).
        kindButton = addRenderableWidget(Button.builder(Component.literal(""), b -> toggleMenu(b, LimitTicket.kindOptions(true),
                        LimitTicket.kindIndex(true), this::setKind))
                .tooltip(Tooltip.create(Component.translatable("screen.stockmarket.limit.tip"))).bounds(x, top + 136, 50, 16).build());
        modeButton = addRenderableWidget(Button.builder(Component.literal(""), b -> ClientMarketData.dollarMode = !ClientMarketData.dollarMode)
                .bounds(x + 52, top + 136, 40, 16).build());
        amountBox = addRenderableWidget(new EditBox(font, x + 94, top + 136, inner - 94, 16, Component.translatable("screen.stockmarket.amount")));
        amountBox.setMaxLength(16);
        limitBox = addRenderableWidget(new EditBox(font, x + 44, top + 155, 44, 16, Component.translatable("screen.stockmarket.limit_price")));
        limitBox.setMaxLength(12);
        limitBox.setHint(Component.literal("Price"));
        limitBox.setTooltip(Tooltip.create(Component.translatable("screen.stockmarket.limit_price.tip")));
        durationButton = addRenderableWidget(Button.builder(Component.literal(""), b -> {
            if (LimitTicket.isStop(LimitTicket.current(true))) {
                toggleMenu(b, LimitTicket.stopDurationOptions(), LimitTicket.stopDurationIndex(), LimitTicket::pickStopDuration);
            } else {
                toggleMenu(b, LimitTicket.durationOptions(), LimitTicket.durationIndex(), LimitTicket::pickDuration);
            }
        }).bounds(x + 90, top + 155, inner - 90, 16).build());
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.buy"), b -> trade(buySide))
                .bounds(x, top + 175, inner / 2 - 2, 18).build());
        sellButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.sell"), b -> trade(sellSide))
                .bounds(x + inner / 2 + 2, top + 175, inner / 2 - 2, 18).build());
        // In Stop-loss mode Buy steps aside: Sell becomes Set stop, and Stop all protects every free share.
        stopAllButton = addRenderableWidget(Button.builder(Component.translatable("screen.stockmarket.stop_all"), b -> placeStop("all"))
                .bounds(x + inner / 2 + 2, top + 175, inner / 2 - 2, 18).build());

        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
        show(page);
    }

    private void show(Page next) {
        if (next == Page.STOCK && page != Page.STOCK) backTo = page == Page.RESULTS || page == Page.ORDERS ? page : Page.LIST;
        page = next;
        scroll = 0;
        menu = null;
        pressedList = dragScrolling = draggingBar = false;
        if (next == Page.STOCK) {
            amountBox.setValue("");
            setFocused(amountBox);
        }
        updateWidgets();
    }

    private void select(String symbol) {
        if (!symbol.equals(selected)) {
            limitBox.setValue("");
            limitFilledFor = null;
        }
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
        List<Payloads.SearchMatch> matches = SearchWindow.matches(r);
        if (matches.isEmpty()) {
            ClientMarketData.onFeedback(new Payloads.TradeFeedback(false, "No stocks match \"" + r.query() + "\""));
            return;
        }
        // An exact hit (its ticker, name or nickname) opens right away.
        if (matches.get(0).exact()) {
            page = Page.LIST;
            select(matches.get(0).symbol());
            return;
        }
        results = r;
        show(Page.RESULTS);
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

    /** Picks the order type from the dropdown. {@link #updateWidgets} fills in a starting price for it. */
    private void setKind(int index) {
        LimitTicket.pickKind(true, index);
        updateWidgets();
    }

    /** Sets a stop-loss on {@code shares} ("all" or a number) of the stock. */
    private void placeStop(String shares) {
        String stop = LimitTicket.stopText(limitBox.getValue());
        if (selected == null || stop.isEmpty() || shares.isEmpty()) return;
        String sent = shares.equals("all") ? "all" : MarketView.amount(shares, false);
        Services.NETWORK.sendToServer(new Payloads.OrderRequest(ClientMarketData.accountId(), selected, false, sent, stop,
                LimitTicket.stopHours(), Payloads.KIND_STOP));
    }

    /** Trades now, places a limit order in Limit mode, or sets a stop in Stop-loss mode. */
    private void trade(Payloads.Side side) {
        String amount = amountBox.getValue().trim();
        if (selected == null || amount.isEmpty()) return;
        if (LimitTicket.isStop(LimitTicket.current(true))) {
            placeStop(amount);
            return;
        }
        String sent = MarketView.amount(amount, ClientMarketData.dollarMode);
        if (LimitTicket.active()) {
            String limit = LimitTicket.limitText(limitBox.getValue());
            if (limit.isEmpty()) return;
            Services.NETWORK.sendToServer(new Payloads.OrderRequest(ClientMarketData.accountId(), selected, side == Payloads.Side.BUY, sent, limit,
                    LimitTicket.hours(), Payloads.KIND_LIMIT));
        } else {
            Services.NETWORK.sendToServer(new Payloads.TradeRequest(ClientMarketData.accountId(), selected, side, sent));
        }
    }

    @Override
    public void tick() {
        updateWidgets();
        sendWatch();
    }

    /** Tells the server what's on screen so it refreshes those prices first (see StockScreen#sendWatch). */
    private void sendWatch() {
        java.util.LinkedHashSet<String> want = new java.util.LinkedHashSet<>();
        if (page == Page.STOCK && selected != null) want.add(selected);
        want.addAll(shownSymbols);
        if (page == Page.LIST) want.addAll(view.missing());
        List<String> list = want.stream().limit(Payloads.WatchRequest.MAX).toList();
        long now = System.currentTimeMillis();
        boolean changed = !list.equals(lastWatch);
        if ((changed && now - lastWatchAt >= 1000) || (!list.isEmpty() && now - lastWatchAt >= 30_000)) {
            lastWatch = list;
            lastWatchAt = now;
            String open = page == Page.STOCK && selected != null ? selected : "";
            Services.NETWORK.sendToServer(new Payloads.WatchRequest(open, list));
        }
    }

    @Override
    public void removed() {
        Services.NETWORK.sendToServer(new Payloads.WatchRequest("", List.of()));
        super.removed();
    }

    private void updateWidgets() {
        boolean list = page == Page.LIST;
        boolean stock = page == Page.STOCK;
        scopeButton.visible = rewardsButton.visible = searchBox.visible = searchButton.visible = ordersButton.visible = list;
        scopeButton.setMessage(Component.literal(ellipsize(view.scopeLabel(), 56) + " \u25BE"));
        searchButton.active = !searchBox.getValue().isBlank();
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).visible = list;
            filterButtons.get(i).active = view.filter.ordinal() != i;
        }
        ordersButton.active = LimitTicket.allowed() || LimitTicket.stopsAllowed() || !LimitTicket.orders().isEmpty();
        backButton.visible = !list;

        LimitTicket.Kind kind = LimitTicket.current(true);
        boolean stop = LimitTicket.isStop(kind);
        boolean limit = kind == LimitTicket.Kind.LIMIT;
        // Stops always sell a number of shares.
        boolean dollars = ClientMarketData.dollarMode && !stop;
        Payloads.QuoteEntry quote = selected == null ? null : ClientMarketData.quote(selected);
        // A starting value once per stock and order type: the price for a limit, 5% under it for a stop.
        String fillKey = selected + "|" + kind;
        if (stock && (limit || stop) && quote != null && !fillKey.equals(limitFilledFor) && !limitBox.isFocused()) {
            limitBox.setValue(LimitTicket.startingValue(kind, quote));
            limitFilledFor = fillKey;
        }
        kindButton.setMessage(Component.literal(LimitTicket.kindLabel(kind) + " \u25BE"));
        modeButton.setMessage(Component.literal(dollars ? "In $" : "Shares"));
        modeButton.active = !stop;
        amountBox.setHint(Component.literal(dollars ? "Dollars" : "Shares"));
        durationButton.setMessage(Component.literal((stop ? LimitTicket.shortStopDurationLabel() : LimitTicket.shortDurationLabel()) + " \u25BE"));
        String durationTip = stop ? LimitTicket.stopDurationTip() : LimitTicket.durationTip();
        if (!durationTip.equals(shownDurationTip)) {
            shownDurationTip = durationTip;
            durationButton.setTooltip(Tooltip.create(Component.literal(durationTip)));
        }
        String priceTip = stop ? "Your stop price: if the stock falls to it, your shares sell at the market price."
                : Component.translatable("screen.stockmarket.limit_price.tip").getString();
        if (!priceTip.equals(shownPriceTip)) {
            shownPriceTip = priceTip;
            limitBox.setTooltip(Tooltip.create(Component.literal(priceTip)));
        }
        kindButton.visible = stock && LimitTicket.kinds(true).size() > 1;
        int x = left + 12;
        int inner = W - 24;
        modeButton.setX(kindButton.visible ? x + 52 : x);
        amountBox.setX(modeButton.getX() + 42);
        amountBox.setWidth(x + W - 24 - amountBox.getX());
        modeButton.visible = amountBox.visible = sellButton.visible = stock;
        // Stop-loss mode: Set stop on the left, Stop all on the right, no Buy.
        buyButton.visible = stock && !stop;
        stopAllButton.visible = stock && stop;
        sellButton.setX(stop ? x : x + inner / 2 + 2);
        // Trading now, a stock the player doesn't own can be sold short, and one they're short can be bought back.
        MarketView.Stake stake = selected == null ? null : MarketView.stake(selected);
        boolean now = kind == LimitTicket.Kind.MARKET;
        boolean owed = now && stake != null && stake.owed();
        boolean canShort = ClientMarketData.rules().allowsShorts();
        boolean offerShort = now && stake == null && canShort;
        buySide = owed ? Payloads.Side.SHORT : Payloads.Side.BUY;
        sellSide = owed ? Payloads.Side.COVER : offerShort ? Payloads.Side.SHORT : Payloads.Side.SELL;
        buyButton.setMessage(Component.translatable(owed ? "screen.stockmarket.short" : "screen.stockmarket.buy"));
        sellButton.setMessage(Component.translatable(stop ? "screen.stockmarket.set_stop" : owed ? "screen.stockmarket.cover"
                : offerShort ? "screen.stockmarket.short" : "screen.stockmarket.sell"));
        limitBox.visible = durationButton.visible = stock && (limit || stop);
        if (menu != null && !menu.anchorShown()) menu = null;
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        boolean canTrade = snap != null && (limit || stop || ClientMarketData.tradingAllowed()) && quote != null && !ClientMarketData.seasonOver();
        boolean hasAmount = !amountBox.getValue().isBlank();
        boolean hasLimit = stop ? LimitTicket.stopProblem(kind, limitBox.getValue(), quote) == null
                : !limit || !LimitTicket.limitText(limitBox.getValue()).isEmpty();
        boolean owns = stake != null && !stake.owed();
        // A stop needs shares that no other order holds yet.
        String blocked = stop ? LimitTicket.stopBlocked(selected) : null;
        buyButton.active = canTrade && hasAmount && hasLimit && (owed ? canShort : stake == null || owns);
        sellButton.active = canTrade && hasAmount && hasLimit && (owns || owed || offerShort) && blocked == null;
        stopAllButton.active = canTrade && hasLimit && owns && blocked == null;
        String stopTip = stop && blocked != null ? blocked
                : owed ? "Buy back shares you owe. Type all to buy back every one."
                : offerShort ? "Sell borrowed shares now and buy them back later. You gain if the price falls and lose if it rises. You can short up to "
                + Money.usd(ClientMarketData.shortRoom()) + " more." : null;
        if (!java.util.Objects.equals(stopTip, shownStopTip)) {
            shownStopTip = stopTip;
            Tooltip tip = stopTip == null ? null : Tooltip.create(Component.literal(stopTip));
            sellButton.setTooltip(tip);
            stopAllButton.setTooltip(tip);
        }
    }

    /** The tooltip on the right button (and Stop all), so it's only rebuilt when it changes. */
    private String shownStopTip;

    private int listTop() {
        return top + 79;
    }

    private int visibleRows() {
        return (top + H - 30 - listTop()) / ROW_H;
    }

    // --------------------------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        // The Phone keeps its own look; the Computer's theme only changes the Computer.
        Theme.use(Theme.Style.XP);
        // Nothing reacts to the mouse under an open dropdown or while a list is being dragged.
        boolean covered = menu != null || dragScrolling;
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        // Phone body and screen
        g.fill(left - 2, top - 2, left + W + 2, top + H + 2, EDGE);
        g.fill(left, top, left + W, top + H, BODY);
        g.fill(left + 6, top + 6, left + W - 6, top + H - 6, SCREEN);
        g.fill(left + W / 2 - 14, top + 9, left + W / 2 + 14, top + 11, EDGE);

        hits.clear();
        shownSymbols.clear();
        switch (page) {
            case LIST -> drawList(g, mouseX, mouseY);
            case STOCK -> drawStock(g, mouseX, mouseY);
            case RESULTS -> drawResults(g, mouseX, mouseY);
            case BROWSE -> drawBrowse(g, mouseX, mouseY);
            case ORDERS -> drawOrders(g, mouseX, mouseY);
        }

        g.fill(left + 10, top + H - 26, left + W - 10, top + H - 25, EDGE);
        String fb = ClientMarketData.feedback();
        int fy = top + H - 20;
        if (searching) {
            g.text(font, Component.translatable("screen.stockmarket.searching"), left + 12, fy, GRAY);
        } else if (!fb.isEmpty()) {
            boolean over = mouseX >= left + 10 && mouseX < left + W - 10 && mouseY >= fy - 3 && mouseY < fy + 10;
            g.text(font, ellipsize(fb, W - 24), left + 12, fy, ClientMarketData.feedbackSuccess() ? GREEN : RED);
            // Long replies (like a placed order) are cut; hover to read all of it.
            if (over && font.width(fb) > W - 24) g.setTooltipForNextFrame(font.split(Component.literal(fb), 200), mouseX, mouseY);
        } else if (page == Page.LIST && view.filter == MarketView.Filter.MINE) {
            // Your whole portfolio's gain, not just one stock's.
            MarketView.Totals t = MarketView.totals();
            drawFooter(g, "Total gain " + Money.signedUsd(t.gain()) + " (" + Money.percent(t.gainPercent()) + ")", t.gain().signum() >= 0 ? GREEN : RED,
                    fy, mouseX, mouseY);
        } else if (page == Page.ORDERS && LimitTicket.heldCash().signum() > 0) {
            drawFooter(g, "Held for orders " + Money.usd(LimitTicket.heldCash()), GRAY, fy, mouseX, mouseY);
        } else if (LimitTicket.heldCash().signum() > 0) {
            // Cash held for limit buys can't be spent, so show what's free.
            drawFooter(g, "Free cash " + Money.usd(LimitTicket.freeCash()), GRAY, fy, mouseX, mouseY);
        } else {
            drawFooter(g, "Cash " + Money.usd(ClientMarketData.cash()), GRAY, fy, mouseX, mouseY);
        }
        drawScrollbar(g, listArea(), mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, partial);
        if (rewardsButton.visible) {
            ComputerDesktop.giftIcon(g, rewardsButton.getX() + 2, rewardsButton.getY() + 2);
            ComputerDesktop.badge(g, font, rewardsButton.getX() + 12, rewardsButton.getY() - 5, RewardsScreen.waiting());
        }
        if (menu != null) menu.draw(g, font, realMouseX, realMouseY);
    }

    /** The line at the bottom. Players with a season also see which account it's about, and can tap that to switch. */
    private void drawFooter(GuiGraphicsExtractor g, String text, int color, int y, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        if (AccountMenu.hasChoice()) {
            String arrow = " \u25BE";
            String name = ellipsize(AccountMenu.inSeason() ? AccountMenu.label() : "Main", Math.max(36, w - font.width(text) - 8 - font.width(arrow))) + arrow;
            int nameW = font.width(name);
            int nx = x + w - nameW;
            boolean over = mouseX >= nx - 2 && mouseX < x + w + 2 && mouseY >= y - 3 && mouseY < y + 11;
            g.text(font, name, nx, y, over ? WHITE : AccountMenu.inSeason() ? GOLD : AQUA);
            hits.add(new Hit(nx - 2, y - 3, x + w + 2, y + 11, () -> menu = AccountMenu.open(nx - 2, y - 3, nameW + 4, 14, null, font, width, height)));
            if (over) g.setTooltipForNextFrame(font.split(Component.literal(AccountMenu.tip()), 170), mouseX, mouseY);
            w -= nameW + 6;
        }
        g.text(font, ellipsize(text, w), x, y, color);
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        // Only season accounts with extended hours can trade before the open and after the close.
        boolean extended = snap != null && snap.extendedHours() && ClientMarketData.rules().hours() == TradingRules.Hours.EXTENDED;
        String status = snap == null ? Component.translatable("screen.stockmarket.waiting").getString()
                : snap.marketOpen() ? "OPEN" : extended ? Component.translatable(snap.session().startsWith("pre") ? "screen.stockmarket.pre_market"
                : "screen.stockmarket.after_hours").getString() : "CLOSED";
        int statusColor = snap == null ? GRAY : snap.marketOpen() ? GREEN : extended ? GOLD : RED;
        g.text(font, status, left + W - 12 - font.width(status), top + 20, statusColor);
    }

    private void drawTitle(GuiGraphicsExtractor g, String title) {
        int x = left + 66;
        g.text(font, ellipsize(title, left + W - 12 - x - 4 - font.width("CLOSED")), x, top + 20, WHITE);
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        boolean mine = view.filter == MarketView.Filter.MINE;
        if (mine) {
            // Today's change across everything the player owns.
            MarketView.Totals t = MarketView.totals();
            String today = "Today " + Money.signedUsd(t.today());
            g.text(font, font.plainSubstrByWidth(today, w - 94), left + W - 12 - Math.min(font.width(today), w - 94), top + 20,
                    t.today().signum() >= 0 ? GREEN : RED);
        } else {
            drawStatus(g);
        }

        int hy = top + 68;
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
            g.textWithWordWrap(font, Component.literal(view.emptyMessage()), x, y + 2, w, GRAY);
            return;
        }
        scroll = Math.max(0, Math.min(scroll, rows.size() - visibleRows()));
        for (int i = 0; i < visibleRows() && i + scroll < rows.size(); i++) {
            Payloads.QuoteEntry q = rows.get(i + scroll);
            int ry = y + i * ROW_H;
            shownSymbols.add(q.symbol());
            boolean hover = mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ROW_H;
            if (hover) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, HOVER);
            MarketView.Stake h = MarketView.stake(q.symbol());
            if (mine && h != null) {
                // How many shares, and how much the player has made or lost on them. Shares they owe
                // after selling short show as a negative number.
                int color = h.gain().signum() >= 0 ? GREEN : RED;
                BigDecimal pct = BigDecimal.valueOf(h.gainPercent()).setScale(1, RoundingMode.HALF_UP);
                g.text(font, q.symbol(), x, ry + 3, AQUA);
                right(g, (h.owed() ? "-" : "") + Money.shares(h.shares()), x + 70, ry + 3, h.owed() ? GOLD : WHITE);
                right(g, Money.signedUsd(h.gain()), x + 122, ry + 3, color);
                right(g, (pct.signum() >= 0 ? "+" : "") + pct.toPlainString() + "%", x + w, ry + 3, color);
                if (hover) {
                    g.setTooltipForNextFrame(font, Component.literal((h.owed() ? "Short: costs " + Money.usd(h.value()) + " to buy back"
                            : "Worth " + Money.usd(h.value())) + " at " + Money.usd(q.price())), mouseX, mouseY);
                }
            } else {
                if (h != null) g.fill(x - 1, ry + 5, x + 2, ry + 8, h.owed() ? RED : ACCENT);
                g.text(font, q.symbol(), x + 4, ry + 3, WHITE);
                int mark = x + 6 + font.width(q.symbol());
                if (SavedLists.isFavorite(q.symbol())) {
                    g.text(font, "\u2605", mark, ry + 3, GOLD, false);
                    mark += 9;
                }
                // A shield marks a stock with a stop-loss.
                if (h != null && LimitTicket.protectedStock(q.symbol())) StockScreen.drawShield(g, mark, ry + 4, GOLD);
                right(g, Money.usd(q.price()), x + 100, ry + 3, WHITE);
                double pct = q.changePercent();
                String change = q.previousClose() > 0 ? ChartView.arrow(pct) + " " + Money.percent(pct) : "";
                right(g, change, x + w, ry + 3, pct > 0 ? GREEN : pct < 0 ? RED : GRAY);
                if (hover && !q.name().isEmpty()) g.setTooltipForNextFrame(font, Component.literal(q.name()), mouseX, mouseY);
            }
        }
    }

    private void drawStock(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        drawStatus(g);
        int x = left + 12;
        int w = W - 24;
        Payloads.QuoteEntry q = ClientMarketData.quote(selected);
        g.text(font, selected, x, top + 38, AQUA);
        // The star adds the stock to the player's Favorites list.
        int sx = x + font.width(selected) + 3;
        boolean favorite = SavedLists.isFavorite(selected);
        boolean overStar = mouseX >= sx - 2 && mouseX < sx + 11 && mouseY >= top + 35 && mouseY < top + 48;
        g.text(font, favorite ? "\u2605" : "\u2606", sx, top + 38, favorite || overStar ? GOLD : DIM, false);
        String symbol = selected;
        hits.add(new Hit(sx - 2, top + 35, sx + 11, top + 48,
                () -> ClientMarketData.onFeedback(new Payloads.TradeFeedback(true, SavedLists.toggleFavorite(symbol)))));
        if (overStar) {
            g.setTooltipForNextFrame(font, Component.literal(favorite ? "Remove from \u2605 Favorites" : "Add to \u2605 Favorites"), mouseX, mouseY);
        }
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
        MarketView.Stake h = MarketView.stake(selected);
        boolean owns = h != null && !h.owed();
        if (h != null) {
            g.text(font, (owns ? "You own " : "You're short ") + Money.shares(h.shares()) + (h.shares().compareTo(BigDecimal.ONE) == 0 ? " share" : " shares"),
                    x, top + 78, WHITE);
            String costLine = (owns ? "Paid " : "Sold for ") + Money.usd(h.basis()) + (owns ? ", worth " : ", owe ") + Money.usd(h.value());
            if (font.width(costLine) > w) costLine = costLine.replaceAll("\\.\\d\\d(?=, |$)", ""); // without cents
            g.text(font, font.plainSubstrByWidth(costLine, w), x, top + 89, GRAY);
            g.text(font, "Your gain " + Money.signedUsd(h.gain()) + " (" + Money.percent(h.gainPercent()) + ")",
                    x, top + 100, h.gain().signum() >= 0 ? GREEN : RED);
        } else {
            g.text(font, Component.translatable("screen.stockmarket.not_owned"), x, top + 78, GRAY);
        }

        // This stock's open orders, with an X to cancel.
        List<Payloads.OrderEntry> open = LimitTicket.ordersFor(selected);
        for (int i = 0; i < open.size() && i < 2; i++) {
            Payloads.OrderEntry o = open.get(i);
            int oy = top + 112 + i * 11;
            boolean more = open.size() > 2 && i == 1;
            if (more) {
                g.text(font, "+" + (open.size() - 1) + " more orders (see Orders)", x, oy, DIM);
            } else {
                String ends = LimitTicket.shortTimeLeft(o.expiresAt());
                right(g, ends, x + w - 12, oy, DIM);
                int room = w - 16 - font.width(ends);
                String type = LimitTicket.typeLabel(o) + " ";
                String amount = LimitTicket.amount(o);
                String price = LimitTicket.limit(o);
                // A stop always sells shares, so "sh" can go when the row is tight.
                String left = o.isStop()
                        ? fitting(room, type + amount + " at " + price, type + amount + " " + price,
                                type + amount.replace(" sh", "") + " " + price)
                        : ellipsize(type + amount + " " + price, room);
                g.text(font, left, x, oy, o.isStop() ? GOLD : o.buy() ? GREEN : RED);
                if (mouseX >= x && mouseX < x + w - 12 && mouseY >= oy - 2 && mouseY < oy + 9) {
                    List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
                    for (String line : LimitTicket.details(o, q)) tip.addAll(font.split(Component.literal(line), 170));
                    g.setTooltipForNextFrame(tip, mouseX, mouseY);
                }
            }
            if (!more) {
                boolean overX = mouseX >= x + w - 10 && mouseX < x + w + 2 && mouseY >= oy - 2 && mouseY < oy + 9;
                g.text(font, "\u2715", x + w - 7, oy, overX ? RED : DIM);
                hits.add(new Hit(x + w - 10, oy - 2, x + w + 2, oy + 9, () -> LimitTicket.cancel(o.id())));
                if (overX) g.setTooltipForNextFrame(font, Component.literal("Cancel " + LimitTicket.noun(o) + " #" + o.id()), mouseX, mouseY);
            }
        }

        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        LimitTicket.Kind kind = LimitTicket.current(true);
        // What Buy and Sell will do (when there's room under the orders).
        boolean closed = snap != null && !ClientMarketData.tradingAllowed();
        if (open.size() < 2 && (kind != LimitTicket.Kind.MARKET || !closed)) {
            String what = LimitTicket.isStop(kind) ? "Sells if it falls to your stop:"
                    : kind == LimitTicket.Kind.LIMIT ? "Waits for your price:" : "Trades now at " + Money.usd(q.price()) + ":";
            g.text(font, what, x, top + 125, DIM);
        }
        if (LimitTicket.isStop(kind)) {
            g.text(font, "Stop at", x, top + 159, GRAY);
            String problem = !owns ? "You don't own any " + selected : LimitTicket.stopProblem(kind, limitBox.getValue(), q);
            String note = problem != null ? problem : LimitTicket.stopEstimate(kind, limitBox.getValue(), q);
            g.text(font, font.plainSubstrByWidth(note, w), x, top + 198, problem != null ? RED : GRAY);
        } else if (LimitTicket.active()) {
            g.text(font, "$/share", x, top + 159, GRAY);
            String estimate = LimitTicket.estimate(amountBox.getValue(), ClientMarketData.dollarMode, limitBox.getValue());
            g.text(font, font.plainSubstrByWidth(estimate.isEmpty() ? "Fills at your price or better" : estimate, w), x, top + 198,
                    estimate.isEmpty() ? DIM : GRAY);
        } else if (ClientMarketData.seasonOver()) {
            g.text(font, "The season is over.", x, top + 159, RED);
        } else if (closed) {
            g.text(font, LimitTicket.allowed() ? "Closed. Use a Limit order." : "Market closed for now.", x, top + 159, RED);
        } else {
            String estimate = MarketView.estimate(q, amountBox.getValue(), ClientMarketData.dollarMode);
            if (!estimate.isEmpty()) g.text(font, font.plainSubstrByWidth(estimate, w), x, top + 159, GRAY);
        }
    }

    // ----------------------------------------------------------------------- results and lists

    private List<Payloads.SearchMatch> resultLines() {
        return results == null ? List.of() : SearchWindow.matches(results);
    }

    private int pageTop() {
        return top + 38;
    }

    private int pageBottom() {
        return top + H - 30;
    }

    private int pageRows() {
        return (pageBottom() - pageTop()) / ROW_H;
    }

    private void drawResults(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left + 12;
        int w = W - 24;
        drawTitle(g, results == null ? "Results" : "Results for " + results.query());
        List<Payloads.SearchMatch> lines = resultLines();
        scroll = Math.max(0, Math.min(scroll, lines.size() - pageRows()));
        for (int i = 0; i < pageRows() && i + scroll < lines.size(); i++) {
            Payloads.SearchMatch m = lines.get(i + scroll);
            int ry = pageTop() + i * ROW_H;
            if (mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ROW_H) g.fill(x - 2, ry, x + w + 2, ry + ROW_H, HOVER);
            g.text(font, m.symbol(), x, ry + 3, AQUA);
            String price = m.price() > 0 ? Money.usd(m.price()) : "";
            g.text(font, font.plainSubstrByWidth(m.name(), w - 38 - font.width(price) - 4), x + 36, ry + 3, WHITE);
            right(g, price, x + w, ry + 3, GRAY);
        }
    }

    /** All stocks, the sectors in two columns, then the player's saved lists. Scrolls by pixels. */
    private void drawBrowse(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        drawTitle(g, "Browse");
        int x = left + 12;
        int w = W - 24;
        int cy = pageTop();
        int ch = pageBottom() - cy;
        List<Catalog.Sector> sectors = Catalog.sectors();
        List<SavedLists.StockList> lists = SavedLists.all();
        int sectorRows = (sectors.size() + 1) / 2;
        int contentH = ROW_H + 3 + ROW_H + sectorRows * ROW_H + 3 + ROW_H + (lists.isEmpty() ? 40 : lists.size() * ROW_H);
        browseContentH = contentH;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - ch)));
        boolean inside = mouseY >= cy && mouseY < cy + ch;
        int my = inside ? mouseY : -1000;
        g.enableScissor(left + 6, cy, left + W - 6, cy + ch);
        int y = cy - scroll;

        browseRow(g, x, y, w, cy, ch, mouseX, my, view.showing(MarketView.Scope.ALL, null), view::showAll, null);
        g.text(font, "All stocks", x + 2, y + 3, WHITE);
        right(g, String.valueOf(ClientMarketData.quotes().size()), x + w - 2, y + 3, GRAY);
        y += ROW_H + 3;

        g.text(font, "Sectors", x, y + 3, GOLD);
        y += ROW_H;
        int colW = (w - 4) / 2;
        for (int i = 0; i < sectors.size(); i++) {
            Catalog.Sector s = sectors.get(i);
            int rx = x + (i % 2) * (colW + 4);
            int ry = y + (i / 2) * ROW_H;
            browseRow(g, rx, ry, colW, cy, ch, mouseX, my, view.showing(MarketView.Scope.SECTOR, s.name()), () -> view.showSector(s.name()), s.about());
            int n = MarketView.onBoard(s);
            g.text(font, s.name(), rx + 2, ry + 3, n > 0 ? WHITE : GRAY);
            right(g, String.valueOf(n), rx + colW - 2, ry + 3, DIM);
        }
        y += sectorRows * ROW_H + 3;

        g.text(font, "My lists", x, y + 3, GOLD);
        y += ROW_H;
        if (lists.isEmpty()) {
            g.textWithWordWrap(font, Component.literal("Tap \u2606 next to a stock's name to add it to \u2605 Favorites."),
                    x, y + 2, w, DIM);
        }
        for (SavedLists.StockList l : lists) {
            int ry = y;
            boolean overX = mouseX >= x + w - 10 && mouseX < x + w + 2 && my >= ry && my < ry + ROW_H;
            browseRow(g, x, ry, w - 12, cy, ch, mouseX, my, view.showing(MarketView.Scope.LIST, l.name()), () -> view.showList(l.name()),
                    String.join(", ", l.symbols()));
            g.text(font, font.plainSubstrByWidth("\u2605 " + l.name(), w - 16), x + 2, ry + 3, GOLD);
            g.text(font, "\u2715", x + w - 7, ry + 3, overX ? RED : DIM);
            if (ry + ROW_H > cy && ry < cy + ch) {
                hits.add(new Hit(x + w - 10, Math.max(ry, cy), x + w + 2, Math.min(ry + ROW_H, cy + ch), () -> {
                    SavedLists.remove(l.name());
                    view.listRemoved(l.name());
                }));
            }
            y += ROW_H;
        }
        g.disableScissor();
    }

    private void browseRow(GuiGraphicsExtractor g, int x, int y, int w, int cy, int ch, int mouseX, int mouseY,
                           boolean picked, Runnable pick, String tip) {
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + ROW_H;
        if (picked) g.fill(x - 2, y, x + w + 2, y + ROW_H, SELECTED);
        else if (hover) g.fill(x - 2, y, x + w + 2, y + ROW_H, HOVER);
        if (hover && tip != null && !tip.isEmpty()) g.setTooltipForNextFrame(font.split(Component.literal(tip), 160), mouseX, mouseY);
        if (y + ROW_H > cy && y < cy + ch) {
            hits.add(new Hit(x, Math.max(y, cy), x + w, Math.min(y + ROW_H, cy + ch), () -> {
                pick.run();
                show(Page.LIST);
            }));
        }
    }

    /** Open orders and stops, two lines each: type, stock and price; amount and time left, with an X to cancel. */
    private void drawOrders(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        List<Payloads.OrderEntry> orders = LimitTicket.orders();
        drawTitle(g, orders.isEmpty() ? "Orders" : "Orders (" + orders.size() + ")");
        drawStatus(g);
        int x = left + 12;
        int w = W - 24;
        if (orders.isEmpty()) {
            g.textWithWordWrap(font, Component.translatable("screen.stockmarket.no_orders_phone", LimitTicket.maxHours()), x, pageTop() + 2, w, GRAY);
            return;
        }
        int rows = (pageBottom() - pageTop()) / ORDER_H;
        scroll = Math.max(0, Math.min(scroll, orders.size() - rows));
        for (int i = 0; i < rows && i + scroll < orders.size(); i++) {
            Payloads.OrderEntry o = orders.get(i + scroll);
            int ry = pageTop() + i * ORDER_H;
            shownSymbols.add(o.symbol());
            boolean hover = mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= ry && mouseY < ry + ORDER_H - 1;
            boolean overX = hover && mouseX >= x + w - 10;
            if (hover && !overX) g.fill(x - 2, ry, x + w + 2, ry + ORDER_H - 1, HOVER);
            String side = LimitTicket.typeLabel(o) + " ";
            g.text(font, side, x, ry + 2, o.isStop() ? GOLD : o.buy() ? GREEN : RED);
            g.text(font, o.symbol(), x + font.width(side), ry + 2, AQUA);
            right(g, (o.trailing() ? LimitTicket.trail(o) + " \u2022 " : "") + LimitTicket.limit(o), x + w, ry + 2, WHITE);
            String ends = o.noEnd() ? "until cancelled" : LimitTicket.timeLeft(o.expiresAt()) + " left";
            g.text(font, LimitTicket.amount(o) + "  \u2022  " + ends, x, ry + 12, GRAY);
            g.text(font, "\u2715", x + w - 7, ry + 12, overX ? RED : DIM);
            g.fill(x, ry + ORDER_H - 1, x + w, ry + ORDER_H, 0xFF22272E);
            if (overX) {
                g.setTooltipForNextFrame(font, Component.literal("Cancel " + LimitTicket.noun(o) + " #" + o.id()), mouseX, mouseY);
            } else if (hover) {
                List<net.minecraft.util.FormattedCharSequence> tip = new ArrayList<>();
                for (String line : LimitTicket.details(o, ClientMarketData.quote(o.symbol()))) tip.addAll(font.split(Component.literal(line), 170));
                g.setTooltipForNextFrame(tip, mouseX, mouseY);
            }
            hits.add(new Hit(x - 2, ry, x + w + 2, ry + ORDER_H - 1, overX
                    ? () -> LimitTicket.cancel(o.id())
                    : () -> select(o.symbol())));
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

    /**
     * One list on screen: {@code rows} visible steps of {@code unit} pixels each, out of {@code total}.
     * The stock list and results scroll by rows, orders by order, and Browse by pixels.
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

        boolean overBar(double mx, double my) {
            return scrollable() && mx >= x + w - 1 && mx < x + w + 6 && my >= y && my < y + trackH();
        }

        int scrollForThumb(double thumbTop) {
            int range = trackH() - thumbH();
            if (range <= 0) return 0;
            return (int) Math.round((thumbTop - y) * maxScroll() / range);
        }
    }

    /** The list on the current page, or null on the stock page. */
    private ListArea listArea() {
        int x = left + 12 - 2;
        int w = W - 24 + 4;
        return switch (page) {
            case LIST -> new ListArea(x, listTop(), w, visibleRows(), ROW_H, view.rows().size());
            case RESULTS -> new ListArea(x, pageTop(), w, pageRows(), ROW_H, resultLines().size());
            case ORDERS -> new ListArea(x, pageTop(), w, (pageBottom() - pageTop()) / ORDER_H, ORDER_H, LimitTicket.orders().size());
            case BROWSE -> new ListArea(x, pageTop(), w, pageBottom() - pageTop(), 1, browseContentH);
            case STOCK -> null;
        };
    }

    private void drawScrollbar(GuiGraphicsExtractor g, ListArea area, int mouseX, int mouseY) {
        if (area == null || !area.scrollable()) return;
        int bx = area.x() + area.w() + 1;
        g.fill(bx, area.y(), bx + 2, area.y() + area.trackH(), 0x18FFFFFF);
        int ty = area.thumbY(scroll);
        boolean hot = draggingBar || area.overBar(mouseX, mouseY);
        g.fill(bx, ty, bx + 2, ty + area.thumbH(), hot ? 0xFF9AAABE : 0xFF5A6878);
    }

    /** What a tap on this spot does right now (open a stock, sort, cancel an order...), or null. */
    private Runnable clickAction(double mx, double my) {
        for (Hit hit : List.copyOf(hits)) {
            if (hit.contains(mx, my)) return hit.action();
        }
        int x = left + 12;
        int w = W - 24;
        if (mx < x - 2 || mx >= x + w + 2) return null;
        switch (page) {
            case LIST -> {
                int hy = top + 68;
                if (view.filter != MarketView.Filter.MINE && my >= hy - 2 && my < hy + 9) {
                    MarketView.Sort column = mx < x + 50 ? MarketView.Sort.SYMBOL : mx < x + 101 ? MarketView.Sort.PRICE : MarketView.Sort.CHANGE;
                    return () -> view.clickSort(column);
                }
                List<Payloads.QuoteEntry> rows = view.rows();
                int index = rowAt(my, listTop(), visibleRows());
                if (index >= 0 && index < rows.size()) {
                    String symbol = rows.get(index).symbol();
                    return () -> select(symbol);
                }
            }
            case RESULTS -> {
                List<Payloads.SearchMatch> lines = resultLines();
                int index = rowAt(my, pageTop(), pageRows());
                if (index >= 0 && index < lines.size()) {
                    String symbol = lines.get(index).symbol();
                    return () -> select(symbol);
                }
            }
            default -> {
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        // An open dropdown takes the click: a choice picks it, anywhere else just closes it.
        if (menu != null) {
            if (menu.clicked(mx, my)) menu = null;
            return true;
        }
        if (super.mouseClicked(event, doubleClick)) return true;
        // Lists: grab the scroll bar, or press a row. The row is tapped when the button comes up,
        // unless the mouse moved enough to drag the list instead.
        ListArea area = listArea();
        if (area != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (area.overBar(mx, my)) {
                draggingBar = true;
                int thumbY = area.thumbY(scroll);
                if (my < thumbY || my >= thumbY + area.thumbH()) scroll = Math.max(0, Math.min(area.scrollForThumb(my - area.thumbH() / 2.0), area.maxScroll()));
                pressY = my;
                pressScroll = scroll;
                return true;
            }
            if (area.contains(mx, my)) {
                pressedList = true;
                dragScrolling = false;
                pressY = my;
                pressScroll = scroll;
                pressAction = clickAction(mx, my);
                return true;
            }
        }
        Runnable action = clickAction(mx, my);
        if (action != null) {
            action.run();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (menu != null) return true;
        if (draggingBar || pressedList) {
            ListArea area = listArea();
            if (area == null) return true;
            int next;
            if (draggingBar) {
                int range = area.trackH() - area.thumbH();
                next = range > 0 ? pressScroll + (int) Math.round((event.y() - pressY) * area.maxScroll() / range) : scroll;
            } else {
                if (!dragScrolling && Math.abs(event.y() - pressY) >= DRAG_START) dragScrolling = true;
                next = dragScrolling ? pressScroll - (int) Math.round((event.y() - pressY) / area.unit()) : scroll;
            }
            scroll = Math.max(0, Math.min(next, area.maxScroll()));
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

    private int rowAt(double my, int listY, int rows) {
        if (my < listY || my >= listY + rows * ROW_H) return -1;
        return scroll + (int) ((my - listY) / ROW_H);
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
        if (page == Page.LIST && searchBox.isFocused() && event.isConfirmation()) {
            search();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (menu != null && menu.contains(mouseX, mouseY)) {
            menu.scrolled(scrollY);
            return true;
        }
        if (page == Page.BROWSE) {
            scroll -= (int) Math.signum(scrollY) * ROW_H;
            return true;
        }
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

    /** The first of {@code options} that fits in {@code width}, or the last one cut short. */
    private String fitting(int width, String... options) {
        for (String option : options) if (font.width(option) <= width) return option;
        return ellipsize(options[options.length - 1], width);
    }
}
