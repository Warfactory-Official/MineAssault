package com.wf.mineassault.client.view;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.anim.MotionBinding;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code ma_motions_ugl:slide} bound onto the default M4A1 with the M203 on its grip socket: hands on the M203 grips in
 * the armed idle, on the host's at the start of {@code switchIn}; the barrel slides open and carries the incoming round;
 * unload pulls it out; the leaf sight flips between its stowed and raised poses.
 */
class UnderbarrelMotionTest {
    private static final Path PACKS = Path.of(System.getProperty("mineassault.contentPacks", "content/packs"));
    private static final Path MOTIONS = PACKS.resolve("ma_motions_ugl");
    private static final float HOST_METRES = GunDef.MODEL_METRES_PER_UNIT * 1.1134917866693241F;
    private static final float M203_METRES = GunDef.MODEL_METRES_PER_UNIT * 10.666666666666666F;

    private record Target(MotionTraceTest.Loaded host, MotionTargetRig targets, SemanticRig semantic, Matrix4f[] base,
                          MotionTraceTest.Loaded m203, SemanticRig m203Rig, Matrix4f[] m203Rest, Matrix4f frame) {
        MotionBinding.Under under() {
            return new MotionBinding.Under(frame, m203Rig, m203.table(), m203Rest);
        }

        /** {@code role} of the M203 at rest, host weapon-local metres. */
        Vector3f m203(RigRole role) {
            int weapon = host.table().slotOfName(targets.get(MotionChannel.WEAPON).gltfNodeName());
            return new Matrix4f(base[weapon]).invertAffine().mul(frame).mul(m203Rest[m203Rig.require(role).nodeSlot()])
                    .getTranslation(new Vector3f()).mul(HOST_METRES);
        }

        Vector3f host(RigRole role) {
            int weapon = host.table().slotOfName(targets.get(MotionChannel.WEAPON).gltfNodeName());
            return new Matrix4f(base[weapon]).invertAffine().mul(base[semantic.require(role).nodeSlot()])
                    .getTranslation(new Vector3f()).mul(HOST_METRES);
        }
    }

    private static Target target() throws IOException {
        MotionTraceTest.Loaded host = MotionTraceTest.load(PACKS.resolve("ma_defaults_rifles/assets/ma_rifles/models/m4a1.glb"));
        ModelFrames frames = ModelFrames.read(host.json());
        SemanticRig semantic = SemanticRig.read(host.json(), frames);
        Matrix4f[] base = rest(host);
        MotionTraceTest.Loaded m203 = MotionTraceTest.load(PACKS.resolve("ma_attachments/assets/ma_attachments/models/m203.glb"));
        SemanticRig m203Rig = SemanticRig.read(m203.json(), ModelFrames.read(m203.json()));
        Matrix4f frame = SemanticMount.attach(SemanticMount.socket(semantic, "grip"),
                m203Rig.require(RigRole.MOUNT).referenceTransform(), HOST_METRES, M203_METRES, new Matrix4f(),
                new Matrix4f());
        return new Target(host, MotionTargetRig.read(host.json(), frames), semantic, base, m203, m203Rig, rest(m203),
                frame);
    }

    private static Matrix4f[] rest(MotionTraceTest.Loaded model) {
        NodeTable table = model.table();
        float[] state = table.newScratch();
        table.resetToRest(state);
        Matrix4f[] palette = MotionTraceTest.palette(model.layout().size());
        GltfPose.evaluate(model.layout(), state, palette, com.wf.gemrender.gltf.morph.GltfMorphLayout.NONE, null,
                new GltfPose.Scratch());
        return palette;
    }

