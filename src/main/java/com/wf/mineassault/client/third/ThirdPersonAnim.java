package com.wf.mineassault.client.third;

import com.norwood.ahf.client.compat.PhasedClip;
import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.pose.PoseClip;
import com.norwood.ahf.pose.PoseLibrary;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.client.view.ThirdPersonArmAdapter;
import com.wf.mineassault.pack.def.GunAction;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.core.data.KeyframeAnimation;
import dev.kosmx.playerAnim.core.data.gson.GeckoLibSerializer;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Third-person body: TACZ's player-animator layering ({@code compat.playeranimator.AnimationManager}) on PlayerAnimator.
 * Lower 93, loop upper 94, once upper 95 (fire / reload), rotation 96; AHF's stance layer (10000) above all. Clip
 * choice = {@link GunPoses#select}, strides by walk position ({@link PhasedClip}), one-shots by
 * {@link GunPoses#onceClip}: the server rig plays the same. 8-tick INOUTSINE fades as TACZ.
 */
public final class ThirdPersonAnim {
    static final ResourceLocation LOWER = MineAssault.id("tp_lower");
    static final ResourceLocation LOOP = MineAssault.id("tp_loop_upper");
    static final ResourceLocation ONCE = MineAssault.id("tp_once_upper");
    static final ResourceLocation ROTATION = MineAssault.id("tp_rotation");
    static final int FADE_TICKS = 8;

    private static final Map<ResourceLocation, Map<String, KeyframeAnimation>> SETS = new HashMap<>();
    /** Player being drawn (between {@link RenderPlayerEvent.Pre} and Post), render thread. */
    @Nullable
    private static Player drawing;

    private ThirdPersonAnim() {
    }

    /** Client setup (main thread). */
    public static void register() {
        for (ResourceLocation id : PoseSets.ids()) {
            Map<String, KeyframeAnimation> clips = new HashMap<>();
            for (KeyframeAnimation a : GeckoLibSerializer.deserialize(PoseSets.file(id))) {
                clips.put(((String) a.extraData.get("name")).toLowerCase(Locale.ENGLISH), a);
            }
            SETS.put(id, clips);
        }
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LOWER, 93, p -> new ModifierLayer<>());
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LOOP, 94, p -> new ModifierLayer<>());
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(ONCE, 95, p -> new ModifierLayer<>());
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(ROTATION, 96, RotationLayer::new);
    }

    @Nullable
    static KeyframeAnimation clip(ResourceLocation set, @Nullable String name) {
        Map<String, KeyframeAnimation> clips = SETS.get(set);
        return name == null || clips == null ? null : clips.get(name);
    }

    @Nullable
    public static Player drawing() {
        return drawing;
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post e) {
        ThirdPersonArmAdapter.clearContact(e.getEntity());
        drawing = null;
    }

    /** Before the player model's setupAnim, every frame the player is drawn. */
    public static void onRenderPlayer(RenderPlayerEvent.Pre e) {
        AbstractClientPlayer p = (AbstractClientPlayer) e.getEntity();
        drawing = p;
        if (Minecraft.getInstance().isPaused()) {
            return;
        }
        GunPoses.Selection sel = GunPoses.select(p, limbSwing(p, e.getPartialTick()));
        // Another mod's set (CombinedAssault seats) plays its own layers, rotation included.
        if (sel != null && !SETS.containsKey(sel.set())) {
            sel = null;
        }
        if (PlayerAnimationAccess.getPlayerAssociatedData(p).get(ROTATION) instanceof RotationLayer r) {
            r.sel = sel;
        }
        if (sel == null) {
            stop(p, LOWER);
            stop(p, LOOP);
            stop(p, ONCE);
            return;
        }
        loop(p, LOWER, sel.set(), sel.lower());
        loop(p, LOOP, sel.set(), sel.upper());
    }

    /** {@code walkAnimation.speed(pt)} clamped to 1, as {@code LivingEntityRenderer} passes it. */
    public static float limbSwing(Player p, float pt) {
        return Math.min(p.walkAnimation.speed(pt), 1.0F);
    }

    /** Fire / reload one-shot clip; the same clip still playing => ignored (TACZ), another => replaced. */
    public static void once(Player player, GunAction action) {
        GunPoses.Once kind = PoseSets.once(action);
        if (!(player instanceof AbstractClientPlayer p) || kind == null) {
            return;
        }
        GunPoses.Selection sel = GunPoses.select(p, limbSwing(p, 1));
        if (sel == null) {
            return;
        }
        KeyframeAnimation a = clip(sel.set(), GunPoses.onceClip(sel, AhfHooks.gunAimProgress(p) > 0, kind));
        ModifierLayer<IAnimation> layer = layer(p, ONCE);
        if (a == null || layer == null) {
            return;
        }
        if (!(layer.getAnimation() instanceof KeyframeAnimationPlayer cur && cur.isActive() && cur.getData() == a)) {
            layer.replaceAnimationWithFade(fade(), new KeyframeAnimationPlayer(a));
        }
    }

    private static void loop(AbstractClientPlayer p, ResourceLocation id, ResourceLocation set, @Nullable String name) {
        ModifierLayer<IAnimation> layer = layer(p, id);
        if (layer == null) {
            return;
        }
        KeyframeAnimation a = clip(set, name);
        if (a == null) {
            if (layer.isActive()) {
                layer.replaceAnimationWithFade(fade(), null);
            }
            return;
        }
        if (GunPoses.phased(name)) {
            PoseClip pc = PoseLibrary.clip(set, name);
            if (!(layer.getAnimation() instanceof PhasedClip cur && cur.clip() == pc)) {
                layer.replaceAnimationWithFade(fade(), new PhasedClip(p, pc));
            }
            return;
        }
        if (layer.getAnimation() instanceof KeyframeAnimationPlayer cur && cur.isActive()
                && cur.getData() == a) {
            return;
        }
        layer.replaceAnimationWithFade(fade(), new KeyframeAnimationPlayer(a));
    }

    private static void stop(AbstractClientPlayer p, ResourceLocation id) {
        ModifierLayer<IAnimation> layer = layer(p, id);
        if (layer != null && layer.isActive()) {
            layer.replaceAnimationWithFade(fade(), null);
        }
    }

    private static AbstractFadeModifier fade() {
        return AbstractFadeModifier.standardFadeIn(FADE_TICKS, Ease.INOUTSINE);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static ModifierLayer<IAnimation> layer(AbstractClientPlayer p, ResourceLocation id) {
        return (ModifierLayer<IAnimation>) PlayerAnimationAccess.getPlayerAssociatedData(p).get(id);
    }

    /**
     * TACZ rotation layer ({@code empty} clip + {@code AdjustmentYRotModifier}): body rotation = 0 + yaw adjust, head
     * and arms + pitch. Math shared with the rig ({@link GunPoses#adjust}). Selection = the frame's, from
     * {@link #onRenderPlayer}.
     */
    static final class RotationLayer implements IAnimation {
        private final AbstractClientPlayer player;
        private final double[] r = new double[3];
        @Nullable
        GunPoses.Selection sel;

        RotationLayer(AbstractClientPlayer player) {
            this.player = player;
        }

        @Override
        public boolean isActive() {
            return sel != null;
        }

        @Override
        public void setupAnim(float tickDelta) {
        }

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float tickDelta, Vec3f value) {
            if (sel == null || type != TransformType.ROTATION) {
                return value;
            }
            int bone = PoseClip.bone(part);
            switch (bone) {
                case PoseClip.BODY -> r[0] = r[1] = r[2] = 0;
                case PoseClip.HEAD, PoseClip.RIGHT_ARM, PoseClip.LEFT_ARM -> {
                    r[0] = value.getX();
                    r[1] = value.getY();
                    r[2] = value.getZ();
                }
                default -> {
                    return value;
                }
            }
            GunPoses.adjust(player, tickDelta, sel.lying(), bone, r);
            return new Vec3f((float) r[0], (float) r[1], (float) r[2]);
        }
    }
}
