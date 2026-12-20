package com.surilexa.stockmarket.pod;

import com.google.gson.JsonElement;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.content.RewardsMenu;
import com.surilexa.stockmarket.network.PodSync;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;
import java.util.UUID;

/**
 * The items waiting for one player, as the slots of the {@link RewardsMenu}. Whatever leaves a slot
 * is taken off the saved list right then, so nothing can be picked up twice. Server thread only.
 */
final class RewardsBox extends SimpleContainer implements RewardsMenu.Source {
    private final UUID player;
    private final HolderLookup.Provider registries;
    /** The saved parcel each slot's item came from, and how many it held. */
    private final Pods.Parcel[] from = new Pods.Parcel[RewardsMenu.SIZE];
    private final int[] counts = new int[RewardsMenu.SIZE];
    private int more;
    private boolean filling;

    RewardsBox(UUID player, HolderLookup.Provider registries) {
        super(RewardsMenu.SIZE);
        this.player = player;
        this.registries = registries;
        refill();
    }

    @Override
    public boolean refill() {
        filling = true;
        int slot = 0;
        more = 0;
        Arrays.fill(from, null);
        for (Pods.Parcel p : AccountStore.get().pods().parcels(player)) {
            ItemStack stack = PodService.load(p.item(), registries);
            if (stack.isEmpty()) continue; // from a mod that isn't installed right now: kept until it is
            if (slot == getContainerSize()) {
                more++;
                continue;
            }
            from[slot] = p;
            counts[slot] = stack.getCount();
            setItem(slot++, stack);
        }
        filling = false;
        return slot > 0;
    }

    @Override
    public int more() {
        return more;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return false;
    }

    @Override
    public void setChanged() {
        super.setChanged();
        if (filling) return;
        Pods pods = AccountStore.get().pods();
        boolean changed = false;
        for (int i = 0; i < from.length; i++) {
            Pods.Parcel parcel = from[i];
            if (parcel == null) continue;
            ItemStack now = getItem(i);
            if (!now.isEmpty() && now.getCount() == counts[i]) continue;
            JsonElement rest = now.isEmpty() ? null : PodService.save(now, registries);
            from[i] = rest == null ? null : new Pods.Parcel(rest, parcel.note());
            counts[i] = now.getCount();
            pods.replace(player, parcel, from[i]);
            changed = true;
        }
        if (!changed) return;
        AccountStore.get().markPodsChanged();
        PodSync.queue(player);
    }

    @Override
    public boolean stillValid(Player who) {
        return who.getUUID().equals(player) && who.isAlive();
    }

    @Override
    public void closed(Player who) {
        // Everything still here is on the saved list. Nothing may be taken from the slots after this.
        filling = true;
        clearContent();
    }
}
