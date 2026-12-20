package com.surilexa.stockmarket.content;

import com.surilexa.stockmarket.platform.Services;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

import java.util.function.Supplier;

/** The mod's items, blocks and inventories. */
public final class ModContent {
    public static Supplier<PhoneItem> PHONE;
    public static Supplier<ComputerBlock> COMPUTER;
    public static Supplier<BlockItem> COMPUTER_ITEM;
    public static Supplier<MenuType<RewardsMenu>> REWARDS;

    private ModContent() {}

    /** Called once from each loader's entrypoint, before registries freeze. */
    public static void register() {
        PHONE = Services.REGISTRY.registerItem("phone", PhoneItem::new, () -> new Item.Properties().stacksTo(1));
        COMPUTER = Services.REGISTRY.registerBlock("computer", ComputerBlock::new, () -> BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5f, 6.0f)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL)
                .lightLevel(state -> 7));
        COMPUTER_ITEM = Services.REGISTRY.registerItem("computer",
                props -> new BlockItem(COMPUTER.get(), props), () -> new Item.Properties().useBlockDescriptionPrefix());
        REWARDS = Services.REGISTRY.registerMenu("rewards", RewardsMenu::new);
    }

    /** Everything shown in the mod's own creative tab, in order. */
    public static java.util.List<Item> tabItems() {
        return java.util.List.of(PHONE.get(), COMPUTER_ITEM.get());
    }
}
