package com.wf.mineassault.client.view;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.slf4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Opt-in JSONL capture of the viewmodel inputs and matrices used by each rendered held gun. */
public final class ViewmodelTrace {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
            .withZone(ZoneOffset.UTC);
    private static final long SAMPLE_INTERVAL_NANOS = 250_000_000L;
    private static final Object LOCK = new Object();
    private static final AtomicBoolean SHUTDOWN_HOOK_REGISTERED = new AtomicBoolean();

    @Nullable
    private static BufferedWriter writer;
    @Nullable
    private static Path logFile;
    private static long startedNanos;
    private static long lastFrameNanos;
    private static long renderedFrames;
    private static String lastSignature = "";

    private ViewmodelTrace() {
    }

    public static void onCommands(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> trace = Commands.literal("trace")
                .then(Commands.literal("start").executes(ViewmodelTrace::startCommand))
                .then(Commands.literal("stop").executes(ViewmodelTrace::stopCommand))
                .then(Commands.literal("status").executes(ViewmodelTrace::statusCommand))
                .then(Commands.literal("mark").then(Commands.argument("label", StringArgumentType.greedyString())
                        .executes(ViewmodelTrace::markCommand)));
        event.getDispatcher().register(Commands.literal("ma").then(trace));
    }

    private static int startCommand(CommandContext<CommandSourceStack> context) {
        try {
            Path path = start(Minecraft.getInstance().gameDirectory.toPath().resolve(MineAssault.MOD_ID)
                    .resolve("diagnostics"), MineAssault.content());
            context.getSource().sendSuccess(() -> Component.literal("Viewmodel trace started: " + path), false);
            return 1;
        } catch (IOException error) {
            LOG.error("Could not start the MineAssault viewmodel trace", error);
            context.getSource().sendFailure(Component.literal("Could not start viewmodel trace: " + error.getMessage()));
            return 0;
        }
    }

    private static int stopCommand(CommandContext<CommandSourceStack> context) {
        Path stopped = stop("command");
        context.getSource().sendSuccess(() -> Component.literal(stopped == null
                ? "No viewmodel trace is running"
                : "Viewmodel trace saved: " + stopped), false);
        return stopped == null ? 0 : 1;
    }

    private static int statusCommand(CommandContext<CommandSourceStack> context) {
        String value;
        synchronized (LOCK) {
            value = writer == null ? "Viewmodel trace is off"
                    : "Viewmodel trace is recording to " + logFile + " (" + renderedFrames + " sampled frames)";
        }
        context.getSource().sendSuccess(() -> Component.literal(value), false);
        return 1;
    }

    private static int markCommand(CommandContext<CommandSourceStack> context) {
        String label = StringArgumentType.getString(context, "label");
        if (mark(label)) {
            context.getSource().sendSuccess(() -> Component.literal("Trace marker recorded: " + label), false);
            return 1;
        }
        context.getSource().sendFailure(Component.literal("Start a viewmodel trace first with /ma trace start"));
        return 0;
    }

    /** Start a new trace. An existing session is closed first and never overwritten. */
    static Path start(Path directory, Content content) throws IOException {
        synchronized (LOCK) {
            closeLocked("restarted");
            Files.createDirectories(directory);
            Path target = directory.resolve("viewmodel-" + STAMP.format(Instant.now()) + ".jsonl");
            int suffix = 1;
            while (Files.exists(target)) {
                target = directory.resolve("viewmodel-" + STAMP.format(Instant.now()) + "-" + suffix++ + ".jsonl");
            }
            writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            logFile = target;
            startedNanos = System.nanoTime();
            lastFrameNanos = 0;
            renderedFrames = 0;
            lastSignature = "";
            JsonObject header = new JsonObject();
            header.addProperty("event", "session_start");
            header.addProperty("traceSchema", "mineassault-viewmodel-trace-v1");
            header.addProperty("utc", Instant.now().toString());
            header.addProperty("gameVersion", SharedConstants.getCurrentVersion().getName());
            header.addProperty("modVersion", MineAssault.class.getPackage().getImplementationVersion());
            JsonArray packs = new JsonArray();
            content.packs().stream().sorted(Comparator.comparing(ContentPack::id)).forEach(pack ->
                    packs.add(packHeader(pack)));
            header.add("loadedPacks", packs);
            writeLocked(header);
            registerShutdownHook();
            LOG.info("Viewmodel trace started: {}", target);
            return target;
        }
    }

    private static JsonObject packHeader(ContentPack pack) {
        JsonObject json = new JsonObject();
        json.addProperty("id", pack.id());
        json.addProperty("source", pack.source().toAbsolutePath().normalize().toString());
        json.addProperty("sha256", pack.sha256());
        json.addProperty("builtin", pack.builtin());
        json.addProperty("definitionCount", pack.defs().size());
        return json;
    }

