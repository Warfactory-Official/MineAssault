package com.wf.mineassault.view;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.*;
import com.wf.gemrender.gltf.blend.AdditiveReference;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.gemrender.gltf.morph.GltfMorphLayout;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import com.wf.gemrender.vendor.mcgltf.animation.LinearInterpolatedChannel;
import com.wf.mineassault.anim.GunAnimator;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Render-side crossfade wiring. */
class GunRigTest {
    @Test
    void rotorFollowsTheSpinAndNeverStrobesBackwards() {
        float barrel = (float) Math.PI / 3, rate = 50 * barrel;
        assertEquals(0.5F * rate / 240, GunRig.rotorTurn(0, 0.5F, 1 / 240F, rate, 0.4F * barrel), 1e-5F);
        assertEquals(1 + 0.4F * barrel, GunRig.rotorTurn(1, 1, 1 / 30F, rate, 0.4F * barrel), 1e-5F);
        assertEquals(2, GunRig.rotorTurn(2, 0, 1, rate, 0.4F * barrel), 1e-6F);
    }

    private static final String BENCH = System.getProperty("mineassault.bench.blend", "");

    /** Two nodes at rest origin; clip {@code name} holds node 0 at {@code t}. */
    static GltfAnimation hold(String name, float[] t) {
        return new GltfAnimation(name, List.of(new PoseChannel(
                new LinearInterpolatedChannel(new float[]{0, 1}, new float[][]{t, t}), 0, 3)), 1);
    }

    /** Gate turns while the held round lies over the port near the tube axis; drops once its rim passes the mouth. */
    @Test
    void gatePushFollowsTheRoundThroughThePort() {
        var held = new com.wf.mineassault.pack.SemanticRig.HeldRound(new Vector3f(0, 0, 0.02F), new Vector3f(0, 0, -0.05F), null);
        Vector3f mouth = new Vector3f(0, 0, 0.05F), socket = new Vector3f(), back = new Vector3f(0, 0, 1);
        java.util.function.Function<Vector3f, Float> push = at -> GunRig.gatePush(new Matrix4f().translation(at), held,
                mouth, socket, back, 1, new Vector3f(), new Vector3f());
        assertEquals(1, push.apply(new Vector3f(0, 0, 0.1F)), 1e-6F, "whole round over the port");
        assertEquals(0.5F, push.apply(new Vector3f(0, 0, 0.032F)), 1e-3F, "rim 2 mm behind the mouth");
        assertEquals(0, push.apply(new Vector3f(0, 0, 0.0F)), 1e-6F, "rim past the mouth: latched");
        assertEquals(0, push.apply(new Vector3f(0.05F, 0, 0.1F)), 1e-6F, "beside the port");
        assertEquals(0, push.apply(new Vector3f(0, 0, 0.3F)), 1e-6F, "behind the port");
    }

    @Test
    void outgoingLayersReachTheNodeState() {
        NodeTable table = NodeTable.ofNodes(new String[]{"n0", "n1"}, new int[]{-1, 0}, new float[]{
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1});
        Map<String, GltfAnimation> clips = Map.of("in", hold("in", new float[]{0, 2, 0}),
                "out", hold("out", new float[]{1, 0, 0}));
        GunAnimator.Sample s = new GunAnimator.Sample();
        s.clip = "in";
        s.time = 0.5F;
        s.weight = 0.25F;
        s.fromCount = 1;
        s.fromClip[0] = "out";
        s.fromTime[0] = 0.5F;
        s.fromWeight[0] = 0.75F;
        float[] out = table.newScratch();
        GunRig.blend(table, new AnimationBlend(1 + GunAnimator.MAX_FADES), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null, null, null, null, null, out,
                new BlendEvaluator.Scratch());
        assertEquals(0.75F, out[0], 1e-6, "outgoing layer at 0.75");
        assertEquals(0.5F, out[1], 1e-6, "incoming layer at 0.25");
    }

