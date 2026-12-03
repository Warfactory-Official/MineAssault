package com.wf.mineassault.harness;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.logging.LogUtils;
import com.norwood.ahf.body.BodyMesh.Joint;
import com.norwood.ahf.client.body.BodyRenderer;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.StanceLogic;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.fx.api.Replay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pose trace (harness): {@code /ma pose start}, play or replay, {@code /ma pose mark <label>} at a bad moment,
 * {@code /ma pose stop}. Samples every drawn player frame, from the real skin matrices of the jointed body (every PA /
 * AHF transform included), and on stop writes {@code mineassault/diagnostics/pose-<time>.jsonl} + {@code .txt}
 * ({@link PoseAnalysis}). Run it live, then on the replay of the same moment: live clean + replay bad = replay data.
 */
public final class PoseTrace {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new Gson();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final int MAX_SAMPLES = 100_000;
    /** Skin joint per {@link PoseAnalysis#JOINTS} entry. */
    private static final Joint[] TRACKED = {Joint.BODY, Joint.LEFT_LEG, Joint.LEFT_SHIN, Joint.RIGHT_LEG,
            Joint.RIGHT_SHIN, Joint.HEAD, Joint.LEFT_ARM, Joint.LEFT_FOREARM, Joint.RIGHT_ARM, Joint.RIGHT_FOREARM};
    private static final Matrix4f[] SKIN = new Matrix4f[Joint.VALUES.length];
    private static final Matrix4f M = new Matrix4f();
    private static final Vector3f V = new Vector3f();

    static {
        for (int i = 0; i < SKIN.length; i++) {
            SKIN[i] = new Matrix4f();
        }
    }

    private static boolean on;
    private static boolean bodyOff;
    private static final List<PoseAnalysis.Sample> SAMPLES = new ArrayList<>();
    private static final List<Map<String, Object>> MARKS = new ArrayList<>();

    private PoseTrace() {
    }

    public static boolean on() {
        return on;
    }

