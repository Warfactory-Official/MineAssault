package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.*;

/** Explicit glTF role assignments. Node names are retained for diagnostics, never inferred as roles. */
public final class SemanticRig {
    private final Map<RigRole, RigNode> roles;
    private final Map<String, SemanticInterface> interfaces;
    private final Map<RigRole, Float> travel;
    private final Map<RigRole, Float> stop;
    private final Map<RigRole, Float> turn;
    @Nullable private final Float wellDepth;
    @Nullable private final Vector3fc magBase, wellHinge;
    @Nullable private final Selector selector;
    @Nullable private final Press press;
    @Nullable private final Press safety;
    private final boolean triggerPull;
    private final boolean supportPull;
    private final float index;
    private final float unloadTurn;
    private final int barrels;
    private final float insertDepth;
    private final float magTurnRate;
    @Nullable private final Gate gate;
    @Nullable private final HeldRound heldRound;
    private final List<Stow> stows;

    /**
     * {@code selector} node extras: lever turned {@code detents[mode]} deg about local {@code axis} (rest = mode 0's),
     * {@code safe} same scale, null none,
     * {@code paddles} = lever tips a hand works, local units. Procedural lever + mode switch (no clips).
     */
    public record Selector(Vector3fc axis, float[] detents, List<Vector3fc> paddles, @Nullable Float safe) { }

    /**
     * {@code mag_release} / {@code safety} node {@code extras.mineassaultPress}: pressed = rest {@code * T(move) * R(axis, turn deg)}
     * (local units / axes); button {@code move}, lever {@code turn} + {@code axis}.
     */
    public record Press(Vector3fc move, float turn, Vector3fc axis) { }

    /**
     * {@code load_gate} node extras: lifted = rest {@code * R(X, mineassaultLift)} rad; {@code mineassaultMouth} = its
     * front edge (tube mouth), local units.
     */
    public record Gate(float lift, Vector3fc mouth) { }

    /**
     * {@code held_round} node extras {@code mineassaultRoundBase} / {@code mineassaultRoundNose}: rim / tip centres;
     * {@code mineassaultChamberRim}: chambered round's rim centre (closed bolt face on the bore); local units.
     */
    public record HeldRound(Vector3fc base, Vector3fc nose, @Nullable Vector3fc chamber) { }

    /**
     * Any TRS node's {@code extras.mineassaultStow}: stock part, rest = open, folded = rest
     * {@code * T(move) * R(axis, turn deg)} (local units / axes) over {@code [from, to]} of the folded share.
     */
    public record Stow(String node, Vector3fc move, float turn, Vector3fc axis, float from, float to) {
        public float share(float folded) {
            float u = Math.clamp((folded - from) / (to - from), 0, 1);
            return u * u * (3 - 2 * u);
        }
    }

    private SemanticRig(Map<RigRole, RigNode> roles, Map<String, SemanticInterface> interfaces,
                        Map<RigRole, Float> travel, Map<RigRole, Float> stop, Map<RigRole, Float> turn,
                        @Nullable Vector3fc magBase, @Nullable Float wellDepth,
                        @Nullable Vector3fc wellHinge, @Nullable Selector selector, @Nullable Press press, @Nullable Press safety,
                        boolean triggerPull, boolean supportPull, float index, float unloadTurn, int barrels, float insertDepth, float magTurnRate,
                        @Nullable Gate gate, @Nullable HeldRound heldRound, List<Stow> stows) {
        this.stows = List.copyOf(stows);
        EnumMap<RigRole, RigNode> roleCopy = new EnumMap<>(RigRole.class);
        roleCopy.putAll(roles);
        this.roles = Collections.unmodifiableMap(roleCopy);
        this.interfaces = Collections.unmodifiableMap(new LinkedHashMap<>(interfaces));
        EnumMap<RigRole, Float> travelCopy = new EnumMap<>(RigRole.class);
        travelCopy.putAll(travel);
        this.travel = Collections.unmodifiableMap(travelCopy);
        EnumMap<RigRole, Float> stopCopy = new EnumMap<>(RigRole.class);
        stopCopy.putAll(stop);
        this.stop = Collections.unmodifiableMap(stopCopy);
        EnumMap<RigRole, Float> turnCopy = new EnumMap<>(RigRole.class);
        turnCopy.putAll(turn);
        this.turn = Collections.unmodifiableMap(turnCopy);
        this.magBase = magBase;
        this.wellDepth = wellDepth;
        this.wellHinge = wellHinge;
        this.selector = selector;
        this.press = press;
        this.safety = safety;
        this.triggerPull = triggerPull;
        this.supportPull = supportPull;
        this.index = index;
        this.unloadTurn = unloadTurn;
        this.barrels = barrels;
        this.insertDepth = insertDepth;
        this.magTurnRate = magTurnRate;
        this.gate = gate;
        this.heldRound = heldRound;
    }

