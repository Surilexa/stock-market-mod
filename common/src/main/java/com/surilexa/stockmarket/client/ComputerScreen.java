package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * A screen of the Computer. While one is open, Minecraft's GUI scale follows the window size picked
 * in Settings, and the game's own scale comes back when the Computer closes (or another kind of
 * screen opens, like a link prompt). Colors follow the theme picked in Settings.
 */
public abstract class ComputerScreen extends Screen {
    /** The app window's frame on screen, set by {@link #layoutWindow}. */
    protected int frameX;
    protected int frameY;
    protected int frameW;
    protected int frameH;

    protected ComputerScreen(Component title) {
        super(title);
    }

    @Override
    public void added() {
        super.added();
        // Runs before init, so the screen is laid out at the Computer's scale from the start.
        ComputerSettings.applyScale(minecraft);
    }

    @Override
    public void removed() {
        ComputerSettings.restoreScale(minecraft);
        super.removed();
    }

    /** Minecraft resets the GUI scale when the game window changes size; set the Computer's again. */
    @Override
    public void resize(int width, int height) {
        ComputerSettings.applyScale(minecraft);
        super.resize(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
    }

    /** Lays the screen out again after the window size changed in Settings. */
    protected void rescale() {
        resize(width, height);
    }

    /** The desktop behind every app, in the theme's colors. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        ComputerDesktop.drawWallpaper(g, width, height - ComputerDesktop.TASKBAR_H);
    }

    /**
     * Places an app window that needs {@code w} by {@code h}: centered above the taskbar, or filling
     * the screen above the taskbar when the window size is Full screen. Sets the frame fields.
     */
    protected void layoutWindow(int w, int h) {
        int bar = ComputerDesktop.taskbarRoom(height, h);
        if (ComputerSettings.fullScreen()) {
            frameX = 1;
            frameY = 1;
            frameW = Math.max(w, width - 2);
            frameH = Math.max(h, height - bar - 2);
        } else {
            frameX = (width - w) / 2;
            frameY = Math.max(1, (height - bar - h) / 2);
            frameW = w;
            frameH = h;
        }
    }

    /** The window's body and frame, with its title bar. */
    protected void drawWindow(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(frameX, frameY, frameX + frameW, frameY + frameH, Theme.BODY);
        ComputerDesktop.drawWindowFrame(g, font, frameX, frameY, frameW, frameH, title.getString(), mouseX, mouseY);
    }

    /** The title bar button under the mouse: {@link ComputerDesktop#MINIMIZE}, {@link ComputerDesktop#CLOSE} or 0. */
    protected int windowButtonAt(double mx, double my) {
        return ComputerDesktop.windowButtonAt(frameX, frameY, frameW, mx, my);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
