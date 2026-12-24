package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.GemRenderItemRenderer;
import com.wf.gemrender.direct.ItemAppearance;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.BarrelModels;
import com.wf.mineassault.gun.PartItem;
import com.wf.mineassault.gun.Parts;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.barrel.api.SpareBarrel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/** Barrel part items and {@code wflib:spare_barrel}: the gun's extracted barrel glTF ({@link BarrelModels}). */
final class BarrelItems {
    private static final ResourceLocation SPARE_ICON = Barrels.SPARE_ID.withPath("textures/item/spare_barrel.png");
    /** Model by part item id / spare type; null value = none; cleared on content reload. */
    private static final Map<ResourceLocation, ResourceLocation> PARTS = new HashMap<>();
    private static final Map<ResourceLocation, ResourceLocation> SPARES = new HashMap<>();

    private BarrelItems() {
    }

    static void register(RegisterClientExtensionsEvent e) {
        Parts.items().values().stream().filter(i -> i.entry().key().role() == PartRole.BARREL)
                .forEach(i -> e.registerItem(extension(s -> part((PartItem) s.getItem())), i));
        if (Barrels.live()) {
            e.registerItem(extension(s -> {
                SpareBarrel b = Barrels.spareOf(s);
                return b == null ? null : SPARES.computeIfAbsent(b.type(),
                        t -> BarrelModels.ofType(MineAssault.content(), t));
            }), Barrels.SPARE_ITEM.get());
        }
    }

    static void clear() {
        PARTS.clear();
        SPARES.clear();
    }

    @Nullable
    private static ResourceLocation part(PartItem item) {
        return PARTS.computeIfAbsent(item.entry().key().id(), id -> BarrelModels.of(MineAssault.content(), item.entry()));
    }

    private static IClientItemExtensions extension(Function<ItemStack, ResourceLocation> model) {
        return new IClientItemExtensions() {
            private GemRenderItemRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    renderer = new GemRenderItemRenderer(new ItemAppearance() {
                        @Nullable
                        @Override
                        public GemRenderGltfModel model(ItemStack stack, ItemDisplayContext ctx) {
                            ResourceLocation m = model.apply(stack);
                            return m == null ? null : GunModels.model(m);
                        }

                        /** Model unit long, muzzle -Z: cell views lay it diagonally, hands carry it forward. */
                        @Override
                        public void transform(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
                            if (ctx == ItemDisplayContext.GUI || ctx == ItemDisplayContext.GROUND
                                    || ctx == ItemDisplayContext.FIXED) {
                                pose.mulPose(Axis.ZP.rotationDegrees(-40));
                                pose.mulPose(Axis.YP.rotationDegrees(90));
                                pose.scale(1.0F, 1.0F, 1.0F);
                            } else {
                                pose.scale(0.6F, 0.6F, 0.6F);
                            }
                        }
                    }) {
                        @Override
                        public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                                 MultiBufferSource buffers, int light, int overlay) {
                            if (model.apply(stack) == null) {
                                FlatIcon.draw(pose, buffers, SPARE_ICON, light, overlay);
                                return;
                            }
                            if (ctx == ItemDisplayContext.GUI && ItemIcons.draw(stack, pose, buffers, light,
                                    (s, p, b) -> GunModels.gui(() -> super.renderByItem(s, ctx, p, b, light, overlay)),
                                    (s, p) -> {
                                    })) {
                                return;
                            }
                            super.renderByItem(stack, ctx, pose, buffers, light, overlay);
                        }
                    };
                }
                return renderer;
            }
        };
    }
}