    /** {@link Gate} of the {@code load_gate}; null => none. */
    @Nullable
    public Gate gate() {
        return gate;
    }

    /** {@link HeldRound} of the {@code held_round}; null => none. */
    @Nullable
    public HeldRound heldRound() {
        return heldRound;
    }

    /**
     * {@code charging_handle} / {@code bolt} node {@code extras.mineassaultTriggerPull: true}: charge pulled by the trigger hand
     * whatever the handle's side (SCAR right knob ahead of the trigger; left knob => support hand, user 2026-12-06).
     */
    public boolean triggerPull() {
        return triggerPull;
    }

    /**
     * {@code bolt} / {@code charging_handle} node {@code extras.mineassaultSupportPull: true}: the support hand works the
     * handle wherever the family motion uses the trigger hand (left-side bolt: BA50, user 2026-12-03).
     */
    public boolean supportPull() {
        return supportPull;
    }

    /**
     * {@code cylinder} node {@code extras.mineassaultIndex}: deg about its +Z per fed round (drum indexed by count:
     * round node k rests at {@code -(k + 1) * index} => the next shot at the bore, the next load one chamber after it);
     * 0 => none.
     */
    public float index() {
        return index;
    }

    /**
     * {@code cylinder} node {@code extras.mineassaultUnloadTurn}: s into {@code unload} (frame open) when the indexed drum
     * turns back one step, last fed round to the load gate; -1 => none.
     */
    public float unloadTurn() {
        return unloadTurn;
    }

    /** {@code rotor} node {@code extras.mineassaultBarrels}: barrels around it, one shot each per turn; 0 => no rotor. */
    public int barrels() {
        return barrels;
    }

    /**
     * {@code load_socket} node {@code extras.mineassaultInsertDepth}: m the seated round's base sits behind the socket
     * toward the breech (front-loaded tube); 0 => none.
     */
    public float insertDepth() {
        return insertDepth;
    }

    /** {@link RigRole#SAFETY} on safe; null => none. */
    @Nullable
    public Press safety() {
        return safety;
    }

    /** {@link Press} data; null => none (authored release channel, if any). */
    @Nullable
    public Press press() {
        return press;
    }

    public List<Stow> stows() {
        return stows;
    }

    /** {@link Selector} data; null => none (lever clip, if any). */
    @Nullable
    public Selector selector() {
        return selector;
    }

    /** Role node {@code extras.mineassaultTravel}: factor on family motion part translation; absent => 1. */
    public float travel(RigRole role) {
        return travel.getOrDefault(role, 1F);
    }

    /**
     * Role node {@code extras.mineassaultTurn}: factor on family motion part rotation angle, same axis; absent => 1.
     * Negative: handle on the family's far side (BA50 left bolt lifts where the AWP's right one would drop).
     */
    public float turn(RigRole role) {
        return turn.getOrDefault(role, 1F);
    }

    /** Role node {@code extras.mineassaultStop}: m, largest part displacement from rest (end stop); absent => none. */
    public float stop(RigRole role) {
        return stop.getOrDefault(role, Float.POSITIVE_INFINITY);
    }

    /**
     * {@code mag_socket} node {@code extras.mineassaultMagBase}: seated magazine floor plate centre, socket axes, metres
     * (curved magazine => off -Y); absent => null.
     */
    @Nullable
    public Vector3fc magBase() {
        return magBase;
    }

