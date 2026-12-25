package com.wf.mineassault.craft.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.gametest.CoopGameTest;
import com.wf.mineassault.craft.CraftContent;
import com.wf.mineassault.craft.CraftRecipe;
import com.wf.mineassault.craft.Crafting;
import com.wf.mineassault.craft.Station;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

@PrefixGameTestTemplate(false)
public final class CraftGameTest {
    private static final CraftRecipe RECIPE = new CraftRecipe(Station.GUNSMITH, "guns/test", List.of(
            new SizedIngredient(Ingredient.of(Items.OAK_PLANKS), 2), new SizedIngredient(Ingredient.of(ItemTags.PLANKS), 3),
            SizedIngredient.of(Items.IRON_INGOT, 70)), new ItemStack(Items.STICK, 2));

    private CraftGameTest() {
    }

    /** Costs split over stacks, item + covering tag both paid, nothing taken when short. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void paysExactly(GameTestHelper h) {
        FakePlayer p = CoopGameTest.player(h, "ma_smith", 1.5, 1.5);
        Inventory inv = p.getInventory();
        inv.items.set(3, new ItemStack(Items.IRON_INGOT, 64));
        inv.items.set(9, new ItemStack(Items.OAK_PLANKS, 4));
        inv.items.set(20, new ItemStack(Items.IRON_INGOT, 64));
        h.assertTrue(Crafting.craft(p, RECIPE, 5) == 0, "4 of 5 planks");
        h.assertTrue(inv.countItem(Items.IRON_INGOT) == 128 && inv.countItem(Items.OAK_PLANKS) == 4, "nothing taken");
        inv.items.set(10, new ItemStack(Items.BIRCH_PLANKS, 6));
        h.assertTrue(Crafting.craft(p, RECIPE, 5) == 1, "iron for one");
        h.assertTrue(inv.countItem(Items.IRON_INGOT) == 58, "70 iron over two stacks");
        h.assertTrue(inv.countItem(Items.OAK_PLANKS) + inv.countItem(Items.BIRCH_PLANKS) == 5, "5 planks");
        h.assertTrue(inv.countItem(Items.STICK) == 2, "result");
        h.succeed();
    }

    /** Every gun, magazine, attachment, armour piece and backpack of a pack that ships recipes has one. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void shippedPacksComplete(GameTestHelper h) {
        Set<ResourceLocation> made = new HashSet<>();
        for (Station s : Station.values()) {
            for (RecipeHolder<CraftRecipe> r : h.getLevel().getRecipeManager().getAllRecipesFor(CraftContent.type(s))) {
                made.add(r.value().result().getItemHolder().unwrapKey().orElseThrow().location());
            }
        }
        Content c = MineAssault.content();
        Set<ResourceLocation> missing = new TreeSet<>();
        for (ContentPack p : c.packs()) {
            if (p.defs().stream().anyMatch(made::contains)) {
                p.defs().stream().filter(d -> c.guns().containsKey(d) || c.magazines().containsKey(d)
                        || c.attachments().containsKey(d) || c.armor().containsKey(d)
                        || c.backpacks().containsKey(d)).filter(d -> !made.contains(d)).forEach(missing::add);
            }
        }
        h.assertTrue(missing.isEmpty(), "no recipe: " + missing);
        h.succeed();
    }
}
