package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.content.ModContent;
import com.surilexa.stockmarket.network.Payloads;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Client-side setup shared by both loaders. */
public final class StockClient {
    public static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, "stockmarket"));
    public static final KeyMapping OPEN_PHONE = new KeyMapping("key.stockmarket.open_phone", InputConstants.KEY_K, CATEGORY);

    private StockClient() {}

    /** Called at the end of every client tick. */
    public static void tick(Minecraft mc) {
        while (OPEN_PHONE.consumeClick()) {
            if (mc.player == null || mc.gui.screen() != null) continue;
            if (mc.player.getInventory().contains(stack -> stack.is(ModContent.PHONE.get()))) {
                mc.gui.setScreen(new PhoneScreen());
            } else {
                mc.player.sendOverlayMessage(Component.translatable("message.stockmarket.need_phone"));
            }
        }
    }

    /** The server asked us to open a market screen. */
    public static void onOpenScreen(Payloads.OpenScreen payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (payload.kind() == Payloads.OpenScreen.COMPUTER) {
            // The Computer starts on its desktop, with the Stock Market and Leaderboard apps.
            mc.gui.setScreen(new DesktopScreen(payload.pos().orElse(null)));
        } else {
            mc.gui.setScreen(new PhoneScreen());
        }
    }
}
