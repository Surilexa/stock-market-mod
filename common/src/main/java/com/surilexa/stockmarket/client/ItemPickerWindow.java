package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.Pods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The player's inventory, to pick items for a pod's reward: click a stack, set how many, then add
 * them. The server takes them out of the inventory right away and keeps them for the winner, or
 * copies them for a server-wide season.
 */
final class ItemPickerWindow extends FloatingWindow {
    static final int WIDTH = 176;
    static final int HEIGHT = 177;
    private static final int CELL = 18;
    private static final int BUTTON_H = 13;
    private static final int HOTBAR = 9;

    private record Hit(int x1, int y1, int x2, int y2, Runnable click) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    final String podId;
    final int place;
    private final List<Hit> hits = new ArrayList<>();
    private int slot = -1;
    /** The item that was in the slot when it was picked, so a changed inventory drops the pick. */
    private String item = "";
    private int count;
    private int mouseX;
    private int mouseY;

    /** @param place 0 for 1st place */
    ItemPickerWindow(String podId, int place, int x, int y) {
        super(x, y, WIDTH, HEIGHT, WIDTH, HEIGHT, false);
        this.podId = podId;
        this.place = place;
    }

    @Override
    protected String title() {
        return "Items for " + Pods.place(place + 1) + " place";
    }

    private static ItemStack stack(int slot) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null || slot < 0 ? ItemStack.EMPTY : mc.player.getInventory().getItem(slot);
    }

    private static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private void pick(int slot) {
        ItemStack stack = stack(slot);
        this.slot = stack.isEmpty() ? -1 : slot;
        item = stack.isEmpty() ? "" : id(stack);
        count = stack.getCount();
    }

    private void count(int n) {
        count = Math.max(1, Math.min(n, stack(slot).getCount()));
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        hits.clear();
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        ItemStack picked = stack(slot);
        if (slot >= 0 && (picked.isEmpty() || !id(picked).equals(item))) {
            pick(-1);
            picked = ItemStack.EMPTY;
        }
        if (slot >= 0) count(count);

        g.text(font, "Click a stack to pick it.", cx, cy, Theme.NOTE, false);
        int gx = cx + (cw - 9 * CELL) / 2;
        int y = cy + 12;
        // Like the inventory screen: three rows, then the hotbar below them.
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 9; col++) {
                int s = row < 3 ? HOTBAR + row * 9 + col : col;
                drawSlot(g, font, s, gx + col * CELL, y + row * CELL + (row == 3 ? 4 : 0));
            }
        }
        y += 4 * CELL + 9;

        PodPayloads.PodEntry pod = AccountMenu.pod(podId);
        int stacks = pod == null || place >= pod.prizes().size() ? 0 : pod.prizes().get(place).items().size();
        boolean full = stacks >= Pod.MAX_ITEMS;
        boolean ready = slot >= 0 && !full;
        int x = cx;
        x = button(g, font, x, y, 13, "-", ready ? () -> count(count - 1) : null, false) + 1;
        String n = slot < 0 ? "0" : String.valueOf(count);
        g.fill(x, y, x + 24, y + BUTTON_H, Theme.FIELD);
        g.text(font, n, x + 12 - font.width(n) / 2, y + 3, ready ? Theme.TEXT : Theme.DIM, false);
        x = button(g, font, x + 25, y, 13, "+", ready ? () -> count(count + 1) : null, false) + 4;
        ItemStack whole = picked;
        x = button(g, font, x, y, 20, "1", ready ? () -> count(1) : null, false) + 2;
        x = button(g, font, x, y, 30, "Half", ready ? () -> count((whole.getCount() + 1) / 2) : null, false) + 2;
        button(g, font, x, y, 24, "All", ready ? () -> count(whole.getCount()) : null, false);
        y += BUTTON_H + 5;

        button(g, font, cx, y, cw - 44, font.plainSubstrByWidth(ready ? "Add " + (count == 1 ? "" : count + " ") + picked.getHoverName().getString() : "Add",
                cw - 50), ready ? this::send : null, ready);
        button(g, font, cx + cw - 42, y, 42, "Done", this::close, false);
        y += BUTTON_H + 4;
        String note = full ? "This reward is full: " + Pod.MAX_ITEMS + " stacks at most."
                : pod != null && pod.server() ? "The server gives a copy of them, so you keep yours."
                : "They leave your inventory now. You can take them back until the season starts.";
        g.textWithWordWrap(font, Component.literal(note), cx, y, cw, full ? Theme.GOLD : Theme.DIM, false);
    }

    private void drawSlot(GuiGraphicsExtractor g, Font font, int s, int x, int y) {
        ItemStack stack = stack(s);
        boolean over = mouseX >= x && mouseX < x + CELL && mouseY >= y && mouseY < y + CELL;
        g.fill(x, y, x + CELL - 1, y + CELL - 1, s == slot ? Theme.TAB_ON : over && !stack.isEmpty() ? Theme.BUTTON_FACE_HOT : Theme.BUTTON_FACE);
        hits.add(new Hit(x, y, x + CELL, y + CELL, () -> pick(s)));
        if (stack.isEmpty()) return;
        g.item(stack, x, y);
        g.itemDecorations(font, stack, x, y);
        if (over) g.setTooltipForNextFrame(font, stack, mouseX, mouseY);
    }

    private int button(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, Runnable click, boolean strong) {
        boolean hover = click != null && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + BUTTON_H;
        g.fill(x, y, x + w, y + BUTTON_H, hover ? Theme.ACCENT : Theme.BUTTON_LINE);
        g.fill(x + 1, y + 1, x + w - 1, y + BUTTON_H - 1, strong ? Theme.TAB_ON : click == null ? Theme.BUTTON_OFF : hover ? Theme.BUTTON_FACE_HOT
                : Theme.BUTTON_FACE);
        g.text(font, label, x + (w - font.width(label) + 1) / 2, y + 3, strong ? Theme.TAB_ON_TEXT : click == null ? Theme.DIM : Theme.TEXT, false);
        if (click != null) hits.add(new Hit(x, y, x + w, y + BUTTON_H, click));
        return x + w;
    }

    private void send() {
        Services.NETWORK.sendToServer(new PodPayloads.PrizeItem(podId, place, slot, count, item));
        pick(-1);
    }

    @Override
    protected boolean contentClicked(double mx, double my) {
        for (Hit hit : List.copyOf(hits)) {
            if (hit.contains(mx, my)) {
                hit.click().run();
                return true;
            }
        }
        return false;
    }

    /** The wheel changes how many. */
    @Override
    protected void contentScrolled(double amount) {
        if (slot >= 0) count(count + (int) Math.signum(amount));
    }
}
