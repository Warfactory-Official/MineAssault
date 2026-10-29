package com.wf.mineassault.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.client.grenade.LocalGrenade;
import com.wf.mineassault.client.view.GrenadeViewmodel;
import com.wf.mineassault.grenade.GrenadePoses;
import com.wf.mineassault.item.GrenadeItem;
import com.wf.mineassault.item.PackArmorItem;
import com.wf.mineassault.item.PackBackpackItem;
import com.wf.wflib.armor.client.ArmorPieceClient;
import net.minecraft.world.entity.EquipmentSlot;
import com.wf.mineassault.net.GrenadeNet;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.StanceState;
import com.wf.gemrender.direct.GemRenderItemRenderer;
import com.wf.mineassault.ModContent;
import com.wf.mineassault.compat.medical.Medical;
import com.wf.mineassault.net.GunNet;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.client.fx.GunFx;
import com.wf.mineassault.client.fx.FxWorld;
import com.wf.mineassault.client.fx.ImpactFx;
import com.wf.mineassault.client.fx.MuzzleFx;
import com.wf.mineassault.client.fx.NearMiss;
import com.wf.mineassault.client.fx.Suppression;
import com.wf.mineassault.client.hud.GunHud;
import com.wf.mineassault.client.third.ThirdPersonAnim;
import com.wf.mineassault.client.item.DroppedGearRenderer;
import com.wf.mineassault.client.item.PackItemAppearance;
import com.wf.mineassault.client.item.PackAmmoTooltip;
import com.wf.mineassault.entity.ModEntities;
import com.wf.mineassault.client.view.ViewmodelRenderer;
import com.wf.mineassault.client.view.ViewmodelTrace;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunDef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;
import org.joml.Matrix4f;

