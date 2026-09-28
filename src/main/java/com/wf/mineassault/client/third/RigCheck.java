package com.wf.mineassault.client.third;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.norwood.ahf.config.AhfConfig;
import com.norwood.ahf.geometry.Obb;
import com.norwood.ahf.rig.HumanoidRig;
import com.norwood.ahf.stance.StancePose;
import com.wf.mineassault.anim.RigProbe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Rigging test, client half (harness): every drawn frame of player {@link #target}, the model cubes as the renderer
 * posed them (real pose stack at {@code renderToBuffer}, render offset + every PA / AHF transform included) vs the rig
 * the server's history recorded ({@link RigProbe}, integrated server) at view time {@code t - k} for k = 0..
 * {@link #LAGS}-1 ticks (interpolated). Entity-local frame (drawn position + body yaw removed): pose only. Grip: gun
 * right-hand grip vs drawn right hand. {@link #begin()} then {@link #result()}.
 */
public final class RigCheck {
    private static final String[] LIMBS = {"head", "torso", "leftArm", "rightArm", "leftLeg", "rightLeg"};
    static final int LAGS = 6;
    static final int MAX_FRAMES = 4000;
    /** Player name; empty => local player. */
    public static volatile String target = "";
    private static boolean on;
    /** Per frame: view time (ticks), then {@link RigProbe#FLOATS} - 1 local corners, body yaw. */
    private static final List<double[]> FRAMES = new ArrayList<>();
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Matrix4f M = new Matrix4f();
    private static final Vector3f V = new Vector3f();
    private static double gripMax;
    private static double gripSum;
    private static int gripN;
    /** Drawn right hand end (px (-1, 10, 0)) and arm axis (+y), camera-relative. */
    private static final Vector3f HAND = new Vector3f();
    private static final Vector3f ARM = new Vector3f();
    /** Last held-gun draw: body box world extents along model x y z, blocks; arm-to-long-axis angle, deg; hand-to-box distance, blocks. */
    private static final double[] HELD = new double[5];
    private static int heldN;
    /** Last {@code GROUND} / {@code FIXED} draw: longest body box side, world blocks. */
    private static double ground;
    private static double frame;

    private RigCheck() {
    }

    public static String begin() {
        FRAMES.clear();
        gripN = 0;
        gripMax = gripSum = 0;
        heldN = 0;
        ground = frame = 0;
        on = true;
        return "on";
    }

    public static boolean on() {
        return on;
    }

    static boolean watched(LivingEntity e) {
        if (!(e instanceof Player p)) {
            return false;
        }
        String t = target;
        return t.isEmpty() ? p == Minecraft.getInstance().player : p.getGameProfile().getName().equals(t);
    }

    /** {@code LivingEntityRenderer.render} at the model draw: {@code pose} = camera-relative, model posed. */
    public static void drawn(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt) {
        if (!on || FRAMES.size() >= MAX_FRAMES || !watched(e)) {
            return;
        }
        ModelPart[] parts = {model.head, model.body, model.leftArm, model.rightArm, model.leftLeg, model.rightLeg};
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double px = Mth.lerp(pt, e.xo, e.getX());
        double py = Mth.lerp(pt, e.yo, e.getY());
        double pz = Mth.lerp(pt, e.zo, e.getZ());
        float yaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
        double yr = Math.toRadians(yaw);
        double c = Math.cos(yr);
        double s = Math.sin(yr);
        double[] f = new double[RigProbe.FLOATS + 1];
        f[0] = e.level().getGameTime() + pt;
        for (int i = 0; i < parts.length; i++) {
            PoseStack ps = new PoseStack();
            ps.last().pose().set(pose.last().pose());
            parts[i].translateAndRotate(ps);
            M.set(ps.last().pose());
            if (i == 3) {
                M.transformPosition(-1 / 16F, 10 / 16F, 0, HAND);
                M.transformDirection(0, 1, 0, ARM).normalize();
            }
            ModelPart.Cube cube = parts[i].getRandomCube(RANDOM);
            for (int k = 0; k < 8; k++) {
                M.transformPosition(((k & 1) != 0 ? cube.maxX : cube.minX) / 16F,
                        ((k & 2) != 0 ? cube.maxY : cube.minY) / 16F, ((k & 4) != 0 ? cube.maxZ : cube.minZ) / 16F, V);
                double dx = cam.x + V.x - px;
                double dy = cam.y + V.y - py;
                double dz = cam.z + V.z - pz;
                int o = 1 + (i * 8 + k) * 3;
                // StancePose.localToWorld is its own inverse in x/z.
                f[o] = -c * dx - s * dz;
                f[o + 1] = dy;
                f[o + 2] = -s * dx + c * dz;
            }
        }
        f[RigProbe.FLOATS] = yaw;
        FRAMES.add(f);
    }

    /**
     * Per lag k: {@code limb=max/mean} corner distance, blocks (k 0: mean centre offset drawn - server, local x y z);
     * yaw = max |drawn - server| degrees; frames compared. Also the grip.
     * Stops sampling.
     */
    public static String result() {
        on = false;
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < LAGS; k++) {
            double[] max = new double[LIMBS.length];
            double[] sum = new double[LIMBS.length];
            double[][] centre = new double[LIMBS.length][3];
            double yawMax = 0;
            int n = 0;
            double[] srv = new double[RigProbe.FLOATS];
            for (double[] f : FRAMES) {
                if (!server(f[0] - k, srv)) {
                    continue;
                }
                n++;
                for (int i = 0; i < LIMBS.length; i++) {
                    double d = 0;
                    for (int cn = 0; cn < 8; cn++) {
                        int o = (i * 8 + cn) * 3;
                        d = Math.max(d, Math.sqrt(sq(f[1 + o] - srv[o]) + sq(f[2 + o] - srv[o + 1])
                                + sq(f[3 + o] - srv[o + 2])));
                    }
                    max[i] = Math.max(max[i], d);
                    sum[i] += d;
                    for (int cn = 0; cn < 8; cn++) {
                        int o = (i * 8 + cn) * 3;
                        for (int ax = 0; ax < 3; ax++) {
                            centre[i][ax] += (f[1 + o + ax] - srv[o + ax]) / 8;
                        }
                    }
                }
                yawMax = Math.max(yawMax, Math.abs(Mth.wrapDegrees(f[RigProbe.FLOATS] - srv[RigProbe.FLOATS - 1])));
            }
            b.append("k=").append(k);
            for (int i = 0; i < LIMBS.length; i++) {
                b.append(String.format(Locale.ROOT, " %s=%.4f/%.4f", LIMBS[i], max[i], n == 0 ? 0 : sum[i] / n));
                if (k == 0 && n > 0) {
                    b.append(String.format(Locale.ROOT, "(c %.3f,%.3f,%.3f)", centre[i][0] / n, centre[i][1] / n,
                            centre[i][2] / n));
                }
            }
            b.append(String.format(Locale.ROOT, " yaw=%.2f n=%d; ", yawMax, n));
        }
        b.append(hitreg());
        b.append(String.format(Locale.ROOT, "frames=%d grip=%.4f/%.4f gripN=%d", FRAMES.size(), gripMax,
                gripN == 0 ? 0 : gripSum / gripN, gripN));
        b.append(String.format(Locale.ROOT, " held=%.4f,%.4f,%.4f armDeg=%.1f hand=%.4f heldN=%d", HELD[0], HELD[1],
                HELD[2], HELD[3], HELD[4], heldN));
        b.append(String.format(Locale.ROOT, " ground=%.4f frame=%.4f", ground, frame));
        return b.toString();
    }

    /** What a rewound shot tests: drawn at {@code t} vs the history entry {@code floor(t) - interp} (the shot's viewTick). */
    private static String hitreg() {
        double[] max = new double[LIMBS.length];
        double[] sum = new double[LIMBS.length];
        int n = 0;
        int interp = AhfConfig.lagCompInterpTicks();
        for (double[] f : FRAMES) {
            double[] srv = RigProbe.BY_TICK.get((long) Math.floor(f[0]) - interp);
            if (srv == null) {
                continue;
            }
            n++;
            for (int i = 0; i < LIMBS.length; i++) {
                double d = 0;
                for (int cn = 0; cn < 8; cn++) {
                    int o = (i * 8 + cn) * 3;
                    d = Math.max(d, Math.sqrt(sq(f[1 + o] - srv[o]) + sq(f[2 + o] - srv[o + 1]) + sq(f[3 + o] - srv[o + 2])));
                }
                max[i] = Math.max(max[i], d);
                sum[i] += d;
            }
        }
        StringBuilder b = new StringBuilder("hitreg");
        for (int i = 0; i < LIMBS.length; i++) {
            b.append(String.format(Locale.ROOT, " %s=%.4f/%.4f", LIMBS[i], max[i], n == 0 ? 0 : sum[i] / n));
        }
        return b.append(" n=").append(n).append("; ").toString();
    }

    private static double sq(double v) {
        return v * v;
    }

    /** Server corners at fractional tick {@code t} (linear between recorded ticks); false => not recorded. */
    private static boolean server(double t, double[] out) {
        long t0 = (long) Math.floor(t);
        double[] a = RigProbe.BY_TICK.get(t0);
        double[] b = RigProbe.BY_TICK.get(t0 + 1);
        if (a == null || b == null) {
            return false;
        }
        double w = t - t0;
        for (int i = 0; i < out.length - 1; i++) {
            out[i] = a[i] + (b[i] - a[i]) * w;
        }
        out[out.length - 1] = a[out.length - 1] + Mth.wrapDegrees(b[out.length - 1] - a[out.length - 1]) * w;
        return true;
    }

    private static final int[][] EDGES = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4},
            {1, 5}, {2, 6}, {3, 7}};

    /** While sampling: the server's history rig of {@link #target} at the shot's view tick, white, over the drawn body. */
    public static void onRenderLevel(RenderLevelStageEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (!on || e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || mc.level == null) {
            return;
        }
        for (Player p : mc.level.players()) {
            if (!watched(p)) {
                continue;
            }
            double[] srv = RigProbe.BY_TICK.get(mc.level.getGameTime() - AhfConfig.lagCompInterpTicks());
            if (srv == null) {
                return;
            }
            float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
            Vec3 cam = e.getCamera().getPosition();
            double px = Mth.lerp(pt, p.xo, p.getX()) - cam.x;
            double py = Mth.lerp(pt, p.yo, p.getY()) - cam.y;
            double pz = Mth.lerp(pt, p.zo, p.getZ()) - cam.z;
            double yr = Math.toRadians(Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot));
            double c = Math.cos(yr);
            double s = Math.sin(yr);
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            VertexConsumer vc = buffers.getBuffer(RenderType.lines());
            PoseStack.Pose pose = e.getPoseStack().last();
            for (int i = 0; i < RigProbe.LIMBS; i++) {
                for (int[] edge : EDGES) {
                    int a = (i * 8 + edge[0]) * 3;
                    int b = (i * 8 + edge[1]) * 3;
                    float ax = (float) (px - c * srv[a] - s * srv[a + 2]);
                    float ay = (float) (py + srv[a + 1]);
                    float az = (float) (pz - s * srv[a] + c * srv[a + 2]);
                    float bx = (float) (px - c * srv[b] - s * srv[b + 2]);
                    float by = (float) (py + srv[b + 1]);
                    float bz = (float) (pz - s * srv[b] + c * srv[b + 2]);
                    Vector3f n = new Vector3f(bx - ax, by - ay, bz - az).normalize();
                    vc.addVertex(pose, ax, ay, az).setColor(1F, 1F, 1F, 1F).setNormal(pose, n.x, n.y, n.z);
                    vc.addVertex(pose, bx, by, bz).setColor(1F, 1F, 1F, 1F).setNormal(pose, n.x, n.y, n.z);
                }
            }
            buffers.endBatch(RenderType.lines());
        }
    }

    /** Third-person item draw of {@code p}: {@code grip} = world point of the gun's right-hand grip. */
    public static void grip(Player p, Vec3 grip) {
        if (!watched(p)) {
            return;
        }
        Obb arm = HumanoidRig.compute(p).rightArm;
        double pad = AhfConfig.limbBoxPadding();
        Vec3 hand = p.position().add(StancePose.localToWorld(arm.center().add(arm.axisY().scale(arm.half().y - pad)),
                p.yBodyRot));
        double d = hand.distanceTo(grip);
        gripMax = Math.max(gripMax, d);
        gripSum += d;
        gripN++;
    }

    /**
     * Third-person item draw of {@code p}: {@code at} = camera-relative gun model frame, {@code body} = idle body box
     * (min xyz, max xyz).
     */
    public static void held(Player p, Matrix4f at, float[] body) {
        if (!watched(p)) {
            return;
        }
        Vector3f d = new Vector3f();
        int longest = 0;
        for (int a = 0; a < 3; a++) {
            d.zero().setComponent(a, body[a + 3] - body[a]);
            HELD[a] = at.transformDirection(d).length();
            longest = body[a + 3] - body[a] > body[longest + 3] - body[longest] ? a : longest;
        }
        d.zero().setComponent(longest, 1);
        at.transformDirection(d).normalize();
        HELD[3] = Math.toDegrees(Math.acos(Math.min(1, Math.abs(d.dot(-ARM.x, -ARM.y, -ARM.z)))));
        Vector3f h = new Matrix4f(at).invert().transformPosition(HAND, new Vector3f());
        Vector3f q = new Vector3f();
        for (int a = 0; a < 3; a++) {
            q.setComponent(a, Math.clamp(h.get(a), body[a], body[a + 3]));
        }
        HELD[4] = at.transformPosition(q).distance(HAND);
        heldN++;
    }

    /** {@code GROUND} / {@code FIXED} item draw: {@code at} = gun model frame, world scale. */
    public static void placed(boolean fixed, Matrix4f at, float[] body) {
        double len = 0;
        Vector3f d = new Vector3f();
        for (int a = 0; a < 3; a++) {
            len = Math.max(len, at.transformDirection(d.zero().setComponent(a, body[a + 3] - body[a])).length());
        }
        if (fixed) {
            frame = len;
        } else {
            ground = len;
        }
    }
}
