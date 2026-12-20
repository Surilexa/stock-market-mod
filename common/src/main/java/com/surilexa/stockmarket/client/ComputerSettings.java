package com.surilexa.stockmarket.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.mojang.blaze3d.platform.Window;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Computer's Settings app: its theme, how big its windows are, and which are pinned and where. Kept on the player's own
 * computer in {@code config/stockmarket-computer.json}.
 *
 * <p>Window size works like a monitor's resolution: while a Computer screen is open, Minecraft's
 * GUI scale is set so the Stock Market window is the size the player picked, from full screen
 * down to smaller sizes. Text stays sharp because the scale is always a whole number. The game's
 * own GUI scale comes back when the Computer closes.
 */
public final class ComputerSettings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "stockmarket-computer.json";
    /** GUI pixels the Computer needs: the Stock Market window (420 by 252), its frame and the taskbar. */
    private static final int NEED_W = 422;
    private static final int NEED_H = 270;
    /** The Stock Market window's size in GUI pixels, for naming window sizes. */
    private static final int APP_W = 420;
    private static final int APP_H = 252;

    private static final class Saved {
        String theme = Theme.Style.XP.name();
        /** How many steps the GUI scale is below the biggest one. */
        int windowSize = 0;
        /** Whether windows fill the screen. Null in files from before windows could move: then only step 0 did. */
        Boolean fullScreen;
        /** Where windows are pinned, by app. */
        Map<String, Spot> anchors = new HashMap<>();
        /** How big the player made windows, by app. */
        Map<String, Extent> windowSizes = new HashMap<>();
        /** The pinned windows that were on screen when the Computer was turned off, the one on top last. */
        List<String> openApps = new ArrayList<>();
        /** The pinned charts. */
        List<Graph> graphs = new ArrayList<>();
    }

    /** A window's width and height in GUI pixels. */
    public record Extent(int w, int h) {}

    /** A pinned chart: a stock and a range, "" for the player's net worth or "#browse" for the Browse window, and where it is. */
    public record Graph(String symbol, int range, int x, int y, int w, int h) {}

    /** Where a window is: 0 for the left or top edge of the room it has, 1 for the right or bottom, so a corner stays a corner at any size. */
    public record Spot(double x, double y) {}

    /** One of the sizes to pick from: a GUI scale, and whether windows fill the screen. */
    public record Size(int scale, boolean full) {}

    /** GUI pixels that must be left around the Stock Market window for a size to be offered as one that can be moved. */
    private static final int ROOM_W = 40;
    private static final int ROOM_H = 24;

    private static Saved saved;

    private ComputerSettings() {}

    public static Theme.Style theme() {
        try {
            return Theme.Style.valueOf(settings().theme.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Theme.Style.XP;
        }
    }

    public static void setTheme(Theme.Style style) {
        settings().theme = style.name();
        save();
        Theme.use(style);
    }

    /** True when windows should fill the screen above the taskbar. */
    public static boolean fullScreen() {
        return current(Minecraft.getInstance().getWindow()).full();
    }

    /** True when windows can also be smaller than the screen. */
    public static boolean canShrink() {
        return sizes(Minecraft.getInstance().getWindow()).size() > 1;
    }

    /** Makes windows fill the screen, or puts them back to the size they had before. */
    public static void toggleFullScreen() {
        settings().fullScreen = !fullScreen();
        save();
    }

    /** Where an app's window always opens, or null when it isn't pinned. */
    public static Spot anchor(ComputerDesktop.App app) {
        return settings().anchors.get(app.name());
    }

    /** Pins an app's window, or lets go of it for null. */
    public static void setAnchor(ComputerDesktop.App app, Spot spot) {
        if (spot == null) settings().anchors.remove(app.name());
        else settings().anchors.put(app.name(), spot);
        save();
    }

    /** How big the player made an app's window, or null. */
    static Extent windowSize(ComputerDesktop.App app) {
        return settings().windowSizes.get(app.name());
    }

    static void setWindowSize(ComputerDesktop.App app, Extent size) {
        settings().windowSizes.put(app.name(), size);
        save();
    }

    /** The pinned windows to open with the Computer, the one on top last. */
    static List<ComputerDesktop.App> openApps() {
        List<ComputerDesktop.App> out = new ArrayList<>();
        for (ComputerDesktop.App app : ComputerDesktop.App.values()) if (settings().openApps.contains(app.name()) && anchor(app) != null) out.add(app);
        out.sort(java.util.Comparator.comparingInt(a -> settings().openApps.indexOf(a.name())));
        return out;
    }

    static void setOpenApps(List<ComputerDesktop.App> apps) {
        List<String> names = apps.stream().map(Enum::name).toList();
        if (names.equals(settings().openApps)) return;
        settings().openApps = new ArrayList<>(names);
        save();
    }

    static List<Graph> graphs() {
        return List.copyOf(settings().graphs);
    }

    static void setGraphs(List<Graph> graphs) {
        if (graphs.equals(settings().graphs)) return;
        settings().graphs = new ArrayList<>(graphs);
        save();
    }

    // ------------------------------------------------------------------------------ window sizes

    /** The biggest whole GUI scale that still fits the Stock Market window and the taskbar. */
    public static int fullScale(Window window) {
        int s = 1;
        while (window.getScreenWidth() / (s + 1) >= NEED_W && window.getScreenHeight() / (s + 1) >= NEED_H) s++;
        return s;
    }

    /**
     * The scales to use, biggest first, down to 2. Scale 1 makes text too small to read, so it's
     * only for screens too small for anything else.
     */
    private static List<Integer> scales(Window window) {
        int full = fullScale(window);
        List<Integer> out = new ArrayList<>();
        for (int s = full; s >= Math.min(2, full); s--) out.add(s);
        return out;
    }

    /** The sizes Settings offers: full screen, then smaller and smaller windows that can be moved. */
    public static List<Size> sizes(Window window) {
        List<Size> out = new ArrayList<>();
        int full = fullScale(window);
        out.add(new Size(full, true));
        for (int s : scales(window)) {
            // At the biggest scale a window may fill the screen anyway, so there has to be some room around it.
            boolean room = window.getScreenWidth() / s >= NEED_W + ROOM_W && window.getScreenHeight() / s >= NEED_H + ROOM_H;
            if (s < full || room) out.add(new Size(s, false));
        }
        return out;
    }

    /** The size the player picked, or the closest one when the screen got smaller. */
    public static Size current(Window window) {
        List<Size> sizes = sizes(window);
        Saved s = settings();
        boolean full = s.fullScreen == null ? s.windowSize <= 0 : s.fullScreen;
        if (full || sizes.size() == 1) return sizes.get(0);
        int want = fullScale(window) - Math.max(0, s.windowSize);
        for (Size size : sizes) if (!size.full() && size.scale() <= want) return size;
        return sizes.get(sizes.size() - 1);
    }

    public static void setSize(Window window, Size size) {
        settings().fullScreen = size.full();
        if (!size.full()) settings().windowSize = fullScale(window) - size.scale();
        save();
    }

    /** The GUI scale for the size the player picked. */
    public static int scale(Window window) {
        return current(window).scale();
    }

    /** "Full screen", otherwise the Stock Market window's size on screen, like "1260 x 756". */
    public static String sizeLabel(Size size) {
        return size.full() ? "Full screen" : (APP_W * size.scale()) + " \u00D7 " + (APP_H * size.scale());
    }

    /** Sets Minecraft's GUI scale for the picked window size. */
    public static void applyScale(Minecraft mc) {
        Window window = mc.getWindow();
        int s = scale(window);
        if (window.getGuiScale() != s) window.setGuiScale(s);
    }

    /** Puts the game's own GUI scale back. */
    public static void restoreScale(Minecraft mc) {
        Window window = mc.getWindow();
        int s = window.calculateScale(mc.options.guiScale().get(), mc.isEnforceUnicode());
        if (window.getGuiScale() != s) window.setGuiScale(s);
    }

    // ------------------------------------------------------------------------------------ storage

    private static Saved settings() {
        if (saved == null) load();
        return saved;
    }

    private static Path file() {
        return Services.PLATFORM.getConfigDir().resolve(FILE_NAME);
    }

    private static void load() {
        saved = new Saved();
        Path file = file();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file)) {
            Saved read = GSON.fromJson(reader, Saved.class);
            if (read != null) saved = read;
            if (saved.anchors == null) saved.anchors = new HashMap<>();
            saved.anchors.values().removeIf(java.util.Objects::isNull);
            if (saved.windowSizes == null) saved.windowSizes = new HashMap<>();
            saved.windowSizes.values().removeIf(java.util.Objects::isNull);
            if (saved.openApps == null) saved.openApps = new ArrayList<>();
            if (saved.graphs == null) saved.graphs = new ArrayList<>();
            saved.graphs.removeIf(g -> g == null || g.symbol() == null || g.range() < 0 || g.range() > 3);
        } catch (IOException | JsonParseException e) {
            StockMarket.LOG.warn("Could not read the Computer's settings", e);
        }
    }

    private static void save() {
        try {
            Files.createDirectories(file().getParent());
            try (Writer writer = Files.newBufferedWriter(file())) {
                GSON.toJson(saved, writer);
            }
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save the Computer's settings", e);
        }
    }
}
