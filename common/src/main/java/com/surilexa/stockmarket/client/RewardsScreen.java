package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.content.RewardsMenu;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

/** The Rewards inventory, which looks like a chest. Closing it goes back to the Computer or the Phone. */
public class RewardsScreen extends AbstractContainerScreen<RewardsMenu> {
    private static final Identifier CHEST = Identifier.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int TOP_H = 17 + RewardsMenu.ROWS * 18;
    private static final int LABEL = 0xFF404040;

    private final Screen back;
    private Button takeAll;

    public RewardsScreen(RewardsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, TOP_H + 97);
        inventoryLabelY = imageHeight - 94;
        Screen open = Minecraft.getInstance().gui.screen();
        back = open instanceof PhoneScreen || open instanceof ComputerScreen ? open : null;
    }

    /** Asks the server to open it. */
    static void open() {
        Services.NETWORK.sendToServer(PodPayloads.PodAction.of(PodPayloads.Action.OPEN_REWARDS, ""));
    }

    /** How many stacks are waiting, for the badge on its buttons. */
    static int waiting() {
        return ClientMarketData.pods() == null ? 0 : ClientMarketData.pods().parcels().size();
    }

    @Override
    protected void init() {
        super.init();
        takeAll = addRenderableWidget(Button.builder(Component.literal("Take all"),
                        b -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, RewardsMenu.TAKE_ALL))
                .tooltip(Tooltip.create(Component.literal("Put everything that fits in your inventory")))
                .bounds(leftPos + imageWidth - 59, topPos + 3, 52, 13).build());
        takeAll.active = !menu.isEmpty();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        takeAll.active = !menu.isEmpty();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        super.extractBackground(g, mouseX, mouseY, partial);
        g.blit(RenderPipelines.GUI_TEXTURED, CHEST, leftPos, topPos, 0, 0, imageWidth, TOP_H, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, CHEST, leftPos, topPos + TOP_H, 0, 126, imageWidth, 96, 256, 256);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        super.extractLabels(g, mouseX, mouseY);
        if (menu.more() > 0) {
            String text = "+" + menu.more() + " more";
            g.text(font, text, imageWidth - 8 - font.width(text), inventoryLabelY, LABEL, false);
        }
        if (menu.isEmpty()) {
            g.fill(7, 17, imageWidth - 7, TOP_H, 0xFFC6C6C6);
            g.textWithWordWrap(font, Component.literal("Nothing to pick up. Items you win in a season wait here for you. Cash goes straight to your main account."),
                    12, 24, imageWidth - 24, LABEL, false);
        }
    }

    @Override
    public void onClose() {
        super.onClose();
        if (back != null) minecraft.gui.setScreen(back);
    }
}
