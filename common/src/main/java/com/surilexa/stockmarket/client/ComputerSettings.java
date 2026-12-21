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
 */
public final class ComputerSettings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "stockmarket-computer.json";
    private static final int NEED_W = 422;
    private static final int NEED_H = 270;
    private static final int APP_W = 420;
    private static final int APP_H = 252;

    private static final class Saved {
        String theme = Theme.Style.XP.name();
        int windowSize = 0;
        Boolean fullScreen;
        Map<String, Spot> anchors = new HashMap<>();
        Map<String, Extent> windowSizes = new HashMap<>();
        List<String> openApps = new ArrayList<>();
        List<Graph> graphs = new ArrayList<>();
    }

    public record Extent(int w, int h) {}

    public record Graph(String symbol, int range, int x, int y, int w, int h) {}

    public record Spot(double x, double y) {}

    public record Size(int scale, boolean full) {}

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

    public static boolean fullScreen() {
        return current(Minecraft.getInstance().getWindow()).full();
    }

    public static boolean canShrink() {
        return sizes(Minecraft.getInstance().getWindow()).size() > 1;
    }

    public static void toggleFullScreen() {
        settings().fullScreen = !fullScreen();
        save();
    }

    public static Spot anchor(ComputerDesktop.App app) {
        return settings().anchors.get(app.name());
    }

    public static void setAnchor(ComputerDesktop.App app, Spot spot) {
        if (spot == null) settings().anchors.remove(app.name());
        else settings().anchors.put(app.name(), spot);
        save();
    }

    static Extent windowSize(ComputerDesktop.App app) {
        return settings().windowSizes.get(app.name());
    }

    static void setWindowSize(ComputerDesktop.App app, Extent size) {
        settings().windowSizes.put(app.name(), size);
        save();
    }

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

    public static int fullScale(Window window) {
        int s = 1;
        while (window.getScreenWidth() / (s + 1) >= NEED_W && window.getScreenHeight() / (s + 1) >= NEED_H) s++;
        return s;
    }

    private static List<Integer> scales(Window window) {
        int full = fullScale(window);
        List<Integer> out = new ArrayList<>();
        for (int s = full; s >= Math.min(2, full); s--) out.add(s);
        return out;
    }

    public static List<Size> sizes(Window window) {
        List<Size> out = new ArrayList<>();
        int full = fullScale(window);
        out.add(new Size(full, true));
        for (int s : scales(window)) {
            boolean room = window.getScreenWidth() / s >= NEED_W + ROOM_W && window.getScreenHeight() / s >= NEED_H + ROOM_H;
            if (s < full || room) out.add(new Size(s, false));
        }
        return out;
    }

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

    public static int scale(Window window) {
        return current(window).scale();
    }

    public static String sizeLabel(Size size) {
        return size.full() ? "Full screen" : (APP_W * size.scale()) + " \u00D7 " + (APP_H * size.scale());
    }

    public static void applyScale(Minecraft mc) {
        Window window = mc.getWindow();
        int s = scale(window);
        if (window.getGuiScale() != s) window.setGuiScale(s);
    }

    public static void restoreScale(Minecraft mc) {
        Window window = mc.getWindow();
        int s = window.calculateScale(mc.options.guiScale().get(), mc.isEnforceUnicode());
        if (window.getGuiScale() != s) window.setGuiScale(s);
    }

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
            com.surilexa.stockmarket.SafeFiles.write(file(), GSON.toJson(saved));
        } catch (IOException e) {
            StockMarket.LOG.warn("Could not save the Computer's settings", e);
        }
    }
}
