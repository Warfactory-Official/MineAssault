package com.wf.mineassault.pack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MotionDef;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class MotionBindingTest {
    /** Gated tube load: tuck in over loadStart, held through loadLoop, out over loadEnd; none elsewhere. */
    @Test
    void tuckSpansTheLoadCycle() {
        assertEquals(0, MotionBinding.tuck(GunAction.LOAD_START, 0, 0, 0.6F), 1e-6F);
        assertEquals(1, MotionBinding.tuck(GunAction.LOAD_START, 0.6F, 0, 0.6F), 1e-6F);
        assertEquals(1, MotionBinding.tuck(GunAction.LOAD_LOOP, 0.2F, 0, 0.65F), 1e-6F);
        assertEquals(1, MotionBinding.tuck(GunAction.LOAD_END, 0, 0, 0.6F), 1e-6F);
        assertEquals(0, MotionBinding.tuck(GunAction.LOAD_END, 0.6F, 0, 0.6F), 1e-6F);
        assertEquals(0, MotionBinding.tuck(GunAction.CYCLE, 0.2F, 0, 0.5F), 1e-6F);
        assertEquals(0, MotionBinding.tuck(null, 0.2F, 0, 0.5F), 1e-6F);
    }

    /** Twist about the axis only: a swing off it adds none; the sign follows the axis. */
    @Test
    void rollIsTheTwistAboutTheAxis() {
        Vector3f bore = new Vector3f(0, 0, -1);
        Quaternionf q = new Quaternionf().rotateX(0.4F).rotateAxis(-2.67F, bore);
        assertEquals(-2.67F, MotionBinding.roll(q, bore), 1e-5F);
        assertEquals(0, MotionBinding.roll(new Quaternionf().rotateX(0.4F), bore), 1e-6F);
        assertEquals(2.67F, MotionBinding.roll(new Quaternionf().rotateAxis(-2.67F, bore), new Vector3f(0, 0, 1)), 1e-5F);
    }

    /** Forearm along the gun (elbow in the radial plane) tipped to leave it at CRADLE_LEAVE; one already out kept. */
    @Test
    void tipOutTakesTheForearmOutOfTheGun() {
        Vector3f out = new Vector3f(0, -1, 0);
        Quaternionf along = new Quaternionf().rotationTo(new Vector3f(0, -1, 0), new Vector3f(0, 0, 1));
        Quaternionf offset = MotionBinding.tipOut(new Quaternionf(), along, new Quaternionf(), out, 1);
        Vector3f elbow = new Quaternionf(along).mul(offset).transform(new Vector3f(0, -1, 0));
        assertEquals(Math.sin(MotionBinding.CRADLE_LEAVE), elbow.dot(out), 1e-5F);
        assertTrue(elbow.z > 0, "still behind the fist");
        Quaternionf half = MotionBinding.tipOut(new Quaternionf(), along, new Quaternionf(), out, 0.5F);
        float lean = new Quaternionf(along).mul(half).transform(new Vector3f(0, -1, 0)).dot(out);
        assertTrue(lean > 0 && lean < Math.sin(MotionBinding.CRADLE_LEAVE));
        Quaternionf down = new Quaternionf();
        assertTrue(MotionBinding.tipOut(new Quaternionf(), down, new Quaternionf(), out, 1).equals(new Quaternionf(), 1e-6F));
    }

    /** Right-fed belt: support hand mirrored across the bore plane, over the top mid-crossing, rotation proper. */
    @Test
    void crossMirrorsTheSupportHandOverTheReceiver() {
        Quaternionf r = new Quaternionf().rotateXYZ(0.3F, -0.5F, 0.2F);
        Matrix4f hand = new Matrix4f().translationRotate(new Vector3f(-0.08F, 0.02F, 0.05F), r);
        Matrix4f full = new Matrix4f(hand);
        MotionBinding.cross(full, 0.01F, 0.1F, 1);
        Vector3f p = full.getTranslation(new Vector3f());
        assertEquals(0.10F, p.x, 1e-6, "mirrored across x = 0.01");
        assertEquals(0.02F, p.y, 1e-6, "no lift once across");
        assertEquals(1, full.determinant3x3(), 1e-5, "still a rotation");
        Vector3f palm = r.transform(new Vector3f(0, -1, 0)), mirrored = full.transformDirection(new Vector3f(0, -1, 0));
        assertEquals(-palm.x, mirrored.x, 1e-5);
        assertEquals(palm.y, mirrored.y, 1e-5);
        Matrix4f half = new Matrix4f(hand);
        MotionBinding.cross(half, 0.01F, 0.1F, 0.5F);
        Vector3f q = half.getTranslation(new Vector3f());
        assertEquals(0.01F, q.x, 1e-6, "mid-crossing over the bore plane");
        assertEquals(0.1F, q.y, 1e-6, "lifted to the top");
        Matrix4f none = new Matrix4f(hand);
        MotionBinding.cross(none, 0.01F, 0.1F, 0);
        assertTrue(none.equals(hand, 0));
    }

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
        Arrays.fill(parents, -1);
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

    @Test
    void trackStepsVisibility() {
        float[] hidden = key(new Vector3f(), new Quaternionf()), shown = key(new Vector3f(0, 0, 1), new Quaternionf());
        hidden[7] = hidden[8] = hidden[9] = 0;
        float[] out = new float[NodeTable.TRS_STRIDE];
        MotionBinding.Track in = new MotionBinding.Track(new float[]{0, 1}, new float[][]{hidden, shown}, 0);
        in.apply(0.9F, out);
        assertEquals(0, out[NodeTable.SCALE]);
        assertEquals(0.9F, out[2], 1e-6F);
        in.apply(1, out);
        assertEquals(1, out[NodeTable.SCALE]);
        new MotionBinding.Track(new float[]{0, 1}, new float[][]{shown, hidden}, 0).apply(0.9F, out);
        assertEquals(1, out[NodeTable.SCALE]);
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
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.INSPECT,
                Ids.parse("t:g"), "inspect", 0, 1, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), sourceClip(),
                target, semantic, targetTable, base, MPU).animation();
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

        // free key after the last held one (t = 0 on grip_left): keeps grip_left's shift
        Vector3f left = new Vector3f(0.2F, 0, -0.1F).div(MPU);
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

    @Test
    void freeKeysEaseTheShiftInTimeBetweenHeldKeys() {
        float[] times = {0, 1, 2, 3, 4};
        boolean[] held = {false, true, false, true, false};
        Vector3f[] shift = new Vector3f[5];
        Quaternionf[] offset = new Quaternionf[5];
        for (int i = 0; i < 5; i++) {
            shift[i] = new Vector3f(9);
            offset[i] = new Quaternionf();
        }
        shift[1].set(0);
        shift[3].set(0, 0, -0.1F);
        offset[3].rotateY(1);
        MotionBinding.easeFree(times, held, shift, offset);
        assertNear(new Vector3f(), shift[0]);
        assertNear(new Vector3f(0, 0, -0.05F), shift[2]);
        assertNear(new Vector3f(0, 0, -0.1F), shift[4]);
        assertEquals(0.5, offset[2].angle(), 1e-5);
    }

    /** Held runs two keys apart with a 0.3 m shift change: the ease widens into both runs, peak <= EASE_SPEED. */
    @Test
    void largeShiftChangeEasesOverEnoughTime() {
        int n = 41;
        float[] times = new float[n];
        boolean[] held = new boolean[n];
        Vector3f[] shift = new Vector3f[n];
        Quaternionf[] offset = new Quaternionf[n];
        for (int i = 0; i < n; i++) {
            times[i] = i / 60F;
            held[i] = i <= 19 || i >= 22;
            shift[i] = new Vector3f(i <= 20 ? 0 : 0.3F, 0, 0);
            offset[i] = new Quaternionf();
        }
        MotionBinding.easeFree(times, held, shift, offset);
        float peak = 0;
        for (int i = 1; i < n; i++) peak = Math.max(peak, shift[i].distance(shift[i - 1]) / (times[i] - times[i - 1]));
        assertTrue(peak <= MotionBinding.EASE_SPEED * 1.05F, "peak " + peak);
        assertNear(new Vector3f(), shift[0]);
        assertNear(new Vector3f(0.3F, 0, 0), shift[n - 1]);
    }

    @Test
    void nonOrientedContactsWeighAsIdentityTurn() {
        Quaternionf[] offsets = {new Quaternionf().rotateY(1), null};
        Quaternionf onBolt = MotionBinding.gripOffset(new float[]{0.01F, 0.99F}, offsets, new Quaternionf());
        assertEquals(0, onBolt.angle(), 0.02F);
        Quaternionf onGrip = MotionBinding.gripOffset(new float[]{1, 0}, offsets, new Quaternionf());
        assertEquals(1, onGrip.angle(), 1e-5F);
    }

    /** Handle slapped at keys 3..4 (hand reaches from key 1, flies off at 4): work = keys 1..3; far hand none. */
    @Test
    void slappedHandleIsWorkedFromTheReachToTheRelease() {
        float[] times = {0, 0.1F, 0.2F, 0.3F, 0.4F, 0.5F, 0.6F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], rider = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n], new Vector3f[n]};
        float[] travel = {0, 0, 0, 0.02F, 0.07F, 0.07F, 0.07F};
        float[] reach = {0.3F, 0.1F, 0.06F, 0.07F, 0.3F, 0.3F, 0.06F};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            rider[i] = new Vector3f(-0.03F, 0.03F, -0.1F);
            hands[0][i] = new Vector3f(0, -0.05F, 0.2F);
            hands[1][i] = new Vector3f(rider[i]).add(-reach[i], 0, 0);
        }
        List<int[]> works = MotionBinding.works(times, partT, partR, partS, rider, hands);
        assertEquals(1, works.size());
        assertArrayEquals(new int[]{1, 1, 3}, works.getFirst());
    }

    /** Rider moves keys 1..4 (+-1 key) while the source hand trails it: pinned from its nearest key at that offset, held. */
    @Test
    void handWorkingAMovingPartIsPinnedToItsTargetRider() {
        float[] times = {0, 0.1F, 0.2F, 0.3F, 0.4F, 0.5F, 0.6F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n], new Vector3f[n]}, shift = {new Vector3f[n], new Vector3f[n]};
        boolean[][] held = new boolean[2][n];
        float[] travel = {0, 0, 0.02F, 0.05F, 0.08F, 0.08F, 0.08F};
        float[] lag = {0.05F, 0.03F, 0.04F, 0.07F, 0.06F, 0.05F, 0.05F};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            riderSource[i] = new Vector3f(0.02F, 0.03F, -0.05F + travel[i]);
            riderTarget[i] = new Vector3f(riderSource[i]).add(0.01F, -0.02F, 0.005F);
            hands[0][i] = new Vector3f(riderSource[i]).add(0, 0, -lag[i]);
            hands[1][i] = new Vector3f(0, 0.05F, -0.3F);
            shift[0][i] = new Vector3f();
            shift[1][i] = new Vector3f();
        }
        int[][] runs = MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        assertEquals(1, runs.length);
        assertEquals(0, runs[0][0], "right hand");
        assertEquals(1, runs[0][2], "pinned from the nearest key");
        for (int i = 1; i <= 4; i++) {
            assertNear(new Vector3f(riderTarget[i]).add(0, 0, -0.03F), new Vector3f(hands[0][i]).add(shift[0][i]));
            assertEquals(true, held[0][i]);
        }
        assertEquals(false, held[0][0]);
        assertEquals(false, held[0][5], "part still => released");
        assertEquals(false, held[1][3], "far hand untouched");
    }

    /** Lid thrown at key 4, falling on to key 8 with the hand gone: pinned from its rest on the lid to the throw. */
    @Test
    void handThrowingALidIsPinnedFromItsRestUntilTheThrow() {
        int n = 9;
        float[] times = new float[n];
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n]}, shift = {new Vector3f[n]};
        boolean[][] held = new boolean[1][n];
        Vector3f fist = new Vector3f(-0.06F, 0.03F, 0.03F);
        for (int i = 0; i < n; i++) {
            times[i] = i * 0.04F;
            partT[i] = new Vector3f();
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf().rotateX(-0.35F * Math.max(0, i - 2));
            riderSource[i] = partR[i].transform(new Vector3f(0, 0, 0.25F));
            riderTarget[i] = partR[i].transform(new Vector3f(0, 0, 0.2F)).add(0, 0.03F, 0);
            hands[0][i] = i <= 4 ? new Vector3f(riderSource[i]).add(fist) : new Vector3f(-0.4F, -0.3F, 0.3F);
            shift[0][i] = new Vector3f();
        }
        int[][] runs = MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        assertEquals(1, runs.length);
        for (int i = 0; i <= 4; i++) {
            assertEquals(true, held[0][i], "key " + i);
            assertNear(new Vector3f(riderTarget[i]).add(fist), new Vector3f(hands[0][i]).add(shift[0][i]));
        }
        for (int i = 5; i < n; i++) assertEquals(false, held[0][i], "thrown, key " + i);
    }

    /** Magazine let go at key 2: the ride's shift fades over {@code 1.5 |lean| / EASE_SPEED}, never past the next held key. */
    @Test
    void rideShiftFadesAtHandSpeedUpToTheNextHeldKey() {
        int n = 11;
        float[] times = new float[n], ride = new float[n];
        Vector3f[] lean = new Vector3f[n], shift = new Vector3f[n];
        boolean[] held = new boolean[n];
        for (int i = 0; i < n; i++) {
            times[i] = i * 0.02F;
            shift[i] = new Vector3f();
            if (i > 2) continue;
            ride[i] = 1;
            lean[i] = new Vector3f(0, -0.3F, 0);
        }
        held[8] = true;
        MotionBinding.lean(times, held, ride, lean, shift);
        assertEquals(-0.3F, shift[2].y, 1e-6F);
        for (int i = 3; i < 8; i++) assertEquals(true, shift[i].y > shift[i - 1].y && shift[i].y < 0, "key " + i);
        for (int i = 8; i < n; i++) assertEquals(0, shift[i].y, 1e-6F, "key " + i);
    }

    /** Trigger hand at rest beside a closing break-action: it carries nothing, so the seated round is not pinned. */
    @Test
    void stillHandBesideAMovingRoundPinsNothing() {
        float[] times = {0, 0.1F, 0.2F, 0.3F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n]}, shift = {new Vector3f[n]};
        boolean[][] held = new boolean[1][n];
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, -0.01F * i, 0);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            riderSource[i] = new Vector3f(0, -0.01F * i, 0);
            riderTarget[i] = new Vector3f(riderSource[i]);
            hands[0][i] = new Vector3f(0, 0, 0.08F);
            shift[0][i] = new Vector3f();
        }
        assertEquals(0, MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held).length);
        assertEquals(false, held[0][2]);
    }

    /** Hand riding the handle at a constant offset (float noise): pinned from the first moving key on a shorter target stroke. */
    @Test
    void handAlreadyOnTheHandleIsPinnedFromTheRunStart() {
        float[] times = {0, 0.1F, 0.2F, 0.3F, 0.4F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n]}, shift = {new Vector3f[n]};
        boolean[][] held = new boolean[1][n];
        float[] travel = {0, 0.02F, 0.05F, 0.08F, 0.11F};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            riderSource[i] = new Vector3f(0, 0.1F, travel[i]);
            riderTarget[i] = new Vector3f(0, 0.1F, 0.5F * travel[i]);
            hands[0][i] = new Vector3f(0.05F - 1e-5F * i, 0.1F, travel[i]);
            shift[0][i] = new Vector3f();
        }
        MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        for (int i = 0; i < n; i++) {
            assertEquals(true, held[0][i]);
            assertEquals(0.05F, new Vector3f(hands[0][i]).add(shift[0][i]).distance(riderTarget[i]), 1e-4F);
        }
    }

    /** Spring-return handle: the source hand lets go at key 3 while the part runs on => pin ends there, not at the run end. */
    @Test
    void releasedHandleEndsThePin() {
        float[] times = {0, 0.1F, 0.2F, 0.3F, 0.4F, 0.5F, 0.6F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n], new Vector3f[n]}, shift = {new Vector3f[n], new Vector3f[n]};
        boolean[][] held = new boolean[2][n];
        float[] travel = {0, 0.04F, 0.08F, 0.06F, 0.03F, 0, 0};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            riderSource[i] = new Vector3f(0, 0.1F, travel[i]);
            riderTarget[i] = new Vector3f(riderSource[i]).add(0.01F, 0, 0);
            hands[0][i] = i <= 3 ? new Vector3f(riderSource[i]).add(0.03F, 0, 0) : new Vector3f(0, -0.1F, 0.1F);
            hands[1][i] = new Vector3f(0, 0.05F, -0.3F);
            shift[0][i] = new Vector3f();
            shift[1][i] = new Vector3f();
        }
        MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        assertEquals(true, held[0][3]);
        assertEquals(false, held[0][4], "hand gone => released while the part still moves");
        assertEquals(0, shift[0][4].length(), 1e-6F);
    }

    @Test
    void springReturnSlipEndsThePin() {
        float[] times = {0, 0.1F, 0.2F, 0.3F, 0.333F, 0.367F, 0.4F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n], new Vector3f[n]}, shift = {new Vector3f[n], new Vector3f[n]};
        boolean[][] held = new boolean[2][n];
        // pulled back 8 cm with the hand, released at 0.3: handle home in 67 ms, hand stays
        float[] travel = {0, 0.04F, 0.08F, 0.08F, 0.04F, 0, 0};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf();
            riderSource[i] = new Vector3f(0, 0.1F, travel[i]);
            riderTarget[i] = new Vector3f(riderSource[i]).add(0.01F, 0, 0);
            hands[0][i] = new Vector3f(0.03F, 0.1F, i <= 3 ? travel[i] : 0.08F);
            hands[1][i] = new Vector3f(0, 0.05F, -0.3F);
            shift[0][i] = new Vector3f();
            shift[1][i] = new Vector3f();
        }
        MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        assertEquals(true, held[0][3]);
        assertEquals(false, held[0][4], "handle leaves the still hand at 1.2 m/s => released, not dragged");
        assertEquals(0, shift[0][4].length(), 1e-6F);
    }

    /** Turn bolt lifted 60 deg while the source hand lags the knob 0.9 m/s: no spring => held through the run. */
    @Test
    void turnBoltKeepsItsPinThroughALaggingHand() {
        float[] times = {0, 0.1F, 0.133F, 0.167F, 0.2F, 0.3F, 0.4F};
        int n = times.length;
        Vector3f[] partT = new Vector3f[n], partS = new Vector3f[n], riderSource = new Vector3f[n],
                riderTarget = new Vector3f[n];
        Quaternionf[] partR = new Quaternionf[n];
        Vector3f[][] hands = {new Vector3f[n], new Vector3f[n]}, shift = {new Vector3f[n], new Vector3f[n]};
        boolean[][] held = new boolean[2][n];
        float[] lift = {0, 0, 0.5F, 1.05F, 1.05F, 1.05F, 1.05F}, travel = {0, 0, 0, 0, 0, 0.08F, 0.08F};
        float[] lag = {0, 0, 0.03F, 0.03F, 0.03F, 0.03F, 0.03F};
        for (int i = 0; i < n; i++) {
            partT[i] = new Vector3f(0, 0, travel[i]);
            partS[i] = new Vector3f(1);
            partR[i] = new Quaternionf().rotateZ(lift[i]);
            riderSource[i] = new Vector3f(0.05F, 0, 0).rotateZ(lift[i]).add(0, 0, travel[i]);
            riderTarget[i] = new Vector3f(riderSource[i]).add(0.02F, 0, 0);
            hands[0][i] = new Vector3f(riderSource[i]).add(0.01F, -lag[i], 0);
            hands[1][i] = new Vector3f(0, 0.05F, -0.3F);
            shift[0][i] = new Vector3f();
            shift[1][i] = new Vector3f();
        }
        MotionBinding.pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held);
        for (int i = 1; i <= 5; i++) assertEquals(true, held[0][i], "key " + i);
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
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.INSPECT,
                Ids.parse("t:g"), "inspect", 0, 1, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip, target,
                semantic, targetTable, base, MPU).animation();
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

    /** Pole channel: no target binding; recovered direction is weapon-frame-relative (survives weapon rotation),
     * re-expressed in the target's base axes (survives a rotated target base). */
    @Test
    void poleChannelReexpressesDirectionInTheTargetBaseAxes() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"pr","extras":{"mineassaultMotionChannel":"pole_right"}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceObj, ModelFrames.read(sourceObj));
        MotionTargetRig target = MotionTargetRig.read(targetObj, ModelFrames.read(targetObj));
        SemanticRig semantic = SemanticRig.read(targetObj, ModelFrames.read(targetObj));
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        Matrix4f[] base = rest(targetTable);
        base[targetTable.slotOfName("root")].rotateZ((float) Math.PI / 2);
        Quaternionf weaponYaw = new Quaternionf().rotateY((float) Math.PI / 2);
        GltfAnimation clip = new GltfAnimation("inspect", List.of(
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(0, 0.1F, 0), weaponYaw)}, 0),
                new MotionBinding.Track(new float[]{0, 1}, new float[][]{key(new Vector3f(1, 0, 0), new Quaternionf()),
                        key(new Vector3f(1, 0, 0), new Quaternionf())}, NodeTable.TRS_STRIDE)), 1);
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.INSPECT,
                Ids.parse("t:g"), "inspect", 0, 1, 1);
        MotionBinding.Bound bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip,
                target, semantic, targetTable, base, MPU);
        assertEquals(null, bound.leftPole(), "no pole_left channel authored");
        Vector3f expected = new Matrix4f(base[targetTable.slotOfName("root")]).invertAffine()
                .transformDirection(new Vector3f(1, 0, 0));
        assertNear(expected, bound.rightPole().sample(0, new Vector3f()));
        assertNear(expected, bound.rightPole().sample(1, new Vector3f()));
    }

    /** Mag rocked 30 deg as it leaves: inside a 40 mm well it slides straight down its whole displacement; past it the
     * authored rock returns; stowed back inside the well depth, it stays where the clip puts it. */
    @Test
    void magazineSlidesStraightOutOfItsWell() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2,3],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"m","extras":{"mineassaultMotionChannel":"magazine"}},
                  {"name":"cm","extras":{"mineassaultMotionContact":"mag_socket"}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1,2],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"ms","extras":{"mineassaultRole":"mag_socket","mineassaultWellDepth":0.04}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceObj, ModelFrames.read(sourceObj));
        MotionTargetRig target = MotionTargetRig.read(targetObj, ModelFrames.read(targetObj));
        SemanticRig semantic = SemanticRig.read(targetObj, ModelFrames.read(targetObj));
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        Quaternionf rock = new Quaternionf().rotateX(0.5F);
        GltfAnimation clip = new GltfAnimation("reload", List.of(
                new MotionBinding.Track(new float[]{0, 3}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), new Quaternionf())}, 0),
                new MotionBinding.Track(new float[]{0, 1, 2, 3}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(0, -0.03F, 0.01F), rock), key(new Vector3f(0, -0.2F, 0.05F), rock),
                        key(new Vector3f(0.03F, -0.02F, 0), new Quaternionf())}, NodeTable.TRS_STRIDE)), 3);
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.RELOAD_TACTICAL,
                Ids.parse("t:g"), "reload", 0, 3, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip, target,
                semantic, targetTable, rest(targetTable), MPU).animation();
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(targetTable);
        Matrix4f[] posed = rest(targetTable);
        int mag = targetTable.slotOfName("ms");
        GltfPose.evaluate(layout, bound, 1, posed);
        assertEquals(0, posed[mag].getNormalizedRotation(new Quaternionf()).angle(), 1e-4F, "inside: no rock");
        assertNear(new Vector3f(0, -(float) Math.hypot(0.3, 0.1), 0), point(posed, targetTable, "ms"));
        GltfPose.evaluate(layout, bound, 2, posed);
        assertEquals(0.5F, posed[mag].getNormalizedRotation(new Quaternionf()).angle(), 1e-4F, "clear: authored rock");
        assertNear(new Vector3f(0, -2, 0.5F), point(posed, targetTable, "ms"));
        GltfPose.evaluate(layout, bound, 3, posed);
        assertNear(new Vector3f(0.3F, -0.2F, 0), point(posed, targetTable, "ms"));  // stowed: not pulled back in
    }

    @Test
    void magazineRocksAboutItsWellHingeWithoutRolling() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2,3],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"m","extras":{"mineassaultMotionChannel":"magazine"}},
                  {"name":"cm","extras":{"mineassaultMotionContact":"mag_socket"}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1,2],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"ms","extras":{"mineassaultRole":"mag_socket","mineassaultWellDepth":0.04,
                    "mineassaultWellHinge":[0,-0.015,-0.03]}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceObj, ModelFrames.read(sourceObj));
        MotionTargetRig target = MotionTargetRig.read(targetObj, ModelFrames.read(targetObj));
        SemanticRig semantic = SemanticRig.read(targetObj, ModelFrames.read(targetObj));
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        Quaternionf pitch = new Quaternionf().rotateX(0.5F);
        Quaternionf rolled = new Quaternionf().rotateZ(0.3F).mul(pitch);
        Vector3f lips = new Vector3f(0.002F, -0.03F, 0.01F);
        GltfAnimation clip = new GltfAnimation("reload", List.of(
                new MotionBinding.Track(new float[]{0, 2}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), new Quaternionf())}, 0),
                new MotionBinding.Track(new float[]{0, 1, 2}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(lips, rolled), key(new Vector3f(0, -0.2F, 0.05F), rolled)},
                        NodeTable.TRS_STRIDE)), 2);
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.RELOAD_TACTICAL,
                Ids.parse("t:g"), "reload", 0, 2, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip, target,
                semantic, targetTable, rest(targetTable), MPU).animation();
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(targetTable);
        Matrix4f[] posed = rest(targetTable);
        int mag = targetTable.slotOfName("ms");
        GltfPose.evaluate(layout, bound, 1, posed);
        assertEquals(0, posed[mag].getNormalizedRotation(new Quaternionf()).difference(pitch, new Quaternionf()).angle(),
                2e-3F, "inside: source pitch about the hinge, roll dropped");
        Vector3f hinge = new Vector3f(0, -0.015F, -0.03F);
        float depth = -rolled.transform(new Vector3f(hinge)).add(lips).sub(hinge).y;
        Vector3f lipsAt = new Vector3f(0, -depth, 0).add(hinge).sub(pitch.transform(new Vector3f(hinge)));
        assertNear(lipsAt.div(MPU), point(posed, targetTable, "ms"));
        assertNear(new Vector3f(0, -depth, 0).add(hinge).div(MPU), posed[mag].transformPosition(new Vector3f(hinge).div(MPU)));
        GltfPose.evaluate(layout, bound, 2, posed);
        assertEquals(0, posed[mag].getNormalizedRotation(new Quaternionf()).difference(rolled, new Quaternionf()).angle(),
                2e-3F, "clear: authored roll");
    }

    @Test
    void releaseIsPressedAsTheMagazineLeavesItsSeat() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2,3],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"m","extras":{"mineassaultMotionChannel":"magazine"}},
                  {"name":"cm","extras":{"mineassaultMotionContact":"mag_socket"}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1,2,3],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"ms","extras":{"mineassaultRole":"mag_socket"}},
                  {"name":"mr","translation":[0.5,0,0],"extras":{"mineassaultRole":"mag_release",
                    "mineassaultPress":{"move":[-0.03,0,0]}}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        MotionRig source = MotionRig.read(sourceObj, ModelFrames.read(sourceObj));
        MotionTargetRig target = MotionTargetRig.read(targetObj, ModelFrames.read(targetObj));
        SemanticRig semantic = SemanticRig.read(targetObj, ModelFrames.read(targetObj));
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        GltfAnimation clip = new GltfAnimation("unload", List.of(
                new MotionBinding.Track(new float[]{0, 2}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), new Quaternionf())}, 0),
                new MotionBinding.Track(new float[]{0, 0.5F, 1, 1.2F, 2}, new float[][]{key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(), new Quaternionf()), key(new Vector3f(), new Quaternionf()),
                        key(new Vector3f(0, -0.02F, 0), new Quaternionf()), key(new Vector3f(0, -0.2F, 0), new Quaternionf())},
                        NodeTable.TRS_STRIDE)), 2);
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.UNLOAD,
                Ids.parse("t:g"), "unload", 0, 2, 1);
        GltfAnimation bound = MotionBinding.bind(def, source, GltfPaletteLayout.ofNodes(sourceTable), clip, target,
                semantic, targetTable, rest(targetTable), MPU).animation();
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(targetTable);
        Matrix4f[] posed = rest(targetTable);
        GltfPose.evaluate(layout, bound, 0.5F, posed);
        assertNear(new Vector3f(0.5F, 0, 0), point(posed, targetTable, "mr"));
        GltfPose.evaluate(layout, bound, 1, posed);
        assertNear(new Vector3f(0.47F, 0, 0), point(posed, targetTable, "mr"));
        GltfPose.evaluate(layout, bound, 2, posed);
        assertNear(new Vector3f(0.5F, 0, 0), point(posed, targetTable, "mr"));
    }

    @Test
    void chargePullStartsWhereTheHandReachesTheHandle() {
        float[] times = {0, 0.125F, 0.25F, 0.375F, 0.5F, 0.625F};
        Vector3f[] back = new Vector3f[6];
        Vector3f[] rider = new Vector3f[6];
        for (int i = 0; i < 6; i++) {
            back[i] = new Vector3f(0, 0, i == 4 ? 0.1F : i == 5 ? 0 : 0.07F);  // bolt-release clip: back from key 0
            rider[i] = new Vector3f(0, 0.1F, 0).add(back[i]);
        }
        Vector3f[][] hands = {new Vector3f[6], new Vector3f[6]};
        for (int i = 0; i < 6; i++) {
            hands[0][i] = new Vector3f(0, -0.2F, 0);
            hands[1][i] = new Vector3f(rider[i]).add(0, 0, 0.3F - 0.1F * i);  // 0.3 m off -> on the handle at key 3
        }
        assertArrayEquals(new int[]{1, 3, 4, 4}, MotionBinding.pull(times, back, rider, hands));
        for (int i = 0; i < 6; i++) hands[1][i] = new Vector3f(rider[i]).add(0, 0, i == 4 ? 0.08F : 0.2F);
        assertArrayEquals(new int[]{1, 3, 4, 4}, MotionBinding.pull(times, back, rider, hands), "closest, >= 0.1 s pull");
    }

    @Test
    void triggerHandPullsARightHandleAtOrBehindIt() {
        Vector3f fist = new Vector3f(0.01F, -0.03F, 0);
        assertTrue(MotionBinding.triggerPull(new Vector3f(0.03F, 0.06F, 0.16F), fist, 1), "L85: far back, right");
        assertTrue(MotionBinding.triggerPull(new Vector3f(0.03F, 0.04F, -0.01F), fist, 1), "TKB-0146: level");
        assertFalse(MotionBinding.triggerPull(new Vector3f(0.02F, 0.05F, -0.15F), fist, 1), "AK: well ahead");
        assertFalse(MotionBinding.triggerPull(new Vector3f(-0.03F, 0.05F, 0.1F), fist, 1), "left side");
        float[] times = {0, 0.125F, 0.25F, 0.375F, 0.5F};
        assertArrayEquals(new int[]{2, 4}, MotionBinding.triggerWindow(times, 0, 4));
        assertArrayEquals(new int[]{3, 4}, MotionBinding.triggerWindow(times, 3, 4));
        assertArrayEquals(new int[]{2, 3}, MotionBinding.triggerWindow(times, 0, 1), "peak before the reach: held");
    }

    @Test
    void unkeyedRoundTakesNoHand() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2,3,4,5],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"l","extras":{"mineassaultMotionChannel":"hand_left"}},
                  {"name":"rd","extras":{"mineassaultMotionChannel":"round","mineassaultMotionOrigin":[0,0.05,-0.2]}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}},
                  {"name":"cl","translation":[0,0.05,-0.3],"extras":{"mineassaultMotionContact":"grip_left"}},
                  {"name":"cs","translation":[0,0.05,-0.2],"extras":{"mineassaultMotionContact":"load_socket"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1,2,3,4,5,6,7,8],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"hl","extras":{"mineassaultMotionTarget":"hand_left"}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}},
                  {"name":"gl","translation":[0,0.5,-4],"extras":{"mineassaultRole":"grip_left"}},
                  {"name":"br","translation":[0,1,-1],"extras":{"mineassaultRole":"breech"}},
                  {"name":"mz","translation":[0,1,-9],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"lg","translation":[0,0.5,-2],"extras":{"mineassaultRole":"load_gate","mineassaultLift":0.1,
                    "mineassaultMouth":[0,0,0]}},
                  {"name":"ls","translation":[0,0.5,-2],"extras":{"mineassaultRole":"load_socket"}},
                  {"name":"hr","translation":[0,0.5,-2],"extras":{"mineassaultRole":"held_round",
                    "mineassaultRoundBase":[0,0,0.3],"mineassaultRoundNose":[0,0,-0.3]}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        float[] hand = key(new Vector3f(0, 0.05F, -0.3F), new Quaternionf());
        GltfAnimation clip = new GltfAnimation("cycle", List.of(new MotionBinding.Track(new float[]{0, 1},
                new float[][]{hand, hand}, NodeTable.TRS_STRIDE)), 1);
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.CYCLE,
                Ids.parse("t:g"), "cycle", 0, 1, 1);
        GltfAnimation bound = MotionBinding.bind(def, MotionRig.read(sourceObj, ModelFrames.read(sourceObj)),
                GltfPaletteLayout.ofNodes(sourceTable), clip, MotionTargetRig.read(targetObj, ModelFrames.read(targetObj)),
                SemanticRig.read(targetObj, ModelFrames.read(targetObj)), targetTable, rest(targetTable), MPU).animation();
        Matrix4f[] posed = rest(targetTable);
        GltfPose.evaluate(GltfPaletteLayout.ofNodes(targetTable), bound, 0.5F, posed);
        assertNear(new Vector3f(0, 0.5F, -4), point(posed, targetTable, "hl"));
    }

    @Test
    void unkeyedBoltStaysFreeForTheLockedBackLayer() {
        String sourceJson = """
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v2"}},"nodes":[
                  {"name":"w","children":[1,2,3],"extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"b","extras":{"mineassaultMotionChannel":"bolt","mineassaultMotionOrigin":[0,0,0]}},
                  {"name":"r","extras":{"mineassaultMotionChannel":"hand_right"}},
                  {"name":"cr","extras":{"mineassaultMotionContact":"grip_right"}}]}
                """;
        String targetJson = """
                {"nodes":[
                  {"name":"root","children":[1,2,3],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"hr","extras":{"mineassaultMotionTarget":"hand_right"}},
                  {"name":"gr","extras":{"mineassaultRole":"grip_right"}},
                  {"name":"bolt","extras":{"mineassaultRole":"bolt"}}]}
                """;
        JsonObject sourceObj = JsonParser.parseString(sourceJson).getAsJsonObject();
        JsonObject targetObj = JsonParser.parseString(targetJson).getAsJsonObject();
        NodeTable sourceTable = table(sourceObj);
        NodeTable targetTable = table(targetObj);
        float[] rest = key(new Vector3f(), new Quaternionf());
        MotionDef def = new MotionDef(Ids.parse("t:m"), Ids.parse("t:f"), GunAction.DRAW,
                Ids.parse("t:g"), "draw", 0, 1, 1);
        for (boolean keyed : new boolean[]{false, true}) {
            GltfAnimation clip = new GltfAnimation("draw", List.of(new MotionBinding.Track(new float[]{0, 1},
                    new float[][]{rest, rest}, (keyed ? 1 : 2) * NodeTable.TRS_STRIDE)), 1);
            GltfAnimation bound = MotionBinding.bind(def, MotionRig.read(sourceObj, ModelFrames.read(sourceObj)),
                    GltfPaletteLayout.ofNodes(sourceTable), clip,
                    MotionTargetRig.read(targetObj, ModelFrames.read(targetObj)),
                    SemanticRig.read(targetObj, ModelFrames.read(targetObj)), targetTable, rest(targetTable), MPU).animation();
            int bolt = targetTable.slotOfName("bolt");
            assertEquals(keyed, bound.drivers().stream().anyMatch(d -> targetTable.slotOfOffset(d.offset()) == bolt));
        }
    }

    @Test
    void roundHiddenAtEveryKeyIsNotShown() {
        float[] seen = key(new Vector3f(), new Quaternionf()), gone = seen.clone();
        for (int k = 7; k < 10; k++) gone[k] = 0;
        int at = 2 * NodeTable.TRS_STRIDE;
        var hidden = new GltfAnimation("a", List.of(new MotionBinding.Track(new float[]{0, 1}, new float[][]{gone, gone}, at)), 1);
        var taken = new GltfAnimation("b", List.of(new MotionBinding.Track(new float[]{0, 1}, new float[][]{gone, seen}, at)), 1);
        assertFalse(MotionBinding.shows(hidden, 2));
        assertTrue(MotionBinding.shows(taken, 2));
        assertFalse(MotionBinding.shows(taken, 1));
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

    /** The chambered rim has one source of truth: {@code chamber_seat}, else the held round's extras. */
    @Test
    void chamberRimPrefersTheSeat() {
        String nodes = """
                {"nodes":[{"name":"r","children":[1,2],"extras":{"mineassaultRole":"root"}},
                  {"name":"h","translation":[0,1,0],"extras":{"mineassaultRole":"held_round",
                   "mineassaultRoundBase":[0,0,0],"mineassaultRoundNose":[0,0,-1],"mineassaultChamberRim":[0,0,2]}},
                  {"name":"s","translation":[0,3,4]%s}]}
                """;
        for (boolean seat : new boolean[]{false, true}) {
            JsonObject json = JsonParser.parseString(nodes.formatted(
                    seat ? ",\"extras\":{\"mineassaultRole\":\"chamber_seat\"}" : "")).getAsJsonObject();
            NodeTable table = table(json);
            assertNear(seat ? new Vector3f(0, 3, 4) : new Vector3f(0, 1, 2), MotionBinding.chamberRim(
                    SemanticRig.read(json, ModelFrames.read(json)), table, rest(table), new Matrix4f()));
        }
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

    @Test
    void magHoldRidesOnlyNearTheMagazineAxis() {
        Vector3f straight = new Vector3f(0, -0.104F, 0);
        assertEquals(1, MotionBinding.magHold(new Vector3f(-0.01F, -0.078F, 0.006F), straight), 1e-6);
        assertEquals(1, MotionBinding.magHold(new Vector3f(0, -0.12F, 0), straight), 1e-6);
        assertEquals(0, MotionBinding.magHold(new Vector3f(-0.085F, -0.065F, -0.087F), straight), 1e-6);
        assertEquals(0.5F, MotionBinding.magHold(new Vector3f(0.07F, -0.05F, 0), straight), 1e-6);
        // curved (AK): hand on the forward-swept base rides; off the straight axis by 0.08 m
        Vector3f curved = new Vector3f(0, -0.192F, -0.081F);
        assertEquals(1, MotionBinding.magHold(new Vector3f(0.01F, -0.17F, -0.1F), curved), 1e-6);
        assertEquals(0, MotionBinding.magHold(new Vector3f(0.01F, -0.17F, -0.1F), new Vector3f(0, -0.192F, 0)), 1e-6);
    }
}
