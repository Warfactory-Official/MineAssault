package com.wf.mineassault.client.view;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseChannel;
import com.wf.gemrender.gltf.blend.AdditiveReference;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.morph.GltfMorphLayout;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import com.wf.gemrender.vendor.mcgltf.animation.LinearInterpolatedChannel;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Render-side crossfade wiring. */
class GunRigTest {
    private static final String BENCH = System.getProperty("mineassault.bench.blend", "");

    /** Two nodes at rest origin; clip {@code name} holds node 0 at {@code t}. */
    static GltfAnimation hold(String name, float[] t) {
        return new GltfAnimation(name, List.of(new PoseChannel(
                new LinearInterpolatedChannel(new float[]{0, 1}, new float[][]{t, t}), 0, 3)), 1);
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
        GunRig.blend(table, new AnimationBlend(1 + GunAnimator.MAX_FADES), s, clips::get, null, null, out,
                new BlendEvaluator.Scratch());
        assertEquals(0.75F, out[0], 1e-6, "outgoing layer at 0.75");
        assertEquals(0.5F, out[1], 1e-6, "incoming layer at 0.25");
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
        GunRig.blend(table, new AnimationBlend(3), s, clips::get, AdditiveReference.frame(table, legs, 0), null, out,
                new BlendEvaluator.Scratch());
        assertEquals(2, out[1], 1e-6, "base clip kept");
        assertEquals(5, out[10], 1e-6, "leg rest");
        assertEquals(2, out[11], 1e-6, "leg half deployed");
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
                    GunRig.blend(table, blend, s, clips::get, bipodRef, selectorRef, state, bs);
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
}
