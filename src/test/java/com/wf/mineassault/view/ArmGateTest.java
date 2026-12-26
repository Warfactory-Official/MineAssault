package com.wf.mineassault.view;

import com.google.gson.*;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.view.api.ArmViewPose;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 1P arm ratchet, every default gun x side against {@code src/test/arm-gate.json}: settled hip / ADS hold, injected bob +
 * kick, every family motion. Worse than baseline + {@link #TOLERANCE} => fails; gun absent from the baseline: worst
 * baseline value of that side. Intended change: {@code gradlew test --tests *ArmGateTest -ParmGateUpdate}, diff reviewed;
 * {@code -ParmGateUpdate=<gun>,...} ({@code ns:gun} or {@code gun}) measures and rewrites only those guns' rows.
 */
class ArmGateTest {
    private static final Path PACKS = Path.of(System.getProperty("mineassault.contentPacks", "content/packs"));
    private static final Path BASELINE = Path.of(System.getProperty("mineassault.armGate", "src/test/arm-gate.json"));
    private static final float FPS = 60;
    /** Settle: {@code dt} long => {@link ArmViewPose} relax done in a few frames. */
    private static final int SETTLE = 60;
    private static final float SETTLE_DT = 0.1F;
    private static final float TUCK = 0.05F, TUCK_DEG = 45, JUMP = 0.05F;

    /**
     * hip / ads: forearm off the bore + hand swing, deg; shoulder slide, m. bob / kick: elbow off a frozen-direction
     * solve, m. jumps: frames. tuck: frame share, worst motion. roll / cork: whole-arm / corkscrew, deg.
     */
    private static final Map<String, Float> TOLERANCE = Map.ofEntries(Map.entry("hipBore", 3F), Map.entry("adsBore", 3F),
            Map.entry("hipSwing", 3F), Map.entry("adsSwing", 3F), Map.entry("hipSlide", 0.01F),
            Map.entry("adsSlide", 0.01F), Map.entry("bob", 0.005F), Map.entry("kick", 0.005F), Map.entry("jumps", 2F),
            Map.entry("tuck", 0.05F), Map.entry("roll", 10F), Map.entry("cork", 10F), Map.entry("unbound", 0F));

    private static Path arms;

    @Test
    void armsHoldTheBaseline() throws IOException {
        arms = Files.createTempFile("player_arms", ".glb");
        try (InputStream in = ArmViewPose.class.getResourceAsStream("/assets/wflib/models/arms/player_arms.glb")) {
            Files.write(arms, in.readAllBytes());
        }
        try {
            run();
        } finally {
            Files.delete(arms);
        }
    }

    private static void run() throws IOException {
        String update = System.getProperty("mineassault.armGateUpdate", "");
        List<String> only = update.isEmpty() || update.equals("all") ? List.of() : List.of(update.split(","));
        Map<String, Map<String, Float>> measured = new TreeMap<>();
        for (Path file : guns()) {
            String id = file.getParent().getParent().getFileName() + ":" + file.getFileName().toString().replace(".json", "");
            if (only.isEmpty() || only.stream().anyMatch(g -> id.equals(g) || id.endsWith(":" + g))) measure(file, measured);
        }
        if (!only.isEmpty()) {
            if (measured.size() != 2 * only.size()) throw new IOException("armGateUpdate guns " + only + " -> rows " + measured.keySet());
            JsonObject out = JsonParser.parseString(Files.readString(BASELINE)).getAsJsonObject();
            Map<String, JsonElement> rows = new TreeMap<>(out.asMap());
            measured.forEach((row, metrics) -> {
                JsonObject values = new JsonObject();
                metrics.forEach((k, v) -> values.addProperty(k, Math.round(v * 1000) / 1000F));
                rows.put(row, values);
            });
            JsonObject sorted = new JsonObject();
            rows.forEach(sorted::add);
            Files.writeString(BASELINE, new GsonBuilder().setPrettyPrinting().create().toJson(sorted) + "\n");
            return;
        }
        assertTrue(measured.size() > 200, "gun x side rows: " + measured.size());
        if (!update.isEmpty()) {
            JsonObject out = new JsonObject();
            measured.forEach((row, metrics) -> {
                JsonObject values = new JsonObject();
                metrics.forEach((k, v) -> values.addProperty(k, Math.round(v * 1000) / 1000F));
                out.add(row, values);
            });
            Files.writeString(BASELINE, new GsonBuilder().setPrettyPrinting().create().toJson(out) + "\n");
            return;
        }
        JsonObject baseline = JsonParser.parseString(Files.readString(BASELINE)).getAsJsonObject();
        Map<String, Float> worst = new TreeMap<>();
        for (var row : baseline.entrySet()) {
            String side = row.getKey().substring(row.getKey().lastIndexOf('/'));
            for (var metric : row.getValue().getAsJsonObject().entrySet()) {
                worst.merge(side + metric.getKey(), metric.getValue().getAsFloat(), Math::max);
            }
        }
        List<String> failed = new ArrayList<>();
        for (String row : baseline.keySet()) {
            if (!measured.containsKey(row)) failed.add(row + ": gone, update the baseline");
        }
        measured.forEach((row, metrics) -> {
            JsonObject before = baseline.getAsJsonObject(row);
            String side = row.substring(row.lastIndexOf('/'));
            metrics.forEach((metric, value) -> {
                float limit = before != null && before.has(metric) ? before.get(metric).getAsFloat()
                        : worst.getOrDefault(side + metric, 0F);
                if (value > limit + TOLERANCE.get(metric)) {
                    failed.add(String.format(Locale.ROOT, "%s %s %.3f > %.3f", row, metric, value, limit));
                }
            });
        });
        assertEquals(List.of(), failed, failed.size() + " arm metrics worse than src/test/arm-gate.json");
    }

    private static List<Path> guns() throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> packs = Files.list(PACKS)) {
            for (Path pack : packs.filter(p -> p.getFileName().toString().startsWith("ma_defaults_")).sorted().toList()) {
                try (Stream<Path> files = Files.walk(pack.resolve("mineassault"))) {
                    files.filter(f -> f.getParent().getFileName().toString().equals("guns")
                            && f.toString().endsWith(".json")).sorted().forEach(out::add);
                }
            }
        }
        return out;
    }

    private static JsonObject read(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    /** {@code ns:path} -> file in whichever pack carries it. */
    private static Path asset(String id) throws IOException {
        String[] parts = id.split(":", 2);
        try (Stream<Path> packs = Files.list(PACKS)) {
            return packs.map(p -> p.resolve("assets").resolve(parts[0]).resolve(parts[1])).filter(Files::isRegularFile)
                    .findFirst().orElseThrow(() -> new IOException("no asset " + id));
        }
    }

    private static Map<String, JsonObject> motions(String family) throws IOException {
        String[] parts = family.split(":", 2);
        Map<String, JsonObject> out = new TreeMap<>();
        try (Stream<Path> packs = Files.list(PACKS)) {
            for (Path pack : packs.sorted().toList()) {
                Path dir = pack.resolve("mineassault").resolve(parts[0]).resolve("motions").resolve(parts[1]);
                if (!Files.isDirectory(dir)) continue;
                try (Stream<Path> files = Files.list(dir)) {
                    for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                        JsonObject motion = read(file);
                        motion.addProperty("stem", file.getFileName().toString().replace(".json", ""));
                        out.putIfAbsent(motion.get("action").getAsString(), motion);
                    }
                }
            }
        }
        return out;
    }

    /** Body along z through rest globals, m: {@link WeaponPose#pistol} input. */
    private static float length(MotionTraceTest.Loaded model, float metres) {
        Matrix4f[] rest = MotionTraceTest.palette(model.layout().size());
        GltfPose.evaluate(model.layout(), model.clips().get(""), 0, rest);
        JsonArray nodes = model.json().getAsJsonArray("nodes"), meshes = model.json().getAsJsonArray("meshes"),
                accessors = model.json().getAsJsonArray("accessors");
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        Vector4f corner = new Vector4f();
        for (var entry : nodes) {
            JsonObject node = entry.getAsJsonObject();
            if (!node.has("mesh")) continue;
            Matrix4f world = rest[model.table().slotOfName(node.get("name").getAsString())];
            float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE}, max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
            for (var primitive : meshes.get(node.get("mesh").getAsInt()).getAsJsonObject().getAsJsonArray("primitives")) {
                JsonObject accessor = accessors.get(primitive.getAsJsonObject().getAsJsonObject("attributes")
                        .get("POSITION").getAsInt()).getAsJsonObject();
                for (int k = 0; k < 3; k++) {
                    min[k] = Math.min(min[k], accessor.getAsJsonArray("min").get(k).getAsFloat());
                    max[k] = Math.max(max[k], accessor.getAsJsonArray("max").get(k).getAsFloat());
                }
            }
            for (int c = 0; c < 8; c++) {
                world.transform(corner.set((c & 1) == 0 ? min[0] : max[0], (c & 2) == 0 ? min[1] : max[1],
                        (c & 4) == 0 ? min[2] : max[2], 1));
                lo = Math.min(lo, corner.z);
                hi = Math.max(hi, corner.z);
            }
        }
        return (hi - lo) * metres;
    }

    private static void measure(Path file, Map<String, Map<String, Float>> out) throws IOException {
        JsonObject gun = read(file);
        if (!gun.has("animationFamily") || !gun.has("model")) return;
        String id = file.getParent().getParent().getFileName() + ":" + file.getFileName().toString().replace(".json", "");
        Path glb = asset(gun.get("model").getAsString());
        JsonObject display = gun.has("display") ? gun.getAsJsonObject("display") : null;
        float metres = GunDef.MODEL_METRES_PER_UNIT * (display != null && display.has("thirdPerson")
                ? display.getAsJsonObject("thirdPerson").getAsJsonArray("scale").get(0).getAsFloat() : 1);
        JsonObject pose = gun.has("pose") ? gun.getAsJsonObject("pose") : new JsonObject();
        JsonArray hipOffset = pose.has("hip") && pose.getAsJsonObject("hip").has("offset")
                ? pose.getAsJsonObject("hip").getAsJsonArray("offset") : new JsonArray();
        if (hipOffset.isEmpty()) for (int k = 0; k < 3; k++) hipOffset.add(0);
        GunDef.Hold hold = pose.has("hold") ? GunDef.Hold.valueOf(pose.get("hold").getAsString().toUpperCase(Locale.ROOT)) : null;
        MotionTraceTest.Loaded model = MotionTraceTest.load(glb);
        SemanticRig semantic = SemanticRig.read(model.json(), ModelFrames.read(model.json()));
        boolean pistol = WeaponPose.pistol(length(model, metres), semantic.get(RigRole.BUTT) != null, hold);
        Map<String, Float> right = new TreeMap<>(), left = new TreeMap<>();
        List<Map<String, Float>> rows = List.of(right, left);
        rows.forEach(r -> r.put("unbound", 0F));
        Map<String, JsonObject> motions = motions(gun.get("animationFamily").getAsString());
        assertTrue(!motions.isEmpty(), id + ": no motions");
        for (var entry : motions.entrySet()) {
            JsonObject motion = entry.getValue();
            try {
                String action = entry.getKey();
                JsonObject holster = action.equals("draw") ? motions.get("takedown")
                        : action.startsWith("magIn") ? motions.get("reload" + action.substring(5)) : null;
                track(request(gun, glb, metres, hipOffset, pistol, motion, 0),
                        action.equals("takedown") || action.equals("unload")
                                || action.startsWith("reload") && motions.containsKey("magIn" + action.substring(6)),
                        holster == null ? null : request(gun, glb, metres, hipOffset, pistol, holster, 0), rows);
                if (entry.getKey().equals("inspect")) {
                    for (int a = 0; a < (hold == GunDef.Hold.HIP ? 1 : 2); a++) hold(request(gun, glb, metres, hipOffset, pistol, motion, a), a, rows);
                }
            } catch (RuntimeException e) {
                rows.forEach(r -> r.merge("unbound", 1F, Float::sum));
            }
        }
        out.put(id + "/right", right);
        out.put(id + "/left", left);
    }

    private static JsonObject request(JsonObject gun, Path glb, float metres, JsonArray hipOffset, boolean pistol,
                                      JsonObject motion, float ads) throws IOException {
        JsonObject motionJson = new JsonObject();
        motionJson.addProperty("glb", asset(motion.get("model").getAsString()).toString());
        motionJson.addProperty("id", motion.get("family").getAsString() + "/" + motion.get("stem").getAsString());
        for (String key : new String[]{"family", "action", "model", "clip", "start", "end"}) motionJson.add(key, motion.get(key));
        float speed = motion.has("speed") ? motion.get("speed").getAsFloat() : 1;
        motionJson.addProperty("speed", speed);
        JsonObject target = new JsonObject();
        target.addProperty("glb", glb.toString());
        target.addProperty("metresPerUnit", metres);
        target.addProperty("idleClip", "");
        target.addProperty("idleTime", 0);
        JsonObject view = new JsonObject();
        view.addProperty("ads", ads);
        view.addProperty("pistol", pistol);
        view.addProperty("carried", gun.has("pose") && gun.getAsJsonObject("pose").has("hold")
                && gun.getAsJsonObject("pose").get("hold").getAsString().equals("hip"));
        view.add("hipOffset", hipOffset);
        view.addProperty("armsGlb", arms.toString());
        JsonArray times = new JsonArray();
        float start = motion.get("start").getAsFloat(), end = motion.get("end").getAsFloat();
        int n = (int) Math.floor((end - start) * FPS / speed + 1e-4F);
        for (int i = 0; i <= n; i++) times.add(start + i * speed / FPS);
        if (start + n * speed / FPS < end - 1e-6F) times.add(end);
        if (motion.has("reverse") && motion.get("reverse").getAsBoolean()) {
            JsonArray reversed = new JsonArray();
            for (int i = times.size() - 1; i >= 0; i--) reversed.add(times.get(i));
            times = reversed;
        }
        JsonObject request = new JsonObject();
        request.add("motion", motionJson);
        request.add("target", target);
        request.add("view", view);
        request.add("clipTimes", times);
        return request;
    }

    private static Vector3f vec(JsonObject o, String key) {
        JsonArray a = o.getAsJsonArray(key);
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    private static void max(Map<String, Float> row, String key, float value) {
        row.merge(key, value, Math::max);
    }

    /** {@code request} after {@link #SETTLE} frames on its first / last pose. */
    private static MotionTraceTest.Run settled(JsonObject request, boolean first) throws IOException {
        JsonArray times = request.getAsJsonArray("clipTimes"), dt = new JsonArray();
        for (int i = 0; i < SETTLE; i++) dt.add(SETTLE_DT);
        dt.add(1 / FPS);
        request.getAsJsonObject("view").add("dt", dt);
        MotionTraceTest.Run run = new MotionTraceTest.Run(request);
        float t = times.get(first ? 0 : times.size() - 1).getAsFloat();
        for (int i = 0; i < SETTLE; i++) run.frame(t, false);
        return run;
    }

    /**
     * One motion in play order (game: Bend + twist persist): out of the hold ({@code fromHold}: ends elsewhere), out of
     * {@code holster} played whole, else settled on its own last pose.
     */
    private static void track(JsonObject request, boolean fromHold, @Nullable JsonObject holster,
                              List<Map<String, Float>> rows) throws IOException {
        JsonArray times = request.getAsJsonArray("clipTimes");
        MotionTraceTest.Run run;
        if (holster == null) {
            run = settled(request, fromHold);
        } else {
            MotionTraceTest.Run away = settled(holster, true);
            for (var time : holster.getAsJsonArray("clipTimes")) away.frame(time.getAsFloat(), false);
            JsonArray dt = new JsonArray();
            dt.add(1 / FPS);
            request.getAsJsonObject("view").add("dt", dt);
            run = new MotionTraceTest.Run(request).after(away);
        }
        Vector3f[] elbow = {null, null}, wrist = {null, null};
        int[] tucked = new int[2];
        for (var time : times) {
            JsonObject arms = run.frame(time.getAsFloat(), false).getAsJsonObject("arms");
            for (int side = 0; side < 2; side++) {
                JsonObject diag = arms.getAsJsonObject((side == 0 ? "right" : "left") + "Twist");
                Map<String, Float> row = rows.get(side);
                Vector3f e = vec(diag, "elbow"), w = vec(diag, "wrist"), s = vec(diag, "shoulder");
                if (elbow[side] != null) {
                    float de = e.distance(elbow[side]), dw = w.distance(wrist[side]);
                    if (de > JUMP && de > 4 * dw) row.merge("jumps", 1F, Float::sum);
                }
                elbow[side] = e;
                wrist[side] = w;
                if (e.z > 0 && w.z > 0) continue;  // behind the eye at any FOV
                float base = diag.get("base").getAsFloat();
                max(row, "roll", (float) Math.abs(Math.IEEEremainder(base, 360)));
                max(row, "cork", Math.abs(diag.get("roll").getAsFloat() - base));
                if (tucked(s, e, w)) tucked[side]++;
            }
        }
        for (int side = 0; side < 2; side++) {
            rows.get(side).putIfAbsent("jumps", 0F);
            max(rows.get(side), "tuck", tucked[side] / (float) times.size());
        }
    }

    private static boolean tucked(Vector3f shoulder, Vector3f elbow, Vector3f wrist) {
        Vector3f line = new Vector3f(wrist).sub(shoulder).normalize();
        Vector3f bend = new Vector3f(elbow).sub(shoulder);
        bend.fma(-bend.dot(line), line);
        Vector3f down = new Vector3f(0, -1, 0).fma(line.y, line);
        Vector3f out = new Vector3f(down).cross(line).mul(Math.signum(shoulder.x));
        return bend.length() > TUCK && Math.toDegrees(Math.atan2(-bend.dot(out), bend.dot(down))) > TUCK_DEG;
    }

    /** {@code inspect} first frame held at {@code ads} until settled; bob + kick about that hold. */
    private static void hold(JsonObject request, int ads, List<Map<String, Float>> rows) throws IOException {
        JsonArray dt = new JsonArray();
        dt.add(SETTLE_DT);
        request.getAsJsonObject("view").add("dt", dt);
        MotionTraceTest.Run run = new MotionTraceTest.Run(request);
        float t = request.getAsJsonArray("clipTimes").get(0).getAsFloat();
        JsonObject arms = null;
        for (int i = 0; i < SETTLE; i++) arms = run.frame(t, false).getAsJsonObject("arms");
        String prefix = ads == 0 ? "hip" : "ads";
        for (int side = 0; side < 2; side++) {
            JsonObject diag = arms.getAsJsonObject((side == 0 ? "right" : "left") + "Twist");
            Map<String, Float> row = rows.get(side);
            Vector3f wrist = vec(diag, "wrist"), elbow = vec(diag, "elbow"), solved = vec(diag, "shoulder");
            Vector3f rest = request.getAsJsonObject("view").get("pistol").getAsBoolean()
                    ? ArmViewPose.shoulder(side == 1, new Vector3f()) : ArmViewPose.stance(side == 1, ads, new Vector3f());
            Vector3f forearm = new Vector3f(wrist).sub(elbow).normalize();
            row.put(prefix + "Bore", (float) Math.toDegrees(forearm.angle(new Vector3f(0, 0, -1))));
            row.put(prefix + "Swing", diag.get("swing").getAsFloat());
            row.put(prefix + "Slide", solved.distance(rest));
            JsonArray h = diag.getAsJsonArray("hand");
            Quaternionf hand = new Quaternionf(h.get(0).getAsFloat(), h.get(1).getAsFloat(), h.get(2).getAsFloat(), h.get(3).getAsFloat());
            float bob = 0, kick = 0;
            ArmViewPose.Bend steered = settled(run, diag, wrist, hand, rest), frozen = settled(run, diag, wrist, hand, rest);
            for (int i = 0; i < 120; i++) {
                float phase = i * (float) Math.PI * 2 * 2 / FPS;
                Vector3f w = new Vector3f(wrist).add(0.012F * (float) Math.sin(phase), 0.008F * (float) Math.sin(2 * phase), 0);
                Quaternionf q = new Quaternionf().rotationX((float) Math.toRadians(2) * (float) Math.sin(phase))
                        .rotateZ((float) Math.toRadians(2) * (float) Math.cos(phase)).mul(hand);
                bob = Math.max(bob, steer(run, diag, w, q, rest, steered, frozen, 1 / FPS));
            }
            steered = settled(run, diag, wrist, hand, rest);
            frozen = settled(run, diag, wrist, hand, rest);
            for (int i = 0; i < 90; i++) {
                float a = (float) Math.exp(-i / FPS / 0.1F);
                Vector3f w = new Vector3f(wrist).add(0, 0.01F * a, 0.06F * a);
                Quaternionf q = new Quaternionf().rotationX((float) Math.toRadians(5) * a).mul(hand);
                kick = Math.max(kick, steer(run, diag, w, q, rest, steered, frozen, 1 / FPS));
            }
            max(row, "bob", bob);
            max(row, "kick", kick);
        }
    }

    private static ArmViewPose.Bend settled(MotionTraceTest.Run run, JsonObject diag, Vector3f wrist, Quaternionf hand, Vector3f rest) {
        ArmViewPose.Bend bend = new ArmViewPose.Bend();
        for (int i = 0; i < SETTLE; i++) solve(run, diag, wrist, hand, diag.get("hinted").getAsBoolean(), rest, bend, SETTLE_DT, new Vector3f());
        return bend;
    }

    private static void solve(MotionTraceTest.Run run, JsonObject diag, Vector3f wrist, Quaternionf hand, boolean hinted, Vector3f rest,
                              ArmViewPose.Bend bend, float dt, Vector3f elbow) {
        ArmViewPose.solve(wrist, hand, new Vector3f(rest), vec(diag, "pole"), hinted, run.view.lengths, run.view.minReach,
                ArmViewPose.MAX_REACH, bend, dt, new Matrix4f(), new Matrix4f(), elbow);
    }

    /** Elbow off the same solve with its direction frozen (hand +Y on the arm line, unhinted => held), m. */
    private static float steer(MotionTraceTest.Run run, JsonObject diag, Vector3f wrist, Quaternionf hand, Vector3f rest,
                               ArmViewPose.Bend steered, ArmViewPose.Bend frozen, float dt) {
        Vector3f a = new Vector3f(), b = new Vector3f();
        solve(run, diag, wrist, hand, diag.get("hinted").getAsBoolean(), rest, steered, dt, a);
        Quaternionf along = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), new Vector3f(wrist).sub(rest).normalize());
        solve(run, diag, wrist, along, false, rest, frozen, dt, b);
        return a.distance(b);
    }
}
