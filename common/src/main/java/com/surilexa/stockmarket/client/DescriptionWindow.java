package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.pod.PodDraft;
import com.surilexa.stockmarket.pod.PodSettings;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/** A place to write what a competition is about. Every change goes straight into the form. */
final class DescriptionWindow extends FloatingWindow {
    private static final int PAD = 4;

    private final Font font;
    private final PodDraft draft;
    private MultiLineEditBox box;
    private int boxW;
    private int boxH;
    private int boxX;
    private int boxY;

    DescriptionWindow(Font font, PodDraft draft, int x, int y) {
        super(x, y, 250, 136, 170, 84, true);
        this.font = font;
        this.draft = draft;
    }

    @Override
    protected String title() {
        return "Description";
    }

    /** True if this is about that form. */
    boolean isFor(PodDraft form) {
        return draft == form;
    }

    /** True while typing goes into it. */
    boolean typing() {
        return box != null && box.isFocused();
    }

    void stopTyping() {
        if (box != null) box.setFocused(false);
    }

    boolean keyPressed(KeyEvent event) {
        box.keyPressed(event);
        return true; // nothing else on the screen should react while typing here
    }

    boolean charTyped(CharacterEvent event) {
        return box.charTyped(event);
    }

    /** Lines are broken at the box's width, so it's made again when the window is resized. */
    private void build(int w, int h) {
        boolean focus = box == null || box.isFocused();
        boxW = w;
        boxH = h;
        box = MultiLineEditBox.builder().setShowBackground(false).setShowDecorations(false).setTextShadow(false).setTextColor(Theme.TEXT)
                .setCursorColor(Theme.TEXT).build(font, w, h, Component.literal("Description"));
        box.setCharacterLimit(PodSettings.MAX_DESCRIPTION);
        box.setValue(draft.description);
        box.setValueListener(text -> draft.description = text);
        box.setFocused(focus);
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        int h = ch - 12;
        if (box == null || boxW != cw || boxH != h) build(cw, h);
        boxX = cx;
        boxY = cy;
        box.setPosition(cx, cy);
        g.fill(cx, cy, cx + cw, cy + h, box.isFocused() ? Theme.ACCENT : Theme.FIELD_LINE);
        g.fill(cx + 1, cy + 1, cx + cw - 1, cy + h - 1, Theme.FIELD);
        box.extractRenderState(g, mouseX, mouseY, 0);
        if (draft.description.isEmpty()) {
            g.textWithWordWrap(font, Component.literal("What is this competition about? Players read it on the Rules tab."), cx + PAD + 4, cy + PAD, cw - 2 * PAD - 4,
                    Theme.DIM, false);
        }
        String count = draft.description.length() + " / " + PodSettings.MAX_DESCRIPTION;
        g.text(font, count, cx + cw - font.width(count) - 8, cy + h + 4, Theme.DIM, false);
        g.text(font, font.plainSubstrByWidth("Saved with the form", cw - font.width(count) - 16), cx, cy + h + 4, Theme.DIM, false);
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        if (box == null || mouseX < boxX || mouseX >= boxX + boxW || mouseY < boxY || mouseY >= boxY + boxH) return false;
        box.setFocused(true);
        box.mouseClicked(new MouseButtonEvent(mouseX, mouseY, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
        return true;
    }

    @Override
    protected void contentScrolled(double amount) {
        if (box != null) box.setScrollAmount(box.scrollAmount() - amount * 9);
    }
}