    /**
     * {@code mag_socket} node {@code extras.mineassaultWellDepth}: magwell walls below the lips, metres; family magazine
     * motion slides along socket -Y until the lips clear it ({@link MotionBinding}); absent => null.
     */
    @Nullable
    public Float wellDepth() {
        return wellDepth;
    }

    /**
     * {@code mag_socket} node {@code extras.mineassaultWellHinge}: rocking well (AK), the magazine's turn about socket X
     * through this point (socket axes, metres) is kept inside {@link #wellDepth}; absent => straight slide.
     */
    @Nullable
    public Vector3fc wellHinge() {
        return wellHinge;
    }

    /**
     * {@code mag_socket} node {@code extras.mineassaultMagTurnRate} (deg/s in the file): family magazine turn capped at
     * this rate, rad/s; 0 => uncapped. Long magazine (Bizon helical) carried by the hand: source AK flick 530 deg/s.
     */
    public float magTurnRate() {
        return magTurnRate;
    }

    public boolean isEmpty() {
        return roles.isEmpty() && interfaces.isEmpty();
    }

    public boolean has(RigRole role) {
        return roles.containsKey(role);
    }

    @Nullable
    public RigNode get(RigRole role) {
        return roles.get(role);
    }

    public RigNode require(RigRole role) {
        RigNode node = get(role);
        if (node == null) {
            throw new IllegalArgumentException("missing semantic rig role " + role.key());
        }
        return node;
    }

    /** Immutable ID lookup for repeatable interfaces, independent of singleton role lookup. */
    public Map<String, SemanticInterface> interfaces() { return interfaces; }

    /** Immutable singleton-role lookup; repeatable roles remain in {@link #interfaces()}. */
    public Map<RigRole, RigNode> roles() { return roles; }

    @Nullable public SemanticInterface interfaceById(String id) { return interfaces.get(id); }

    public List<SemanticInterface> interfaces(RigRole role) {
        return interfaces.values().stream().filter(i -> i.nodes().containsKey(role)).toList();
    }

