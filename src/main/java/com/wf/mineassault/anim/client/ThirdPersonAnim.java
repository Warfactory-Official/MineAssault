package com.wf.mineassault.anim.client;

import com.norwood.ahf.client.compat.PhasedClip;
import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.pose.PoseClip;
import com.norwood.ahf.pose.PoseLibrary;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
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
import java.util.Arrays;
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
 * {@link GunPoses#onceClip}: the server rig plays the same. INOUTSINE fades: {@link PoseClip#FADE_TICKS} as TACZ,
 * one-shots {@link PoseClip#fadeTicks}.
 */
public final class ThirdPersonAnim {
    static final ResourceLocation LOWER = MineAssault.id("tp_lower");
    static final ResourceLocation LOOP = MineAssault.id("tp_loop_upper");
    static final ResourceLocation ONCE = MineAssault.id("tp_once_upper");
    static final ResourceLocation ROTATION = MineAssault.id("tp_rotation");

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

    /** Shoulder swap crossfade: 0.4 s. */
    private static final int SHOULDER_SWAP_TICKS = 8;
    private static final java.util.Map<Player, Boolean> SHOULDER = new java.util.WeakHashMap<>();
    private static boolean leftShoulder;

    /** The drawn player's gun is on the left shoulder (`_mirror` upper clip). */
    public static boolean leftShoulder() {
        return leftShoulder;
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
        leftShoulder = sel != null && sel.mirror();
        if (sel == null) {
            stop(p, LOWER);
            stop(p, LOOP);
            stop(p, ONCE);
            return;
        }
        Boolean was = SHOULDER.put(p, sel.mirror());
        loop(p, LOWER, sel.set(), sel.lower(), PoseClip.FADE_TICKS);
        loop(p, LOOP, sel.set(), sel.upper(), was != null && was != sel.mirror() ? SHOULDER_SWAP_TICKS : PoseClip.FADE_TICKS);
    }

    /** {@code walkAnimation.speed(pt)} clamped to 1, as {@code LivingEntityRenderer} passes it. */
    public static float limbSwing(Player p, float pt) {
        return Math.min(p.walkAnimation.speed(pt), 1.0F);
    }

    public static void once(Player player, GunAction action) {
        GunPoses.Once kind = PoseSets.once(action);
        if (kind != null) {
            once(player, kind);
        }
    }

    /** One-shot clip; the same clip still playing => ignored (TACZ), another => replaced. */
    public static void once(Player player, GunPoses.Once kind) {
        if (!(player instanceof AbstractClientPlayer p)) {
            return;
        }
        GunPoses.Selection sel = GunPoses.select(p, limbSwing(p, 1));
        if (sel == null) {
            return;
        }
        String name = GunPoses.onceClip(sel, AhfHooks.gunAimProgress(p) > 0, kind);
        KeyframeAnimation a = clip(sel.set(), name);
        ModifierLayer<IAnimation> layer = layer(p, ONCE);
        if (a == null || layer == null) {
            return;
        }
        if (!(layer.getAnimation() instanceof KeyframeAnimationPlayer cur && cur.isActive() && cur.getData() == a)) {
            layer.replaceAnimationWithFade(fade(PoseLibrary.clip(sel.set(), name).fadeTicks),
                    new KeyframeAnimationPlayer(a));
        }
    }

    private static void loop(AbstractClientPlayer p, ResourceLocation id, ResourceLocation set, @Nullable String name,
                             int fadeTicks) {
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
                layer.replaceAnimationWithFade(fade(fadeTicks), new PhasedClip(p, pc));
            }
            return;
        }
        if (layer.getAnimation() instanceof KeyframeAnimationPlayer cur && cur.isActive()
                && cur.getData() == a) {
            return;
        }
        layer.replaceAnimationWithFade(fade(fadeTicks), new KeyframeAnimationPlayer(a));
    }

    private static void stop(AbstractClientPlayer p, ResourceLocation id) {
        ModifierLayer<IAnimation> layer = layer(p, id);
        if (layer != null && layer.isActive()) {
            layer.replaceAnimationWithFade(fade(), null);
        }
    }

    private static AbstractFadeModifier fade() {
        return fade(PoseClip.FADE_TICKS);
    }

    private static AbstractFadeModifier fade(int ticks) {
        return AbstractFadeModifier.standardFadeIn(ticks, Ease.INOUTSINE);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static ModifierLayer<IAnimation> layer(AbstractClientPlayer p, ResourceLocation id) {
        return (ModifierLayer<IAnimation>) PlayerAnimationAccess.getPlayerAssociatedData(p).get(id);
    }

    /**
     * TACZ rotation layer ({@code empty} clip + {@code AdjustmentYRotModifier}): body rotation = 0 + yaw adjust; the
     * rest per {@link GunPoses#adjust} (shared with the rig). Selection = the frame's, from {@link #onRenderPlayer}.
     */
    static final class RotationLayer implements IAnimation {
        private final AbstractClientPlayer player;
        private final double[] v = new double[PoseClip.CHANNELS];
        /** This frame's incoming {@code torso} channels (PA asks the parts before the waist bend). */
        private final double[] torso = new double[PoseClip.CHANNELS];
        @Nullable
        GunPoses.Selection sel;
        private double lie;

        RotationLayer(AbstractClientPlayer player) {
            this.player = player;
        }

        @Override
        public boolean isActive() {
            return sel != null;
        }

        @Override
        public void setupAnim(float tickDelta) {
            lie = GunPoses.lie(player, tickDelta);
        }

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float tickDelta, Vec3f value) {
            if (sel != null && type == TransformType.POSITION && (part.equals("rightItem") || part.equals("leftItem"))) {
                org.joml.Vector3fc butt = com.wf.mineassault.view.ThirdPersonArmAdapter.buttOffset(player);
                if (butt != null) {
                    return new Vec3f(value.getX() + butt.x() * 16, value.getY() + butt.y() * 16,
                            value.getZ() + butt.z() * 16);
                }
            }
            int bone = PoseClip.bone(part);
            int o = switch (type) {
                case POSITION -> 0;
                case ROTATION -> 3;
                case BEND -> PoseClip.BEND_AXIS;
                default -> -1;
            };
            if (sel == null || o < 0 || bone < 0 || bone > PoseClip.BODY) {
                return value;
            }
            Arrays.fill(v, 0);
            if (!(bone == PoseClip.BODY && type == TransformType.ROTATION)) {
                v[o] = value.getX();
                v[o + 1] = value.getY();
                if (o != PoseClip.BEND_AXIS) {
                    v[o + 2] = value.getZ();
                }
            }
            if (bone == PoseClip.TORSO && type == TransformType.ROTATION) {
                System.arraycopy(v, 3, torso, 3, 3);
            }
            GunPoses.adjust(player, tickDelta, lie, bone, v, torso);
            return new Vec3f((float) v[o], (float) v[o + 1], o == PoseClip.BEND_AXIS ? value.getZ() : (float) v[o + 2]);
        }
    }
}
