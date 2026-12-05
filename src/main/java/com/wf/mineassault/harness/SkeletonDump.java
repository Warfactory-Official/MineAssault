package com.wf.mineassault.harness;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.ahf.body.BodyMesh;
import com.wf.ahf.body.BodyMesh.Joint;
import com.wf.ahf.client.body.BodyRenderer;
import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.GunPoses;
import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.StanceState;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Drawn skeleton dump (harness): every drawn player frame after the third-person arm solve, landmark positions from
 * the jointed body's skin matrices, the drawn gun frame and both hand goals. World metres relative to the entity's
 * feet (render-lerped), world axes; reader turns by {@code look}. {@link #begin()}, {@link #mark()} per scenario step,
 * {@link #end()} => {@code mineassault/diagnostics/skeleton.jsonl}. Consumer: {@code tools/malib/tp_skeleton.py}.
 */
public final class SkeletonDump {
    private static final Gson GSON = new Gson();
    private static final int MAX = 400_000;
    /** name, skin joint, rest joint the point hangs off, offset from it (model px). */
    private record Point(String name, Joint skin, Joint rest, float x, float y, float z) {
    }

    private static final Point[] POINTS = {
            new Point("pelvis", Joint.BODY, Joint.RIGHT_LEG, 1.9F, 0, 0),
            new Point("waist", Joint.BODY, Joint.WAIST, 0, 0, 0),
            new Point("neck", Joint.CHEST, Joint.HEAD, 0, 0, 0),
            new Point("chest_r", Joint.CHEST, Joint.RIGHT_ARM, 0, 0, 0),
            new Point("chest_l", Joint.CHEST, Joint.LEFT_ARM, 0, 0, 0),
            new Point("chest_front", Joint.CHEST, Joint.HEAD, 0, 4, -2),
            new Point("head", Joint.HEAD, Joint.HEAD, 0, -4, 0),
            new Point("face", Joint.HEAD, Joint.HEAD, 0, -4, -4),
            new Point("crown", Joint.HEAD, Joint.HEAD, 0, -8, 0),
            new Point("shoulder_r", Joint.RIGHT_ARM, Joint.RIGHT_ARM, 0, 0, 0),
            new Point("elbow_r", Joint.RIGHT_ARM, Joint.RIGHT_ELBOW, 0, 0, 0),
            new Point("hand_r", Joint.RIGHT_FOREARM, Joint.RIGHT_ELBOW, 0, 6, 0),
            new Point("shoulder_l", Joint.LEFT_ARM, Joint.LEFT_ARM, 0, 0, 0),
            new Point("elbow_l", Joint.LEFT_ARM, Joint.LEFT_ELBOW, 0, 0, 0),
            new Point("hand_l", Joint.LEFT_FOREARM, Joint.LEFT_ELBOW, 0, 6, 0),
            new Point("hip_r", Joint.RIGHT_LEG, Joint.RIGHT_LEG, 0, 0, 0),
            new Point("knee_r", Joint.RIGHT_LEG, Joint.RIGHT_KNEE, 0, 0, 0),
            new Point("ankle_r", Joint.RIGHT_SHIN, Joint.RIGHT_KNEE, 0, 6, 0),
            new Point("toe_r", Joint.RIGHT_SHIN, Joint.RIGHT_KNEE, 0, 6, -2),
            new Point("hip_l", Joint.LEFT_LEG, Joint.LEFT_LEG, 0, 0, 0),
            new Point("knee_l", Joint.LEFT_LEG, Joint.LEFT_KNEE, 0, 0, 0),
            new Point("ankle_l", Joint.LEFT_SHIN, Joint.LEFT_KNEE, 0, 6, 0),
            new Point("toe_l", Joint.LEFT_SHIN, Joint.LEFT_KNEE, 0, 6, -2),
    };

    private static final Matrix4f[] SKIN = new Matrix4f[Joint.VALUES.length];
    private static final Matrix4f M = new Matrix4f();
    private static final Vector3f V = new Vector3f(), GOAL = new Vector3f(), WRIST = new Vector3f();

    static {
        for (int i = 0; i < SKIN.length; i++) {
            SKIN[i] = new Matrix4f();
        }
    }

    private static boolean on;
    private static final List<Map<String, Object>> ROWS = new ArrayList<>();
    private static final Map<Player, Map<String, Object>> LAST = new HashMap<>();
    private static final Map<Player, double[]> ORIGIN = new HashMap<>();

    private SkeletonDump() {
    }

    public static boolean on() {
        return on;
    }

    public static String begin() {
        ROWS.clear();
        LAST.clear();
        ORIGIN.clear();
        on = true;
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("event", "meta");
        List<String> names = new ArrayList<>();
        for (Point p : POINTS) {
            names.add(p.name);
        }
        meta.put("points", names);
        ROWS.add(meta);
        return "on";
    }

    /** Step boundary; the scenario numbers its steps in call order. */
    public static String mark() {
        Minecraft mc = Minecraft.getInstance();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event", "mark");
        m.put("t", mc.level == null ? 0L : mc.level.getGameTime());
        ROWS.add(m);
        return "mark " + m.get("t");
    }

    public static String end() {
        on = false;
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve(MineAssault.MOD_ID).resolve("diagnostics");
        Path file = dir.resolve("skeleton.jsonl");
        try {
            Files.createDirectories(dir);
            try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                for (Map<String, Object> r : ROWS) {
                    w.write(GSON.toJson(r));
                    w.newLine();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int n = ROWS.size();
        ROWS.clear();
        LAST.clear();
        ORIGIN.clear();
        return n + " rows " + file.toAbsolutePath();
    }

    /** Player model draw, arms solved; {@code pose} camera-relative. */
    static void drawn(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt) {
        if (!on || ROWS.size() >= MAX || !(e instanceof Player p)) {
            return;
        }
        BodyMesh mesh = BodyRenderer.mesh(model);
        if (mesh == null || !BodyRenderer.skin(model, SKIN)) {
            return;
        }
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double px = Mth.lerp(pt, e.xo, e.getX());
        double py = Mth.lerp(pt, e.yo, e.getY());
        double pz = Mth.lerp(pt, e.zo, e.getZ());
        float[] pts = new float[POINTS.length * 3];
        for (int i = 0; i < POINTS.length; i++) {
            Point q = POINTS[i];
            M.set(pose.last().pose()).mul(SKIN[q.skin.ordinal()]);
            M.transformPosition((mesh.pivot(q.rest, 0) + q.x) / 16F, (mesh.pivot(q.rest, 1) + q.y) / 16F,
                    (mesh.pivot(q.rest, 2) + q.z) / 16F, V);
            pts[i * 3] = (float) (cam.x + V.x - px);
            pts[i * 3 + 1] = (float) (cam.y + V.y - py);
            pts[i * 3 + 2] = (float) (cam.z + V.z - pz);
        }
        StanceState st = AhfStance.get(p);
        GunPoses.Selection sel = GunPoses.select(e, ThirdPersonAnim.limbSwing(p, pt));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("p", p.getGameProfile().getName());
        r.put("t", e.level().getGameTime() + pt);
        r.put("pos", new double[]{px, py, pz});
        r.put("look", Mth.rotLerp(pt, p.yRotO, p.getYRot()));
        r.put("pitch", Mth.lerp(pt, p.xRotO, p.getXRot()));
        r.put("head", Mth.rotLerp(pt, p.yHeadRotO, p.yHeadRot));
        r.put("body", Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot));
        r.put("pose", p.getPose().name());
        r.put("item", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
        r.put("ads", finite(AhfHooks.gunAimProgress(e)));
        r.put("lie", finite(GunPoses.lie(e, pt)));
        r.put("walk", new float[]{p.walkAnimation.speed(pt), p.walkAnimation.position(pt)});
        r.put("eye", e.getEyePosition(pt).y - py);
        r.put("lower", sel == null ? null : sel.lower());
        r.put("upper", sel == null ? null : sel.upper());
        r.put("mirror", sel != null && sel.mirror());
        r.put("leftShoulder", ThirdPersonAnim.leftShoulder());
        if (st != null) {
            r.put("posture", st.effective().name());
            r.put("from", st.from().name());
            r.put("blend", st.blend(pt));
            r.put("level", st.effectiveLevel());
            r.put("height", st.height(pt));
            r.put("side", st.sideAmount(pt));
            r.put("lean", st.lean(pt));
            r.put("shoulder", st.shoulder(pt));
            r.put("walkDir", st.walkDir());
            r.put("rolling", st.rolling());
        }
        r.put("j", pts);
        ROWS.add(r);
        LAST.put(p, r);
        ORIGIN.put(p, new double[]{px, py, pz});
    }

    /** Third-person held draw of {@code p}; {@code at} = camera-relative gun model frame. */
    static void gun(Player p, Matrix4f at) {
        Map<String, Object> r = on ? LAST.get(p) : null;
        if (r == null || r.containsKey("gun")) {
            return;
        }
        double[] o = ORIGIN.get(p);
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        float[] g = new float[12];
        at.getTranslation(V);
        g[0] = (float) (cam.x + V.x - o[0]);
        g[1] = (float) (cam.y + V.y - o[1]);
        g[2] = (float) (cam.z + V.z - o[2]);
        for (int axis = 0; axis < 3; axis++) {
            at.transformDirection(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0, V).normalize();
            g[3 + axis * 3] = V.x;
            g[4 + axis * 3] = V.y;
            g[5 + axis * 3] = V.z;
        }
        r.put("gun", g);
        for (int arm = 0; arm < 2; arm++) {
            int state = ThirdPersonArmAdapter.contact(p, arm, GOAL, WRIST);
            if (state == 0) {
                continue;
            }
            at.transformPosition(GOAL);
            r.put(arm == 0 ? "goal_r" : "goal_l", new float[]{state, (float) (cam.x + GOAL.x - o[0]),
                    (float) (cam.y + GOAL.y - o[1]), (float) (cam.z + GOAL.z - o[2]),
                    (float) (cam.x + WRIST.x - o[0]), (float) (cam.y + WRIST.y - o[1]),
                    (float) (cam.z + WRIST.z - o[2])});
        }
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }
}
