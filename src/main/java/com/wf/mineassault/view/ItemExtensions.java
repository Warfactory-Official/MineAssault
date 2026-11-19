package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.StanceState;
import com.wf.gemrender.direct.GemRenderItemRenderer;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.PackArmorItem;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.client.ArmorPieceClient;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Pack item client extensions: GemRender renderer, GUI icons, worn armour, rifle arm poses. */
public final class ItemExtensions {
    private ItemExtensions() {
    }

    private static final Map<Item, PackItemAppearance> APPEARANCES = new IdentityHashMap<>();
    private static final Map<Item, Extensions> EXTENSIONS = new IdentityHashMap<>();

    static void onClientExtensions(RegisterClientExtensionsEvent e) {
        PackItems.items().values().forEach(item -> {
            Display d = display(item);
            if (d != null && d.model() != null) {
                PackItemAppearance a = new PackItemAppearance(d, item instanceof GunItem g ? g.def() : null,
                        liveNodes(item), skins(item));
                APPEARANCES.put(item, a);
                Extensions extension = new Extensions(a, item instanceof GunItem g ? g.def() : null,
                        item instanceof PackArmorItem armor ? ArmorPieceClient.of(armor) : null);
                EXTENSIONS.put(item, extension);
                e.registerItem(extension, item);
            }
        });
    }

    /** Content reload: appearances from the rebound defs (model presence unchanged). */
    static void rebuildAppearances() {
        EXTENSIONS.forEach((item, extension) -> {
            PackItemAppearance a = new PackItemAppearance(display(item), item instanceof GunItem g ? g.def() : null,
                    liveNodes(item), skins(item));
            APPEARANCES.put(item, a);
            extension.rebind(a);
        });
    }

    /** Opted-in looks ({@link com.wf.wflib.skin.api.Skinnable}); empty => the model as authored. */
    private static List<Skinnable.Skin> skins(Item item) {
        return item instanceof Skinnable s ? s.skins() : List.of();
    }

    /** glTF item's appearance; null => flat item. */
    @Nullable
    public static PackItemAppearance appearance(Item item) {
        return APPEARANCES.get(item);
    }

    @Nullable
    private static String[] liveNodes(Item item) {
        return item instanceof PackItem p ? p.liveNodes() : null;
    }

    @Nullable
    private static Display display(Item item) {
        return item instanceof PackItem p ? p.display() : null;
    }

    /** GemRender item renderer (created on first use: needs a live Minecraft) + rifle arm poses. */
    private static final class Extensions implements IClientItemExtensions {
        private PackItemAppearance appearance;
        @Nullable
        private final GunDef gun;
        @Nullable
        private final ResourceLocation icon;
        @Nullable
        private Boolean hasIcon;
        @Nullable
        private GemRenderItemRenderer renderer;

        /** Pack armour: WFLib's worn model. */
        @Nullable
        private final IClientItemExtensions worn;

        Extensions(PackItemAppearance appearance, @Nullable GunDef gun, @Nullable IClientItemExtensions worn) {
            this.appearance = appearance;
            this.gun = gun;
            this.worn = worn;
            this.icon = gun == null ? null : gun.id().withPath(p -> "textures/gun_icons/" + p + ".png");
        }

        void invalidateIcon() {
            hasIcon = null;
        }

        void rebind(PackItemAppearance a) {
            appearance = a;
            renderer = null;
        }

        private boolean iconPresent() {
            if (icon == null) {
                return false;
            }
            if (hasIcon == null) {
                hasIcon = Minecraft.getInstance().getResourceManager().getResource(icon).isPresent();
            }
            return hasIcon;
        }

        @Override
        public BlockEntityWithoutLevelRenderer getCustomRenderer() {
            if (renderer == null) {
                renderer = new GemRenderItemRenderer(appearance) {
                    @Override
                    public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                             MultiBufferSource buffers, int light, int overlay) {
                        if (ctx == ItemDisplayContext.GUI && iconPresent()) {
                            renderIcon(pose, buffers, icon, light, overlay);
                            return;
                        }
                        if (ThirdPersonGuns.draw(appearance, stack, ctx, pose, light,
                                overlay)) {
                            return;
                        }
                        super.renderByItem(stack, ctx, pose, buffers, light, overlay);
                        appearance.mounts(stack, ctx, light, overlay);
                    }
                };
            }
            return renderer;
        }

        private static void renderIcon(PoseStack pose, MultiBufferSource buffers, ResourceLocation texture,
                                       int light, int overlay) {
            pose.pushPose();
            pose.translate(0.5, 0.5, 0.5);
            Matrix4f m = pose.last().pose();
            VertexConsumer v = buffers.getBuffer(RenderType.entityTranslucent(texture));
            v.addVertex(m, -0.5F, -0.5F, 0).setColor(-1).setUv(0, 1).setOverlay(overlay)
                    .setLight(light).setNormal(0, 0, 1);
            v.addVertex(m, 0.5F, -0.5F, 0).setColor(-1).setUv(1, 1).setOverlay(overlay)
                    .setLight(light).setNormal(0, 0, 1);
            v.addVertex(m, 0.5F, 0.5F, 0).setColor(-1).setUv(1, 0).setOverlay(overlay)
                    .setLight(light).setNormal(0, 0, 1);
            v.addVertex(m, -0.5F, 0.5F, 0).setColor(-1).setUv(0, 0).setOverlay(overlay)
                    .setLight(light).setNormal(0, 0, 1);
            pose.popPose();
        }

        @Override
        public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity, ItemStack stack, EquipmentSlot slot,
                                                      HumanoidModel<?> original) {
            return worn == null ? original : worn.getHumanoidArmorModel(entity, stack, slot, original);
        }

        @Nullable
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            if (stack.getItem() instanceof PackItem item && item.armsForward()) {
                // Both arms straight out along the look direction, camera in the hands (a camera is not aimed like a gun).
                return hand == InteractionHand.MAIN_HAND ? HumanoidModel.ArmPose.CROSSBOW_HOLD : null;
            }
            if (gun == null || hand != InteractionHand.MAIN_HAND || !(entity instanceof Player p)) {
                return null;
            }
            boolean ads;
            if (p == Minecraft.getInstance().player) {
                ads = LocalGun.ads(0) > 0.5F;
            } else {
                StanceState s = AhfStance.get(p);
                ads = s != null && s.ads();
            }
            return ads ? HumanoidModel.ArmPose.BOW_AND_ARROW : HumanoidModel.ArmPose.CROSSBOW_HOLD;
        }
    }

    /** Resource reload: icon presence re-read. */
    static void invalidateIcons() {
        EXTENSIONS.values().forEach(Extensions::invalidateIcon);
    }
}
