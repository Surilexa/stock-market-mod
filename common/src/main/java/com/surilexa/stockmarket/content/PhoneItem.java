package com.surilexa.stockmarket.content;

import com.surilexa.stockmarket.network.MarketSync;
import com.surilexa.stockmarket.network.Payloads;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/** Handheld market: right-click to open the simple one-column phone screen. */
public class PhoneItem extends Item {
    public PhoneItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            MarketSync.openScreen(serverPlayer, Payloads.OpenScreen.PHONE, null);
        }
        return InteractionResult.SUCCESS;
    }
}