    /** Record an explicit action label such as "hip", "ADS", or "reload complete". */
    public static boolean mark(String label) {
        synchronized (LOCK) {
            if (writer == null) return false;
            JsonObject json = event("user_mark");
            json.addProperty("label", label);
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.player != null) {
                GunItemInfo held = heldInfo(mc.player.getMainHandItem());
                if (held != null) json.addProperty("mainHandGun", held.id());
            }
            writeLocked(json);
            return true;
        }
    }

    /** Called once per rendered first-person gun frame; samples at 4 Hz plus all meaningful state changes. */
    static void frame(GunDef def, GunState state, GunRig rig, GunAnimator.Sample animation, ItemStack stack,
                      ClientLevel level, float ads, float sprint, float pull, float tilt, float fov,
                      float cameraYaw, float cameraPitch, float cameraRoll, int windowWidth, int windowHeight,
                      Matrix4fc adsPlacement, Matrix4fc weaponPose,
                      Matrix4fc cameraPose, Matrix4fc renderMatrix, Vector3fc pocket, Vector3fc hipGrip,
                      String gripSource, boolean pistolHold, float push, float[] clearance) {
        synchronized (LOCK) {
            if (writer == null) return;
            long now = System.nanoTime();
            String signature = signature(def, state, animation, ads, sprint);
            if (signature.equals(lastSignature) && now - lastFrameNanos < SAMPLE_INTERVAL_NANOS) return;
            lastSignature = signature;
            lastFrameNanos = now;
            renderedFrames++;
            JsonObject json = event("viewmodel_frame");
            json.addProperty("sample", renderedFrames);
            json.addProperty("gun", def.id().toString());
            json.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            json.addProperty("model", def.display().model() == null ? "" : def.display().model().toString());
            json.addProperty("dimension", level.dimension().location().toString());
            json.addProperty("gameTick", level.getGameTime());
            json.addProperty("fireMode", state.mode().name().toLowerCase());
            json.addProperty("sightIndex", state.sight());
            json.addProperty("ironZero", state.ironZero());
            json.addProperty("magnifier", state.magnifier());
            json.addProperty("triggerHeld", LocalGun.triggerHeld());
            json.addProperty("ads", ads);
            json.addProperty("sprint", sprint);
            json.addProperty("wallPull", pull);
            json.addProperty("wallTilt", tilt);
            json.addProperty("worldFovDegrees", fov);
            json.addProperty("cameraYawDegrees", cameraYaw);
            json.addProperty("cameraPitchDegrees", cameraPitch);
            json.addProperty("cameraRollDegrees", cameraRoll);
            json.addProperty("window", windowWidth + "x" + windowHeight);
            json.addProperty("animation", animation.clip == null ? "" : animation.clip);
            json.addProperty("animationTime", animation.time);
            json.addProperty("animationWeight", animation.weight);
            json.addProperty("action", animation.action == null ? "" : animation.action.key());
            JsonArray outgoingLayers = new JsonArray();
            for (int i = 0; i < animation.fromCount; i++) {
                JsonObject layer = new JsonObject();
                layer.addProperty("clip", animation.fromClip[i]);
                layer.addProperty("time", animation.fromTime[i]);
                layer.addProperty("weight", animation.fromWeight[i]);
                outgoingLayers.add(layer);
            }
            json.add("outgoingAnimationLayers", outgoingLayers);
            json.addProperty("bipodLayer", animation.bipodClip == null ? "" : animation.bipodClip);
            json.addProperty("selectorLayer", animation.selectorClip == null ? "" : animation.selectorClip);
            JsonArray layers = new JsonArray();
            for (int i = 0; i < animation.stateLayerCount; i++) {
                JsonObject layer = new JsonObject();
                layer.addProperty("name", animation.stateLayerName[i]);
                layer.addProperty("clip", animation.stateLayerClip[i]);
                layer.addProperty("time", animation.stateLayerTime[i]);
                layer.addProperty("weight", animation.stateLayerWeight[i]);
                layers.add(layer);
            }
            json.add("stateLayers", layers);
            json.add("attachments", attachments(state));
            json.add("viewmodel", viewmodel(def.viewmodel()));
            json.addProperty("bodyLengthMetres", rig.length);
            json.addProperty("modelMetres", rig.metres);
            json.addProperty("hasButtNode", rig.buttNode >= 0);
            json.addProperty("pistolHold", pistolHold);
            json.addProperty("playerArmRenderMode", "full_size_backwards_from_wrist");
            json.addProperty("armDepthCorrection", rig.playerArmDepthCorrection());
            json.addProperty("hipGripSource", gripSource);
            json.add("hipPocket", vector(pocket));
            json.add("hipGripAtAds", vector(hipGrip));
            json.addProperty("adsPush", push);
            json.add("sightClearance", floats(clearance));
            json.add("adsPlacementMatrix", matrix(adsPlacement));
            json.add("weaponPoseMatrix", matrix(weaponPose));
            json.add("cameraPoseMatrix", matrix(cameraPose));
            json.add("renderMatrix", matrix(renderMatrix));
            json.add("renderBasis", basis(renderMatrix));
            json.add("armAndSupportNodes", supportNodes(rig, renderMatrix));
            json.add("playerArms", playerArms(rig, cameraPose, renderMatrix));
            if (rig.muzzle >= 0) {
                Vector3f muzzle = renderMatrix.transformPosition(rig.palette[rig.muzzle].getTranslation(new Vector3f()));
                json.add("animatedMuzzleRenderPosition", vector(muzzle));
            }
            if (rig.aim >= 0) {
                Vector3f aimPoint = renderMatrix.transformPosition(rig.palette[rig.aim].getTranslation(new Vector3f()));
                json.add("animatedIronAimRenderPosition", vector(aimPoint));
            }
            writeLocked(json);
        }
    }

    private static String signature(GunDef def, GunState state, GunAnimator.Sample animation, float ads,
                                    float sprint) {
        StringBuilder value = new StringBuilder(def.id().toString()).append('|').append(state.mode())
                .append('|').append(state.sight()).append('|').append(state.ironZero())
                .append('|').append(LocalGun.triggerHeld()).append('|').append(animation.action)
                .append('|').append(animation.clip).append('|').append(animation.bipodClip)
                .append('|').append(animation.selectorClip).append('|').append(Math.round(ads * 10))
                .append('|').append(Math.round(sprint * 10));
        state.attachments().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> value.append('|').append(entry.getKey()).append(':')
                        .append(BuiltInRegistries.ITEM.getKey(entry.getValue().item().value())));
        return value.toString();
    }

    private static JsonArray attachments(GunState state) {
        JsonArray out = new JsonArray();
        state.attachments().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            JsonObject attachment = new JsonObject();
            attachment.addProperty("slot", entry.getKey().name().toLowerCase());
            attachment.addProperty("item", BuiltInRegistries.ITEM.getKey(entry.getValue().item().value()).toString());
            attachment.addProperty("notch", entry.getValue().notch());
            attachment.addProperty("zero", entry.getValue().zero());
            out.add(attachment);
        });
        return out;
    }

    private static JsonArray supportNodes(GunRig rig, Matrix4fc renderMatrix) {
        JsonArray out = new JsonArray();
        for (String name : List.of("lefthand", "socket_lefthand_pos", "leftArmModel", "handguard",
                "handguard_default", "handguard_tactical", "fore_grip", "socket_grip_pos", "ammoModel",
                "magwell", "mag_well", "righthand", "socket_righthand_pos", "rightArmModel")) {
            int slot = rig.slot(name);
            if (slot < 0) continue;
            JsonObject node = new JsonObject();
            node.addProperty("name", name);
            int parent = rig.table.parentSlots()[slot];
            node.addProperty("parent", parent < 0 ? "" : rig.table.nodeName(parent));
            node.add("modelPosition", vector(rig.palette[slot].getTranslation(new Vector3f())));
            node.add("renderPosition", vector(renderMatrix.transformPosition(
                    rig.palette[slot].getTranslation(new Vector3f()))));
            out.add(node);
        }
        return out;
    }

    private static JsonArray playerArms(GunRig rig, Matrix4fc cameraPose, Matrix4fc renderMatrix) {
        JsonArray out = new JsonArray();
        Matrix4f cameraInverse = new Matrix4f(cameraPose).invertAffine();
        for (int side = 0; side < 2; side++) {
            JsonObject arm = new JsonObject();
            arm.addProperty("side", side == 0 ? "right" : "left");
            arm.addProperty("targetSource", rig.playerArmTargetSource(side));
            arm.addProperty("explicitOverride", rig.playerArmExplicitTarget(side));
            int grip = rig.playerArmGripSlot(side);
            int motionTarget = rig.playerArmMotionTargetSlot(side);
            arm.addProperty("gripNode", grip < 0 ? "" : rig.table.nodeName(grip));
            arm.addProperty("motionTargetNode", motionTarget < 0 ? "" : rig.table.nodeName(motionTarget));
            arm.add("handTargetView", vector(rig.playerArmHandView(side)));
            Vector3f wristView = rig.playerArmWristView(side, cameraInverse, renderMatrix, new Vector3f());
            Vector3f shoulderView = new Vector3f(side == 0 ? ViewmodelRenderer.ARM_BODY_RIGHT
                    : ViewmodelRenderer.ARM_BODY_LEFT);
            Vector3f armEndView = new Vector3f(shoulderView).sub(wristView).normalize()
                    .mul(ArmViewPose.ARM_LENGTH_METRES).add(wristView);
            arm.add("wristView", vector(wristView));
            arm.add("shoulderView", vector(shoulderView));
            arm.add("armEndView", vector(armEndView));
            arm.add("wristRender", vector(cameraPose.transformPosition(wristView, new Vector3f())));
            arm.add("armEndRender", vector(cameraPose.transformPosition(armEndView, new Vector3f())));
            out.add(arm);
        }
        return out;
    }

    private static JsonObject viewmodel(GunDef.Viewmodel viewmodel) {
        JsonObject json = new JsonObject();
        json.add("base", transform(viewmodel.base()));
        json.add("hip", transform(viewmodel.hip()));
        json.add("aim", transform(viewmodel.aim()));
        json.add("sprint", transform(viewmodel.sprint()));
        return json;
    }

    private static JsonObject transform(com.wf.mineassault.pack.def.Transform transform) {
        JsonObject json = new JsonObject();
        json.add("translate", vector(transform.translate()));
        json.add("rotateDegrees", vector(transform.rotate()));
        json.add("scale", vector(transform.scale()));
        return json;
    }

    private static JsonObject basis(Matrix4fc matrix) {
        JsonObject out = new JsonObject();
        out.add("modelX", vector(matrix.transformDirection(new Vector3f(1, 0, 0)).normalize()));
        out.add("modelY", vector(matrix.transformDirection(new Vector3f(0, 1, 0)).normalize()));
        out.add("modelZ", vector(matrix.transformDirection(new Vector3f(0, 0, 1)).normalize()));
        out.add("origin", vector(matrix.getTranslation(new Vector3f())));
        return out;
    }

    private static JsonArray matrix(Matrix4fc matrix) {
        float[] values = new float[16];
        matrix.get(values);
        return floats(values);
    }

    private static JsonArray vector(Vector3fc vector) {
        return floats(new float[]{vector.x(), vector.y(), vector.z()});
    }

    private static JsonArray floats(float[] values) {
        JsonArray out = new JsonArray();
        for (float value : values) out.add(Float.isFinite(value) ? value : null);
        return out;
    }

    @Nullable
    private static GunItemInfo heldInfo(ItemStack stack) {
        return stack.getItem() instanceof com.wf.mineassault.item.GunItem gun
                ? new GunItemInfo(gun.def().id().toString()) : null;
    }

    private record GunItemInfo(String id) {
    }

    private static JsonObject event(String type) {
        JsonObject json = new JsonObject();
        json.addProperty("event", type);
        json.addProperty("utc", Instant.now().toString());
        json.addProperty("elapsedMs", (System.nanoTime() - startedNanos) / 1_000_000L);
        return json;
    }

    private static void writeLocked(JsonObject json) {
        if (writer == null) return;
        try {
            writer.write(GSON.toJson(json));
            writer.newLine();
            writer.flush();
        } catch (IOException error) {
            LOG.error("Viewmodel trace write failed; closing trace {}", logFile, error);
            BufferedWriter failed = writer;
            writer = null;
            logFile = null;
            try {
                failed.close();
            } catch (IOException closeError) {
                error.addSuppressed(closeError);
            }
        }
    }

    @Nullable
    public static Path stop(String reason) {
        synchronized (LOCK) {
            return closeLocked(reason);
        }
    }

    private static Path closeLocked(String reason) {
        if (writer == null) return null;
        Path stopped = logFile;
        JsonObject summary = event("session_end");
        summary.addProperty("reason", reason);
        summary.addProperty("sampledFrames", renderedFrames);
        writeLocked(summary);
        try {
            writer.close();
        } catch (IOException error) {
            LOG.warn("Could not close viewmodel trace {}: {}", logFile, error.toString());
        }
        writer = null;
        logFile = null;
        lastSignature = "";
        LOG.info("Viewmodel trace saved: {} ({} sampled frames)", stopped, renderedFrames);
        return stopped;
    }

    private static void registerShutdownHook() {
        if (SHUTDOWN_HOOK_REGISTERED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> stop("jvm_shutdown"),
                    "MineAssault-viewmodel-trace-shutdown"));
        }
    }

    public static void onGameShutdown(GameShuttingDownEvent event) {
        stop("game_shutdown");
    }
}