    /** Any role marks this model as canonical for capability validation. */
    public static boolean hasMetadata(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            return false;
        }
        for (JsonElement e : nodes) {
            JsonObject extras = e.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultRole")) {
                return true;
            }
        }
        return false;
    }

    public static SemanticRig read(JsonObject gltf, ModelFrames frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            throw new IllegalArgumentException("glTF has no nodes");
        }
        Map<RigRole, RigNode> roles = new EnumMap<>(RigRole.class);
        Map<String, Map<RigRole, RigNode>> grouped = new LinkedHashMap<>();
        Map<RigRole, Float> travel = new EnumMap<>(RigRole.class);
        Map<RigRole, Float> stop = new EnumMap<>(RigRole.class);
        Map<RigRole, Float> turns = new EnumMap<>(RigRole.class);
        Float wellDepth = null;
        Vector3fc magBase = null, wellHinge = null;
        Selector selector = null;
        Press press = null, safety = null;
        boolean triggerPull = false;
        boolean supportPull = false;
        float index = 0;
        float unloadTurn = -1;
        int barrels = 0;
        float insertDepth = 0;
        float magTurnRate = 0;
        Gate gate = null;
        HeldRound heldRound = null;
        List<Stow> stows = new ArrayList<>(2);
        for (int slot = 0; slot < nodes.size(); slot++) {
            JsonElement e = nodes.get(slot);
            JsonObject node = e.getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultStow")) stows.add(stow(node, extras));
            if (extras == null || !extras.has("mineassaultRole")) {
                continue;
            }
            JsonElement raw = extras.get("mineassaultRole");
            if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("mineassaultRole must be a string");
            }
            RigRole role = RigRole.fromKey(raw.getAsString());
            if (!node.has("name") || !node.get("name").isJsonPrimitive()
                    || !node.get("name").getAsJsonPrimitive().isString()
                    || node.get("name").getAsString().isBlank()) {
                throw new IllegalArgumentException("role " + role.key() + " needs a named glTF node");
            }
            String name = node.get("name").getAsString();
            ModelFrames.NodeFrame source = frames.node(slot);
            Matrix4f frame = source.reference();
            float det = frame.determinant3x3();
            if (!finite(frame) || !Float.isFinite(det) || Math.abs(det) < 1e-8F) {
                throw new IllegalArgumentException("role " + role.key() + " has a degenerate frame on " + name);
            }
            String interfaceId = null;
            if (extras.has("mineassaultInterface")) {
                JsonElement id = extras.get("mineassaultInterface");
                if (!id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()
                        || id.getAsString().isBlank()) {
                    throw new IllegalArgumentException("mineassaultInterface must be a non-empty string on " + name);
                }
                interfaceId = id.getAsString();
                if (!repeatable(role)) {
                    throw new IllegalArgumentException("role " + role.key() + " cannot belong to a repeatable interface");
                }
            } else if (repeatable(role)) {
                throw new IllegalArgumentException("role " + role.key() + " requires mineassaultInterface");
            }
            if (extras.has("mineassaultTravel")) {
                JsonElement t = extras.get("mineassaultTravel");
                if (!t.isJsonPrimitive() || !t.getAsJsonPrimitive().isNumber() || !(t.getAsFloat() > 0)
                        || !Float.isFinite(t.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultTravel must be a positive number on " + name);
                }
                travel.put(role, t.getAsFloat());
            }
            if (extras.has("mineassaultStop")) {
                JsonElement t = extras.get("mineassaultStop");
                if (!t.isJsonPrimitive() || !t.getAsJsonPrimitive().isNumber() || !(t.getAsFloat() > 0)
                        || !Float.isFinite(t.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultStop must be a positive number on " + name);
                }
                stop.put(role, t.getAsFloat());
            }
            if (extras.has("mineassaultTurn")) {
                JsonElement t = extras.get("mineassaultTurn");
                if (!t.isJsonPrimitive() || !t.getAsJsonPrimitive().isNumber() || t.getAsFloat() == 0
                        || !Float.isFinite(t.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultTurn must be a non-zero number on " + name);
                }
                turns.put(role, t.getAsFloat());
            }
            if (extras.has("mineassaultMagBase")) {
                if (role != RigRole.MAG_SOCKET) {
                    throw new IllegalArgumentException("mineassaultMagBase only on mag_socket, not " + name);
                }
                magBase = vector(extras.getAsJsonArray("mineassaultMagBase"), name);
            }
            if (extras.has("mineassaultWellDepth")) {
                JsonElement l = extras.get("mineassaultWellDepth");
                if (role != RigRole.MAG_SOCKET || !l.isJsonPrimitive() || !l.getAsJsonPrimitive().isNumber()
                        || !(l.getAsFloat() > 0) || !Float.isFinite(l.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultWellDepth must be a positive number on mag_socket, not "
                            + name);
                }
                wellDepth = l.getAsFloat();
            }
            if (extras.has("mineassaultMagTurnRate")) {
                JsonElement r = extras.get("mineassaultMagTurnRate");
                if (role != RigRole.MAG_SOCKET || !r.isJsonPrimitive() || !r.getAsJsonPrimitive().isNumber()
                        || !(r.getAsFloat() > 0) || !Float.isFinite(r.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultMagTurnRate must be a positive number on mag_socket, not "
                            + name);
                }
                magTurnRate = (float) Math.toRadians(r.getAsFloat());
            }
            if (extras.has("mineassaultWellHinge")) {
                if (role != RigRole.MAG_SOCKET || !extras.has("mineassaultWellDepth")) {
                    throw new IllegalArgumentException("mineassaultWellHinge only beside mineassaultWellDepth on mag_socket, not "
                            + name);
                }
                wellHinge = vector(extras.getAsJsonArray("mineassaultWellHinge"), name);
            }
            if (extras.has("mineassaultPress")) {
                if (role != RigRole.MAG_RELEASE && role != RigRole.SAFETY) {
                    throw new IllegalArgumentException("mineassaultPress only on mag_release / safety, not " + name);
                }
                JsonObject p = extras.getAsJsonObject("mineassaultPress");
                Vector3f move = p.has("move") ? vector(p.getAsJsonArray("move"), name) : new Vector3f();
                float turn = p.has("turn") ? p.get("turn").getAsFloat() : 0;
                Vector3f axis = p.has("axis") ? vector(p.getAsJsonArray("axis"), name).normalize() : new Vector3f(1, 0, 0);
                if (move.lengthSquared() == 0 && turn == 0) {
                    throw new IllegalArgumentException("mineassaultPress needs move or turn on " + name);
                }
                Press read = new Press(move, turn, axis);
                if (role == RigRole.SAFETY) safety = read;
                else press = read;
            }
            if (extras.has("mineassaultTriggerPull")) {
                JsonElement t = extras.get("mineassaultTriggerPull");
                if (role != RigRole.CHARGING_HANDLE && role != RigRole.BOLT || !t.isJsonPrimitive()
                        || !t.getAsJsonPrimitive().isBoolean()) {
                    throw new IllegalArgumentException("mineassaultTriggerPull must be a boolean on charging_handle / bolt, not "
                            + name);
                }
                triggerPull = t.getAsBoolean();
            }
            if (extras.has("mineassaultSupportPull")) {
                JsonElement t = extras.get("mineassaultSupportPull");
                if (role != RigRole.CHARGING_HANDLE && role != RigRole.BOLT || !t.isJsonPrimitive()
                        || !t.getAsJsonPrimitive().isBoolean()) {
                    throw new IllegalArgumentException("mineassaultSupportPull must be a boolean on charging_handle / bolt, not "
                            + name);
                }
                supportPull = t.getAsBoolean();
            }
            if (extras.has("mineassaultIndex")) {
                JsonElement d = extras.get("mineassaultIndex");
                if (role != RigRole.CYLINDER || !d.isJsonPrimitive() || !d.getAsJsonPrimitive().isNumber()
                        || d.getAsFloat() == 0 || !Float.isFinite(d.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultIndex must be a non-zero number on cylinder, not " + name);
                }
                index = d.getAsFloat();
            }
            if (extras.has("mineassaultUnloadTurn")) {
                JsonElement d = extras.get("mineassaultUnloadTurn");
                if (role != RigRole.CYLINDER || !d.isJsonPrimitive() || !d.getAsJsonPrimitive().isNumber()
                        || !(d.getAsFloat() >= 0) || !Float.isFinite(d.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultUnloadTurn must be a number >= 0 on cylinder, not " + name);
                }
                unloadTurn = d.getAsFloat();
            }
            if (role == RigRole.ROTOR || extras.has("mineassaultBarrels")) {
                JsonElement d = extras.get("mineassaultBarrels");
                if (role != RigRole.ROTOR || d == null || !d.isJsonPrimitive() || !d.getAsJsonPrimitive().isNumber()
                        || d.getAsInt() < 2 || d.getAsInt() != d.getAsDouble()) {
                    throw new IllegalArgumentException("mineassaultBarrels must be an integer >= 2 on rotor (required), not "
                            + name);
                }
                barrels = d.getAsInt();
            }
            if (extras.has("mineassaultInsertDepth")) {
                JsonElement d = extras.get("mineassaultInsertDepth");
                if (role != RigRole.LOAD_SOCKET || !d.isJsonPrimitive() || !d.getAsJsonPrimitive().isNumber()
                        || !(d.getAsFloat() > 0) || !Float.isFinite(d.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultInsertDepth must be a number > 0 on load_socket, not " + name);
                }
                insertDepth = d.getAsFloat();
            }
            if (extras.has("mineassaultLift") || extras.has("mineassaultMouth")) {
                JsonElement l = extras.get("mineassaultLift");
                if (role != RigRole.LOAD_GATE || l == null || !extras.has("mineassaultMouth") || !l.isJsonPrimitive()
                        || !l.getAsJsonPrimitive().isNumber() || l.getAsFloat() == 0 || !Float.isFinite(l.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultLift (non-zero rad) + mineassaultMouth only on load_gate, not "
                            + name);
                }
                gate = new Gate(l.getAsFloat(), vector(extras.getAsJsonArray("mineassaultMouth"), name));
            }
            if (extras.has("mineassaultRoundBase") || extras.has("mineassaultRoundNose") || extras.has("mineassaultChamberRim")) {
                if (role != RigRole.HELD_ROUND || !extras.has("mineassaultRoundBase") || !extras.has("mineassaultRoundNose")) {
                    throw new IllegalArgumentException("mineassaultRoundBase + mineassaultRoundNose (+ mineassaultChamberRim) "
                            + "only on held_round, not " + name);
                }
                heldRound = new HeldRound(vector(extras.getAsJsonArray("mineassaultRoundBase"), name),
                        vector(extras.getAsJsonArray("mineassaultRoundNose"), name),
                        extras.has("mineassaultChamberRim") ? vector(extras.getAsJsonArray("mineassaultChamberRim"), name) : null);
            }
            if (extras.has("mineassaultDetents")) {
                if (role != RigRole.SELECTOR) {
                    throw new IllegalArgumentException("mineassaultDetents only on the selector, not " + name);
                }
                selector = selector(extras, name);
            }
            RigNode value = new RigNode(role, name, slot, source.parent(), source.local(), frame, node.has("mesh"));
            if (interfaceId == null) {
                RigNode prev = roles.putIfAbsent(role, value);
                if (prev != null) {
                    throw new IllegalArgumentException("duplicate rig role " + role.key() + " on "
                            + prev.gltfNodeName() + " and " + name);
                }
            } else {
                Map<RigRole, RigNode> members = grouped.computeIfAbsent(interfaceId, ignored -> new EnumMap<>(RigRole.class));
                RigNode prev = members.putIfAbsent(role, value);
                if (prev != null) {
                    throw new IllegalArgumentException("ambiguous interface '" + interfaceId + "' role " + role.key()
                            + " on " + prev.gltfNodeName() + " and " + name);
                }
            }
        }
        Map<String, SemanticInterface> interfaces = new LinkedHashMap<>();
        grouped.forEach((id, members) -> interfaces.put(id, new SemanticInterface(id, members)));
        // Reject incomplete semantic pairs now so sight/rail consumers never guess a counterpart.
        for (SemanticInterface semanticInterface : interfaces.values()) {
            Map<RigRole, RigNode> members = semanticInterface.nodes();
            boolean eye = members.containsKey(RigRole.SIGHT_EYE), lens = members.containsKey(RigRole.SIGHT_LENS);
            if (eye != lens) throw new IllegalArgumentException("interface '" + semanticInterface.id()
                    + "' must declare both sight_eye and sight_lens");
            boolean start = members.containsKey(RigRole.RAIL_START), end = members.containsKey(RigRole.RAIL_END);
            if (start != end) throw new IllegalArgumentException("interface '" + semanticInterface.id()
                    + "' must declare both rail_start and rail_end");
            if (eye && start) throw new IllegalArgumentException("interface '" + semanticInterface.id()
                    + "' cannot describe both an optic channel and a rail segment");
            boolean mountSocket = members.containsKey(RigRole.MOUNT_SOCKET);
            boolean laser = members.containsKey(RigRole.LASER);
            boolean light = members.containsKey(RigRole.FLASHLIGHT);
            boolean guide = members.containsKey(RigRole.BELT_GUIDE);
            int interfaceKinds = (eye ? 1 : 0) + (start ? 1 : 0) + (mountSocket ? 1 : 0) + (laser ? 1 : 0)
                    + (light ? 1 : 0) + (guide ? 1 : 0);
            if (interfaceKinds != 1 || (mountSocket || laser || light || guide) && members.size() != 1) {
                throw new IllegalArgumentException("interface '" + semanticInterface.id()
                        + "' must describe exactly one optic pair, rail pair, mount_socket, laser, flashlight, or belt_guide");
            }
            if (guide && guideIndex(semanticInterface.id()) < 0) {
                throw new IllegalArgumentException("belt_guide interface '" + semanticInterface.id()
                        + "' must be belt_guide_<n>");
            }
        }
        return new SemanticRig(roles, interfaces, travel, stop, turns, magBase, wellDepth, wellHinge, selector, press, safety, triggerPull, supportPull, index, unloadTurn, barrels, insertDepth, magTurnRate,
                gate, heldRound, stows);
    }

    private static Stow stow(JsonObject node, JsonObject extras) {
        if (!node.has("name") || node.has("matrix")) {
            throw new IllegalArgumentException("mineassaultStow needs a named TRS node");
        }
        String name = node.get("name").getAsString();
        JsonObject o = extras.getAsJsonObject("mineassaultStow");
        Vector3f move = o.has("move") ? vector(o.getAsJsonArray("move"), name) : new Vector3f();
        float turn = o.has("turn") ? o.get("turn").getAsFloat() : 0;
        Vector3f axis = o.has("axis") ? vector(o.getAsJsonArray("axis"), name).normalize() : new Vector3f(1, 0, 0);
        JsonArray span = o.getAsJsonArray("span");
        float from = span == null ? 0 : span.get(0).getAsFloat(), to = span == null ? 1 : span.get(1).getAsFloat();
        if (move.lengthSquared() == 0 && turn == 0 || !(0 <= from && from < to && to <= 1)) {
            throw new IllegalArgumentException("mineassaultStow needs move or turn and 0 <= span from < to <= 1 on " + name);
        }
        return new Stow(name, move, turn, axis, from, to);
    }

    private static Selector selector(JsonObject extras, String name) {
        JsonArray detents = extras.getAsJsonArray("mineassaultDetents");
        float[] deg = new float[detents.size()];
        for (int i = 0; i < deg.length; i++) deg[i] = detents.get(i).getAsFloat();
        if (deg.length < (extras.has("mineassaultSafe") ? 1 : 2)) {
            throw new IllegalArgumentException("mineassaultDetents needs 2+ modes, or 1 + mineassaultSafe, on " + name);
        }
        Vector3f axis = vector(extras.getAsJsonArray("mineassaultSelectorAxis"), name);
        if (!(axis.length() > 0.5F)) throw new IllegalArgumentException("mineassaultSelectorAxis not unit on " + name);
        List<Vector3fc> paddles = new ArrayList<>();
        JsonArray raw = extras.getAsJsonArray("mineassaultPaddles");
        if (raw != null) for (JsonElement p : raw) paddles.add(vector(p.getAsJsonArray(), name));
        return new Selector(axis.normalize(), deg, List.copyOf(paddles),
                extras.has("mineassaultSafe") ? extras.get("mineassaultSafe").getAsFloat() : null);
    }

    private static Vector3f vector(@Nullable JsonArray a, String name) {
        if (a == null || a.size() != 3) throw new IllegalArgumentException("vector needs [x, y, z] on " + name);
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    private static boolean repeatable(RigRole role) {
        return role == RigRole.SIGHT_EYE || role == RigRole.SIGHT_LENS || role == RigRole.RAIL_START
                || role == RigRole.RAIL_END || role == RigRole.MOUNT_SOCKET || role == RigRole.LASER
                || role == RigRole.FLASHLIGHT || role == RigRole.BELT_GUIDE;
    }

    /** {@code belt_guide_<n>} -> n; else -1. */
    public static int guideIndex(String id) {
        if (!id.startsWith("belt_guide_")) return -1;
        try {
            return Integer.parseInt(id.substring("belt_guide_".length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Belt guides in path order. */
    public List<RigNode> beltGuides() {
        return interfaces(RigRole.BELT_GUIDE).stream()
                .sorted(Comparator.comparingInt(i -> guideIndex(i.id())))
                .map(i -> i.require(RigRole.BELT_GUIDE)).toList();
    }

    private static boolean finite(Matrix4f m) {
        float[] values = new float[16];
        m.get(values);
        for (float value : values) if (!Float.isFinite(value)) return false;
        return true;
    }
}
