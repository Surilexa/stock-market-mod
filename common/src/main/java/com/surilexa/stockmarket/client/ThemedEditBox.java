package com.surilexa.stockmarket.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * A Computer text box that follows the {@link Theme}: Minecraft's own box in the Windows XP style,
 * and a flat box in the theme's colors in Dark and Light. The style is picked when the screen is
 * built, which happens again after Settings closes.
 */
public class ThemedEditBox extends EditBox {
    private final Font font;
    private final boolean themed;
    /** The gray text shown while the box is empty. Minecraft draws hints with a drop shadow, so a themed box draws its own. */
    private Component hint;

    public ThemedEditBox(Font font, int x, int y, int width, int height, Component message) {
        super(font, x, y, width, height, message);
        this.font = font;
        themed = ComputerSettings.theme() != Theme.Style.XP;
        if (themed) setTextShadow(false);
    }

    @Override
    public void setHint(Component hint) {
        if (!themed) {
            super.setHint(hint);
            return;
        }
        this.hint = hint;
        super.setHint(Component.empty());
    }

    /**
     * Minecraft only checks this to decide whether to draw its own box, so a themed box says no
     * while still placing its text like a bordered one.
     */
    @Override
    public boolean isBordered() {
        return !themed && super.isBordered();
    }

    @Override
    public int getInnerWidth() {
        return themed ? getWidth() - 8 : super.getInnerWidth();
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        if (themed && isVisible()) {
            int x = getX();
            int y = getY();
            g.fill(x, y, x + getWidth(), y + getHeight(), isFocused() ? Theme.ACCENT : Theme.FIELD_LINE);
            g.fill(x + 1, y + 1, x + getWidth() - 1, y + getHeight() - 1, Theme.FIELD);
            setTextColor(Theme.TEXT);
            setTextColorUneditable(Theme.DIM);
        }
        super.extractWidgetRenderState(g, mouseX, mouseY, partial);
        if (themed && isVisible() && hint != null && getValue().isEmpty() && !isFocused()) {
            String text = font.plainSubstrByWidth(hint.getString(), getInnerWidth());
            g.text(font, text, getX() + 4, getY() + (getHeight() - 8) / 2, Theme.DIM, false);
        }
    }
}
