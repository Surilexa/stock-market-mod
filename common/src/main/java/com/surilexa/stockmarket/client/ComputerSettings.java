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
import java.util.List;
import java.util.Locale;

/**
 * The Computer's Settings app: its theme and how big its windows are. Kept on the player's own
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
        /** 0 for full screen, 1 for the next size down, and so on. */
        int windowSize = 0;
    }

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

    /** 0 for full screen, 1 for the next size down, and so on. */
    public static int windowSize() {
        return Math.max(0, settings().windowSize);
    }

    public static void setWindowSize(int steps) {
        settings().windowSize = Math.max(0, steps);
        save();
    }

    /** True when windows should fill the screen above the taskbar. */
    public static boolean fullScreen() {
        Window window = Minecraft.getInstance().getWindow();
        return scales(window).indexOf(scale(window)) == 0;
    }

    // ------------------------------------------------------------------------------ window sizes

    /** The biggest whole GUI scale that still fits the Stock Market window and the taskbar. */
    public static int fullScale(Window window) {
        int s = 1;
        while (window.getScreenWidth() / (s + 1) >= NEED_W && window.getScreenHeight() / (s + 1) >= NEED_H) s++;
        return s;
    }

    /**
     * The scales Settings offers, biggest (full screen) first, down to 2. Scale 1 makes text too
     * small to read, so it's only offered on screens too small for anything else.
     */
    public static List<Integer> scales(Window window) {
        int full = fullScale(window);
        List<Integer> out = new ArrayList<>();
        for (int s = full; s >= Math.min(2, full); s--) out.add(s);
        return out;
    }

    /** The GUI scale for the size the player picked (the smallest offered if the screen got smaller). */
    public static int scale(Window window) {
        List<Integer> s = scales(window);
        return s.get(Math.min(windowSize(), s.size() - 1));
    }

    /** "Full screen" for the biggest size, otherwise the Stock Market window's size on screen, like "1260 x 756". */
    public static String sizeLabel(Window window, int scale) {
        return scale == fullScale(window) ? "Full screen" : (APP_W * scale) + " \u00D7 " + (APP_H * scale);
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
