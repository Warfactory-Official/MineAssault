package com.wf.mineassault.anim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.wflib.platform.ids.Ids;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

/**
 * Live per-gun node edits (dev tool, client): a translation / rotation / scale delta on named model nodes, applied to
 * the posed node state of every first-person pose of that gun ({@link GunPoser#blendState}, reference pose), so the
 * hand anchors ({@code ma_grip_right} / {@code ma_grip_left}), trigger, slide or the whole model can be moved while
 * the game runs. {@code config/mineassault/hold_edits.json}; baked into a pack by wfntm {@code tools/apply_hold.py}.
 * Empty on a server: {@link #apply} returns at once.
 */
public final class HoldEdits {
    /** One node's delta: translation in model units (parent space), rotation in degrees about the node's own axes
     * (X, Y, Z order), uniform scale factor. */
    public static final class NodeEdit {
        public float tx, ty, tz, rx, ry, rz, scale = 1;
        /** Pivot, node units: the point of the node that clip and edit rotations turn about (0 = the node origin). */
        public float px, py, pz;

        public boolean pivoted() {
            return px != 0 || py != 0 || pz != 0;
        }

        public boolean identity() {
            return tx == 0 && ty == 0 && tz == 0 && rx == 0 && ry == 0 && rz == 0 && scale == 1 && !pivoted();
        }

        public NodeEdit copy() {
            NodeEdit e = new NodeEdit();
            e.tx = tx; e.ty = ty; e.tz = tz; e.rx = rx; e.ry = ry; e.rz = rz; e.scale = scale; e.px = px; e.py = py; e.pz = pz;
            return e;
        }
    }

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<ResourceLocation, Map<String, NodeEdit>> EDITS = new HashMap<>();
    private static Path file;
    private static volatile int version;
    private static volatile boolean bypass;

    private HoldEdits() {
    }

    public static void init(Path configDir) {
        file = configDir.resolve("mineassault").resolve("hold_edits.json");
    }

    public static Path file() {
        return file;
    }

    /** Bumped on every change: first-person rigs derived from the model (reference pose) are rebuilt by it. */
    public static int version() {
        return version;
    }

    // --- clip motion capture (editor): what the playing clips do to each node, against the reference pose ----------------
    private static volatile boolean capture;
    private static float[] clipState, refState;
    private static NodeTable capTable;
    private static ResourceLocation capGun;

    public static void capture(boolean on) {
        capture = on;
    }

    public static boolean capturing() {
        return capture;
    }

    /** Called with the blended state of the held gun before the edits are added. */
    public static void captureClip(GunDef def, NodeTable table, float[] state) {
        capGun = def.id();
        capTable = table;
        clipState = java.util.Arrays.copyOf(state, state.length);
    }

    /** Same for the reference (idle) pose the clip is measured against. */
    public static void captureRef(GunDef def, float[] state) {
        if (def.id().equals(capGun)) {
            refState = java.util.Arrays.copyOf(state, state.length);
        }
    }

    /**
     * One node's motion now against the reference pose. {@code suspect}: it turns a lot while its rest translation is 0,
     * so the clip most likely swings it about the model origin (a part whose vertices are baked in model space).
     */
    public record Move(String node, float dist, float turnDeg, boolean suspect) {
    }

    public static java.util.List<Move> moves(ResourceLocation gun) {
        java.util.List<Move> out = new java.util.ArrayList<>();
        if (!gun.equals(capGun) || clipState == null || refState == null || clipState.length != refState.length) {
            return out;
        }
        for (int slot = 0; slot < capTable.nodeCount(); slot++) {
            int b = slot * NodeTable.TRS_STRIDE, t = b + NodeTable.TRANSLATION, r = b + NodeTable.ROTATION;
            float dx = clipState[t] - refState[t], dy = clipState[t + 1] - refState[t + 1], dz = clipState[t + 2] - refState[t + 2];
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float dot = Math.abs(clipState[r] * refState[r] + clipState[r + 1] * refState[r + 1]
                    + clipState[r + 2] * refState[r + 2] + clipState[r + 3] * refState[r + 3]);
            float turn = (float) Math.toDegrees(2 * Math.acos(Math.min(1, dot)));
            if (dist < 0.01F && turn < 1F) {
                continue;
            }
            float rest = Math.abs(refState[t]) + Math.abs(refState[t + 1]) + Math.abs(refState[t + 2]);
            out.add(new Move(capTable.nodeName(slot), dist, turn, turn > 20F && rest < 1e-4F));
        }
        out.sort((x, y) -> Float.compare(y.dist + y.turnDeg / 10F, x.dist + x.turnDeg / 10F));
        return out;
    }