    public static void onCommands(RegisterClientCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("ma").then(Commands.literal("pose")
                .then(Commands.literal("start").executes(c -> reply(c, start())))
                .then(Commands.literal("stop").executes(PoseTrace::stopCommand))
                .then(Commands.literal("status").executes(c -> reply(c, status())))
                .then(Commands.literal("mark").then(Commands.argument("label", StringArgumentType.greedyString())
                        .executes(c -> reply(c, mark(StringArgumentType.getString(c, "label"))))))));
    }

    private static int reply(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    public static String start() {
        SAMPLES.clear();
        MARKS.clear();
        bodyOff = false;
        on = true;
        return "Pose trace on: /ma pose mark <label> at a bad moment, /ma pose stop to write it";
    }

    public static String status() {
        return on ? "Pose trace: " + SAMPLES.size() + " frames, " + MARKS.size() + " marks"
                + (bodyOff ? " (AHF body off: nothing is measurable)" : "") : "Pose trace is off";
    }

    public static String mark(String label) {
        if (!on) {
            return "Start a pose trace first: /ma pose start";
        }
        Minecraft mc = Minecraft.getInstance();
        double t = mc.level == null ? 0 : mc.level.getGameTime();
        MARKS.add(Map.of("event", "mark", "t", t, "label", label));
        return "Marked t=" + t + ": " + label;
    }

    private static int stopCommand(CommandContext<CommandSourceStack> c) {
        if (!on) {
            return reply(c, "Pose trace is off");
        }
        Result r = finish();
        return reply(c, r.report.findings().size() + " findings; " + r.where);
    }

    /** Stops, analyses and writes the files; the summary text and where it went (the harness's {@code pose_trace}). */
    public static String stop() {
        if (!on) {
            return "Pose trace is off";
        }
        Result r = finish();
        return r.report().format() + "files: " + r.where();
    }

    /** Stops, analyses, writes the files and logs the summary ({@code POSE} lines). */
    static Result finish() {
        on = false;
        PoseAnalysis.Report report = PoseAnalysis.analyze(SAMPLES);
        String text = report.format();
        String where;
        try {
            where = write(report, text).toString();
        } catch (IOException ex) {
            LOG.error("Could not write the pose trace", ex);
            where = "not written: " + ex.getMessage();
        }
        for (String line : text.split("\n")) {
            LOG.info("POSE {}", line);
        }
        return new Result(report, where);
    }

    record Result(PoseAnalysis.Report report, String where) {
    }

    private static Path write(PoseAnalysis.Report report, String text) throws IOException {
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve(MineAssault.MOD_ID).resolve("diagnostics");
        Files.createDirectories(dir);
        String base = "pose-" + STAMP.format(LocalDateTime.now());
        List<String> lines = new ArrayList<>();
        lines.add(GSON.toJson(Map.of("event", "meta", "joints", PoseAnalysis.JOINTS, "perJoint", PoseAnalysis.PER_JOINT)));
        for (Map<String, Object> m : MARKS) {
            lines.add(GSON.toJson(m));
        }
        for (PoseAnalysis.Sample s : SAMPLES) {
            lines.add(GSON.toJson(Map.of("p", s.player(), "t", s.t(), "f", s.flags(), "st", s.posture(), "yaw",
                    s.bodyYaw(), "ax", s.axes(), "x", s.state())));
        }
        Files.write(dir.resolve(base + ".jsonl"), lines, StandardCharsets.UTF_8);
        Path summary = dir.resolve(base + ".txt");
        Files.writeString(summary, text, StandardCharsets.UTF_8);
        return summary;
    }

    /** {@code LivingEntityRenderer.render} at the model draw: {@code pose} = camera-relative, model posed. */
    public static void drawn(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt) {
        if (!on || SAMPLES.size() >= MAX_SAMPLES || !(e instanceof Player p)) {
            return;
        }
        if (BodyRenderer.mesh(model) == null || !BodyRenderer.skin(model, SKIN)) {
            bodyOff = true;
            return;
        }
        float yaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
        double yr = Math.toRadians(yaw);
        double c = Math.cos(yr);
        double s = Math.sin(yr);
        float[] axes = new float[TRACKED.length * PoseAnalysis.PER_JOINT];
        for (int i = 0; i < TRACKED.length; i++) {
            M.set(pose.last().pose()).mul(SKIN[TRACKED[i].ordinal()]);
            local(0, 1, 0, c, s, axes, i * PoseAnalysis.PER_JOINT);
            local(0, 0, 1, c, s, axes, i * PoseAnalysis.PER_JOINT + 3);
        }
        StanceState st = AhfStance.get(p);
        int flags = (Replay.active() ? PoseAnalysis.FLAG_REPLAY : 0)
                | (Replay.exporting() ? PoseAnalysis.FLAG_EXPORTING : 0)
                | (Replay.skipping() ? PoseAnalysis.FLAG_SKIPPING : 0)
                | (p == Minecraft.getInstance().player ? PoseAnalysis.FLAG_LOCAL : 0);
        double[] state = {Mth.rotLerp(pt, p.yRotO, p.getYRot()), Mth.rotLerp(pt, p.yHeadRotO, p.yHeadRot),
                st == null ? 0 : st.bodyYaw(pt), st == null ? 0 : st.lean(pt), st == null ? 0 : st.height(pt),
                st == null ? 0 : st.sideAmount(pt), st == null ? 0 : st.walkSpeed(), st == null ? 0 : st.walkPos(), p.getPose().ordinal(),
                st == null ? -1 : st.requested().ordinal(), st == null ? 0 : st.level(),
                st == null ? 0 : st.side(), st == null ? 0 : st.stamp() - e.level().getGameTime(),
                Math.sqrt(p.getDeltaMovement().x * p.getDeltaMovement().x
                        + p.getDeltaMovement().z * p.getDeltaMovement().z),
                StanceLogic.suspended(p) ? 1 : 0, p.getAbilities().flying ? 1 : 0, p.isSpectator() ? 1 : 0,
                p.isLocalPlayer() ? 1 : 0, p.isPassenger() ? 1 : 0, System.identityHashCode(model), 0, 0, 0, 0, 0, 0};
        SKIN[Joint.HEAD.ordinal()].getTranslation(V);
        state[20] = V.x;
        state[21] = V.y;
        state[22] = V.z;
        M.set(pose.last().pose()).mul(SKIN[Joint.HEAD.ordinal()]).getTranslation(V);
        state[23] = V.x;
        state[24] = V.y;
        state[25] = V.z;
        SAMPLES.add(new PoseAnalysis.Sample(p.getGameProfile().getName(), e.level().getGameTime() + pt, flags,
                st == null ? "NONE" : st.effective().name(), yaw, axes, state));
    }

    /** Direction ({@code x, y, z}) in the drawn joint's frame -> entity-local unit vector at {@code out[o..o+2]}. */
    private static void local(float x, float y, float z, double c, double s, float[] out, int o) {
        M.transformDirection(x, y, z, V).normalize();
        // StancePose.localToWorld is its own inverse in x/z.
        out[o] = (float) (-c * V.x - s * V.z);
        out[o + 1] = V.y;
        out[o + 2] = (float) (-s * V.x + c * V.z);
    }
}
