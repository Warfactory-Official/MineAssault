package com.wf.mineassault.client.third;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.norwood.ahf.body.BodyMesh;
import com.norwood.ahf.body.BodyMesh.Joint;
import com.norwood.ahf.client.body.BodyRenderer;
import com.norwood.ahf.config.AhfConfig;
import com.norwood.ahf.geometry.Obb;
import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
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
    private static final String[] LIMBS = {"head", "torso", "chest", "leftArm", "leftForearm", "rightArm",
            "rightForearm", "leftLeg", "leftShin", "rightLeg", "rightShin"};
    /** Per rig slot: drawn joint, rest pivot joint, cube half (0 whole, 1 top, 2 bottom). */
    private static final Joint[] JOINT = {Joint.HEAD, Joint.BODY, Joint.CHEST, Joint.LEFT_ARM, Joint.LEFT_FOREARM,
            Joint.RIGHT_ARM, Joint.RIGHT_FOREARM, Joint.LEFT_LEG, Joint.LEFT_SHIN, Joint.RIGHT_LEG, Joint.RIGHT_SHIN};
    private static final Joint[] ROOT = {Joint.HEAD, Joint.BODY, Joint.BODY, Joint.LEFT_ARM, Joint.LEFT_ARM,
            Joint.RIGHT_ARM, Joint.RIGHT_ARM, Joint.LEFT_LEG, Joint.LEFT_LEG, Joint.RIGHT_LEG, Joint.RIGHT_LEG};
    private static final int[] HALF = {0, 2, 1, 1, 2, 1, 2, 1, 2, 1, 2};
    private static final Matrix4f[] SKIN = new Matrix4f[Joint.VALUES.length];

    static {
        for (int i = 0; i < SKIN.length; i++) {
            SKIN[i] = new Matrix4f();
        }
    }
    static final int LAGS = 6;
    /** Vanilla eye 1.62 minus the drawn neck (AHF {@code HumanoidRig}). */
    private static final double EYE_ABOVE_NECK = 1.62 - 0.9375 * 1.501;
    static final int MAX_FRAMES = 4000;
    /** Player name; empty => local player. */
    public static volatile String target = "";
    private static boolean on;
    /** Per frame: view time (ticks), then {@link RigProbe#FLOATS} - 1 local corners, body yaw. */
    private static final List<double[]> FRAMES = new ArrayList<>();
    /** Per frame: drawn minus client rig ({@link HumanoidRig#compute(LivingEntity, float)}) part centres. */
    private static final List<String> CMP = new ArrayList<>();
    /** Per frame: selected gun clips ({@link GunPoses#select}) + aim progress. */
    private static final List<String> SEL = new ArrayList<>();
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
    /** Last held-gun draw: model -Z (barrel) direction, world (harness reads it). */
    public static final double[] BARREL = new double[3];
    private static int heldN;
    /** Last {@code GROUND} / {@code FIXED} draw: longest body box side, world blocks. */
    private static double ground;
    private static double frame;

    private RigCheck() {
    }

    public static String begin() {
        FRAMES.clear();
        CMP.clear();
        SEL.clear();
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
        ModelPart[] parts = {model.head, model.body, model.body, model.leftArm, model.leftArm, model.rightArm,
                model.rightArm, model.leftLeg, model.leftLeg, model.rightLeg, model.rightLeg};
        BodyMesh mesh = BodyRenderer.mesh(model);
        if (mesh == null || !BodyRenderer.skin(model, SKIN)) {
            throw new IllegalStateException("AHF body off: RigCheck measures the jointed body");
        }
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double px = Mth.lerp(pt, e.xo, e.getX());
        double py = Mth.lerp(pt, e.yo, e.getY());
        double pz = Mth.lerp(pt, e.zo, e.getZ());
        float yaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
        double yr = Math.toRadians(yaw);
        double c = Math.cos(yr);
        double s = Math.sin(yr);
        double[] f = new double[RigProbe.FLOATS + 10];
        f[RigProbe.FLOATS + 3] = Double.NaN;
        GunPoses.Selection sel = GunPoses.select(e, ThirdPersonAnim.limbSwing((Player) e, pt));
        SEL.add(sel == null ? "-" : sel.lower() + "+" + sel.upper()
                + String.format(Locale.ROOT, "@%.2f", AhfHooks.gunAimProgress(e)));
        f[0] = e.level().getGameTime() + pt;
        StancePose sp = StancePose.of(e, pt);
        f[RigProbe.FLOATS + 1] = sp == null ? Double.NaN : sp.ground();
        f[RigProbe.FLOATS + 2] = sp == null ? Double.NaN : HumanoidRig.floor(e, sp, pt);
        f[RigProbe.FLOATS + 7] = sp == null ? Double.NaN : Math.toDegrees(sp.armLift());
        f[RigProbe.FLOATS + 8] = sp == null ? Double.NaN : HumanoidRig.heldLow(e, sp, pt);
        f[RigProbe.FLOATS + 9] = e.getEyePosition(pt).y - Mth.lerp(pt, e.yo, e.getY());
        for (int i = 0; i < parts.length; i++) {
            M.set(pose.last().pose()).mul(SKIN[JOINT[i].ordinal()]);
            float rx = mesh.pivot(ROOT[i], 0), ry = mesh.pivot(ROOT[i], 1), rz = mesh.pivot(ROOT[i], 2);
            if (i == 6) {
                M.transformPosition((rx - 1) / 16F, (ry + 10) / 16F, rz / 16F, HAND);
                M.transformDirection(0, 1, 0, ARM).normalize();
            }
            ModelPart.Cube cube = parts[i].getRandomCube(RANDOM);
            float mid = (cube.minY + cube.maxY) / 2;
            float y0 = HALF[i] == 2 ? mid : cube.minY;
            float y1 = HALF[i] == 1 ? mid : cube.maxY;
            for (int k = 0; k < 8; k++) {
                M.transformPosition(((k & 1) != 0 ? cube.maxX : cube.minX) / 16F + rx / 16F,
                        ((k & 2) != 0 ? y1 : y0) / 16F + ry / 16F, ((k & 4) != 0 ? cube.maxZ : cube.minZ) / 16F
                                + rz / 16F, V);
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
        {
            HumanoidRig.LocalRig rig = HumanoidRig.compute(e, pt);
            StringBuilder d = new StringBuilder(String.format(Locale.ROOT, "%.2f", f[0]));
            if (sp != null) {
                double[] w = new double[8];
                sp.body(w);
                d.append(String.format(Locale.ROOT, " w=%.3f,%.3f,%.3f,%.2f,%.2f,%.2f lie=%.2f", w[0], w[1], w[2], w[3], w[4],
                        w[5], sp.lie));
            }
            for (int i = 0; i < LIMBS.length; i++) {
                Vec3 rc = HumanoidRig.LocalRig.SLOTS[i].get(rig).center();
                double[] dc = new double[3];
                for (int k = 0; k < 8; k++) {
                    for (int ax = 0; ax < 3; ax++) {
                        dc[ax] += f[1 + (i * 8 + k) * 3 + ax] / 8;
                    }
                }
                d.append(String.format(Locale.ROOT, " %s=%.2f,%.2f,%.2f", LIMBS[i], dc[0] - rc.x, dc[1] - rc.y,
                        dc[2] - rc.z));
            }
            CMP.add(d.toString());
        }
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

    /**
     * Per drawn frame {@code time:all/body/drop/rig/gun/lift/held/eye/head}: lowest corner (blocks above the feet) of every part / head,
     * torso, legs; {@link StancePose#ground}; {@link HumanoidRig#floor} of the dropped pose; held gun body box; arm lift, deg; rig held outline low;
     * {@code getEyePosition}; drawn neck + {@link #EYE_ABOVE_NECK}.
     */
    public static String lows() {
        StringBuilder b = new StringBuilder();
        for (double[] f : FRAMES) {
            double all = Double.POSITIVE_INFINITY;
            double body = Double.POSITIVE_INFINITY;
            for (int i = 0; i < LIMBS.length; i++) {
                for (int cn = 0; cn < 8; cn++) {
                    double y = f[2 + (i * 8 + cn) * 3];
                    all = Math.min(all, y);
                    if (i < 3 || i > 6) {
                        body = Math.min(body, y);
                    }
                }
            }
            // drawn neck: head cube's maxY face (corners k & 2)
            double neck = (f[1 + 2 * 3 + 1] + f[1 + 3 * 3 + 1] + f[1 + 6 * 3 + 1] + f[1 + 7 * 3 + 1]) / 4.0;
            b.append(String.format(Locale.ROOT, "%.2f:%.3f/%.3f/%.3f/%.3f/%.3f/%.1f/%.3f/%.3f/%.3f ", f[0], all, body,
                    f[RigProbe.FLOATS + 1], f[RigProbe.FLOATS + 2], f[RigProbe.FLOATS + 3], f[RigProbe.FLOATS + 7],
                    f[RigProbe.FLOATS + 8], f[RigProbe.FLOATS + 9], neck + EYE_ABOVE_NECK));
        }
        return b.toString();
    }

    /**
     * Per drawn frame {@code time sel limb speed barrel}: clips ({@link #SEL}), fastest part (max corner travel since
     * the previous frame, blocks/tick, entity-local), held barrel turn since the previous frame (deg/tick), barrel
     * local x,y,z.
     */
    public static String motion() {
        StringBuilder b = new StringBuilder();
        for (int j = 1; j < FRAMES.size(); j++) {
            double[] f = FRAMES.get(j), g = FRAMES.get(j - 1);
            double dt = Math.max(f[0] - g[0], 1e-3);
            double best = 0;
            int limb = 0;
            for (int i = 0; i < LIMBS.length; i++) {
                for (int cn = 0; cn < 8; cn++) {
                    int o = 1 + (i * 8 + cn) * 3;
                    double v = Math.sqrt(sq(f[o] - g[o]) + sq(f[o + 1] - g[o + 1]) + sq(f[o + 2] - g[o + 2])) / dt;
                    if (v > best) {
                        best = v;
                        limb = i;
                    }
                }
            }
            int o = RigProbe.FLOATS + 4;
            double dot = f[o] * g[o] + f[o + 1] * g[o + 1] + f[o + 2] * g[o + 2];
            b.append(String.format(Locale.ROOT, "%.2f %s %s %.3f %.1f %.2f,%.2f,%.2f\n", f[0], SEL.get(j), LIMBS[limb], best,
                    Math.toDegrees(Math.acos(Math.clamp(dot, -1, 1))) / dt, f[o], f[o + 1], f[o + 2]));
        }
        return b.toString();
    }

    /** Last frame: lowest corner per part, blocks above the feet. */
    public static String limbLows() {
        StringBuilder b = new StringBuilder();
        if (FRAMES.isEmpty()) {
            return "";
        }
        double[] f = FRAMES.getLast();
        for (int i = 0; i < LIMBS.length; i++) {
            double lo = Double.POSITIVE_INFINITY;
            for (int cn = 0; cn < 8; cn++) {
                lo = Math.min(lo, f[2 + (i * 8 + cn) * 3]);
            }
            b.append(String.format(Locale.ROOT, "%s=%.3f ", LIMBS[i], lo));
        }
        return b.toString();
    }

    public static String cmp() {
        return String.join("\n", CMP);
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
        Obb arm = HumanoidRig.compute(p).rightForearm;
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
        if (on && !FRAMES.isEmpty()) {
            double[] f = FRAMES.getLast();
            double low = Double.POSITIVE_INFINITY;
            for (int k = 0; k < 8; k++) {
                at.transformPosition((k & 1) != 0 ? body[3] : body[0], (k & 2) != 0 ? body[4] : body[1],
                        (k & 4) != 0 ? body[5] : body[2], q);
                low = Math.min(low, q.y);
            }
            Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            f[RigProbe.FLOATS + 3] = cam.y + low - Mth.lerp(pt, p.yo, p.getY());
        }
        at.transformDirection(d.set(0, 0, -1)).normalize();
        if (on && !FRAMES.isEmpty()) {
            double[] f = FRAMES.getLast();
            double yr = Math.toRadians(f[RigProbe.FLOATS]);
            double c = Math.cos(yr);
            double s = Math.sin(yr);
            f[RigProbe.FLOATS + 4] = -c * d.x - s * d.z;
            f[RigProbe.FLOATS + 5] = d.y;
            f[RigProbe.FLOATS + 6] = -s * d.x + c * d.z;
        }
        BARREL[0] = d.x;
        BARREL[1] = d.y;
        BARREL[2] = d.z;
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
