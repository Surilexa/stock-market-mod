package com.surilexa.stockmarket.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.surilexa.stockmarket.StockMarket;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;


/** Client-side setup shared by both loaders. */
public final class StockClient {
    public static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, "stockmarket"));
    public static final KeyMapping OPEN_SCREEN = new KeyMapping("key.stockmarket.open", InputConstants.KEY_K, CATEGORY);

    private StockClient() {}

    /** Called at the end of every client tick. */
    public static void tick(Minecraft mc) {
        while (OPEN_SCREEN.consumeClick()) {
            if (mc.player != null && mc.gui.screen() == null) {
                mc.gui.setScreen(new StockScreen());
            }
        }
    }
}
