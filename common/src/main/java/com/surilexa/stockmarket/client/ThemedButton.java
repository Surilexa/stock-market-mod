package com.surilexa.stockmarket.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;

/**
 * A Computer button that follows the {@link Theme}: Minecraft's own button in the Windows XP style,
 * and a flat button in Dark and Light. Made like Minecraft's buttons, with {@link #create}.
 */
public class ThemedButton extends Button {
    /**
     * For tabs and filters, where the turned-off button is the one in use: it's drawn picked
     * (filled with the accent color) instead of grayed out.
     */
    private final boolean tab;
    /** When set, says whether the button is the one in use (for switches that can also be turned off). */
    private final BooleanSupplier picked;

    protected ThemedButton(int x, int y, int w, int h, Component message, OnPress onPress, boolean tab, BooleanSupplier picked) {
        super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        this.tab = tab;
        this.picked = picked;
    }

    public static Builder create(Component message, OnPress onPress) {
        return new Builder(message, onPress);
    }

    /**
     * Keyboard focus lights a button up too, but not the focus a mouse click leaves behind: a tab
     * clicked earlier would otherwise stay lit after another way back to it (like a right-click on
     * a News mover). Minecraft's own button, used in the Windows XP style, asks this.
     */
    @Override
    public boolean isHoveredOrFocused() {
        return isHovered() || isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        if (Theme.style() == Theme.Style.XP) {
            extractDefaultSprite(g);
            extractDefaultLabel(g.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE));
            return;
        }
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean picked = tab ? !active : this.picked != null && this.picked.getAsBoolean();
        boolean hot = active && isHoveredOrFocused();
        int edge = picked ? Theme.TAB_ON : hot ? Theme.ACCENT : Theme.BUTTON_LINE;
        int fill = picked ? Theme.TAB_ON : !active ? Theme.BUTTON_OFF : hot ? Theme.BUTTON_FACE_HOT : Theme.BUTTON_FACE;
        g.fill(x, y, x + w, y + h, edge);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);

        Font font = Minecraft.getInstance().font;
        String label = getMessage().getString();
        if (font.width(label) > w - 4) label = font.plainSubstrByWidth(label, Math.max(0, w - 4 - font.width("..."))).stripTrailing() + "...";
        int color = picked ? Theme.TAB_ON_TEXT : active ? Theme.TEXT : Theme.DIM;
        g.text(font, label, x + (w - font.width(label) + 1) / 2, y + (h - 7) / 2, color, false);
    }

    /** Like {@link Button.Builder}, for themed buttons. */
    public static final class Builder {
        private final Component message;
        private final OnPress onPress;
        private int x;
        private int y;
        private int width = 150;
        private int height = 20;
        private Tooltip tooltip;
        private boolean tab;
        private BooleanSupplier picked;

        private Builder(Component message, OnPress onPress) {
            this.message = message;
            this.onPress = onPress;
        }

        public Builder bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            return this;
        }

        public Builder tooltip(Tooltip tooltip) {
            this.tooltip = tooltip;
            return this;
        }

        /** Draw the button as picked while it's turned off (see {@link ThemedButton#tab}). */
        public Builder tab() {
            this.tab = true;
            return this;
        }

        /** Draw the button as picked while {@code picked} says so. */
        public Builder picked(BooleanSupplier picked) {
            this.picked = picked;
            return this;
        }

        public ThemedButton build() {
            ThemedButton button = new ThemedButton(x, y, width, height, message, onPress, tab, picked);
            button.setTooltip(tooltip);
            return button;
        }
    }
}
