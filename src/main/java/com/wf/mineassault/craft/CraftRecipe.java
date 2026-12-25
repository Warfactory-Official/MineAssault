package com.wf.mineassault.craft;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.SizedIngredient;

import java.util.List;

/**
 * Datapack recipe of a {@link Station}, paid from the inventory ({@link Crafting}).
 * {@code group}: {@code <tab>/<list>} in the screen, lang {@code mineassault.craft.<tab>[.<list>]}.
 * {@code costs} claim items in order: an item before a tag that contains it.
 */
public record CraftRecipe(Station station, String group, List<SizedIngredient> costs, ItemStack result)
        implements Recipe<CraftingInput> {
    public static final int MAX_COSTS = 6;

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return false;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return result.copy();
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return true;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return result;
    }

    @Override
    public NonNullList<Ingredient> getIngredients() {
        return NonNullList.copyOf(costs.stream().map(SizedIngredient::ingredient).toList());
    }

    /** Kept out of the vanilla recipe book. */
    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public ItemStack getToastSymbol() {
        return new ItemStack(CraftContent.item(station));
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return CraftContent.serializer(station);
    }

    @Override
    public RecipeType<?> getType() {
        return CraftContent.type(station);
    }

    static final class Serializer implements RecipeSerializer<CraftRecipe> {
        private final MapCodec<CraftRecipe> codec;
        private final StreamCodec<RegistryFriendlyByteBuf, CraftRecipe> streamCodec;

        Serializer(Station station) {
            codec = RecordCodecBuilder.mapCodec(i -> i.group(
                    Codec.STRING.optionalFieldOf("group", "other").forGetter(CraftRecipe::group),
                    SizedIngredient.FLAT_CODEC.listOf(1, MAX_COSTS).fieldOf("ingredients").forGetter(CraftRecipe::costs),
                    ItemStack.STRICT_CODEC.fieldOf("result").forGetter(CraftRecipe::result)
            ).apply(i, (group, costs, result) -> new CraftRecipe(station, group, costs, result)));
            streamCodec = StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, CraftRecipe::group,
                    SizedIngredient.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_COSTS)), CraftRecipe::costs,
                    ItemStack.STREAM_CODEC, CraftRecipe::result,
                    (group, costs, result) -> new CraftRecipe(station, group, costs, result));
        }

        @Override
        public MapCodec<CraftRecipe> codec() {
            return codec;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, CraftRecipe> streamCodec() {
            return streamCodec;
        }
    }
}
