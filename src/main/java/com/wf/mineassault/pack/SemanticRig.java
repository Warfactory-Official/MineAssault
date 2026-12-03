package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.EnumMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Explicit glTF role assignments. Node names are retained for diagnostics, never inferred as roles. */
public final class SemanticRig {
    private final Map<RigRole, RigNode> roles;
    private final Map<String, SemanticInterface> interfaces;
    private final Map<RigRole, Float> travel;
    @Nullable private final Float magLength;

    private SemanticRig(Map<RigRole, RigNode> roles, Map<String, SemanticInterface> interfaces,
                        Map<RigRole, Float> travel, @Nullable Float magLength) {
        EnumMap<RigRole, RigNode> roleCopy = new EnumMap<>(RigRole.class);
        roleCopy.putAll(roles);
        this.roles = Collections.unmodifiableMap(roleCopy);
        this.interfaces = Collections.unmodifiableMap(new LinkedHashMap<>(interfaces));
        EnumMap<RigRole, Float> travelCopy = new EnumMap<>(RigRole.class);
        travelCopy.putAll(travel);
        this.travel = Collections.unmodifiableMap(travelCopy);
        this.magLength = magLength;
    }

    /** Role node {@code extras.mineassaultTravel}: factor on family motion part translation; absent => 1. */
    public float travel(RigRole role) {
        return travel.getOrDefault(role, 1F);
    }

    /** {@code mag_socket} node {@code extras.mineassaultMagLength}: seated magazine, lips -> base, metres; absent => null. */
    @Nullable
    public Float magLength() {
        return magLength;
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
        Float magLength = null;
        for (int slot = 0; slot < nodes.size(); slot++) {
            JsonElement e = nodes.get(slot);
            JsonObject node = e.getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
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
            if (extras.has("mineassaultMagLength")) {
                JsonElement l = extras.get("mineassaultMagLength");
                if (role != RigRole.MAG_SOCKET || !l.isJsonPrimitive() || !l.getAsJsonPrimitive().isNumber()
                        || !(l.getAsFloat() > 0) || !Float.isFinite(l.getAsFloat())) {
                    throw new IllegalArgumentException("mineassaultMagLength must be a positive number on mag_socket, not "
                            + name);
                }
                magLength = l.getAsFloat();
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
        return new SemanticRig(roles, interfaces, travel, magLength);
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
