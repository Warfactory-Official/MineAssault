package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code -PcheckClips=<old packs>|<new packs>}: every gun segment (animations + layers) of the old pack vs its split
 * counterpart, through GemRender's own importer + channels: node state at 9 points per window (vs the source's range
 * over +-4 ulp of its time: float32 clock on long timelines; rotation up to sign), driven-node mask, duration ->
 * {@code build/clip-check.txt};
 * any excess > {@link #TOLERANCE} or other mismatch fails.
 */
class ClipSplitCheckTest {
    static final float TOLERANCE = 1e-4F;
    private static final String DIRS = System.getProperty("mineassault.checkClips", "");
    private static final Path OUT = Path.of(System.getProperty("mineassault.checkPacksOut", "build/pack-check.txt"))
            .resolveSibling("clip-check.txt");

    record Model(NodeTable table, Map<String, GltfAnimation> clips) {
    }

    /** GemRender {@code GltfImporter} map + {@code GunRig} {@code "*"}. */
    static Model model(Path glb) throws IOException {
        GltfModel gltf = new GltfModelReader().read(glb);
        NodeTable table = NodeTable.of(gltf.getNodeModels());
        Map<String, GltfAnimation> clips = new LinkedHashMap<>();
        for (AnimationModel a : gltf.getAnimationModels()) {
            var bindings = GltfAnimationCreator.createGltfAnimation(a);
            if (bindings.isEmpty()) {
                continue;
            }
            String name = a.getName() == null || a.getName().isBlank() ? "animation" + clips.size() : a.getName();
            clips.put(name, GltfAnimation.of(name, bindings, table));
        }
        List<PoseDriver> all = new ArrayList<>();
        float longest = 0;
        for (GltfAnimation c : clips.values()) {
            all.addAll(c.drivers());
            longest = Math.max(longest, c.duration());
        }
        clips.put("*", new GltfAnimation("*", all, longest));
        return new Model(table, clips);
    }

    static List<JsonObject> segments(JsonElement e) {
        List<JsonObject> out = new ArrayList<>();
        if (e instanceof JsonArray a) {
            a.forEach(x -> out.add(x.getAsJsonObject()));
        } else {
            out.add(e.getAsJsonObject());
        }
        return out;
    }

    /** key -> segments of {@code animations} and {@code layers.<name>.<part>}. */
    static Map<String, List<JsonObject>> refs(JsonObject def) {
        Map<String, List<JsonObject>> out = new LinkedHashMap<>();
        if (def.get("animations") instanceof JsonObject a) {
            a.entrySet().forEach(en -> out.put(en.getKey(), segments(en.getValue())));
        }
        if (def.get("layers") instanceof JsonObject layers) {
            layers.entrySet().forEach(l -> {
                for (String part : List.of("enter", "loop", "exit")) {
                    JsonElement p = l.getValue().getAsJsonObject().get(part);
                    if (p != null) {
                        out.put(l.getKey() + "." + part, segments(p));
                    }
                }
            });
        }
        return out;
    }

    /** q == -q: each node's rotation in b flipped onto a's hemisphere (re-exported clips may flip every key). */
    static void hemisphere(float[] a, float[] b, int nodes) {
        for (int j = 0; j < nodes; j++) {
            int r = j * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            if (a[r] * b[r] + a[r + 1] * b[r + 1] + a[r + 2] * b[r + 2] + a[r + 3] * b[r + 3] < 0) {
                for (int i = r; i < r + 4; i++) {
                    b[i] = -b[i];
                }
            }
        }
    }

    static Path asset(Path pack, String rl) {
        String[] p = rl.split(":", 2);
        return pack.resolve("assets").resolve(p[0]).resolve(p[1]);
    }

    static float t(JsonObject s, float f) {
        float start = s.get("start").getAsFloat(), end = s.get("end").getAsFloat();
        return s.has("reverse") && s.get("reverse").getAsBoolean() ? end - f * (end - start) : start + f * (end - start);
    }

    static float duration(JsonObject s) {
        float speed = s.has("speed") ? s.get("speed").getAsFloat() : 1;
        float start = s.get("start").getAsFloat(), end = s.get("end").getAsFloat();
        return start == end ? 1 / speed : (end - start) / speed;
    }

    @Test
    void splitClipsPoseLikeTheSource() throws IOException {
        assumeTrue(!DIRS.isEmpty(), "set -PcheckClips=<old>|<new>");
        String[] dirs = DIRS.split("\\|");
        Path oldRoot = Path.of(dirs[0]), newRoot = Path.of(dirs[1]);
        StringBuilder report = new StringBuilder();
        List<String> problems = new ArrayList<>();
        try (Stream<Path> packs = Files.list(newRoot)) {
            for (Path newPack : packs.filter(p -> Files.isRegularFile(p.resolve("pack.mcmeta"))
                    && Files.isDirectory(p.resolve("mineassault"))).sorted().toList()) {
                Path oldPack = oldRoot.resolve(newPack.getFileName().toString());
                float worst = 0;
                int samples = 0, segmentsChecked = 0;
                Map<Path, Model> oldModels = new LinkedHashMap<>(), newModels = new LinkedHashMap<>();
                List<Path> defs;
                try (Stream<Path> s = Files.walk(newPack.resolve("mineassault"))) {
                    defs = s.filter(p -> p.toString().endsWith(".json") && p.getParent().toString().contains("/guns"))
                            .sorted().toList();
                }
                for (Path newDef : defs) {
                    Path oldDef = oldPack.resolve(newPack.relativize(newDef));
                    JsonObject nd = JsonParser.parseString(Files.readString(newDef)).getAsJsonObject();
                    JsonObject od = JsonParser.parseString(Files.readString(oldDef)).getAsJsonObject();
                    if (!nd.has("model")) {
                        continue;
                    }
                    Model om = oldModels.computeIfAbsent(asset(oldPack, od.get("model").getAsString()), p -> load(p));
                    Model nm = newModels.computeIfAbsent(asset(newPack, nd.get("model").getAsString()), p -> load(p));
                    Map<String, List<JsonObject>> oldRefs = refs(od), newRefs = refs(nd);
                    String where = newPack.getFileName() + " " + newDef.getFileName();
                    if (!oldRefs.keySet().equals(newRefs.keySet())) {
                        problems.add(where + ": actions " + oldRefs.keySet() + " != " + newRefs.keySet());
                        continue;
                    }
                    for (var en : oldRefs.entrySet()) {
                        List<JsonObject> os = en.getValue(), ns = newRefs.get(en.getKey());
                        for (int i = 0; i < os.size(); i++) {
                            JsonObject o = os.get(i), n = ns.get(i);
                            String at = where + " " + en.getKey() + "[" + i + "]";
                            GltfAnimation oc = om.clips().get(o.get("clip").getAsString());
                            GltfAnimation nc = nm.clips().get(n.get("clip").getAsString());
                            if (oc == null || nc == null) {
                                problems.add(at + ": clip missing " + o.get("clip") + " / " + n.get("clip"));
                                continue;
                            }
                            BlendMask ob = BlendMask.drivenBy(om.table(), oc), nb = BlendMask.drivenBy(nm.table(), nc);
                            List<String> diff = new ArrayList<>();
                            for (int j = 0; j < om.table().nodeCount(); j++) {
                                if (ob.weight(j) != nb.weight(j)) {
                                    diff.add(om.table().nodeName(j) + " " + ob.weight(j) + "->" + nb.weight(j));
                                }
                            }
                            if (!diff.isEmpty()) {
                                problems.add(at + ": driven nodes differ " + diff);
                            }
                            if (Math.abs(duration(o) - duration(n)) > 1e-5F) {
                                problems.add(at + ": duration " + duration(o) + " != " + duration(n));
                            }
                            for (int k = 0; k <= 8; k++) {
                                float to = t(o, k / 8F);
                                float eps = 4 * Math.ulp(Math.max(Math.abs(to), 1));
                                float[] a = om.table().newScratch(), lo = om.table().newScratch(),
                                        hi = om.table().newScratch(), b = nm.table().newScratch();
                                oc.apply(to, a);
                                oc.apply(to - eps, lo);
                                oc.apply(to + eps, hi);
                                nc.apply(t(n, k / 8F), b);
                                hemisphere(a, b, om.table().nodeCount());
                                float d = 0;
                                for (int j = 0; j < a.length; j++) {
                                    float min = Math.min(a[j], Math.min(lo[j], hi[j]));
                                    float max = Math.max(a[j], Math.max(lo[j], hi[j]));
                                    d = Math.max(d, Math.max(0, Math.max(min - b[j], b[j] - max)));
                                }
                                if (d > TOLERANCE) {
                                    problems.add(String.format(Locale.ROOT, "%s at %d/8: %.3g", at, k, d));
                                }
                                worst = Math.max(worst, d);
                                samples++;
                            }
                            segmentsChecked++;
                        }
                    }
                }
                report.append(String.format(Locale.ROOT, "%s: %d segments, %d samples, max |state diff| %.3g%n",
                        newPack.getFileName(), segmentsChecked, samples, worst));
            }
        }
        problems.stream().limit(200).forEach(p -> report.append(p).append('\n'));
        Files.writeString(OUT, report);
        assertTrue(problems.isEmpty(), problems.size() + " problems; build/clip-check.txt");
    }

    private static Model load(Path p) {
        try {
            return model(p);
        } catch (IOException e) {
            throw new IllegalStateException(p + ": " + e, e);
        }
    }
}