    /** Translation to add to a node turned by {@code q} so the node-local point {@code (x, y, z)} stays put: P - q P. */
    static org.joml.Vector3f pivotShift(Quaternionf q, float x, float y, float z, org.joml.Vector3f out) {
        q.transform(out.set(x, y, z));
        return out.set(x - out.x, y - out.y, z - out.z);
    }

    /** Node-unit distances -> mm for the editor's tables: the model's metres per unit (the gun's display scale). */
    public static final java.util.function.Function<GunDef, Float> MM_PER_UNIT = d -> d.metresPerUnit() * 1000F;

    public static void changed() {
        version++;
    }

    /** Editor before/after toggle: true = every edit is ignored while drawing (the stored edits are untouched). */
    public static void bypass(boolean on) {
        if (on != bypass) {
            bypass = on;
            changed();
        }
    }

    public static boolean bypassed() {
        return bypass;
    }

    @Nullable
    public static Map<String, NodeEdit> of(ResourceLocation gun) {
        return EDITS.get(gun);
    }

    /** The gun's edit of {@code node}, created if none. */
    public static NodeEdit edit(ResourceLocation gun, String node) {
        return EDITS.computeIfAbsent(gun, g -> new LinkedHashMap<>()).computeIfAbsent(node, n -> new NodeEdit());
    }

    public static NodeEdit peek(ResourceLocation gun, String node) {
        Map<String, NodeEdit> m = EDITS.get(gun);
        NodeEdit e = m == null ? null : m.get(node);
        return e == null ? new NodeEdit() : e;
    }

    /** Whole gun's edits replaced (undo / redo); null / empty = none. */
    public static void replace(ResourceLocation gun, @Nullable Map<String, NodeEdit> edits) {
        if (edits == null || edits.isEmpty()) {
            EDITS.remove(gun);
        } else {
            EDITS.put(gun, copy(edits));
        }
        changed();
    }

    public static Map<String, NodeEdit> snapshot(ResourceLocation gun) {
        Map<String, NodeEdit> m = EDITS.get(gun);
        return m == null ? Map.of() : copy(m);
    }

    private static Map<String, NodeEdit> copy(Map<String, NodeEdit> in) {
        Map<String, NodeEdit> out = new LinkedHashMap<>();
        in.forEach((k, v) -> out.put(k, v.copy()));
        return out;
    }

    /** Scope of an edit key {@code "<node>@<scope>"}: {@link #HOLD} = only while no clip plays, else a clip's action key. */
    public static final String HOLD = "hold";
    /** Last clip action seen playing, so its scoped edits fade out with the clip. */
    private static GunAction lastAction;

    public static String node(String key) {
        int at = key.indexOf('@');
        return at < 0 ? key : key.substring(0, at);
    }

    @Nullable
    public static String scope(String key) {
        int at = key.indexOf('@');
        return at < 0 ? null : key.substring(at + 1);
    }