    /** Loading steps that meet: the hand is on its clip from the first frame; 2 apart: that gap alone fades. */
    @Test
    void handKeepsItsClipsPaceThroughTheFade() {
        float outgoing = 5, start = 5, now = 9, share = 0.75F;
        float[] pose = {share * outgoing + (1 - share) * now, 0, 0};
        GunRig.carry(pose, 0, new float[]{start, 0, 0}, 0, new float[]{now, 0, 0}, share);
        assertEquals(now, pose[0], 1e-5F);
        pose[0] = share * (outgoing + 2) + (1 - share) * now;
        GunRig.carry(pose, 0, new float[]{start, 0, 0}, 0, new float[]{now, 0, 0}, share);
        assertEquals(now + share * 2, pose[0], 1e-5F);
    }

    /** Masked sprint: lerped in by its weight on the mask only; outgoing layers keep their share elsewhere. */
    @Test
    void sprintLayerOnlyOnItsNodes() {
        NodeTable table = NodeTable.ofNodes(new String[]{"n0", "root"}, new int[]{-1, 0}, new float[]{
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1});
        Map<String, GltfAnimation> clips = Map.of("in", both("in", 2), "out", both("out", 6), "run", both("run", 10));
        GunAnimator.Sample s = new GunAnimator.Sample();
        s.clip = "in";
        s.time = 0.5F;
        s.weight = 0.5F;
        s.fromCount = 1;
        s.fromClip[0] = "out";
        s.fromTime[0] = 0.5F;
        s.fromWeight[0] = 0.5F;
        s.sprintClip = "run";
        s.sprintTime = 0.5F;
        s.sprintWeight = 0.25F;
        BlendMask mask = BlendMask.nodes(table, "root");
        float[] out = table.newScratch();
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null, null, null, mask, mask.complement(table), out,
                new BlendEvaluator.Scratch());
        assertEquals(4, out[0], 1e-5, "unmasked node: base blend only");
        assertEquals(0.75F * 4 + 0.25F * 10, out[10], 1e-5, "masked node: lerp base -> sprint by weight");
        s.sprintWeight = 1;
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null, null, null, mask, mask.complement(table), out,
                new BlendEvaluator.Scratch());
        assertEquals(4, out[0], 1e-5, "full sprint: unmasked node untouched");
        assertEquals(10, out[10], 1e-5, "full sprint: masked node = sprint clip");
        s.sprintClip = null;
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null, null, null, mask, mask.complement(table), out,
                new BlendEvaluator.Scratch());
        assertEquals(4, out[10], 1e-5, "no layer: base");
    }

    /** Fire overlay: replaces only the nodes its clip drives; the base keeps the rest (no pose reset). */
    @Test
    void fireOverlayOnlyOnDrivenNodes() {
        NodeTable table = NodeTable.ofNodes(new String[]{"n0", "bolt"}, new int[]{-1, 0}, new float[]{
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1});
        float[] t = {7, 0, 0};
        Map<String, GltfAnimation> clips = Map.of("idle", both("idle", 3), "shot", new GltfAnimation("shot",
                List.of(new PoseChannel(new LinearInterpolatedChannel(new float[]{0, 1}, new float[][]{t, t}), 10, 3)),
                1));
        GunAnimator.Sample s = new GunAnimator.Sample();
        s.clip = "idle";
        s.time = 0.5F;
        s.fireClip = "shot";
        s.fireTime = 0.5F;
        s.fireWeight = 1;
        float[] out = table.newScratch();
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null,
                null, null, null, null, out, new BlendEvaluator.Scratch());
        assertEquals(3, out[0], 1e-5, "undriven node: base");
        assertEquals(7, out[10], 1e-3, "driven node: shot");
        s.fireWeight = 0.5F;
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null,
                null, null, null, null, out, new BlendEvaluator.Scratch());
        assertEquals(5, out[10], 1e-5, "cover 0.5: halfway");
    }

    /** Clip {@code name} holds both nodes at x = {@code x}. */
    static GltfAnimation both(String name, float x) {
        float[] t = {x, 0, 0};
        return new GltfAnimation(name, List.of(
                new PoseChannel(new LinearInterpolatedChannel(new float[]{0, 1}, new float[][]{t, t}), 0, 3),
                new PoseChannel(new LinearInterpolatedChannel(new float[]{0, 1}, new float[][]{t, t}), 10, 3)), 1);
    }

    /** Bipod layer: its motion from its first frame added over whatever the override blend holds. */
    @Test
    void bipodLayerAddsOverTheBlend() {
        NodeTable table = NodeTable.ofNodes(new String[]{"n0", "n1"}, new int[]{-1, 0}, new float[]{
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
                5, 0, 0, 0, 0, 0, 1, 1, 1, 1});
        GltfAnimation legs = new GltfAnimation("legs", List.of(new PoseChannel(new LinearInterpolatedChannel(
                new float[]{0, 1}, new float[][]{{5, 0, 0}, {5, 4, 0}}), 10, 3)), 1);
        Map<String, GltfAnimation> clips = Map.of("in", hold("in", new float[]{0, 2, 0}), "legs", legs);
        GunAnimator.Sample s = new GunAnimator.Sample();
        s.clip = "in";
        s.time = 0.5F;
        s.bipodClip = "legs";
        s.bipodTime = 0.5F;
        float[] out = table.newScratch();
        GunRig.blend(table, new AnimationBlend(3), s, clips::get, c -> GunRig.driven(table, clips.get(c)), AdditiveReference.frame(table, legs, 0), null, null, null, null, out,
                new BlendEvaluator.Scratch());
        assertEquals(2, out[1], 1e-6, "base clip kept");
        assertEquals(5, out[10], 1e-6, "leg rest");
        assertEquals(2, out[11], 1e-6, "leg half deployed");
    }

    @Test
    void persistentAdditiveLayerAddsItsPoseOverShotAction() {
        NodeTable table = NodeTable.ofNodes(new String[]{"barrel"}, new int[]{-1}, new float[]{
                0, 0, 0, 0, 0, 0, 1, 1, 1, 1});
        GltfAnimation base = hold("fire", new float[]{3, 0, 0});
        GltfAnimation spin = new GltfAnimation("spin", List.of(new PoseChannel(new LinearInterpolatedChannel(
                new float[]{0, 1}, new float[][]{{0, 0, 0}, {0, 2, 0}}), 0, 3)), 1);
        Map<String, GltfAnimation> clips = Map.of("fire", base, "spin", spin);
        GunAnimator.Sample s = new GunAnimator.Sample();
        s.clip = "fire";
        s.stateLayerCount = 1;
        s.stateLayerName[0] = "firing";
        s.stateLayerClip[0] = "spin";
        s.stateLayerTime[0] = 0.5F;
        s.stateLayerWeight[0] = 1;
        s.stateLayerAdditive[0] = true;
        float[] out = table.newScratch();
        AdditiveReference reference = AdditiveReference.frame(table, spin, 0);
        GunRig.blend(table, new AnimationBlend(2), s, clips::get, c -> GunRig.driven(table, clips.get(c)), null, null, Map.of("firing", reference), null, null, out,
                new BlendEvaluator.Scratch());
        assertEquals(3, out[0], 1e-6, "shot action remains the base");
        assertEquals(1, out[1], 1e-6, "barrel spin is layered at half clip time");
    }

    /**
     * {@code -PblendBench=<gltf>}: ns per {@link GunRig#blend} + palette compose, single clip vs 2 / 7 layers, the
     * glTF's first clip at spread times; + additive {@code ma_bipod} / {@code ma_selector} when the glTF has them ->
     * {@code build/blend-bench.md}. Buffer {@code extras.resourceLocation}
     * dropped (resolves through a live Minecraft).
     */
    @Test
    void bench() throws IOException {
        assumeTrue(!BENCH.isEmpty(), "set -PblendBench=<gltf>");
        Path src = Path.of(BENCH).toAbsolutePath();
        JsonObject json = JsonParser.parseString(Files.readString(src)).getAsJsonObject();
        for (JsonElement b : json.getAsJsonArray("buffers")) {
            JsonObject o = b.getAsJsonObject();
            o.remove("extras");
            o.addProperty("uri", src.resolveSibling(o.get("uri").getAsString()).toUri().toString());
        }
        Path copy = Files.createTempFile("bench", ".gltf");
        Files.writeString(copy, json.toString());
        GltfModel gltf = new GltfModelReader().read(copy);
        Files.delete(copy);
        NodeTable table = NodeTable.of(gltf.getNodeModels());
        AnimationModel anim = gltf.getAnimationModels().getFirst();
        GltfAnimation clip = GltfAnimation.of("c", GltfAnimationCreator.createGltfAnimation(anim), table);
        GltfPaletteLayout layout = GltfPaletteLayout.ofNodes(table);
        Matrix4f[] palette = new Matrix4f[layout.size()];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = new Matrix4f();
        }
        Map<String, GltfAnimation> clips = new HashMap<>();
        clips.put("c", clip);
        AnimationBlend blend = new AnimationBlend(1 + GunAnimator.MAX_FADES);
        BlendEvaluator.Scratch bs = new BlendEvaluator.Scratch();
        GltfPose.Scratch ps = new GltfPose.Scratch();
        float[] state = table.newScratch();
        StringBuilder r = new StringBuilder(String.format(Locale.ROOT,
                "%s: %d nodes, %d drivers, %.2f s\n\n| layers | ns/frame | x single |\n|---:|---:|---:|\n",
                src.getFileName(), table.nodeCount(), clip.drivers().size(), clip.duration()));
        AdditiveReference bipodRef = null, selectorRef = null;
        for (AnimationModel a : gltf.getAnimationModels()) {
            if ("ma_bipod".equals(a.getName()) || "ma_selector".equals(a.getName())) {
                GltfAnimation c = GltfAnimation.of(a.getName(), GltfAnimationCreator.createGltfAnimation(a), table);
                clips.put(a.getName(), c);
                if (a.getName().equals("ma_bipod")) {
                    bipodRef = AdditiveReference.frame(table, c, 0);
                } else {
                    selectorRef = AdditiveReference.frame(table, c, 0);
                }
            }
        }
        double base = 0;
        for (int layers : new int[]{1, 2, 7, -1}) {
            if (layers < 0 && (bipodRef == null || selectorRef == null)) {
                break;
            }
            GunAnimator.Sample s = new GunAnimator.Sample();
            if (layers < 0) {
                s.bipodClip = "ma_bipod";
                s.bipodTime = 0.3F;
                s.selectorClip = "ma_selector";
                s.selectorTime = 0.2F;
            }
            int drawn = Math.max(1, layers);
            s.clip = "c";
            s.weight = 1F / drawn;
            s.fromCount = drawn - 1;
            for (int i = 0; i < s.fromCount; i++) {
                s.fromClip[i] = "c";
                s.fromWeight[i] = 1F / drawn;
            }
            double best = Double.MAX_VALUE;
            for (int round = 0; round < 7; round++) {
                int n = 2000;
                long t0 = System.nanoTime();
                for (int k = 0; k < n; k++) {
                    s.time = (k % 97) * clip.duration() / 97;
                    for (int i = 0; i < s.fromCount; i++) {
                        s.fromTime[i] = ((k + 13 * (i + 1)) % 97) * clip.duration() / 97;
                    }
                    GunRig.blend(table, blend, s, clips::get, c -> GunRig.driven(table, clips.get(c)), bipodRef, selectorRef, null, null, null, state, bs);
                    GltfPose.evaluate(layout, state, palette, GltfMorphLayout.NONE, null, ps);
                }
                best = Math.min(best, (System.nanoTime() - t0) / (double) n);
            }
            if (layers == 1) {
                base = best;
            }
            r.append(String.format(Locale.ROOT, "| %s | %.0f | %.2f |\n",
                    layers < 0 ? "1 + bipod + selector" : String.valueOf(layers), best, best / base));
        }
        Files.writeString(Path.of(System.getProperty("mineassault.bench.out")), r);
        System.out.print(r);
    }

    /** Nodes at rest (identity TRS); {@code parents} per node. */
    static NodeTable nodes(String[] names, int[] parents) {
        float[] trs = new float[names.length * NodeTable.TRS_STRIDE];
        for (int i = 0; i < names.length; i++) {
            trs[i * NodeTable.TRS_STRIDE + NodeTable.ROTATION + 3] = 1;
            for (int a = 0; a < 3; a++) {
                trs[i * NodeTable.TRS_STRIDE + NodeTable.SCALE + a] = 1;
            }
        }
        return NodeTable.ofNodes(names, parents, trs);
    }

    /**
     * Body along model +X (view -Z through {@code aligned}, 0.5 view units / model unit), 24 units x 0.04 m: length
     * 0.96 m, butt = rear face centre; hidden boxes left out; BUTT role wins; no body => throws.
     */
    @Test
    void buttAndBodyLength() {
        Matrix4f[] ref = {new Matrix4f(), new Matrix4f(), new Matrix4f().translation(-11, -1, 0)};
        SkinnedBounds b = new SkinnedBounds.Builder()
                .addBox(0, -12, -2, -1, 12, 2, 1)
                .addBox(1, -30, -1, -1, -12, 1, 1)
                .build();
        Matrix4f aligned = new Matrix4f().rotateY((float) Math.PI / 2).scale(0.5F).translate(0, -2, 0);
        Vector3f butt = new Vector3f();
        float len = GunRig.deriveButt(b, ref, new int[]{1}, -1, aligned, 0.04F, butt, "t");
        assertEquals(0.96F, len, 1e-5F, "body length, m");
        assertTrue(butt.distance(-12, 0, 0) < 1e-5F, "rear face centre: " + butt);
        assertEquals(0.96F, GunRig.deriveButt(b, ref, new int[]{1}, 2, aligned, 0.04F, butt, "t"), 1e-5F);
        assertTrue(butt.distance(-11, -1, 0) < 1e-6F, "butt role: " + butt);
        SkinnedBounds hiddenOnly = new SkinnedBounds.Builder().addBox(1, -1, -1, -1, 1, 1, 1).build();
        assertThrows(IllegalStateException.class,
                () -> GunRig.deriveButt(hiddenOnly, ref, new int[]{1}, 2, aligned, 0.04F, new Vector3f(), "t"));
    }

    @Test
    void extractorIsFullyOutAsTheCasesLeave() {
        float d = 1.033F;
        assertEquals(0, GunRig.extraction(0.9F, d), 1e-6F);
        assertEquals(0, GunRig.extraction(d - GunRig.EXTRACT_PUSH, d), 1e-6F, "stroke starts at 0.967");
        assertEquals(GunRig.EXTRACT, GunRig.extraction(d, d), 1e-6F);
        assertEquals(GunRig.EXTRACT, GunRig.extraction(1.1F, d), 1e-6F, "held");
        assertEquals(0, GunRig.extraction(1.17F, d), 1e-6F, "home by 1.167");
    }

    @Test
    void heldRoundModelRunsFromItsRimToItsTip() {
        org.joml.Vector3f base = new org.joml.Vector3f(0.1F, 0, 0.3F), nose = new org.joml.Vector3f(0.1F, 0, -0.4F);
        org.joml.Matrix4f m = GunRig.alignRound(base, nose, 0.1F, new org.joml.Matrix4f());
        assertTrue(m.transformPosition(new org.joml.Vector3f()).distance(base) < 1e-5F, "rim");
        assertTrue(m.transformPosition(new org.joml.Vector3f(0, 0, 0.07F)).distance(nose) < 1e-5F,
                "70 mm = 0.7 units at 0.1 m per unit");
    }
}
