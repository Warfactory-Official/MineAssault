package com.wf.mineassault.view;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.belt.api.BeltProbe;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every default belt gun x boxed magazine, reference pose, level, settled, routed by guides before the mouth plane
 * ({@link BeltView}): belt reaches the mouth, never climbs over the feed, never folds back. {@link #KNOWN} must still fail.
 */
class BeltGateTest {
    private static final Path PACKS = Path.of(System.getProperty("mineassault.contentPacks", "content/packs"));
    /** Pitches. Climb: rim-level box (M60 box, mouth at its rim) clears its gun-side wall ~0.7 (user 2026-12-05). */
    private static final float GAP = 0.5F, CLIMB = 1.25F;
    /** Summed |turn| feed -> mouth, deg: tray -> mouth face <= ~180 (S); more => loop / fold. */
    private static final float TURN = 200;
    private static final int FRAMES = 240;
    /** FIXME content: box off the feed's hinge plane / beside the tray; no belt path reaches the mouth. */
    private static final Map<String, String> KNOWN = Map.of(
            "ma_crew:m134 + ma_lmgs:mag/7.62x51_100_belt", "box ~145 mm behind the feed: needs a chute",
            "ma_crew:m134 + ma_gpmg:mag/7.62x51_100_belt", "box ~145 mm behind the feed: needs a chute");

    @Test
    void seatedBeltsReachTheirBoxes() throws IOException {
        List<String> failed = new ArrayList<>(), rows = new ArrayList<>();
        for (Path file : files("guns")) {
            JsonObject gun = read(file);
            if (!gun.has("feed") || !gun.getAsJsonObject("feed").has("belt")) continue;
            for (JsonElement accepted : gun.getAsJsonObject("feed").getAsJsonObject("belt").getAsJsonArray("accepts")) {
                JsonObject mag = read(def("magazines", accepted.getAsString()));
                if (!mag.has("model") || !mag.has("belt")) continue;
                String row = id(file) + " + " + accepted.getAsString();
                String result = measure(gun, mag);
                rows.add(row + ": " + result);
                if (result.startsWith("FAIL") != KNOWN.containsKey(row)) failed.add(row + ": " + result
                        + (KNOWN.containsKey(row) ? " (KNOWN: drop the entry)" : ""));
            }
        }
        rows.forEach(System.out::println);
        assertTrue(rows.size() >= 8, "belt gun x box rows: " + rows.size());
        assertEquals(List.of(), failed, failed.size() + " seated belts broken");
    }

    private static String measure(JsonObject gunDef, JsonObject magDef) throws IOException {
        JsonObject gun = MotionTraceTest.json(asset(gunDef.get("model").getAsString()));
        JsonObject mag = MotionTraceTest.json(asset(magDef.get("model").getAsString()));
        float gunMetres = metres(gunDef), magMetres = metres(magDef);
        SemanticRig gunRig = SemanticRig.read(gun, ModelFrames.read(gun)), magRig = SemanticRig.read(mag, ModelFrames.read(mag));
        Matrix4f feed = gunRig.require(RigRole.BELT_FEED).referenceTransform();
        Matrix4f seat = SemanticMount.seat(gunRig.require(RigRole.MAG_SOCKET).referenceTransform(),
                magRig.require(RigRole.MOUNT).referenceTransform(), gunMetres, magMetres, new Matrix4f());
        Vector3f lo = new Vector3f(Float.POSITIVE_INFINITY), hi = new Vector3f(Float.NEGATIVE_INFINITY);
        bounds(mag, seat, lo, hi);
        float pitch = magDef.getAsJsonObject("belt").get("pitch").getAsFloat();
        Vector3f feedAt = feed.getTranslation(new Vector3f()), end = new Vector3f(), into = new Vector3f();
        Vector3f out = feed.getColumn(0, new Vector3f()).normalize(), axis = feed.getColumn(2, new Vector3f()).normalize();
        if (magRig.has(RigRole.BELT_MOUTH)) {
            BeltView.opening(new Matrix4f(seat).mul(magRig.require(RigRole.BELT_MOUTH).referenceTransform()), end, into);
        } else {
            BeltView.mouth(feedAt, out, lo, hi, pitch / gunMetres, end, into);
        }
        List<Vector3f> guides = new ArrayList<>();
        for (var node : gunRig.beltGuides()) {
            Vector3f at = node.referenceTransform().getTranslation(new Vector3f());
            if (new Vector3f(at).sub(end).dot(into) > -pitch / gunMetres / 2) break;
            guides.add(at.mul(gunMetres));
        }
        feedAt.mul(gunMetres);
        end.mul(gunMetres);
        BeltChain chain = new BeltChain(pitch);
        BeltProbe probe = new BeltProbe(2);
        chain.probe(probe);
        Vector3f g = new Vector3f(0, -9.81F, 0);
        Matrix4f frame = new Matrix4f();
        int count = magDef.get("capacity").getAsInt();
        for (int i = 0; i < FRAMES; i++) chain.update(feedAt, out, axis, guides, end, into, count, g, frame, 1 / 60F);
        BeltProbe.Frame last = probe.last();
        float climb = 0, turn = 0;
        for (int k = 1; k < chain.links(); k++) climb = Math.max(climb, chain.position(k).y() - feedAt.y);
        Vector3f a = new Vector3f(), b = new Vector3f();
        for (int k = 1; k + 1 < chain.links(); k++) {
            a.set(chain.position(k)).sub(chain.position(k - 1)).normalize();
            b.set(chain.position(k + 1)).sub(chain.position(k)).normalize();
            turn += (float) Math.toDegrees(Math.acos(Math.clamp(a.dot(b), -1, 1)));
        }
        List<String> why = new ArrayList<>();
        if (last.mode() != BeltProbe.Mode.ANCHORED) why.add("mode " + last.mode());
        else if (last.endGap() > GAP) why.add(String.format(Locale.ROOT, "end gap %.2f", last.endGap()));
        if (climb > CLIMB * pitch) why.add(String.format(Locale.ROOT, "climbs %.1f pitches over the feed", climb / pitch));
        if (turn > TURN) why.add(String.format(Locale.ROOT, "turns %.0f deg", turn));
        return (why.isEmpty() ? "ok" : "FAIL " + String.join(", ", why)) + String.format(Locale.ROOT,
                " [links %d gap %.2f climb %.1f turn %.0f mouth %s into %s]", chain.links(), last.endGap(), climb / pitch,
                turn, fmt(end.sub(feedAt).mul(1000)), fmt(into));
    }

    /** Mesh node accessor bounds through rest world transforms, then {@code seat} -> gun model space. */
    private static void bounds(JsonObject gltf, Matrix4f seat, Vector3f lo, Vector3f hi) {
        JsonArray nodes = gltf.getAsJsonArray("nodes"), meshes = gltf.getAsJsonArray("meshes"),
                accessors = gltf.getAsJsonArray("accessors");
        Matrix4f[] world = new Matrix4f[nodes.size()];
        JsonArray roots = gltf.getAsJsonArray("scenes").get(0).getAsJsonObject().getAsJsonArray("nodes");
        for (JsonElement r : roots) walk(nodes, r.getAsInt(), new Matrix4f(), world);
        Vector3f c = new Vector3f();
        for (int n = 0; n < nodes.size(); n++) {
            JsonObject node = nodes.get(n).getAsJsonObject();
            if (!node.has("mesh") || world[n] == null) continue;
            Matrix4f m = new Matrix4f(seat).mul(world[n]);
            for (var prim : meshes.get(node.get("mesh").getAsInt()).getAsJsonObject().getAsJsonArray("primitives")) {
                JsonObject acc = accessors.get(prim.getAsJsonObject().getAsJsonObject("attributes").get("POSITION").getAsInt())
                        .getAsJsonObject();
                JsonArray mn = acc.getAsJsonArray("min"), mx = acc.getAsJsonArray("max");
                for (int k = 0; k < 8; k++) {
                    m.transformPosition(c.set((k & 1) == 0 ? mn.get(0).getAsFloat() : mx.get(0).getAsFloat(),
                            (k & 2) == 0 ? mn.get(1).getAsFloat() : mx.get(1).getAsFloat(),
                            (k & 4) == 0 ? mn.get(2).getAsFloat() : mx.get(2).getAsFloat()));
                    lo.min(c);
                    hi.max(c);
                }
            }
        }
    }

    private static void walk(JsonArray nodes, int n, Matrix4f parent, Matrix4f[] world) {
        JsonObject node = nodes.get(n).getAsJsonObject();
        Matrix4f local = new Matrix4f();
        if (node.has("matrix")) {
            float[] v = new float[16];
            for (int i = 0; i < 16; i++) v[i] = node.getAsJsonArray("matrix").get(i).getAsFloat();
            local.set(v);
        } else {
            JsonArray t = node.getAsJsonArray("translation"), r = node.getAsJsonArray("rotation"), s = node.getAsJsonArray("scale");
            Quaternionf q = r == null ? new Quaternionf()
                    : new Quaternionf(r.get(0).getAsFloat(), r.get(1).getAsFloat(), r.get(2).getAsFloat(), r.get(3).getAsFloat());
            local.translationRotateScale(t == null ? 0 : t.get(0).getAsFloat(), t == null ? 0 : t.get(1).getAsFloat(),
                    t == null ? 0 : t.get(2).getAsFloat(), q.x, q.y, q.z, q.w, s == null ? 1 : s.get(0).getAsFloat(),
                    s == null ? 1 : s.get(1).getAsFloat(), s == null ? 1 : s.get(2).getAsFloat());
        }
        world[n] = new Matrix4f(parent).mul(local);
        if (node.has("children")) for (JsonElement c : node.getAsJsonArray("children")) walk(nodes, c.getAsInt(), world[n], world);
    }

    private static float metres(JsonObject def) {
        JsonObject display = def.has("display") ? def.getAsJsonObject("display") : null;
        return GunDef.MODEL_METRES_PER_UNIT * (display != null && display.has("thirdPerson")
                ? display.getAsJsonObject("thirdPerson").getAsJsonArray("scale").get(0).getAsFloat() : 1);
    }

    private static String fmt(Vector3f v) {
        return String.format(Locale.ROOT, "(%.0f %.0f %.0f)", v.x, v.y, v.z);
    }

    private static String id(Path file) {
        return file.getParent().getParent().getFileName() + ":" + file.getFileName().toString().replace(".json", "");
    }

    private static List<Path> files(String kind) throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> packs = Files.list(PACKS)) {
            for (Path pack : packs.filter(p -> p.getFileName().toString().startsWith("ma_defaults_")).sorted().toList()) {
                try (Stream<Path> files = Files.walk(pack.resolve("mineassault"))) {
                    files.filter(f -> f.getParent().getFileName().toString().equals(kind) && f.toString().endsWith(".json"))
                            .sorted().forEach(out::add);
                }
            }
        }
        return out;
    }

    /** {@code ns:path} def of {@code kind} -> file in whichever pack carries it. */
    private static Path def(String kind, String id) throws IOException {
        String[] parts = id.split(":", 2);
        try (Stream<Path> packs = Files.list(PACKS)) {
            return packs.map(p -> p.resolve("mineassault").resolve(parts[0]).resolve(kind).resolve(parts[1] + ".json"))
                    .filter(Files::isRegularFile).findFirst().orElseThrow(() -> new IOException("no " + kind + " " + id));
        }
    }

    private static Path asset(String id) throws IOException {
        String[] parts = id.split(":", 2);
        try (Stream<Path> packs = Files.list(PACKS)) {
            return packs.map(p -> p.resolve("assets").resolve(parts[0]).resolve(parts[1])).filter(Files::isRegularFile)
                    .findFirst().orElseThrow(() -> new IOException("no asset " + id));
        }
    }

    private static JsonObject read(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
}
