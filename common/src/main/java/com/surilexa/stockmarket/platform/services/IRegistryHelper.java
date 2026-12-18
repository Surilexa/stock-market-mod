package com.surilexa.stockmarket.platform.services;

import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Function;
import java.util.function.Supplier;

/** Registers game content the way each loader expects. The returned supplier is valid once registration has run. */
public interface IRegistryHelper {
    <T extends Item> Supplier<T> registerItem(String name, Function<Item.Properties, T> factory, Supplier<Item.Properties> properties);

    <T extends Block> Supplier<T> registerBlock(String name, Function<BlockBehaviour.Properties, T> factory, Supplier<BlockBehaviour.Properties> properties);
}