    /**
     * {@code state} = node TRS scratch of {@code table}; adds the gun's edits. Plain keys always; {@code @hold} keys by
     * how little of a clip is playing ({@code sample}), {@code @<action>} keys by how much of that action is: weights
     * follow the clip's own fade so a scoped edit eases in and out with it instead of popping.
     */
    public static void apply(GunDef def, NodeTable table, float[] state, @Nullable GunAnimator.Sample sample) {
        Map<String, NodeEdit> m = bypass ? null : EDITS.get(def.id());
        if (m == null) {
            return;
        }
        GunAction playing = sample == null ? null : sample.action;
        float w = sample == null ? 1 : Math.clamp(sample.weight, 0, 1);
        float holdW, actW;
        GunAction act;
        if (playing != null) {
            lastAction = playing;
            act = playing;
            actW = w;
            holdW = 1 - w;
        } else {
            act = lastAction;
            holdW = w;
            actW = act == null ? 0 : 1 - w;
            if (w >= 1) {
                lastAction = null;
            }
        }
        Quaternionf q = new Quaternionf(), d = new Quaternionf();
        java.util.List<NodeEdit> pivots = new java.util.ArrayList<>(2);
        java.util.List<Integer> pivotSlots = new java.util.ArrayList<>(2);
        for (Map.Entry<String, NodeEdit> en : m.entrySet()) {
            NodeEdit e = en.getValue();
            String scope = scope(en.getKey());
            float k = scope == null ? 1 : HOLD.equals(scope) ? holdW : act != null && act.key().equals(scope) ? actW : 0;
            int slot = table.slotOfName(node(en.getKey()));
            if (slot < 0 || e.identity() || k <= 0) {
                continue;
            }
            int b = slot * NodeTable.TRS_STRIDE;
            if (scope == null && e.pivoted()) {
                pivots.add(en.getValue());
                pivotSlots.add(slot);
            }
            state[b + NodeTable.TRANSLATION] += e.tx * k;
            state[b + NodeTable.TRANSLATION + 1] += e.ty * k;
            state[b + NodeTable.TRANSLATION + 2] += e.tz * k;
            if (e.rx != 0 || e.ry != 0 || e.rz != 0) {
                int r = b + NodeTable.ROTATION;
                q.set(state[r], state[r + 1], state[r + 2], state[r + 3]);
                d.rotationXYZ((float) Math.toRadians(e.rx * k), (float) Math.toRadians(e.ry * k),
                        (float) Math.toRadians(e.rz * k));
                q.mul(d).normalize();
                table.setRotation(state, slot, q);
            }
            if (e.scale != 1) {
                float sc = 1 + (e.scale - 1) * k;
                int s = b + NodeTable.SCALE;
                state[s] *= sc;
                state[s + 1] *= sc;
                state[s + 2] *= sc;
            }
        }
        // pivot: v -> q (v - P) + P + t, so a turn (the clip's or an edit's) swings the node about P instead of its origin.
        // Right for a node with no rest rotation (the usual baked-at-the-origin part); the rest pose is unchanged.
        org.joml.Vector3f p = new org.joml.Vector3f();
        for (int i = 0; i < pivots.size(); i++) {
            NodeEdit e = pivots.get(i);
            int b = pivotSlots.get(i) * NodeTable.TRS_STRIDE, r = b + NodeTable.ROTATION;
            q.set(state[r], state[r + 1], state[r + 2], state[r + 3]);
            pivotShift(q, e.px, e.py, e.pz, p);
            state[b + NodeTable.TRANSLATION] += p.x;
            state[b + NodeTable.TRANSLATION + 1] += p.y;
            state[b + NodeTable.TRANSLATION + 2] += p.z;
        }
    }

    public static void load() {
        EDITS.clear();
        if (file != null && Files.isRegularFile(file)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (Map.Entry<String, JsonElement> g : root.entrySet()) {
                    ResourceLocation id = Ids.parse(g.getKey());
                    Map<String, NodeEdit> nodes = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> n : g.getValue().getAsJsonObject().entrySet()) {
                        JsonObject o = n.getValue().getAsJsonObject();
                        NodeEdit e = new NodeEdit();
                        e.tx = f(o, "tx", 0); e.ty = f(o, "ty", 0); e.tz = f(o, "tz", 0);
                        e.rx = f(o, "rx", 0); e.ry = f(o, "ry", 0); e.rz = f(o, "rz", 0);
                        e.scale = f(o, "scale", 1);
                        e.px = f(o, "px", 0); e.py = f(o, "py", 0); e.pz = f(o, "pz", 0);
                        nodes.put(n.getKey(), e);
                    }
                    EDITS.put(id, nodes);
                }
            } catch (IOException | RuntimeException ex) {
                LOGGER.warn("hold_edits.json unreadable: {}", ex.toString());
            }
        }
        changed();
    }

    private static float f(JsonObject o, String key, float dflt) {
        return o.has(key) ? o.get(key).getAsFloat() : dflt;
    }

    /** JSON of one gun ({@code {node: {tx..scale}}}); identity edits left out. */
    public static String json(ResourceLocation gun) {
        return GSON.toJson(toJson(Map.of(gun, snapshot(gun))).get(gun.toString()));
    }

    private static JsonObject toJson(Map<ResourceLocation, Map<String, NodeEdit>> all) {
        JsonObject root = new JsonObject();
        all.forEach((id, nodes) -> {
            JsonObject g = new JsonObject();
            nodes.forEach((name, e) -> {
                if (e.identity()) {
                    return;
                }
                JsonObject o = new JsonObject();
                put(o, "tx", e.tx, 0); put(o, "ty", e.ty, 0); put(o, "tz", e.tz, 0);
                put(o, "rx", e.rx, 0); put(o, "ry", e.ry, 0); put(o, "rz", e.rz, 0);
                put(o, "scale", e.scale, 1);
                put(o, "px", e.px, 0); put(o, "py", e.py, 0); put(o, "pz", e.pz, 0);
                g.add(name, o);
            });
            if (!g.isEmpty()) {
                root.add(id.toString(), g);
            }
        });
        return root;
    }

    private static void put(JsonObject o, String key, float v, float dflt) {
        if (v != dflt) {
            o.addProperty(key, Math.round(v * 10000F) / 10000F);
        }
    }

    public static void save() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(toJson(EDITS)));
    }
}
