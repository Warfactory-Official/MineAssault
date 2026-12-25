package com.wf.mineassault.craft;

import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Paying a {@link CraftRecipe} from the main inventory (worn and off-hand items never taken). */
public final class Crafting {
    public static final int MAX_TIMES = 64;

    private Crafting() {
    }

    public static int count(Inventory inv, Ingredient ingredient) {
        int n = 0;
        for (ItemStack s : inv.items) {
            if (ingredient.test(s)) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** Items taken per main inventory slot; null = short. */
    @Nullable
    static int[] plan(Inventory inv, List<SizedIngredient> costs) {
        NonNullList<ItemStack> items = inv.items;
        int[] take = new int[items.size()];
        for (SizedIngredient cost : costs) {
            int left = cost.count();
            for (int i = 0; i < take.length && left > 0; i++) {
                ItemStack s = items.get(i);
                if (cost.ingredient().test(s)) {
                    int n = Math.min(left, s.getCount() - take[i]);
                    take[i] += n;
                    left -= n;
                }
            }
            if (left > 0) {
                return null;
            }
        }
        return take;
    }

    public static boolean affordable(Inventory inv, CraftRecipe recipe) {
        return inv.player.hasInfiniteMaterials() || plan(inv, recipe.costs()) != null;
    }

    static void handle(ServerPlayer player, CraftRequest request) {
        if (player.containerMenu instanceof CraftMenu menu && menu.stillValid(player)) {
            player.server.getRecipeManager().byKey(request.recipe()).map(RecipeHolder::value)
                    .filter(r -> r instanceof CraftRecipe c && c.station() == menu.station())
                    .ifPresent(r -> {
                        if (craft(player, (CraftRecipe) r, Math.clamp(request.times(), 1, MAX_TIMES)) > 0) {
                            menu.playSound();
                        }
                    });
        }
    }

    /** Repeats until {@code times} or short of materials; crafts done. */
    public static int craft(ServerPlayer player, CraftRecipe recipe, int times) {
        Inventory inv = player.getInventory();
        for (int done = 0; done < times; done++) {
            if (!player.hasInfiniteMaterials()) {
                int[] take = plan(inv, recipe.costs());
                if (take == null) {
                    return done;
                }
                for (int i = 0; i < take.length; i++) {
                    inv.removeItem(i, take[i]);
                }
            }
            inv.placeItemBackInInventory(recipe.result().copy());
        }
        return times;
    }
}
