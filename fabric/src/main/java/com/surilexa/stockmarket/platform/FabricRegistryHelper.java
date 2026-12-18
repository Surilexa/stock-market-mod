package com.surilexa.stockmarket.platform;

import com.surilexa.stockmarket.StockMarket;
import com.surilexa.stockmarket.platform.services.IRegistryHelper;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Function;
import java.util.function.Supplier;

/** Fabric registers immediately, during mod initialization. */
public class FabricRegistryHelper implements IRegistryHelper {
    @Override
    public <T extends Item> Supplier<T> registerItem(String name, Function<Item.Properties, T> factory, Supplier<Item.Properties> properties) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, name));
        T item = Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties.get().setId(key)));
        return () -> item;
    }

    @Override
    public <T extends Block> Supplier<T> registerBlock(String name, Function<BlockBehaviour.Properties, T> factory, Supplier<BlockBehaviour.Properties> properties) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(StockMarket.MOD_ID, name));
        T block = Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.get().setId(key)));
        return () -> block;
    }
}
