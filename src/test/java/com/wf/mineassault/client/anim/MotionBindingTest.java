package com.wf.mineassault.client.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotionBindingTest {
    private static final float MPU = 0.1F;
    private static final String SOURCE = """
            {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
              {"name":"w","children":[1,2,3,4],"extras":{"mineassaultMotionChannel":"weapon"}},
              {"name":"r","extras":{"mineassaultMotionChannel":"hand_right"}},
              {"name":"l","extras":{"mineassaultMotionChannel":"hand_left"}},
              {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}},
              {"name":"cl","translation":[0,0.05,-0.3],"extras":{"mineassaultMotionContact":"grip_left"}}]}
            """;
    /** Units: grip_left 0.4 m ahead of grip_right (source: 0.3 m). */
    private static final String TARGET = """
            {"nodes":[
              {"name":"root","children":[1,2,3],"extras":{"mineassaultMotionTarget":"weapon"}},
              {"name":"hr","extras":{"mineassaultMotionTarget":"hand_right"}},
              {"name":"hl","extras":{"mineassaultMotionTarget":"hand_left"}},
              {"name":"body","children":[4,5]},
              {"name":"gr","translation":[2,0,5],"extras":{"mineassaultRole":"grip_right"}},
              {"name":"gl","translation":[2,0.5,1],"extras":{"mineassaultRole":"grip_left"}}]}
            """;

    static NodeTable table(JsonObject gltf) {
        var nodes = gltf.getAsJsonArray("nodes");
        String[] names = new String[nodes.size()];
        int[] parents = new int[nodes.size()];
        float[] trs = new float[nodes.size() * NodeTable.TRS_STRIDE];
        java.util.Arrays.fill(parents, -1);
        for (int i = 0; i < nodes.size(); i++) {
            JsonObject node = nodes.get(i).getAsJsonObject();
            names[i] = node.get("name").getAsString();
            int base = i * NodeTable.TRS_STRIDE;
            if (node.has("translation")) {
                for (int a = 0; a < 3; a++) trs[base + a] = node.getAsJsonArray("translation").get(a).getAsFloat();
            }
            trs[base + NodeTable.ROTATION + 3] = 1;
            for (int a = 0; a < 3; a++) trs[base + NodeTable.SCALE + a] = 1;
        }
        for (int i = 0; i < nodes.size(); i++) {
            JsonObject node = nodes.get(i).getAsJsonObject();
            if (node.has("children")) {
                int parent = i;
                node.getAsJsonArray("children").forEach(c -> parents[c.getAsInt()] = parent);
            }
        }
        return NodeTable.ofNodes(names, parents, trs);
    }

    static Matrix4f[] rest(NodeTable table) {
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(table);
        Matrix4f[] palette = new Matrix4f[layout.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = new Matrix4f();
        GltfPose.evaluate(layout, new GltfAnimation("rest", List.of(), 0), 0, palette);
        return palette;
    }

    private static float[] key(Vector3f t, Quaternionf r) {
        return new float[]{t.x, t.y, t.z, r.x, r.y, r.z, r.w, 1, 1, 1};
    }

    /** Gun: 90 deg yaw + 0.1 m rise about its pivot; right hand stays on it; left hand: grip_left -> (0.2, 0, 0). */
    static GltfAnimation sourceClip() {
        Quaternionf none = new Quaternionf();
        Quaternionf yaw = new Quaternionf().rotateY((float) Math.PI / 2);
        return new GltfAnimation("inspect", List.of(
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(), none),
                        key(new Vector3f(0, 0.1F, 0), yaw)}, 0),
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(), none),
                        key(new Vector3f(), none)}, NodeTable.TRS_STRIDE),
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(0, 0.05F, -0.3F), none),
                        key(new Vector3f(0.2F, 0, 0), none)}, 2 * NodeTable.TRS_STRIDE)), 1);
    }

    private static Vector3f point(Matrix4f[] palette, NodeTable table, String name) {
        return palette[table.slotOfName(name)].getTranslation(new Vector3f());
    }

    private static void assertNear(Vector3f expected, Vector3f actual) {
        assertEquals(expected.x, actual.x, 1e-4F, () -> expected + " != " + actual);
        assertEquals(expected.y, actual.y, 1e-4F, () -> expected + " != " + actual);
        assertEquals(expected.z, actual.z, 1e-4F, () -> expected + " != " + actual);
    }

    @Test
    void gunPivotsAboutTheTargetGripAndHandsKeepTheirContacts() {
        JsonObject sourceJson = JsonParser.parseString(SOURCE).getAsJsonObject();
        JsonObject targetJson = JsonParser.parseString(TARGET).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceJson, ModelFrames.read(sourceJson));
        MotionTargetRig target = MotionTargetRig.read(targetJson, ModelFrames.read(targetJson));
        SemanticRig semantic = SemanticRig.read(targetJson, ModelFrames.read(targetJson));
        NodeTable sourceTable = table(sourceJson);
        NodeTable targetTable = table(targetJson);
        Matrix4f[] base = rest(targetTable);
        MotionDef def = new MotionDef(ResourceLocation.parse("t:m"), ResourceLocation.parse("t:f"), GunAction.INSPECT,
                ResourceLocation.parse("t:g"), "inspect", 0, 1, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), sourceClip(),
                target, semantic, targetTable, base, MPU);
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(targetTable);
        Matrix4f[] posed = rest(targetTable);

        GltfPose.evaluate(layout, bound, 0, posed);
        assertNear(point(base, targetTable, "gr"), point(posed, targetTable, "hr"));
        assertNear(point(base, targetTable, "gl"), point(posed, targetTable, "hl"));
        assertNear(new Vector3f(), point(posed, targetTable, "root"));

        GltfPose.evaluate(layout, bound, 1, posed);
        Vector3f pivot = new Vector3f(2, 1, 5);
        assertNear(pivot, point(posed, targetTable, "gr"));
        assertNear(pivot, point(posed, targetTable, "hr"));
        Vector3f gripLeft = new Vector3f(0, 0.5F, -4);
        new Quaternionf().rotateY((float) Math.PI / 2).transform(gripLeft);
        assertNear(gripLeft.add(pivot), point(posed, targetTable, "gl"));

        Vector3f[] contacts = {new Vector3f(), new Vector3f(0, 0.05F, -0.3F)};
        Vector3f[] shift = {new Vector3f(), new Vector3f(0, 0, -0.1F)};
        Vector3f displacement = MotionBinding.contactDisplacement(MotionBinding.contactWeights(
                new Vector3f(0.2F, 0, 0), contacts, new float[2]), shift, new Vector3f());
        Vector3f left = new Vector3f(0.2F, 0, 0).add(displacement).div(MPU);
        new Quaternionf().rotateY((float) Math.PI / 2).transform(left);
        assertNear(left.add(pivot), point(posed, targetTable, "hl"));
    }

    @Test
    void handOnAContactMovesWithThatContactAlone() {
        Vector3f[] contacts = {new Vector3f(), new Vector3f(0, 0, -0.3F)};
        Vector3f[] shift = {new Vector3f(0.01F, 0, 0), new Vector3f(0, 0, -0.1F)};
        assertNear(shift[1], MotionBinding.contactDisplacement(MotionBinding.contactWeights(
                new Vector3f(0, 0, -0.3F), contacts, new float[2]), shift, new Vector3f()));
        Vector3f midway = MotionBinding.contactDisplacement(MotionBinding.contactWeights(
                new Vector3f(0, 0, -0.15F), contacts, new float[2]), shift, new Vector3f());
        assertNear(new Vector3f(0.005F, 0, -0.05F), midway);
    }

    /** Hand-local grip offset: the hand turns in the gun frame as authored, starting on the target grip orientation. */
    @Test
    void handRotationKeepsTheAuthoredTurnOnTheTargetGripOrientation() {
        JsonObject sourceJson = JsonParser.parseString(SOURCE).getAsJsonObject();
        Quaternionf targetGrip = new Quaternionf().rotateZ(0.4F);
        JsonObject targetJson = JsonParser.parseString(TARGET.replace(
                "\"translation\":[2,0,5],", "\"translation\":[2,0,5],\"rotation\":[" + targetGrip.x + "," + targetGrip.y
                        + "," + targetGrip.z + "," + targetGrip.w + "],")).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceJson, ModelFrames.read(sourceJson));
        MotionTargetRig target = MotionTargetRig.read(targetJson, ModelFrames.read(targetJson));
        SemanticRig semantic = SemanticRig.read(targetJson, ModelFrames.read(targetJson));
        NodeTable targetTable = table(targetJson);
        NodeTable sourceTable = table(sourceJson);
        Matrix4f[] base = rest(targetTable);
        base[targetTable.slotOfName("gr")].rotate(targetGrip);
        Quaternionf turn = new Quaternionf().rotateX(0.8F);
        GltfAnimation clip = new GltfAnimation("inspect", List.of(
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), new Quaternionf())}, 0),
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), turn)}, NodeTable.TRS_STRIDE)), 1);
        MotionDef def = new MotionDef(ResourceLocation.parse("t:m"), ResourceLocation.parse("t:f"), GunAction.INSPECT,
                ResourceLocation.parse("t:g"), "inspect", 0, 1, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip, target,
                semantic, targetTable, base, MPU);
        Matrix4f[] posed = rest(targetTable);
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(targetTable);
        GltfPose.evaluate(layout, bound, 0, posed);
        Quaternionf start = posed[targetTable.slotOfName("hr")].getUnnormalizedRotation(new Quaternionf()).normalize();
        assertEquals(0, start.difference(targetGrip, new Quaternionf()).angle(), 1e-4F, "starts on the target grip");
        GltfPose.evaluate(layout, bound, 1, posed);
        Quaternionf end = posed[targetTable.slotOfName("hr")].getUnnormalizedRotation(new Quaternionf()).normalize();
        Quaternionf authored = new Quaternionf(turn).mul(targetGrip);
        assertEquals(0, end.difference(authored, new Quaternionf()).angle(), 1e-4F, "turn applied in the gun frame");
    }

    @Test
    void missingTargetContactIsRejected() {
        JsonObject sourceJson = JsonParser.parseString(SOURCE).getAsJsonObject();
        JsonObject targetJson = JsonParser.parseString(TARGET.replace(
                ",\"extras\":{\"mineassaultRole\":\"grip_left\"}", "")).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceJson, ModelFrames.read(sourceJson));
        MotionTargetRig target = MotionTargetRig.read(targetJson, ModelFrames.read(targetJson));
        SemanticRig semantic = SemanticRig.read(targetJson, ModelFrames.read(targetJson));
        NodeTable targetTable = table(targetJson);
        assertThrows(IllegalArgumentException.class, () -> MotionBinding.targetContacts(source, semantic,
                targetTable, rest(targetTable), MPU));
    }

    @Test
    void retargetTrackInterpolatesAndClampsToItsWindow() {
        float[][] keys = {{1, 2, 3, 0, 0, 0, 1, 1, 1, 1}, {3, 4, 5, 0, 0, 1, 0, 1, 1, 1}};
        MotionBinding.Track track = new MotionBinding.Track(new float[]{0, 2}, keys, 3 * NodeTable.TRS_STRIDE);
        float[] pose = new float[6 * NodeTable.TRS_STRIDE];
        int base = 3 * NodeTable.TRS_STRIDE;

        track.apply(1, pose);
        assertEquals(2, pose[base], 1e-6F);
        assertEquals(0.7071068F, pose[base + NodeTable.ROTATION + 2], 1e-5F);
        track.apply(-1, pose);
        assertEquals(1, pose[base]);
        track.apply(3, pose);
        assertEquals(3, pose[base]);
    }
}
