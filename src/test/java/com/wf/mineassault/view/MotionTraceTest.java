package com.wf.mineassault.view;

import com.google.gson.*;
import com.google.gson.stream.JsonWriter;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.pack.*;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.ForearmTwist;
import com.wf.wflib.view.api.PlayerArms;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Headless runtime trace of a family motion bound onto a real target: {@code -PmotionTrace=<request.json>} from
 * {@code tools/ma.py motion-check} / {@code motion-preview}. Real {@link MotionBinding}, {@link GltfPose}; no client.
 * Request {@code view} {ads (number, or one per clip time: hip <-> ADS sweep), sprint, shoulder ({@link ShoulderSwap}; same; absent 0), pitch (camera, deg; same; absent 0), dt (same, s per frame; absent => clip time
 * step / speed), pistol, carried ({@link GunDef.Hold#HIP}; absent false), hipOffset, armsGlb, present ({@link PortPresentation} strength; absent 1, 0 off)}: per frame
 * model -> view matrix ({@link WeaponPose}, eye = {@code cheek}) and player arm joint globals ({@link ArmViewPose},
 * {@link PlayerArms} twist), view space, m. Hand the motion rig does not key => its grip (game: hand override weight 0).
 * Gap: sight alignment tilt, sway, recoil, wall pull, inertia, sprint clip / rifle elbow pivot not replayed. {@code batch: [request...]}:
 * several in one JVM.
 */
class MotionTraceTest {
    private static final String REQUEST = System.getProperty("mineassault.motionTrace", "");

    record Loaded(JsonObject json, GltfPaletteLayout layout, Map<String, GltfAnimation> clips) {
        NodeTable table() { return layout.nodeTable(); }
    }

    static Loaded load(Path glb) throws IOException {
        GltfModel model = new GltfModelReader().read(glb);
        GltfPaletteLayout layout = GltfPaletteLayout.of(model);
        Map<String, GltfAnimation> clips = new HashMap<>();
        for (AnimationModel animation : model.getAnimationModels()) {
            clips.put(animation.getName(), GltfAnimation.of(animation.getName(),
                    GltfAnimationCreator.createGltfAnimation(animation), layout.nodeTable()));
        }
        return new Loaded(json(glb), layout, clips);
    }

    static GunAction action(String key) {
        for (GunAction a : GunAction.values()) if (a.key().equals(key)) return a;
        throw new IllegalArgumentException("unknown action " + key);
    }

    static JsonObject json(Path glb) throws IOException {
        ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(glb)).order(ByteOrder.LITTLE_ENDIAN);
        int length = bytes.getInt(12);
        return JsonParser.parseString(new String(bytes.array(), 20, length, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** Mesh boxes at {@code base} off the position accessors' bounds; held round out. */
    static List<PortPresentation.Box> boxes(JsonObject model, NodeTable table, Matrix4f[] base) {
        JsonArray meshes = model.getAsJsonArray("meshes"), accessors = model.getAsJsonArray("accessors");
        List<PortPresentation.Box> out = new ArrayList<>();
        for (var entry : model.getAsJsonArray("nodes")) {
            JsonObject node = entry.getAsJsonObject();
            if (!node.has("mesh") || node.has("extras") && node.getAsJsonObject("extras").has("mineassaultRole")
                    && node.getAsJsonObject("extras").get("mineassaultRole").getAsString().equals("held_round")) {
                continue;
            }
            Vector3f min = new Vector3f(Float.MAX_VALUE), max = new Vector3f(-Float.MAX_VALUE);
            for (var primitive : meshes.get(node.get("mesh").getAsInt()).getAsJsonObject().getAsJsonArray("primitives")) {
                JsonObject accessor = accessors.get(primitive.getAsJsonObject().getAsJsonObject("attributes")
                        .get("POSITION").getAsInt()).getAsJsonObject();
                JsonArray lo = accessor.getAsJsonArray("min"), hi = accessor.getAsJsonArray("max");
                min.min(new Vector3f(lo.get(0).getAsFloat(), lo.get(1).getAsFloat(), lo.get(2).getAsFloat()));
                max.max(new Vector3f(hi.get(0).getAsFloat(), hi.get(1).getAsFloat(), hi.get(2).getAsFloat()));
            }
            out.add(new PortPresentation.Box(base[table.slotOfName(node.get("name").getAsString())], min, max));
        }
        return out;
    }

    static Matrix4f[] palette(int size) {
        Matrix4f[] result = new Matrix4f[size];
        for (int i = 0; i < size; i++) result[i] = new Matrix4f();
        return result;
    }

    @Test
    void traceBoundMotion() throws IOException {
        assumeFalse(REQUEST.isEmpty(), "set -PmotionTrace=<request.json>");
        JsonObject request = JsonParser.parseString(Files.readString(Path.of(REQUEST))).getAsJsonObject();
        if (request.has("batch")) {
            // one bad target must not hide the rest: failures reported together
            List<String> failed = new ArrayList<>();
            for (var each : request.getAsJsonArray("batch")) {
                JsonObject one = each.getAsJsonObject();
                try {
                    trace(one);
                } catch (RuntimeException e) {
                    failed.add(one.get("out").getAsString() + ": " + e);
                }
            }
            if (!failed.isEmpty()) throw new AssertionError(String.join("\n", failed));
        } else {
            trace(request);
        }
    }

    /** Bound motion + view of a request, one frame at a time. */
    static final class Run {
        final JsonArray clipTimes;
        final Matrix4f[] base, posed;
        final NodeTable table;
        @Nullable
        final View view;
        private final int[] handTarget, armHand;
        private final GltfPaletteLayout layout;
        private final GltfAnimation bound;
        /** Launcher ({@code under} request): layout, part tracks, posed palette; null none. */
        @Nullable
        private GltfPaletteLayout underLayout;
        @Nullable
        private final GltfAnimation underParts;
        private Matrix4f[] underPosed;
        private Matrix4f underFrame;
        private SemanticRig underRig;
        private final int weapon;
        private final MotionDef motion;
        private final SemanticRig rig;
        private final Vector3f hand = new Vector3f();

        @Nullable
        private static MotionDef.Held held(JsonObject motion) {
            if (!motion.has("belt")) return null;
            var h = motion.getAsJsonObject("belt").getAsJsonArray("held");
            return new MotionDef.Held(h.get(0).getAsFloat(), h.get(1).getAsFloat());
        }

        private static MotionDef.Held window(JsonObject motion, String key) {
            var w = motion.getAsJsonArray(key);
            return w == null ? null : new MotionDef.Held(w.get(0).getAsFloat(), w.get(1).getAsFloat());
        }

        Run(JsonObject request) throws IOException {
            JsonObject motionJson = request.getAsJsonObject("motion");
            JsonObject targetJson = request.getAsJsonObject("target");
            Loaded motionModel = load(Path.of(motionJson.get("glb").getAsString()));
            Loaded targetModel = load(Path.of(targetJson.get("glb").getAsString()));
            MotionRig motionRig = MotionRig.read(motionModel.json(), ModelFrames.read(motionModel.json()));
            ModelFrames targetFrames = ModelFrames.read(targetModel.json());
            MotionTargetRig targetRig = MotionTargetRig.read(targetModel.json(), targetFrames);
            SemanticRig semantic = rig = SemanticRig.read(targetModel.json(), targetFrames);
            MotionDef definition = motion = new MotionDef(Ids.parse(motionJson.get("id").getAsString()),
                    Ids.parse(motionJson.get("family").getAsString()), action(motionJson.get("action").getAsString()),
                    Ids.parse(motionJson.get("model").getAsString()), motionJson.get("clip").getAsString(),
                    motionJson.get("start").getAsFloat(), motionJson.get("end").getAsFloat(),
                    motionJson.get("speed").getAsFloat(), List.of(), null, 0, false, held(motionJson), null, null, window(motionJson, "lever"),
                    window(motionJson, "stock"),
                    motionJson.has("framed") && motionJson.get("framed").getAsBoolean());
            float metres = targetJson.get("metresPerUnit").getAsFloat();
            table = targetModel.table();
            layout = targetModel.layout();
            base = palette(layout.size());
            GltfPose.evaluate(layout, targetModel.clips().get(targetJson.get("idleClip").getAsString()),
                    targetJson.get("idleTime").getAsFloat(), base);
            MotionBinding.Under under = null;
            JsonObject underJson = request.getAsJsonObject("under");
            if (underJson != null) {
                Loaded underModel = load(Path.of(underJson.get("glb").getAsString()));
                SemanticRig rig = underRig = SemanticRig.read(underModel.json(), ModelFrames.read(underModel.json()));
                underLayout = underModel.layout();
                Matrix4f[] rest = palette(underLayout.size());
                GltfPose.evaluate(underLayout, null, 0, rest);
                Matrix4f socket = SemanticMount.socket(semantic, underJson.get("socket").getAsString());
                underFrame = SemanticMount.attach(socket, rig.require(RigRole.MOUNT).referenceTransform(), metres,
                        underJson.get("metresPerUnit").getAsFloat(), new Matrix4f(), new Matrix4f());
                under = new MotionBinding.Under(underFrame, rig, underLayout.nodeTable(), rest);
                underPosed = palette(underLayout.size());
            }
            MotionBinding.Bound binding = MotionBinding.bind(definition, motionRig, motionModel.layout(),
                    motionModel.clips().get(definition.clip()), targetRig, semantic, table, base, metres, under);
            bound = binding.animation();
            underParts = binding.underParts();
            JsonObject viewJson = request.getAsJsonObject("view");
            view = viewJson == null ? null : new View(viewJson, semantic, table, base, metres, binding,
                    definition.speed(), semantic.gate() == null ? null : definition.action(), definition.start());
            handTarget = new int[]{table.slotOfName(targetRig.get(MotionChannel.HAND_RIGHT).gltfNodeName()),
                    table.slotOfName(targetRig.get(MotionChannel.HAND_LEFT).gltfNodeName())};
            armHand = handTarget.clone();
            weapon = table.slotOfName(targetRig.get(MotionChannel.WEAPON).gltfNodeName());
            MotionChannel[] handChannels = {MotionChannel.HAND_RIGHT, MotionChannel.HAND_LEFT};
            RigRole[] grips = {RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT};
            for (int side = 0; side < 2; side++) {
                if (!motionRig.channels().containsKey(handChannels[side]) && semantic.get(grips[side]) != null) {
                    armHand[side] = table.slotOfName(semantic.get(grips[side]).gltfNodeName());
                }
                if (view != null) view.keyed[side] = motionRig.channels().containsKey(handChannels[side]);
            }
            if (view != null && view.strength > 0) {
                JsonArray times = request.getAsJsonArray("clipTimes");
                boolean reversed = times.size() > 1 && times.get(0).getAsFloat() > times.get(times.size() - 1).getAsFloat();
                view.present(layout, bound, semantic, table, base, metres, definition, armHand,
                        boxes(targetModel.json(), table, base), reversed);
            }
            if (view != null && underLayout != null) {
                Matrix4f[] rest = palette(underLayout.size());
                GltfPose.evaluate(underLayout, null, 0, rest);
                view.under = new View.Under(underPosed, rest, underFrame,
                        request.getAsJsonObject("under").get("metresPerUnit").getAsFloat(), underSlot(RigRole.HELD_ROUND),
                        underSlot(RigRole.CHAMBER), Math.max(underSlot(RigRole.PUMP_GRAB), underSlot(RigRole.CHAMBER_GRAB)));
            }
            posed = palette(layout.size());
            clipTimes = request.getAsJsonArray("clipTimes");
        }

        private int underSlot(RigRole role) {
            return underRig.has(role) ? underRig.require(role).nodeSlot() : -1;
        }

        /** Arm state of {@code before} kept, as {@link ViewmodelRenderer} keeps it across guns. */
        Run after(Run before) {
            System.arraycopy(before.view.twistState, 0, view.twistState, 0, 2);
            System.arraycopy(before.view.bend, 0, view.bend, 0, 2);
            return this;
        }

        /** {@code GunPoser.foldStock} on the palette. */
        private void foldStock(float folded) {
            for (SemanticRig.Stow stow : rig.stows()) {
                float share = stow.share(folded);
                if (share <= 0) continue;
                int slot = table.slotOfName(stow.node());
                Matrix4f was = new Matrix4f(posed[slot]).invertAffine();
                Matrix4f by = new Matrix4f(posed[slot]).translate(new Vector3f(stow.move()).mul(share))
                        .rotate((float) Math.toRadians(stow.turn() * share), stow.axis()).mul(was);
                for (int i = 0; i < posed.length; i++) {
                    int up = i;
                    while (up >= 0 && up != slot) up = table.parentSlots()[up];
                    if (up == slot) posed[i].mulLocal(by);
                }
            }
        }

        JsonObject frame(float t, boolean nodes) {
            GltfPose.evaluate(layout, bound, t, posed);
            foldStock(motion.folded(t));
            JsonObject frame = new JsonObject();
            frame.addProperty("clipTime", t);
            if (nodes) {
                JsonArray out = new JsonArray();
                for (Matrix4f node : posed) out.add(matrix(node));
                frame.add("nodes", out);
                JsonArray hands = new JsonArray();
                for (int side = 0; side < 2; side++) {
                    hands.add(vector(posed[handTarget[side]].getTranslation(hand)));
                }
                frame.add("hands", hands);
                if (underLayout != null) {
                    GltfPose.evaluate(underLayout, underParts, t, underPosed);
                    Matrix4f carried = new Matrix4f(posed[weapon]).mul(base[weapon].invertAffine(new Matrix4f()));
                    JsonArray parts = new JsonArray();
                    for (Matrix4f node : underPosed) parts.add(matrix(new Matrix4f(carried).mul(underFrame).mul(node)));
                    frame.add("under", parts);
                }
            }
            if (view != null) view.frame(t, posed, armHand, frame);
            return frame;
        }
    }

    private static void trace(JsonObject request) throws IOException {
        Run run = new Run(request);
        Gson gson = new Gson();
        // streamed: whole-trace tree / string = heap OOM at long clips x fine rates; .part => no torn trace on failure
        Path target = Path.of(request.get("out").getAsString());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        try (JsonWriter out = gson.newJsonWriter(Files.newBufferedWriter(part))) {
            out.beginObject();
            JsonArray names = new JsonArray();
            for (int slot = 0; slot < run.table.nodeCount(); slot++) names.add(run.table.nodeName(slot));
            gson.toJson(names, out.name("nodeNames"));
            JsonArray baseOut = new JsonArray();
            for (Matrix4f node : run.base) baseOut.add(matrix(node));
            gson.toJson(baseOut, out.name("base"));
            if (run.underLayout != null) {
                JsonArray under = new JsonArray();
                for (int slot = 0; slot < run.underLayout.size(); slot++) under.add(run.underLayout.nodeTable().nodeName(slot));
                gson.toJson(under, out.name("underNames"));
            }
            out.name("frames").beginArray();
            for (var time : run.clipTimes) gson.toJson(run.frame(time.getAsFloat(), true), out);
            out.endArray().endObject();
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Viewmodel placement + arm solve of {@link ViewmodelRenderer} at rest (no sway / recoil / pull / inertia). */
    static final class View {
        private static final String[] SIDES = {"right", "left"};
        private final Matrix4f x = new Matrix4f();
        private final Matrix4f pAds = new Matrix4f();
        private final Vector3f buttAds = new Vector3f();
        private final Vector3f pocket = new Vector3f();
        /** {@link ShoulderSwap#plane} at hip: through the breech. */
        private final Matrix4f plane = new Matrix4f();
        @Nullable
        private final Vector3f gripAds;
        private final boolean anchoredButt;
        private final float[] ads;
        private final float[] sprint;
        private final float[] shoulderW;
        /** Camera pitch, deg ({@link ArmGoals#bodyShoulder}); body shoulder from {@link #BODY}. */
        private final float[] pitch;
        private final int weapon;
        private final Matrix4f[] restInverse;
        private final boolean[] free;
        private final int[] parts;
        private final Matrix4f[] mirrored;
        /** Motion keys the hand channel: {@link ShoulderSwap#onParts} weight. */
        boolean[] keyed = new boolean[2];
        private final ShoulderSwap.Carry[] carry = {new ShoulderSwap.Carry(), new ShoulderSwap.Carry()};
        private boolean swapped;
        /** Hand within this of a part (right-shoulder pose) => held: {@code partGap}. */
        private static final float HOLDING_M = ShoulderSwap.NEAR;
        private final float[] frameDt;
        private final boolean pistol;
        private int index;
        final PlayerArms.Lengths lengths;
        private final MotionBinding.Bound binding;
        /** Clip s per game s: twist rates run on game time, forward also for reversed defs. */
        private final float speed;
        private final ForearmTwist[] twistState = {new ForearmTwist(), new ForearmTwist()};
        private final ArmViewPose.Bend[] bend = {new ArmViewPose.Bend(), new ArmViewPose.Bend()};
        final float minReach;
        /** ELBOW_RIGHT / ELBOW_LEFT at the idle pose, model units; null none. */
        private final Vector3f[] hint = new Vector3f[2];
        private float last = Float.NaN;
        /** {@link PortPresentation} as {@link ViewmodelRenderer} drives it; plan null => none. */
        final float strength;
        @Nullable
        private PortPresentation.Plan plan;
        private final PortPresentation.Follow follow = new PortPresentation.Follow();
        /** {@link HandFrame#armTurn}. */
        private final Quaternionf armTurn = new Quaternionf();
        private final PortPresentation.Offset target = new PortPresentation.Offset(),
                drawnOffset = new PortPresentation.Offset();
        private float clock, end;
        private boolean reversed;
        private int seat = -1;
        /** Gated tube load action ({@link GunRig#freeRoll}); null none. */
        @Nullable
        private final GunAction gatedLoad;
        private final float start;

        View(JsonObject json, SemanticRig semantic, NodeTable table, Matrix4f[] base, float metres,
             MotionBinding.Bound binding, float speed, @Nullable GunAction gatedLoad, float start) throws IOException {
            this.binding = binding;
            strength = json.has("present") ? json.get("present").getAsFloat() : 1;
            this.gatedLoad = gatedLoad;
            this.start = start;
            this.speed = speed;
            Vector3f cheek = point(semantic, table, base, RigRole.CHEEK);
            plane.translation(point(semantic, table, base, RigRole.BREECH));
            Vector3f butt = semantic.get(RigRole.BUTT) != null ? point(semantic, table, base, RigRole.BUTT)
                    : point(semantic, table, base, RigRole.GRIP_RIGHT);
            WeaponPose.ads(new Matrix4f().translation(cheek.negate(new Vector3f())), metres, butt, pAds, buttAds);
            pistol = json.get("pistol").getAsBoolean();
            minReach = pistol ? ViewmodelRenderer.PISTOL_REACH : 0;
            JsonArray offset = json.getAsJsonArray("hipOffset");
            Vector3f hip = new Vector3f();
            WeaponPose.clampOffset(new Vector3f(offset.get(0).getAsFloat(), offset.get(1).getAsFloat(),
                    offset.get(2).getAsFloat()), hip);
            boolean carried = json.has("carried") && json.get("carried").getAsBoolean();
            pocket.set(carried ? WeaponPose.HIP : pistol ? WeaponPose.PISTOL : WeaponPose.STAND).add(hip);
            gripAds = pistol || carried ? pAds.transformPosition(point(semantic, table, base, RigRole.GRIP_RIGHT)) : null;
            anchoredButt = semantic.get(RigRole.BUTT) != null;
            RigRole[] hints = {RigRole.ELBOW_RIGHT, RigRole.ELBOW_LEFT};
            for (int side = 0; side < 2; side++) {
                if (semantic.get(hints[side]) != null) hint[side] = point(semantic, table, base, hints[side]);
            }
            ads = series(json.get("ads"));
            sprint = json.has("sprint") ? series(json.get("sprint")) : new float[]{0};
            shoulderW = json.has("shoulder") ? series(json.get("shoulder")) : new float[]{0};
            pitch = json.has("pitch") ? series(json.get("pitch")) : new float[]{0};
            weapon = table.slotOfName(semantic.require(RigRole.ROOT).gltfNodeName());
            restInverse = GunPoser.restInverses(base, table.parentSlots());
            free = GunPoser.free(table.parentSlots(), slot(semantic, table, MotionChannel.BARREL),
                    slot(semantic, table, MotionChannel.MAGAZINE),
                    slot(semantic, table, MotionChannel.MAGAZINE_DROP), slot(semantic, table, MotionChannel.ROUND));
            parts = ShoulderSwap.parts(semantic, table::slotOfName);
            mirrored = palette(base.length);
            frameDt = json.has("dt") ? series(json.get("dt")) : null;
            Loaded arms = load(Path.of(json.get("armsGlb").getAsString()));
            NodeTable armTable = arms.table();
            lengths = new PlayerArms.Lengths(armTable.restTranslation(armTable.slotOfName("arm_right_lower"), 1),
                    armTable.restTranslation(armTable.slotOfName("arm_right_fist"), 1));
        }

        void present(GltfPaletteLayout layout, GltfAnimation bound, SemanticRig semantic, NodeTable table, Matrix4f[] base,
                     float metres, MotionDef definition, int[] wrists, List<PortPresentation.Box> body,
                     boolean reversed) {
            java.util.function.ToIntFunction<RigRole> slot = role -> semantic.get(role) == null ? -1
                    : table.slotOfName(semantic.get(role).gltfNodeName());
            seat = slot.applyAsInt(RigRole.CHAMBER_SEAT);
            if (seat < 0 || definition.framed() || !PortPresentation.presents(definition.action())) return;
            ChamberRig chamber = new ChamberRig(base, seat, weapon, slot.applyAsInt(RigRole.MUZZLE),
                    slot.applyAsInt(RigRole.BREECH), slot.applyAsInt(RigRole.EJECT), slot.applyAsInt(RigRole.MAG_SOCKET),
                    metres, slot.applyAsInt(RigRole.BOLT), slot.applyAsInt(RigRole.SLIDE),
                    slot.applyAsInt(RigRole.CHARGING_HANDLE));
            this.reversed = reversed;
            end = definition.end();
            Matrix4f[] sampled = palette(base.length);
            plan = PortPresentation.Plan.of(chamber, base, slot.applyAsInt(RigRole.MUZZLE),
                    slot.applyAsInt(RigRole.BREECH), slot.applyAsInt(RigRole.EJECT), metres,
                    slot.applyAsInt(RigRole.SLIDE) >= 0, body,
                    Math.round((definition.end() - definition.start()) / definition.speed() / PortPresentation.STEP) + 1,
                    PortPresentation.whileOpen(definition.action(), semantic.get(RigRole.MAG_SOCKET) == null), i -> {
                        float e = i * PortPresentation.STEP * definition.speed();
                        float t = reversed ? Math.max(definition.end() - e, definition.start())
                                : Math.min(definition.start() + e, definition.end());
                        GltfPose.evaluate(layout, bound, t, sampled);
                        return new PortPresentation.Posed(sampled, hands(sampled, wrists, t));
                    });
        }

        private PortPresentation.Hand[] hands(Matrix4f[] posed, int[] wrists, float time) {
            PortPresentation.Hand[] out = new PortPresentation.Hand[2];
            for (int side = 0; side < 2; side++) {
                MotionBinding.PoleTrack track = side == 0 ? binding.rightPole() : binding.leftPole();
                out[side] = new PortPresentation.Hand(posed[wrists[side]].getTranslation(new Vector3f()),
                        posed[wrists[side]].getUnnormalizedRotation(new Quaternionf()).normalize(),
                        track != null ? track.sample(time, new Vector3f()) : hint[side],
                        track == null && hint[side] != null);
            }
            return out;
        }

        /**
         * This frame's offset on the drawn gun {@code x} ({@code side}: {@link PortPresentation.Offset#rotation});
         * {@code hold} the ADS / sprint fade.
         */
        /** Launcher fitted ({@code under} request): posed palette, rest, frame, slots {held round, chamber, grab} or -1. */
        record Under(Matrix4f[] posed, Matrix4f[] rest, Matrix4f frame, float unit, int held, int chamber, int grab) { }

        @Nullable
        Under under;
        private final ShoulderSwap.UnderParts underParts = new ShoulderSwap.UnderParts();

        private void mirrorUnder(Matrix4f[] posed, float plane, JsonObject out) {
            Matrix4f before = new Matrix4f(posed[weapon]).mul(restInverse[weapon]).mul(under.frame);
            Matrix4f after = new Matrix4f(mirrored[weapon]).mul(restInverse[weapon]).mul(under.frame);
            underParts.count = 0;
            if (under.grab >= 0) {
                underParts.add(before, under.posed[under.grab], after, under.posed[under.grab], 0);
            }
            Matrix4f round = under.posed[under.held], right = new Matrix4f(round);
            if (Math.abs(round.determinant3x3()) > 1e-9F) {
                Matrix4f barrel = under.chamber < 0 ? new Matrix4f() : new Matrix4f(under.posed[under.chamber])
                        .mul(new Matrix4f(under.rest[under.chamber]).invertAffine());
                ShoulderSwap.mirrorRound(round, under.rest[under.held], barrel, under.frame, plane, under.unit);
                underParts.add(before, right, after, round, ShoulderSwap.UnderParts.ROUND_REACH);
            }
            JsonArray nodes = new JsonArray();
            for (Matrix4f node : under.posed) nodes.add(matrix(new Matrix4f(after).mul(node)));
            out.add("under", nodes);
        }

        private void presented(float time, float dt, Matrix4f[] posed, float hold, float shoulderSide, boolean mirror) {
            armTurn.identity();
            drawnOffset.zero();
            if (plan == null) return;
            float elapsed = (reversed ? end - time : time - start) / speed;
            float w = plan.timeline().weight(elapsed + PortPresentation.Follow.TRAIL);
            target.zero();
            if (w > 0) {
                Matrix4f hip = new Matrix4f();
                new WeaponPose().pose(pAds, buttAds, gripAds, WeaponPose.RUN_PIVOT, pocket, 0, 0, 0, 0, new Vector3f(),
                        new Quaternionf(), new Quaternionf(), anchoredButt, hip);
                Vector3f[] shoulders = new Vector3f[2];
                for (int side = 0; side < 2; side++) {
                    shoulders[side] = pistol ? ArmViewPose.shoulder(side == 1, new Vector3f())
                            : ArmViewPose.stance(side == 1, 0, new Vector3f());
                }
                float tanY = (float) Math.tan(Math.toRadians(35));
                plan.solve(hip, new PortPresentation.Stance(shoulders, minReach, null, tanY * 16 / 9, tanY), target)
                        .mul(w * strength);
            }
            clock += dt;
            drawnOffset.set(follow.step(plan, 0, clock, target, false)).mul(hold);
            if (!drawnOffset.none()) {
                drawnOffset.apply(x, posed[seat].getTranslation(new Vector3f()), shoulderSide);
                drawnOffset.rotation(mirror ? -shoulderSide : shoulderSide, armTurn);
            }
        }

        /**
         * Max over {@link ShoulderSwap#parts} within {@link #HOLDING_M} of the hand (right-shoulder pose) of the hand ->
         * part distance change, left (drawn part) vs right, m.
         */
        private float partGap(Matrix4f[] posed, int hand, Matrix4f right, Matrix4f drawn, Vector3f wrist) {
            Vector3f h = right.transformPosition(posed[hand].getTranslation(new Vector3f()));
            Vector3f n = new Vector3f();
            float worst = 0;
            for (int i : parts) {
                float before = right.transformPosition(posed[i].getTranslation(n)).distance(h);
                if (before > HOLDING_M) continue;
                float after = drawn.transformPosition(mirrored[i].getTranslation(n)).distance(wrist);
                worst = Math.max(worst, Math.abs(after - before));
            }
            return worst;
        }

        /** s since the previous frame, as {@link #frame}'s arm dt. */
        private float frameStep(float time) {
            float stepDt = frameDt == null ? Float.NaN : frameDt[Math.min(index - 1, frameDt.length - 1)];
            return Float.isNaN(last) ? 0 : Float.isNaN(stepDt) ? Math.abs(time - last) / speed : stepDt;
        }

        /**
         * Drawn first-person body shoulders vs camera pitch, camera space (x right, y up, +z behind): {@code rifle} /
         * {@code pistol} -> pitch [], right [], left []. Measured live, STAND hip (mc-harness {@code ma_fp_pitch.mjs}).
         * Gap: KNEEL / launcher sets not measured (rifle used).
         */
        private static final JsonObject BODY = JsonParser.parseString(readResource("/fp_body_shoulders.json"))
                .getAsJsonObject();

        private static String readResource(String name) {
            try (var in = MotionTraceTest.class.getResourceAsStream(name)) {
                return new String(java.util.Objects.requireNonNull(in, name).readAllBytes());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        /** {@link #BODY} shoulder of {@code left} at {@code pitchDeg}, linear between samples. */
        private Vector3f bodyShoulder(boolean left, float pitchDeg) {
            JsonObject set = BODY.getAsJsonObject(pistol ? "pistol" : "rifle");
            JsonArray ps = set.getAsJsonArray("pitch"), vs = set.getAsJsonArray(left ? "left" : "right");
            int i = 0;
            while (i < ps.size() - 2 && ps.get(i + 1).getAsFloat() < pitchDeg) i++;
            float a = ps.get(i).getAsFloat(), b = ps.get(i + 1).getAsFloat();
            float t = Math.clamp((pitchDeg - a) / (b - a), 0, 1);
            JsonArray u = vs.get(i).getAsJsonArray(), v = vs.get(i + 1).getAsJsonArray();
            return new Vector3f(u.get(0).getAsFloat(), u.get(1).getAsFloat(), u.get(2).getAsFloat())
                    .lerp(new Vector3f(v.get(0).getAsFloat(), v.get(1).getAsFloat(), v.get(2).getAsFloat()), t);
        }

        private static float[] series(JsonElement json) {
            if (!json.isJsonArray()) return new float[]{json.getAsFloat()};
            float[] out = new float[json.getAsJsonArray().size()];
            for (int i = 0; i < out.length; i++) out[i] = json.getAsJsonArray().get(i).getAsFloat();
            return out;
        }

        private static int slot(SemanticRig semantic, NodeTable table, MotionChannel c) {
            return semantic.get(c.part()) == null ? -1 : table.slotOfName(semantic.get(c.part()).gltfNodeName());
        }

        private static Vector3f point(SemanticRig semantic, NodeTable table, Matrix4f[] base, RigRole role) {
            return base[table.slotOfName(semantic.require(role).gltfNodeName())].getTranslation(new Vector3f());
        }

        void frame(float time, Matrix4f[] posed, int[] handTarget, JsonObject out) {
            float adsNow = ads[Math.min(index, ads.length - 1)];
            new WeaponPose().pose(pAds, buttAds, gripAds, WeaponPose.RUN_PIVOT, pocket,
                    adsNow, sprint[Math.min(index, sprint.length - 1)], 0, 0,
                    new Vector3f(), new Quaternionf(),
                    new Quaternionf(), anchoredButt, x);
            float w = shoulderW[Math.min(index, shoulderW.length - 1)];
            index++;
            boolean mirror = w > ShoulderSwap.ARMS;
            if (w > 0) ShoulderSwap.pose(x, new Matrix4f(x).mul(plane), w);
            if (mirror) {
                for (int i = 0; i < posed.length; i++) mirrored[i].set(posed[i]);
                GunPoser.mirrorBody(mirrored, weapon, restInverse, free, -1, new Vector3f(), 0, new Matrix4f(),
                        new Matrix4f(), new Vector3f(), 0, plane.m30());
                if (under != null) mirrorUnder(posed, plane.m30(), out);
            }
            presented(time, frameStep(time), mirror ? mirrored : posed,
                    (1 - adsNow) * (1 - sprint[Math.min(index - 1, sprint.length - 1)]), 1 - 2 * w, mirror);
            Matrix4f armGun = mirror ? ShoulderSwap.mirror(new Matrix4f(x), plane) : x;
            out.add("view", matrix(x));
            out.addProperty("shoulder", w);
            out.addProperty("pitch", pitch[Math.min(index - 1, pitch.length - 1)]);
            if (mirror != swapped) {
                swapped = mirror;
                carry[0].reset();
                carry[1].reset();
                ForearmTwist.swapMirrored(twistState[0], twistState[1]);
                ArmViewPose.Bend.swapMirrored(bend[0], bend[1]);
            }
            Quaternionf unturn = armTurn.conjugate(new Quaternionf());
            Quaternionf drawn = armGun.getUnnormalizedRotation(new Quaternionf()).normalize().premul(unturn);
            JsonObject arms = new JsonObject();
            for (int side = 0; side < 2; side++) {
                int arm = mirror ? 1 - side : side;
                Vector3f wrist = armGun.transformPosition(posed[handTarget[side]].getTranslation(new Vector3f()));
                Quaternionf hand = new Quaternionf(drawn).mul(
                        posed[handTarget[side]].getUnnormalizedRotation(new Quaternionf()).normalize());
                MotionBinding.PoleTrack track = side == 0 ? binding.rightPole() : binding.leftPole();
                Vector3f shoulder = pistol ? ArmViewPose.shoulder(side == 1, new Vector3f())
                        : ArmViewPose.stance(side == 1, adsNow, new Vector3f());
                boolean hinted = track == null && hint[side] != null;
                Vector3f pole = track != null
                        ? unturn.transform(armGun.transformDirection(track.sample(time, new Vector3f())))
                        : hinted ? armGun.transformPosition(hint[side], new Vector3f()).sub(shoulder)
                        : new Vector3f(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE);
                if (mirror) {
                    Vector3f right = new Vector3f(wrist);
                    ShoulderSwap.arm(wrist, shoulder, pole, hand);
                    ShoulderSwap.onParts(wrist, right, keyed[side] ? 1 : 0, armGun, x, posed, mirrored, parts,
                            underParts, carry[side], frameStep(time));
                }
                Matrix4f upper = new Matrix4f(), lower = new Matrix4f();
                Vector3f elbowOut = new Vector3f();
                float dt = frameStep(time);
                float raw = ArmViewPose.solve(wrist, hand, shoulder, pole, hinted, lengths, minReach,
                        ArmViewPose.MAX_REACH, bend[arm], dt, upper, lower, elbowOut);
                float pitchNow = pitch[Math.min(index - 1, pitch.length - 1)];
                float body = ArmGoals.bodyShoulder(pitchNow);
                Vector3f bodyAt = null;
                if (body > 0) {
                    bodyAt = bodyShoulder(arm == 1, pitchNow);
                    ArmViewPose.reroot(new Vector3f(bodyAt).sub(shoulder).mul(body).add(shoulder), lengths, shoulder,
                            upper, lower);
                }
                twistState[arm].update(raw * (1 - GunRig.freeRoll(gatedLoad, (time - start) / speed))
                                * (1 - drawnOffset.freeTwist()),
                        ArmViewPose.swing(hand, lower), ArmLimits.DEFAULT.twist(), dt);
                Vector3f handAxis = hand.transform(new Vector3f(0, 1, 0));
                Vector3f forearmAxis = lower.transformDirection(new Vector3f(0, 1, 0)).normalize();
                JsonObject diag = new JsonObject();
                diag.addProperty("raw", Math.toDegrees(raw));
                diag.addProperty("swing", Math.toDegrees(handAxis.angle(forearmAxis)));
                diag.addProperty("roll", Math.toDegrees(twistState[arm].roll()));
                diag.addProperty("base", Math.toDegrees(twistState[arm].base()));
                diag.add("pole", vector(new Vector3f(pole)));
                diag.addProperty("hinted", hinted);
                diag.add("elbow", vector(elbowOut));
                diag.add("wrist", vector(wrist));
                diag.add("shoulder", vector(shoulder));
                if (bodyAt != null) diag.add("body", vector(bodyAt));
                if (mirror) diag.addProperty("partGap", partGap(posed, handTarget[side], armGun, x, wrist));
                JsonArray handOut = new JsonArray();
                for (float c : new float[]{hand.x, hand.y, hand.z, hand.w}) handOut.add(c);
                diag.add("hand", handOut);
                arms.add(SIDES[arm] + "Twist", diag);
                JsonObject joints = new JsonObject();
                String name = "arm_" + SIDES[arm] + "_";
                Matrix4f upperOut = new Matrix4f(), lowerOut = new Matrix4f(), fist = new Matrix4f();
                Matrix4f[] twists = new Matrix4f[PlayerArms.TWISTS - 1];
                for (int k = 0; k < twists.length; k++) twists[k] = new Matrix4f();
                PlayerArms.joints(upper, lower, twistState[arm].roll(), twistState[arm].base(), lengths.forearm(),
                        upperOut, lowerOut, twists, fist);
                joints.add(name + "upper", matrix(upperOut));
                joints.add(name + "lower", matrix(lowerOut));
                for (int k = 1; k < PlayerArms.TWISTS; k++) joints.add(name + "twist" + k, matrix(twists[k - 1]));
                joints.add(name + "fist", matrix(fist));
                arms.add(SIDES[arm], joints);
            }
            last = time;
            out.add("arms", arms);
        }
    }

    private static JsonArray matrix(Matrix4f m) {
        float[] values = m.get(new float[16]);
        JsonArray result = new JsonArray();
        for (float value : values) result.add(value);
        return result;
    }

    private static JsonArray vector(Vector3f v) {
        JsonArray result = new JsonArray();
        result.add(v.x);
        result.add(v.y);
        result.add(v.z);
        return result;
    }
}