    private static MotionBinding.Bound bind(Target t, String stem) throws IOException {
        MotionTraceTest.Loaded motion = MotionTraceTest.load(MOTIONS.resolve("assets/ma_motions_ugl/models/motions/slide/"
                + stem + ".glb"));
        JsonObject json = JsonParser.parseString(Files.readString(MOTIONS.resolve(
                "mineassault/ma_motions_ugl/motions/slide/" + stem + ".json"))).getAsJsonObject();
        MotionDef def = new MotionDef(ResourceLocation.parse("ma_motions_ugl:slide/" + stem),
                ResourceLocation.parse("ma_motions_ugl:slide"), GunAction.IDLE,
                ResourceLocation.parse(json.get("model").getAsString()), json.get("clip").getAsString(),
                json.get("start").getAsFloat(), json.get("end").getAsFloat(), json.get("speed").getAsFloat());
        MotionRig rig = MotionRig.read(motion.json(), ModelFrames.read(motion.json()));
        return MotionBinding.bind(def, rig, motion.layout(), motion.clips().get(def.clip()), t.targets, t.semantic,
                t.host.table(), t.base, HOST_METRES, t.under());
    }

    /** Hand {@code channel} goal at {@code time}, host weapon-local metres. */
    private static Vector3f hand(Target t, GltfAnimation clip, float time, MotionChannel channel) {
        Matrix4f[] palette = MotionTraceTest.palette(t.host.layout().size());
        float[] state = t.host.table().newScratch();
        t.host.table().resetToRest(state);
        for (var driver : clip.drivers()) driver.apply(time, state);
        GltfPose.evaluate(t.host.layout(), state, palette, com.wf.gemrender.gltf.morph.GltfMorphLayout.NONE, null,
                new GltfPose.Scratch());
        int weapon = t.host.table().slotOfName(t.targets.get(MotionChannel.WEAPON).gltfNodeName());
        int hand = t.host.table().slotOfName(t.targets.get(channel).gltfNodeName());
        return new Matrix4f(palette[weapon]).invertAffine().mul(palette[hand]).getTranslation(new Vector3f())
                .mul(HOST_METRES);
    }

    /** Underbarrel part {@code role} node at {@code time}: local translation, its units; scale x. */
    private static float[] part(Target t, GltfAnimation parts, float time, RigRole role) {
        float[] state = t.m203.table().newScratch();
        t.m203.table().resetToRest(state);
        for (var driver : parts.drivers()) driver.apply(time, state);
        int at = t.m203Rig.require(role).nodeSlot() * NodeTable.TRS_STRIDE;
        return new float[]{state[at + NodeTable.TRANSLATION], state[at + NodeTable.TRANSLATION + 1],
                state[at + NodeTable.TRANSLATION + 2], state[at + NodeTable.SCALE]};
    }

    /** SIGHT_FOLD local rotation at {@code time} vs {@code expected}, radians. */
    private static float foldError(Target t, GltfAnimation parts, float time, Quaternionf expected) {
        float[] state = t.m203.table().newScratch();
        t.m203.table().resetToRest(state);
        for (var driver : parts.drivers()) driver.apply(time, state);
        int at = t.m203Rig.require(RigRole.SIGHT_FOLD).nodeSlot() * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
        Quaternionf q = new Quaternionf(state[at], state[at + 1], state[at + 2], state[at + 3]);
        return q.difference(expected, new Quaternionf()).angle();
    }

    private static void near(Vector3f actual, Vector3f expected, float metres) {
        assertTrue(actual.distance(expected) < metres, actual + " vs " + expected);
    }

    @Test
    void armedIdleHoldsTheLauncherGrips() throws IOException {
        Target t = target();
        GltfAnimation idle = bind(t, "idle").animation();
        near(hand(t, idle, 0, MotionChannel.HAND_RIGHT), t.m203(RigRole.GRIP_RIGHT), 0.003F);
        near(hand(t, idle, 0, MotionChannel.HAND_LEFT), t.m203(RigRole.GRIP_LEFT), 0.003F);
    }

    @Test
    void switchInMovesFromTheHostGrips() throws IOException {
        Target t = target();
        MotionBinding.Bound in = bind(t, "switch_in");
        near(hand(t, in.animation(), 0, MotionChannel.HAND_RIGHT), t.host(RigRole.GRIP_RIGHT), 0.003F);
        near(hand(t, in.animation(), 0, MotionChannel.HAND_LEFT), t.host(RigRole.GRIP_LEFT), 0.01F);
        float end = in.animation().duration();
        near(hand(t, in.animation(), end, MotionChannel.HAND_RIGHT), t.m203(RigRole.GRIP_RIGHT), 0.01F);
        near(hand(t, in.animation(), end, MotionChannel.HAND_LEFT), t.m203(RigRole.GRIP_LEFT), 0.01F);
    }

