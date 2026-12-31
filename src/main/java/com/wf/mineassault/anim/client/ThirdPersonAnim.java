package com.wf.mineassault.anim.client;

import com.wf.ahf.pose.GunPoses;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * Third-person body state of the drawn player. Poses = AHF {@code RenderPose} (clip choice {@link GunPoses#select},
 * crossfades, strides, one-shots {@link GunPoses#playOnce}).
 */
public final class ThirdPersonAnim {
    /** Player being drawn (between {@link RenderPlayerEvent.Pre} and Post), render thread. */
    @Nullable
    private static Player drawing;
    private static boolean leftShoulder;
    private static final Matrix4f BASE = new Matrix4f();

    private ThirdPersonAnim() {
    }

    /** The drawn player's gun is on the left shoulder (`_mirror` upper clip). */
    public static boolean leftShoulder() {
        return leftShoulder;
    }

    @Nullable
    public static Player drawing() {
        return drawing;
    }

    /** World axes -> pose space of the current draw; screens flip, scale and tilt it. */
    public static Matrix4fc base() {
        return BASE;
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post e) {
        drawing = null;
    }

    /** Before the player model's setupAnim, every frame the player is drawn. */
    public static void onRenderPlayer(RenderPlayerEvent.Pre e) {
        Player p = e.getEntity();
        drawing = p;
        BASE.set(e.getPoseStack().last().pose());
        if (Minecraft.getInstance().isPaused()) {
            return;
        }
        GunPoses.Selection sel = GunPoses.select(p, limbSwing(p, e.getPartialTick()));
        leftShoulder = PoseSets.leftShoulder(sel);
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
        GunPoses.playOnce(player, kind);
    }
}
