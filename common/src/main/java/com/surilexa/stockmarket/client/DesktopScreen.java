package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * What the Computer shows first: the desktop with its {@link DesktopIcons icons}, the pinned windows
 * and the taskbar, while no app is in use.
 */
public class DesktopScreen extends ComputerScreen {
    public DesktopScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.desktop"), computerPos);
    }

    @Override
    protected ComputerDesktop.App app() {
        return ComputerDesktop.App.DESKTOP;
    }

    @Override
    public void added() {
        super.added();
        Services.NETWORK.sendToServer(Payloads.SyncRequest.INSTANCE);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        super.extractRenderState(g, mouseX, mouseY, partial);
        g.nextStratum();
        drawOnTop(g, mouseX, mouseY);
    }
}