/** Client wiring; class-loaded only on the client dist. */
public final class MineAssaultClient {
    private MineAssaultClient() {
    }

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        modBus.addListener(RegisterKeyMappingsEvent.class, GunKeys::register);
        modBus.addListener(RegisterKeyMappingsEvent.class, StanceInput::register);
        modBus.addListener(RegisterKeyMappingsEvent.class, PoseTuner::registerKeys);
        com.wf.mineassault.client.view.PoseOverrides.init(net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get());
        modBus.addListener(RegisterClientExtensionsEvent.class, MineAssaultClient::onClientExtensions);
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(() -> {
            Medical.suppressSway(p -> p.getMainHandItem().getItem() instanceof GunItem);
            CoopProbe.register();
            ThirdPersonAnim.register();
            Suppression.register();
            ImpactFx.register();
            NearMiss.register();
            com.wf.mineassault.client.view.BarrelProbe.register();
            com.wf.mineassault.client.hud.MaHud.register();
        }));
        modBus.addListener(Suppression::onRegisterShaders);
        modBus.addListener(FxWorld::onReload);
        modBus.addListener(com.wf.mineassault.client.view.GunModels::onReload);
        modBus.addListener(dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent.class, e -> {
            com.wf.mineassault.client.view.PoseOverrides.load();
            ViewmodelRenderer.onReload();
            GrenadeViewmodel.onReload();
            EXTENSIONS.values().forEach(Extensions::invalidateIcon);
        });
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
                e -> e.registerEntityRenderer(ModEntities.DROPPED_GEAR.get(), DroppedGearRenderer::new));
        NeoForge.EVENT_BUS.addListener(Suppression::onTick);
        NeoForge.EVENT_BUS.addListener(Suppression::onRenderLevel);
        GunNet.clientHandlers(LocalGun::onAck, LocalGun::onActionResult, GunFx::onEvent, GunFx::onSound,
                LocalGun::onTune, GunFx::onHit);
        GunNet.clientRules(rules -> {
            com.wf.mineassault.client.hud.Crosshair.onRules(rules);
            ViewmodelRenderer.onServerRules(rules);
            LocalGun.onServerRules(rules);
        });
        GunNet.clientBreathHoldHandler(LocalGun::onBreathHoldState);
        GunNet.spreadKeyHandler(LocalGun::onSpreadKey);
        PackHandshake.clientSync(ClientContent::sync);
        NeoForge.EVENT_BUS.addListener(ClientContent::onReloaded);
        GunNet.lockHandler(GuidedClient::onLock);
        NeoForge.EVENT_BUS.addListener(GuidedClient::onTick);
        NeoForge.EVENT_BUS.addListener(GuidedClient::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, FrameEvents::onPre);
        NeoForge.EVENT_BUS.addListener(GunFx::onTick);
        NeoForge.EVENT_BUS.addListener(FxWorld::onTick);
        NeoForge.EVENT_BUS.addListener(MuzzleFx::onFrame);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.third.RigCheck::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.BarrelProbe::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayer);
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayerPost);
        NeoForge.EVENT_BUS.addListener(StanceInput::onTick);
        NeoForge.EVENT_BUS.addListener(StanceInput::onMovementInput);
        NeoForge.EVENT_BUS.addListener(LocalGun::onTick);
        NeoForge.EVENT_BUS.addListener(PackAmmoTooltip::onTooltip);
        NeoForge.EVENT_BUS.addListener(LocalGun::onFrame);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onFrame);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.SpectateView::onTick);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.ThirdPersonGuns::onTick);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.PipScope::onFrame);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.Reticle::onFrame);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.PipScope::onScroll);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.PipScope::onLogout);
        NeoForge.EVENT_BUS.addListener(LocalGun::onInteract);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onInteract);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onScroll);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onTickPre);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onTick);
        NeoForge.EVENT_BUS.addListener(GrenadeViewmodel::onRenderHand);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.ZoneHandsViewmodel::onRenderHand);
        GrenadeNet.clientHandler(LocalGrenade::onSync, ThirdPersonAnim::onGrenadeBody);
        GrenadePoses.clientOnce(ThirdPersonAnim::once);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.fx.LaserRender::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.fx.FlashlightFlare::onRenderLevel);
        com.wf.mineassault.client.harness.HarnessMcp.start();
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.fx.WeaponLights::onFrame);
        com.wf.mineassault.client.fx.WeaponLights.register();
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onRenderHand);
        com.wf.wflib.nvg.client.NvgHand.claim(() -> LocalGun.held() != null);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(PoseTuner::onTick);
        NeoForge.EVENT_BUS.addListener(PoseTuner::onCommands);
        NeoForge.EVENT_BUS.addListener(ViewmodelTrace::onCommands);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.BeltDebug::onCommands);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.BeltDebug::onGui);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.view.ClipCheck::onCommands);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.third.PoseTrace::onCommands);
        if (com.wf.mineassault.client.third.PoseAutoRun.enabled()) {
            NeoForge.EVENT_BUS.addListener(com.wf.mineassault.client.third.PoseAutoRun::onTick);
        }
        NeoForge.EVENT_BUS.addListener(ViewmodelTrace::onGameShutdown);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onFov);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onCameraAngles);
        NeoForge.EVENT_BUS.addListener(GunHud::onLayer);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            LocalGun.reset();
            StanceInput.reset();
            GunFx.reset();
            GuidedClient.reset();
        });
    }

    private static final Map<Item, PackItemAppearance> APPEARANCES = new IdentityHashMap<>();
    private static final Map<Item, Extensions> EXTENSIONS = new IdentityHashMap<>();

    private static void onClientExtensions(RegisterClientExtensionsEvent e) {
        ModContent.items().values().forEach(item -> {
            Display d = display(item);
            if (d != null && d.model() != null) {
                PackItemAppearance a = new PackItemAppearance(d, item instanceof GunItem g ? g.def() : null,
                        grenadeNodes(item), skins(item));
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
                    grenadeNodes(item), skins(item));
            APPEARANCES.put(item, a);
            extension.rebind(a);
        });
    }

    /** Opted-in looks ({@link com.wf.wflib.skin.Skinnable}); empty => the model as authored. */
    private static java.util.List<com.wf.wflib.skin.Skinnable.Skin> skins(Item item) {
        return item instanceof com.wf.wflib.skin.Skinnable s ? s.skins() : java.util.List.of();
    }

    /** glTF item's appearance; null => flat item. */
    @Nullable
    public static PackItemAppearance appearance(Item item) {
        return APPEARANCES.get(item);
    }

    /** {@code [pin, spoon]} node names of a grenade's model; null otherwise. */
    @Nullable
    private static String[] grenadeNodes(Item item) {
        if (!(item instanceof GrenadeItem g)) {
            return null;
        }
        SemanticRig rig = MineAssault.content().semanticRigs().get(g.defId());
        return rig == null ? null : new String[]{rig.require(RigRole.PIN).gltfNodeName(),
                rig.has(RigRole.SPOON) ? rig.require(RigRole.SPOON).gltfNodeName() : null};
    }

    @Nullable
    private static Display display(Item item) {
        return switch (item) {
            case GunItem g -> g.def().display();
            case MagazineItem m -> m.def().display();
            case AttachmentItem a -> a.def().display();
            case GrenadeItem g -> g.def().display();
            case PackArmorItem a -> a.def().display();
            case PackBackpackItem b -> b.def().display();
            default -> null;
        };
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
                        if (com.wf.mineassault.client.view.ThirdPersonGuns.draw(appearance, stack, ctx, pose, light,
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
}
