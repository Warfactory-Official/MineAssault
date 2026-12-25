package com.wf.mineassault.craft;

import com.wf.mineassault.MineAssault;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.Map;

public final class CraftContent {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MineAssault.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MineAssault.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, MineAssault.MOD_ID);
    private static final DeferredRegister<RecipeType<?>> TYPES =
            DeferredRegister.create(Registries.RECIPE_TYPE, MineAssault.MOD_ID);
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MineAssault.MOD_ID);

    private record Entry(DeferredBlock<CraftBlock> block, DeferredItem<BlockItem> item,
                         DeferredHolder<MenuType<?>, MenuType<CraftMenu>> menu,
                         DeferredHolder<RecipeType<?>, RecipeType<CraftRecipe>> type,
                         DeferredHolder<RecipeSerializer<?>, CraftRecipe.Serializer> serializer) {
    }

    private static final Map<Station, Entry> ENTRIES = new EnumMap<>(Station.class);

    static {
        for (Station s : Station.values()) {
            DeferredBlock<CraftBlock> block = BLOCKS.registerBlock(s.id, p -> new CraftBlock(s, p), properties(s));
            ENTRIES.put(s, new Entry(block, ITEMS.registerSimpleBlockItem(block),
                    MENUS.register(s.id, () -> new MenuType<>((id, inv) -> new CraftMenu(s, id, inv),
                            FeatureFlags.DEFAULT_FLAGS)),
                    TYPES.register(s.id, id -> RecipeType.simple(id)),
                    SERIALIZERS.register(s.id, () -> new CraftRecipe.Serializer(s))));
        }
    }

    private CraftContent() {
    }

    private static BlockBehaviour.Properties properties(Station s) {
        return switch (s) {
            case GUNSMITH, ARMOR -> BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5F)
                    .sound(SoundType.WOOD).noOcclusion().ignitedByLava();
            case PRESS -> BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.5F)
                    .sound(SoundType.METAL).noOcclusion();
        };
    }

    static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        MENUS.register(modBus);
        TYPES.register(modBus);
        SERIALIZERS.register(modBus);
    }

    public static CraftBlock block(Station s) {
        return ENTRIES.get(s).block.get();
    }

    public static BlockItem item(Station s) {
        return ENTRIES.get(s).item.get();
    }

    public static MenuType<CraftMenu> menu(Station s) {
        return ENTRIES.get(s).menu.get();
    }

    public static RecipeType<CraftRecipe> type(Station s) {
        return ENTRIES.get(s).type.get();
    }

    static CraftRecipe.Serializer serializer(Station s) {
        return ENTRIES.get(s).serializer.get();
    }

    static SoundEvent sound(Station s) {
        return switch (s) {
            case GUNSMITH -> SoundEvents.SMITHING_TABLE_USE;
            case PRESS -> SoundEvents.PISTON_CONTRACT;
            case ARMOR -> SoundEvents.ANVIL_USE;
        };
    }
}
