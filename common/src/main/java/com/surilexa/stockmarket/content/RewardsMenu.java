package com.surilexa.stockmarket.content;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The Rewards inventory: items the player won in a season, like a chest they can take things out of
 * but not put anything in. Opened from the Computer or the Phone.
 */
public class RewardsMenu extends AbstractContainerMenu {
    public static final int ROWS = 3;
    public static final int SIZE = ROWS * 9;
    /** The button that moves everything into the player's inventory. */
    public static final int TAKE_ALL = 0;

    /** The rewards on the server. There can be more of them than slots. */
    public interface Source extends Container {
        /** Puts the next rewards in once every slot is empty. True if there were any. */
        boolean refill();

        /** How many stacks wait behind the ones in the slots. */
        int more();

        /** The player closed the inventory. */
        void closed(Player player);
    }

    private final Container rewards;
    private final DataSlot more = DataSlot.standalone();

    /** On the client, which gets the items from the server. */
    public RewardsMenu(int id, Inventory inventory) {
        this(id, inventory, new SimpleContainer(SIZE));
    }

    public RewardsMenu(int id, Inventory inventory, Container rewards) {
        super(ModContent.REWARDS.get(), id);
        this.rewards = rewards;
        for (int i = 0; i < SIZE; i++) addSlot(new TakeOnly(rewards, i, 8 + i % 9 * 18, 18 + i / 9 * 18));
        addStandardInventorySlots(inventory, 8, 18 + ROWS * 18 + 13);
        addDataSlot(more);
        if (rewards instanceof Source s) more.set(s.more());
    }

    private static final class TakeOnly extends Slot {
        TakeOnly(Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }
    }

    public boolean isEmpty() {
        return rewards.isEmpty();
    }

    /** How many stacks wait behind the ones in the slots. */
    public int more() {
        return more.get();
    }

    /** Shift-click: from the rewards into the inventory, never the other way. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= SIZE) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        if (!moveItemStackTo(stack, SIZE, slots.size(), true)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return before;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (button != TAKE_ALL || !(rewards instanceof Source source)) return false;
        do {
            for (int i = 0; i < SIZE; i++) quickMoveStack(player, i);
        } while (rewards.isEmpty() && source.refill());
        return true;
    }

    /** Runs every tick on the server, after any click is done. */
    @Override
    public void broadcastChanges() {
        if (rewards instanceof Source source) {
            if (rewards.isEmpty()) source.refill();
            more.set(source.more());
        }
        super.broadcastChanges();
    }

    @Override
    public boolean stillValid(Player player) {
        return rewards.stillValid(player);
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (rewards instanceof Source source) source.closed(player);
    }
}