    @Test
    void switchOutEndsOnTheHostGrips() throws IOException {
        Target t = target();
        GltfAnimation out = bind(t, "switch_out").animation();
        near(hand(t, out, 0, MotionChannel.HAND_RIGHT), t.m203(RigRole.GRIP_RIGHT), 0.003F);
        near(hand(t, out, out.duration(), MotionChannel.HAND_RIGHT), t.host(RigRole.GRIP_RIGHT), 0.01F);
        near(hand(t, out, out.duration(), MotionChannel.HAND_LEFT), t.host(RigRole.GRIP_LEFT), 0.01F);
    }

    @Test
    void switchesFlipTheLeafFromAndToStowed() throws IOException {
        Target t = target();
        float[] rest = t.m203.table().newScratch();
        t.m203.table().resetToRest(rest);
        int at = t.m203Rig.require(RigRole.SIGHT_STOWED).nodeSlot() * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
        Quaternionf stowed = new Quaternionf(rest[at], rest[at + 1], rest[at + 2], rest[at + 3]);
        Quaternionf raised = new Quaternionf();
        GltfAnimation in = bind(t, "switch_in").underParts(), out = bind(t, "switch_out").underParts();
        assertNotNull(in);
        assertNotNull(out);
        assertEquals(0, foldError(t, in, 0, stowed), 0.01F);
        assertEquals(0, foldError(t, in, in.duration(), raised), 0.01F);
        assertEquals(0, foldError(t, out, 0, raised), 0.01F);
        assertEquals(0, foldError(t, out, out.duration(), stowed), 0.01F);
    }

    @Test
    void unloadSlidesTheBarrelAndCarriesTheRoundOut() throws IOException {
        Target t = target();
        GltfAnimation parts = bind(t, "unload").underParts();
        assertNotNull(parts);
        float rest = t.m203Rest[t.m203Rig.require(RigRole.PUMP).nodeSlot()].m32();
        float socket = t.m203Rest[t.m203Rig.require(RigRole.LOAD_SOCKET).nodeSlot()].m32();
        assertEquals(rest - 0.118F, part(t, parts, 0.6F, RigRole.PUMP)[2], 0.005F);
        float[] pulled = part(t, parts, 1.15F, RigRole.HELD_ROUND);
        assertEquals(1, pulled[3], 1e-4F);
        assertEquals(socket - 0.118F, pulled[2], 0.02F);
        assertEquals(0, part(t, parts, 2.0F, RigRole.HELD_ROUND)[3], 1e-6F);
        assertEquals(rest, part(t, parts, parts.duration(), RigRole.PUMP)[2], 0.001F);
    }

    @Test
    void loadSlidesTheBarrelAndCarriesTheRound() throws IOException {
        Target t = target();
        MotionBinding.Bound load = bind(t, "load_start");
        GltfAnimation parts = load.underParts();
        assertNotNull(parts);
        float rest = t.m203Rest[t.m203Rig.require(RigRole.PUMP).nodeSlot()].m32();
        assertEquals(rest - 0.118F, part(t, parts, 1.2F, RigRole.PUMP)[2], 0.005F);
        assertEquals(0, part(t, parts, 1.0F, RigRole.HELD_ROUND)[3], 1e-6F);
        float[] seated = part(t, parts, 2.5F, RigRole.HELD_ROUND);
        assertEquals(1, seated[3], 1e-4F);
        float socket = t.m203Rest[t.m203Rig.require(RigRole.LOAD_SOCKET).nodeSlot()].m32();
        assertEquals(socket - 0.118F, seated[2], 0.02F);
        // left hand pinned to the sliding barrel's grab
        Vector3f grab = t.m203(RigRole.PUMP_GRAB).add(0, 0, -0.118F);
        near(hand(t, load.animation(), 0.5F, MotionChannel.HAND_LEFT), grab, 0.03F);
    }
}
