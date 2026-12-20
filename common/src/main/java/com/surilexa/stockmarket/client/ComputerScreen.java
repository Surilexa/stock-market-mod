package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A screen of the Computer. While one is open, Minecraft's GUI scale follows the window size picked
 * in Settings, and the game's own scale comes back when the Computer closes (or another kind of
 * screen opens, like a link prompt). Colors follow the theme picked in Settings.
 *
 * <p>App windows that don't fill the screen move by their title bar and resize from their bottom
 * and right edges. Minecraft shows one screen at a time, so the app in use is the open screen, and
 * windows that are pinned stay in {@link #others}: the open screen draws them behind its own window,
 * and a click on one makes it the open screen. Charts and the Browse window float above every app in
 * {@link #graphs}.
 */
public abstract class ComputerScreen extends Screen {
    /** The app window's frame on screen, set by {@link #layoutWindow}. */
    protected int frameX;
    protected int frameY;
    protected int frameW;
    protected int frameH;

    /** How far the mouse moves before a press on the title bar becomes a drag. */
    private static final int DRAG_START = 3;
    /** A window dropped this close to an edge goes all the way there. */
    private static final int SNAP = 4;
    /** How far inside and outside its edges a window can be grabbed to resize it. */
    private static final int EDGE = 3;
    private static final int CORNER = 10;
    /** Where the player put each window since the Computer was opened. */
    private static final Map<ComputerDesktop.App, ComputerSettings.Spot> moved = new EnumMap<>(ComputerDesktop.App.class);
    /** The app windows on screen besides the open one, the one on top last. */
    private static final List<ComputerScreen> others = new ArrayList<>();
    /** Open charts and the Browse window. Pinned ones stay while the player switches between apps. */
    protected static final FloatingWindow.Stack graphs = new FloatingWindow.Stack();
    /** Pinned windows that Escape closed, in that order. They're back the next time the Computer is turned on. */
    private static final Set<ComputerDesktop.App> putAway = new LinkedHashSet<>();
    private static final List<FloatingWindow> graphsPutAway = new ArrayList<>();
    /** How Browse is written down among the pinned charts. */
    private static final String BROWSE = "#browse";
    /** True while a click brings another window to the front, which closes nothing. */
    private static boolean raising;
    /** The Computer screen that was open last. */
    private static ComputerScreen last;

    /** The Computer this was opened from, or null when opened by an op command. */
    protected final BlockPos computerPos;
    /** Small windows that belong to this app. */
    protected final FloatingWindow.Stack windows = new FloatingWindow.Stack();
    /** The open dropdown, drawn on top of everything; null when closed. */
    protected DropdownMenu menu;
    /** The Apps menu, when that's the one that's open. */
    private DropdownMenu appsMenu;
    /** True while this window is on screen behind the open one. */
    private boolean behind;
    /** True once this window was closed or minimized, so it doesn't stay on screen. */
    private boolean hidden;

    private boolean titlePressed;
    private boolean moving;
    private double pressX;
    private double pressY;
    /** Where in the window the mouse holds it, or while resizing, how far from its edge. */
    private double grabX;
    private double grabY;
    private boolean resizingW;
    private boolean resizingH;
    private int minW;
    private int minH;

    protected ComputerScreen(Component title, BlockPos computerPos) {
        super(title);
        this.computerPos = computerPos;
    }

    // -------------------------------------------------------------------- opening and closing

    /** Turns the Computer on: its desktop, with the windows and charts that were pinned when it was turned off. */
    static void start(Minecraft mc, BlockPos pos) {
        forget();
        for (ComputerSettings.Graph saved : ComputerSettings.graphs()) {
            FloatingWindow graph = saved.symbol().isEmpty() ? new WorthChart.Window(saved.x(), saved.y(), saved.w(), saved.h())
                    : saved.symbol().equals(BROWSE) ? new ListsWindow(saved.x(), saved.y(), saved.w(), saved.h())
                    : new ChartWindow(saved.symbol(), saved.range(), saved.x(), saved.y(), saved.w(), saved.h());
            graph.pinned = true;
            graphs.open(graph);
        }
        DesktopScreen desktop = new DesktopScreen(pos);
        mc.gui.setScreen(desktop);
        if (ComputerSettings.fullScreen()) return;
        for (ComputerDesktop.App app : ComputerSettings.openApps()) {
            ComputerScreen s = app(app, pos);
            if (s == null || others.contains(s)) continue;
            s.behind = true;
            s.init(desktop.width, desktop.height);
            s.setFocused(null);
            others.add(s);
        }
    }

    /** Drops every window, for when the player leaves the server or opens the Computer again. */
    static void forget() {
        others.clear();
        graphs.all().clear();
        moved.clear();
        asked.clear();
        putAway.clear();
        graphsPutAway.clear();
        last = null;
    }

    /** An app's window: the one that's already on screen, or a new one. Null for the desktop. */
    static ComputerScreen app(ComputerDesktop.App app, BlockPos pos) {
        ComputerScreen open = onScreen(app);
        if (open != null) return open;
        return switch (app) {
            case STOCKS -> new StockScreen(pos);
            case LEADERBOARD -> new LeaderboardScreen(pos);
            case COMPETITIONS -> new CompetitionsScreen(pos);
            case SETTINGS -> new SettingsScreen(pos);
            case DESKTOP -> null;
        };
    }

    /** The app's window if it's on screen, or null. */
    static ComputerScreen onScreen(ComputerDesktop.App app) {
        if (Minecraft.getInstance().gui.screen() instanceof ComputerScreen open && open.app() == app) return open;
        if (ComputerSettings.fullScreen()) return null;
        for (ComputerScreen s : others) if (s.app() == app) return s;
        return null;
    }

    /** The screen that waits for search results: the open one, or a Stock Market window behind it. */
    static ClientMarketData.SearchResultsListener searchListener() {
        Screen open = Minecraft.getInstance().gui.screen();
        if (open instanceof ClientMarketData.SearchResultsListener l) return l;
        return open instanceof ComputerScreen && onScreen(ComputerDesktop.App.STOCKS) instanceof StockScreen s ? s : null;
    }

    private boolean pinned() {
        return app() != ComputerDesktop.App.DESKTOP && ComputerSettings.anchor(app()) != null;
    }

    @Override
    public void added() {
        super.added();
        // Runs before init, so the screen is laid out at the Computer's scale from the start.
        ComputerSettings.applyScale(minecraft);
        others.removeIf(s -> s.app() == app());
        putAway.remove(app());
        behind = false;
        hidden = false;
        // Opening an app closes the window that isn't pinned. Coming back from a link prompt or the Rewards doesn't.
        if (!raising && this != last && app() != ComputerDesktop.App.DESKTOP) others.removeIf(s -> !s.pinned());
        boolean stocks = app() == ComputerDesktop.App.STOCKS || others.stream().anyMatch(s -> s.app() == ComputerDesktop.App.STOCKS);
        if (!stocks) graphs.all().removeIf(w -> !w.pinned);
        last = this;
    }

    @Override
    public void removed() {
        menu = appsMenu = null;
        titlePressed = moving = resizingW = resizingH = false;
        setFocused(null);
        if (app() != ComputerDesktop.App.DESKTOP && !hidden && !ComputerSettings.fullScreen() && (raising || pinned())) {
            others.remove(this);
            others.add(this);
            behind = true;
        }
        if (!lastWatch.isEmpty()) {
            // Stop asking for quick refreshes of what was on screen. If the Computer stays on, the next screen asks again.
            lastWatch = List.of();
            lastWatchAt = System.currentTimeMillis();
            Services.NETWORK.sendToServer(new Payloads.WatchRequest("", List.of()));
        }
        ComputerSettings.restoreScale(minecraft);
        super.removed();
    }

    /** Turns the Computer off. Pinned windows and charts are there again next time; the rest open in the middle. */
    @Override
    public void onClose() {
        if (!ComputerSettings.fullScreen()) {
            List<ComputerDesktop.App> open = new ArrayList<>();
            for (ComputerScreen s : others) if (s.pinned()) open.add(s.app());
            if (pinned()) open.add(app());
            // The one that was closed first was on top.
            open.addAll(new ArrayList<>(putAway).reversed());
            ComputerSettings.setOpenApps(open);
        }
        saveGraphs();
        hidden = true;
        forget();
        super.onClose();
    }

    /** Opens an app's window in front of the pinned ones. */
    void open(ComputerDesktop.App app) {
        show(app == ComputerDesktop.App.STOCKS ? StockScreen.at(computerPos, null) : app(app, computerPos));
    }

    void show(ComputerScreen screen) {
        if (minecraft.gui.screen() != screen) minecraft.gui.setScreen(screen);
    }

    /** Takes this window off the screen. */
    private void hide() {
        hidden = true;
        minecraft.gui.setScreen(new DesktopScreen(computerPos));
    }

    /** Hides every window that isn't pinned. */
    void showDesktop() {
        others.removeIf(s -> !s.pinned());
        minecraft.gui.setScreen(new DesktopScreen(computerPos));
    }

    // ---------------------------------------------------------------------------------- layout

    /** Minecraft resets the GUI scale when the game window changes size; set the Computer's again. */
    @Override
    public void resize(int width, int height) {
        ComputerSettings.applyScale(minecraft);
        int w = minecraft.getWindow().getGuiScaledWidth();
        int h = minecraft.getWindow().getGuiScaledHeight();
        super.resize(w, h);
        for (ComputerScreen s : others) {
            s.width = w;
            s.height = h;
            s.repositionElements();
        }
    }

    /** Lays the screen out again after the window size changed in Settings. */
    protected void rescale() {
        resize(width, height);
    }

    /** Builds the widgets again, and keeps what was typed and which box has the keyboard. */
    @Override
    protected void repositionElements() {
        List<String> typed = new ArrayList<>();
        int focused = -1;
        for (GuiEventListener child : children()) {
            if (!(child instanceof EditBox b)) continue;
            if (b.isFocused()) focused = typed.size();
            typed.add(b.getValue());
        }
        rebuildWidgets();
        int i = 0;
        GuiEventListener focus = null;
        for (GuiEventListener child : children()) {
            if (!(child instanceof EditBox b) || i >= typed.size()) continue;
            b.setValue(typed.get(i));
            if (i++ == focused) focus = b;
        }
        setFocused(focus);
    }

    /**
     * Places an app window that is {@code w} by {@code h} until the player resizes it, and never smaller than
     * {@code minW} by {@code minH}: where the player put it, otherwise about centered above the taskbar, or filling
     * the screen above the taskbar when the window size is Full screen. Sets the frame fields.
     */
    protected void layoutWindow(int minW, int minH, int w, int h) {
        this.minW = minW;
        this.minH = minH;
        int bar = ComputerDesktop.taskbarRoom(height, minH);
        if (ComputerSettings.fullScreen()) {
            frameX = 1;
            frameY = 1;
            frameW = Math.max(minW, width - 2);
            frameH = Math.max(minH, height - bar - 2);
            return;
        }
        if (resizingW || resizingH) return; // the mouse is setting the size
        ComputerSettings.Extent size = ComputerSettings.windowSize(app());
        frameW = Math.max(minW, Math.min(size == null ? w : size.w(), width - 2));
        frameH = Math.max(minH, Math.min(size == null ? h : size.h(), height - bar - 2));
        ComputerSettings.Spot spot = moved.getOrDefault(app(), ComputerSettings.anchor(app()));
        // Beside the desktop's icons, as far as there's room.
        int x = Math.max((width - frameW) / 2, Math.min(1 + roomX(), DesktopIcons.right(height) + 3));
        frameX = roomX() == 0 ? (width - frameW) / 2 : spot == null ? x : 1 + (int) Math.round(within(spot.x(), 1) * roomX());
        frameY = spot == null || roomY() == 0 ? Math.max(1, (height - bar - frameH) / 2) : 1 + (int) Math.round(within(spot.y(), 1) * roomY());
    }

    /** The app this screen shows, for remembering where its window is. */
    protected abstract ComputerDesktop.App app();

    /** Called after the window and everything in it moved, for positions a screen keeps itself. */
    protected void windowMoved(int dx, int dy) {}

    /** False when the screen is too short for the taskbar. */
    private boolean hasTaskbar() {
        return ComputerDesktop.taskbarRoom(height, minH) > 0;
    }

    /** Where the taskbar starts. */
    private int floor() {
        return hasTaskbar() ? height - ComputerDesktop.TASKBAR_H : height;
    }

    /** How far the window can move to the right from the left edge. */
    private int roomX() {
        return Math.max(0, width - frameW - 2);
    }

    private int roomY() {
        return Math.max(0, height - ComputerDesktop.taskbarRoom(height, minH) - frameH - 2);
    }

    private static double within(double v, double max) {
        return Math.max(0, Math.min(max, v));
    }

    private static int snap(double at, int room) {
        int p = (int) Math.round(within(at, room));
        return p <= SNAP ? 0 : p >= room - SNAP ? room : p;
    }

    /** Moves the window's corner to x, y, as far as it stays on the screen. */
    private void moveWindow(double x, double y) {
        int dx = (roomX() == 0 ? frameX : 1 + snap(x - 1, roomX())) - frameX;
        int dy = (roomY() == 0 ? frameY : 1 + snap(y - 1, roomY())) - frameY;
        if (dx == 0 && dy == 0) return;
        frameX += dx;
        frameY += dy;
        for (GuiEventListener child : children()) {
            if (child instanceof AbstractWidget w) w.setPosition(w.getX() + dx, w.getY() + dy);
        }
        windowMoved(dx, dy);
    }

    /** Puts the window's right and bottom edge where the mouse is, as far as they were grabbed. */
    private void resizeWindow(double mx, double my) {
        int w = resizingW ? (int) Math.max(minW, Math.min(Math.round(mx + grabX) - frameX, width - 1 - frameX)) : frameW;
        int h = resizingH ? (int) Math.max(minH, Math.min(Math.round(my + grabY) - frameY, floor() - 1 - frameY)) : frameH;
        if (w == frameW && h == frameH) return;
        frameW = w;
        frameH = h;
        repositionElements();
    }

    private ComputerSettings.Spot spot() {
        return new ComputerSettings.Spot(roomX() == 0 ? 0.5 : (frameX - 1) / (double) roomX(), roomY() == 0 ? 0.5 : (frameY - 1) / (double) roomY());
    }

    /** Remembers where the window is now, also for next time when it's pinned. */
    private void keepSpot() {
        moved.put(app(), spot());
        if (ComputerSettings.anchor(app()) != null) ComputerSettings.setAnchor(app(), spot());
    }

    /** Switches between filling the screen and a window that can be moved. */
    private void toggleFullScreen() {
        ComputerSettings.toggleFullScreen();
        rescale();
    }

    // ------------------------------------------------------------------------------------ ticks

    @Override
    public final void tick() {
        // Like a chest: walking away from the Computer closes the screen.
        if (ComputerDesktop.tooFar(minecraft, computerPos)) {
            onClose();
            return;
        }
        live();
        if (!ComputerSettings.fullScreen()) for (ComputerScreen s : others) s.live();
        sendWatch();
    }

    /** Runs every tick while the window is on screen, also behind another one. */
    protected void live() {}

    /** Adds the stocks this window shows, and returns the one it's open on, or "". */
    protected String watched(Set<String> symbols) {
        return "";
    }

    private static List<String> lastWatch = List.of();
    private static long lastWatchAt;
    /** Stocks of pinned charts whose price was asked for, because they aren't on the board. */
    private static final Set<String> asked = new HashSet<>();

    /**
     * Tells the server which stocks are on screen so it refreshes those first. At most once a
     * second when they change, and every 30 seconds while they stay on screen.
     */
    private void sendWatch() {
        Set<String> want = new LinkedHashSet<>();
        String open = watched(want);
        for (FloatingWindow w : graphs.all()) {
            if (!(w instanceof ChartWindow c)) continue;
            want.add(c.symbol);
            if (ClientMarketData.snapshot() != null && ClientMarketData.quote(c.symbol) == null && asked.add(c.symbol)) {
                Services.NETWORK.sendToServer(new Payloads.LookupRequest(c.symbol));
            }
        }
        if (!ComputerSettings.fullScreen()) {
            for (ComputerScreen s : others) {
                String its = s.watched(want);
                if (open.isEmpty()) open = its;
            }
        }
        List<String> list = want.stream().limit(Payloads.WatchRequest.MAX).toList();
        long now = System.currentTimeMillis();
        boolean changed = !list.equals(lastWatch);
        if ((changed && now - lastWatchAt >= 1000) || (!list.isEmpty() && now - lastWatchAt >= 30_000)) {
            lastWatch = list;
            lastWatchAt = now;
            Services.NETWORK.sendToServer(new Payloads.WatchRequest(open, list));
        }
    }

    // ---------------------------------------------------------------------------------- drawing

    /** The desktop behind every app, in the theme's colors, with its icons and the other windows on it. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        ComputerDesktop.drawWallpaper(g, width, floor());
        // A window that fills the screen hides the icons.
        if (app() == ComputerDesktop.App.DESKTOP || !ComputerSettings.fullScreen()) {
            boolean free = desktopAt(mouseX, mouseY);
            DesktopIcons.draw(g, font, width, height, free ? mouseX : -1000, free ? mouseY : -1000);
        }
        drawOthers(g, mouseX, mouseY);
    }

    /** Draws the windows that are on screen behind this one. */
    protected void drawOthers(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (ComputerSettings.fullScreen()) return;
        ComputerScreen under = covered(mouseX, mouseY) ? null : otherAt(mouseX, mouseY);
        for (ComputerScreen s : others) {
            g.nextStratum();
            s.extractRenderState(g, s == under ? mouseX : -1000, s == under ? mouseY : -1000, 0);
        }
    }

    /** The window behind this one at a spot that nothing of this screen is at, or null. */
    protected ComputerScreen otherAt(double mx, double my) {
        if (behind || ComputerSettings.fullScreen() || my >= floor() || contains(mx, my)) return null;
        for (int i = others.size() - 1; i >= 0; i--) {
            ComputerScreen s = others.get(i);
            if (s.contains(mx, my) || s.windows.isOver(mx, my)) return s;
        }
        return null;
    }

    /** True where nothing lies over the desktop. */
    private boolean desktopAt(double mx, double my) {
        if (app() != ComputerDesktop.App.DESKTOP && ComputerSettings.fullScreen()) return false;
        return my < floor() && !covered(mx, my) && !contains(mx, my) && otherAt(mx, my) == null;
    }

    private boolean contains(double mx, double my) {
        return app() != ComputerDesktop.App.DESKTOP && mx >= frameX - 1 && mx < frameX + frameW + 1 && my >= frameY - 1 && my < frameY + frameH + 1;
    }

    /** True when a menu or a small window is over this spot, so what's under it doesn't react to the mouse. */
    protected boolean covered(double mx, double my) {
        return menu != null || windows.isOver(mx, my) || !behind && graphs.isOver(mx, my);
    }

    /** True while another window is in use and this one is just on screen. */
    protected boolean isBehind() {
        return behind;
    }

    /** The taskbar, then small windows and charts, then an open menu. Every app draws this last, with where the mouse really is. */
    protected void drawOnTop(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (behind) {
            windows.draw(g, font, mouseX, mouseY, width, floor());
            return;
        }
        boolean over = covered(mouseX, mouseY);
        if (hasTaskbar()) {
            ComputerDesktop.drawTaskbar(g, font, width, height, app(), menu != null && menu == appsMenu, over ? -1000 : mouseX, over ? -1000 : mouseY);
        }
        FloatingWindow.Stack high = onTop();
        FloatingWindow.Stack low = high == graphs ? windows : graphs;
        boolean hideLow = menu != null || high.isOver(mouseX, mouseY);
        low.draw(g, font, hideLow ? -1000 : mouseX, hideLow ? -1000 : mouseY, width, floor());
        high.draw(g, font, menu != null ? -1000 : mouseX, menu != null ? -1000 : mouseY, width, floor());
        if (menu != null) menu.draw(g, font, mouseX, mouseY);
    }

    /** Charts or this app's small windows, whichever was used last. */
    private FloatingWindow.Stack onTop() {
        return graphs.usedAfter(windows) ? graphs : windows;
    }

    /** The window's body and frame, with its title bar. */
    protected void drawWindow(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(frameX, frameY, frameX + frameW, frameY + frameH, Theme.BODY);
        ComputerDesktop.drawWindowFrame(g, font, frameX, frameY, frameW, frameH, title.getString(), ComputerSettings.anchor(app()) != null,
                mouseX, mouseY);
        if (behind) {
            // Windows that aren't in use have a darker title bar.
            g.fill(frameX, frameY, frameX + frameW, frameY + ComputerDesktop.TITLE_H, 0x48000000);
        }
        if (!ComputerSettings.fullScreen()) {
            boolean hot = !behind && (resizingW || resizingH || edgeAt(mouseX, mouseY) != 0);
            FloatingWindow.drawGrip(g, frameX + frameW, frameY + frameH, hot);
        }
    }

    // ----------------------------------------------------------------------------------- charts

    /** Opens a chart window on top of everything. */
    protected static void openGraph(FloatingWindow graph) {
        graphsPutAway.removeIf(w -> name(w).equals(name(graph)));
        graphs.open(graph);
    }

    /** The Browse window if it's open, or null. */
    static ListsWindow browse() {
        for (FloatingWindow w : graphs.all()) if (w instanceof ListsWindow l && !l.isClosed()) return l;
        return null;
    }

    /** Opens the Browse window over whatever is on the screen, like an app of its own. */
    void openBrowse() {
        openBrowse((width - ListsWindow.WIDTH) / 2, height / 6);
    }

    /** Opens the Browse window at x, y, or brings it to the front when it's already open. */
    protected static void openBrowse(int x, int y) {
        if (browse() != null) graphs.bringToFront(browse());
        else openGraph(new ListsWindow(x, y));
    }

    private static String name(FloatingWindow w) {
        return w instanceof ChartWindow c ? c.symbol : w instanceof ListsWindow ? BROWSE : "";
    }

    /** Remembers the pinned charts and Browse window. */
    private static void saveGraphs() {
        List<ComputerSettings.Graph> out = new ArrayList<>();
        List<FloatingWindow> all = new ArrayList<>(graphs.all());
        all.removeIf(FloatingWindow::isClosed);
        all.addAll(graphsPutAway.reversed());
        for (FloatingWindow w : all) {
            if (!w.pinned) continue;
            out.add(new ComputerSettings.Graph(name(w), w instanceof ChartWindow c ? c.range() : 0, w.x, w.y, w.w, w.h));
        }
        ComputerSettings.setGraphs(out);
    }

    // ------------------------------------------------------------------------------------ input

    /** Opens a dropdown, or closes it when it's already open on the same button. */
    protected void toggleMenu(AbstractWidget anchor, Supplier<DropdownMenu> open) {
        menu = menu != null && menu.isFor(anchor) ? null : open.get();
    }

    /** Called when the mouse is pressed on something other than a small window, for boxes in them that have the keyboard. */
    protected void leaveWindows() {}

    /** 1 for the window's right edge, 2 for the bottom edge, 3 for the corner, otherwise 0. */
    private int edgeAt(double mx, double my) {
        if (app() == ComputerDesktop.App.DESKTOP || ComputerSettings.fullScreen()) return 0;
        int right = frameX + frameW;
        int bottom = frameY + frameH;
        if (mx < frameX || mx >= right + EDGE || my < frameY + ComputerDesktop.TITLE_H || my >= bottom + EDGE || my >= floor()) return 0;
        if (mx >= right - CORNER && my >= bottom - CORNER) return 3;
        return mx >= right - EDGE ? 1 : my >= bottom - EDGE ? 2 : 0;
    }

    /**
     * A click on something that lies over the app's content: a menu, a small window or chart, the window's
     * edges, its title bar, the taskbar, another window, or a desktop icon. False when it's for the content.
     */
    protected boolean frameClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        // An open dropdown takes the click: a choice picks it, anywhere else just closes it.
        if (menu != null) {
            DropdownMenu open = menu;
            // A pick can open another menu or screen, so only close the one that was clicked.
            if (open.clicked(mx, my) && menu == open) menu = null;
            return true;
        }
        FloatingWindow.Stack high = onTop();
        for (FloatingWindow.Stack stack : List.of(high, high == graphs ? windows : graphs)) {
            if (!stack.mouseClicked(mx, my)) continue;
            if (stack == graphs) {
                leaveWindows();
                saveGraphs();
            }
            return true;
        }
        leaveWindows();
        int edge = event.button() == InputConstants.MOUSE_BUTTON_LEFT ? edgeAt(mx, my) : 0;
        if (edge != 0) {
            resizingW = (edge & 1) != 0;
            resizingH = (edge & 2) != 0;
            grabX = frameX + frameW - mx;
            grabY = frameY + frameH - my;
            return true;
        }
        if (titleClicked(event)) return true;
        if (hasTaskbar() && taskbarClicked(mx, my)) return true;
        ComputerScreen other = otherAt(mx, my);
        if (other == null) return desktopAt(mx, my) && DesktopIcons.clicked(this, mx, my);
        raising = true;
        try {
            minecraft.gui.setScreen(other);
        } finally {
            raising = false;
        }
        other.mouseClicked(event, doubleClick);
        return true;
    }

    private boolean taskbarClicked(double mx, double my) {
        int spot = ComputerDesktop.at(width, height, mx, my);
        ComputerDesktop.App app = switch (spot) {
            case ComputerDesktop.STOCKS_BUTTON -> ComputerDesktop.App.STOCKS;
            case ComputerDesktop.LEADERBOARD_BUTTON -> ComputerDesktop.App.LEADERBOARD;
            case ComputerDesktop.COMPETITIONS_BUTTON -> ComputerDesktop.App.COMPETITIONS;
            case ComputerDesktop.SETTINGS_BUTTON -> ComputerDesktop.App.SETTINGS;
            default -> null;
        };
        if (spot == ComputerDesktop.POWER_BUTTON) onClose();
        else if (spot == ComputerDesktop.APPS_BUTTON) menu = appsMenu = ComputerDesktop.appsMenu(font, width, height, minecraft, computerPos, this);
        else if (app == null) return false;
        // Clicking the app that's in use shows the desktop, like minimizing it.
        else if (app == app()) hide();
        else open(app);
        return true;
    }

    /** A click on the title bar: one of its buttons, or the start of dragging the window. False when the click was somewhere else. */
    private boolean titleClicked(MouseButtonEvent event) {
        double mx = event.x();
        double my = event.y();
        if (app() == ComputerDesktop.App.DESKTOP) return false;
        if (mx < frameX || mx >= frameX + frameW || my < frameY || my >= frameY + ComputerDesktop.TITLE_H) return false;
        if (titleExtra(mx, my)) return true;
        switch (ComputerDesktop.windowButtonAt(frameX, frameY, frameW, mx, my)) {
            case ComputerDesktop.CLOSE -> {
                moved.remove(app());
                hide();
            }
            case ComputerDesktop.MINIMIZE -> hide();
            case ComputerDesktop.RESIZE -> toggleFullScreen();
            case ComputerDesktop.PIN -> {
                ComputerSettings.setAnchor(app(), ComputerSettings.anchor(app()) == null ? spot() : null);
                moved.put(app(), spot());
            }
            default -> {
                if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
                titlePressed = true;
                moving = false;
                pressX = mx;
                pressY = my;
                grabX = mx - frameX;
                grabY = my - frameY;
            }
        }
        return true;
    }

    /** A click on something of the app's own in its title bar. */
    protected boolean titleExtra(double mx, double my) {
        return false;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return frameClicked(event, doubleClick) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double mx = event.x();
        double my = event.y();
        if (menu != null || windows.mouseDragged(mx, my) || graphs.mouseDragged(mx, my)) return true;
        if (resizingW || resizingH) {
            resizeWindow(mx, my);
            return true;
        }
        if (!titlePressed) return super.mouseDragged(event, dx, dy);
        if (!moving) {
            if (Math.abs(mx - pressX) < DRAG_START && Math.abs(my - pressY) < DRAG_START) return true;
            if (ComputerSettings.fullScreen()) {
                if (!ComputerSettings.canShrink()) return true;
                // Dragging a window that fills the screen makes it smaller first, with the mouse at the same part of its title.
                double part = grabX / frameW;
                double before = minecraft.getWindow().getGuiScale();
                toggleFullScreen();
                double change = before / minecraft.getWindow().getGuiScale();
                mx *= change;
                my *= change;
                grabX = part * frameW;
                grabY = Math.min(grabY, ComputerDesktop.TITLE_H / 2.0);
            }
            moving = true;
        }
        moveWindow(mx - grabX, my - grabY);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (graphs.mouseReleased()) {
            saveGraphs();
            return true;
        }
        if (windows.mouseReleased()) return true;
        if (resizingW || resizingH) {
            resizingW = resizingH = false;
            ComputerSettings.setWindowSize(app(), new ComputerSettings.Extent(frameW, frameH));
            keepSpot();
            return true;
        }
        if (!titlePressed) return super.mouseReleased(event);
        titlePressed = false;
        if (moving) {
            moving = false;
            keepSpot();
        }
        return true;
    }

    /** Scrolls a menu, a small window or another window under the mouse. False when the content should scroll. */
    protected boolean frameScrolled(double mx, double my, double scrollX, double scrollY) {
        if (menu != null) {
            if (menu.contains(mx, my)) menu.scrolled(scrollY);
            return true;
        }
        FloatingWindow.Stack high = behind ? windows : onTop();
        if (high.mouseScrolled(mx, my, scrollY)) return true;
        if (!behind && (high == graphs ? windows : graphs).mouseScrolled(mx, my, scrollY)) return true;
        ComputerScreen other = otherAt(mx, my);
        return other != null && other.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return frameScrolled(mouseX, mouseY, scrollX, scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** Keys for an open menu: Escape closes it, Up, Down and Enter pick. */
    protected boolean menuKey(KeyEvent event) {
        if (menu == null) return false;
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
        return false;
    }

    /** Escape closes the small window or chart on top, before anything under it. */
    protected boolean closeTopWindow() {
        FloatingWindow.Stack high = onTop();
        FloatingWindow closed = high.closeTop();
        if (closed == null) closed = (high == graphs ? windows : graphs).closeTop();
        if (closed != null && closed.pinned) graphsPutAway.add(closed);
        return closed != null;
    }

    /** Then the app window in front, and the pinned ones behind it one by one. False when only the desktop is left. */
    private boolean closeFrontApp() {
        ComputerScreen front = this;
        if (app() == ComputerDesktop.App.DESKTOP) {
            if (others.isEmpty() || ComputerSettings.fullScreen()) return false;
            front = others.getLast();
            if (front.windows.closeTop() != null) return true;
            others.remove(front);
        }
        boolean keep = front.pinned();
        if (front == this) hide();
        if (keep) putAway.add(front.app());
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menuKey(event)) return true;
        if (event.isEscape() && (closeTopWindow() || closeFrontApp())) return true;
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
