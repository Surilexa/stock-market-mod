package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Messages about things that happened without the player asking just now, like a filled order or a
 * season that ended. Players who are offline get them when they next join. Server thread only.
 */
public final class Notices {
    private Notices() {}

    /** Tells the player now if they're online, otherwise when they next join. */
    public static void tell(MinecraftServer server, UUID id, String message, boolean good) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null) {
            leave(id, message);
            return;
        }
        player.sendSystemMessage(Component.literal(message).withStyle(good ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        if (Services.NETWORK.canSend(player, Payloads.TradeFeedback.TYPE)) {
            Services.NETWORK.sendToPlayer(player, new Payloads.TradeFeedback(good, message));
        }
    }

    /** Keeps a message for when the player next joins. Notices about season accounts are kept in the main one too. */
    public static void leave(UUID id, String message) {
        AccountStore.get().getOrCreate(id, null).addNotice(message);
        AccountStore.get().markChanged(id);
    }

    /** Shows a player who just joined what they missed. */
    public static void deliver(ServerPlayer player) {
        Account account = AccountStore.get().getOrCreate(player.getUUID(), player.getPlainTextName());
        if (account.notices.isEmpty()) return;
        player.sendSystemMessage(Component.literal("While you were away:").withStyle(ChatFormatting.GOLD));
        for (String notice : account.notices) {
            player.sendSystemMessage(Component.literal("  " + notice).withStyle(ChatFormatting.GRAY));
        }
        account.notices.clear();
        AccountStore.get().markChanged(player.getUUID());
    }
}
