package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Reusable motion: {@code weapon} = top-level identity frame posed as the gun's pivot ({@code grip_right} contact) relative
 * to its first-frame pose; hand channels = its children, posed as hand goals in the moving pivot frame; reference
 * contacts = its children at rest. Canonical axes, metres. Part channel {@code mineassaultMotionOrigin}: source rotation
 * centre (pivot frame); required when the motion has the channel's {@link MotionChannel#grab()} contact.
 * {@link #UNDER}-prefixed part channels / contacts: roles of the armed underbarrel's model (underbarrel motions).
 */
public final class MotionRig {
    public static final String CANONICAL_FRAME = "mineassault-v2";
    public static final RigRole PIVOT = RigRole.GRIP_RIGHT;
    public static final String UNDER = "under:";
    private final Map<MotionChannel, RigNode> channels;
    private final Map<RigRole, RigNode> contacts;
    private final Map<MotionChannel, Vector3f> origins;
    private final Map<MotionChannel, RigNode> underChannels;
    private final Map<RigRole, RigNode> underContacts;
    private final Map<MotionChannel, Vector3f> underOrigins;
    private final Map<MotionChannel, Float> magLengths;

    private MotionRig(Map<MotionChannel, RigNode> channels, Map<RigRole, RigNode> contacts,
                      Map<MotionChannel, Vector3f> origins, Map<MotionChannel, RigNode> underChannels,
                      Map<RigRole, RigNode> underContacts, Map<MotionChannel, Vector3f> underOrigins,
                     Map<MotionChannel, Float> magLengths) {
        this.channels = Collections.unmodifiableMap(new EnumMap<>(channels));
        this.contacts = Collections.unmodifiableMap(new EnumMap<>(contacts));
        this.origins = origins.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(origins));
        this.underChannels = underChannels.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(underChannels));
        this.underContacts = underContacts.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(underContacts));
        this.underOrigins = underOrigins.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(underOrigins));
        this.magLengths = magLengths.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(magLengths));
    }

    public Map<MotionChannel, RigNode> channels() { return channels; }

    /** Reference contact frames relative to the first-frame pivot, metres. */
    public Map<RigRole, RigNode> contacts() { return contacts; }

    /** Source part rotation centres, pivot frame, metres. */
    public Map<MotionChannel, Vector3f> origins() { return origins; }

    /** {@link #UNDER} part channels (posed like {@link #channels}'). */
    public Map<MotionChannel, RigNode> underChannels() { return underChannels; }

    /** {@link #UNDER} contacts (as {@link #contacts}). */
    public Map<RigRole, RigNode> underContacts() { return underContacts; }

    public Map<MotionChannel, Vector3f> underOrigins() { return underOrigins; }

    /** Host magazine channel {@code mineassaultMotionMagLength}: source magazine, lips -> base, metres. */
    public Map<MotionChannel, Float> magLengths() { return magLengths; }

    /** Binds onto an armed underbarrel too. */
    public boolean under() {
        return !underChannels.isEmpty() || !underContacts.isEmpty();
    }

    public RigNode require(MotionChannel channel) {
        RigNode node = channels.get(channel);
        if (node == null) throw new IllegalArgumentException("missing motion channel " + channel.key());
        return node;
    }

    public static boolean hasMetadata(JsonObject gltf) {
        return hasExtra(gltf, "mineassaultMotionChannel");
    }

    public static boolean hasContacts(JsonObject gltf) {
        return hasExtra(gltf, "mineassaultMotionContact");
    }

    static boolean hasExtra(JsonObject gltf, String key) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) return false;
        for (JsonElement element : nodes) {
            JsonObject extras = element.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has(key)) return true;
        }
        return false;
    }

    static String string(JsonObject extras, String key) {
        JsonElement raw = extras.get(key);
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return raw.getAsString();
    }

    public static MotionRig read(JsonObject gltf, ModelFrames frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) throw new IllegalArgumentException("motion glTF has no nodes");
        JsonObject rootExtras = gltf.getAsJsonObject("extras");
        JsonObject normalization = rootExtras == null ? null
                : rootExtras.getAsJsonObject("mineassaultMotionNormalization");
        JsonElement canonicalFrame = normalization == null ? null : normalization.get("canonicalFrame");
        if (canonicalFrame == null || !canonicalFrame.isJsonPrimitive()
                || !canonicalFrame.getAsJsonPrimitive().isString()
                || !CANONICAL_FRAME.equals(canonicalFrame.getAsString())) {
            throw new IllegalArgumentException("motion asset must be normalized to " + CANONICAL_FRAME);
        }
        EnumMap<MotionChannel, RigNode> hostChannels = new EnumMap<>(MotionChannel.class);
        EnumMap<RigRole, RigNode> hostContacts = new EnumMap<>(RigRole.class);
        EnumMap<MotionChannel, Vector3f> hostOrigins = new EnumMap<>(MotionChannel.class);
        EnumMap<MotionChannel, RigNode> underChannels = new EnumMap<>(MotionChannel.class);
        EnumMap<RigRole, RigNode> underContacts = new EnumMap<>(RigRole.class);
        EnumMap<MotionChannel, Vector3f> underOrigins = new EnumMap<>(MotionChannel.class);
        EnumMap<MotionChannel, Float> magLengths = new EnumMap<>(MotionChannel.class);
        for (int slot = 0; slot < nodes.size(); slot++) {
            JsonObject node = nodes.get(slot).getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras == null) continue;
            boolean channel = extras.has("mineassaultMotionChannel");
            boolean contact = extras.has("mineassaultMotionContact");
            if (!channel && !contact) continue;
            if (channel && contact) throw new IllegalArgumentException("node " + slot + " is both channel and contact");
            String raw = string(extras, channel ? "mineassaultMotionChannel" : "mineassaultMotionContact");
            String label = (channel ? "motion channel " : "motion contact ") + raw;
            if (node.has("mesh")) throw new IllegalArgumentException(label + " must be meshless");
            String name = node.has("name") ? node.get("name").getAsString() : "node " + slot;
            ModelFrames.NodeFrame source = frames.node(slot);
            validateRigid(source.reference(), label);
            boolean under = raw.startsWith(UNDER);
            String key0 = under ? raw.substring(UNDER.length()) : raw;
            var channels = under ? underChannels : hostChannels;
            var contacts = under ? underContacts : hostContacts;
            var origins = under ? underOrigins : hostOrigins;
            if (channel) {
                MotionChannel key = MotionChannel.fromKey(key0);
                if (under && key.part() == null) throw new IllegalArgumentException(label + ": not a part channel");
                RigNode value = new RigNode(RigRole.ROOT, name, slot, source.parent(), source.local(),
                        source.reference(), false);
                if (channels.putIfAbsent(key, value) != null) {
                    throw new IllegalArgumentException("duplicate motion channel " + raw);
                }
                if (extras.has("mineassaultMotionOrigin")) {
                    if (key.part() == null) throw new IllegalArgumentException(label + " is no part, has an origin");
                    JsonArray origin = extras.getAsJsonArray("mineassaultMotionOrigin");
                    if (origin.size() != 3) throw new IllegalArgumentException(label + " origin needs 3 values");
                    origins.put(key, new Vector3f(origin.get(0).getAsFloat(), origin.get(1).getAsFloat(),
                            origin.get(2).getAsFloat()));
                }
                if (extras.has("mineassaultMotionMagLength")) {
                    JsonElement length = extras.get("mineassaultMotionMagLength");
                    if (under || key != MotionChannel.MAGAZINE && key != MotionChannel.MAGAZINE_DROP
                            || !length.isJsonPrimitive() || !length.getAsJsonPrimitive().isNumber()
                            || !(length.getAsFloat() > 0) || !Float.isFinite(length.getAsFloat())) {
                        throw new IllegalArgumentException(label + ": mineassaultMotionMagLength needs a host magazine"
                                + " channel and a positive number");
                    }
                    magLengths.put(key, length.getAsFloat());
                }
            } else {
                RigRole role = RigRole.fromKey(key0);
                RigNode value = new RigNode(role, name, slot, source.parent(), source.local(), source.reference(),
                        false);
                if (contacts.putIfAbsent(role, value) != null) {
                    throw new IllegalArgumentException("duplicate motion contact " + raw);
                }
            }
        }
        RigNode weapon = hostChannels.get(MotionChannel.WEAPON);
        if (weapon == null) throw new IllegalArgumentException("motion has no weapon channel");
        if (weapon.parentSlot() >= 0 || !identity(weapon.localTransform())) {
            throw new IllegalArgumentException("motion channel weapon must be a top-level identity frame");
        }
        RigNode pivot = hostContacts.get(PIVOT);
        if (pivot == null || pivot.localTransform().getTranslation(new Vector3f()).length() > 1e-5F) {
            throw new IllegalArgumentException("motion needs contact " + PIVOT.key() + " at the weapon pivot");
        }
        attached(weapon, hostChannels, hostContacts, hostOrigins, "");
        attached(weapon, underChannels, underContacts, underOrigins, UNDER);
        return new MotionRig(hostChannels, hostContacts, hostOrigins, underChannels, underContacts, underOrigins,
                magLengths);
    }

    /** Channels = identity weapon children, contacts = weapon children, a grab contact's part has an origin. */
    private static void attached(RigNode weapon, Map<MotionChannel, RigNode> channels, Map<RigRole, RigNode> contacts,
                                 Map<MotionChannel, Vector3f> origins, String prefix) {
        channels.forEach((key, node) -> {
            if (key != MotionChannel.WEAPON
                    && (node.parentSlot() != weapon.nodeSlot() || !identity(node.localTransform()))) {
                throw new IllegalArgumentException("motion channel " + prefix + key.key()
                        + " must be an identity child of the weapon channel");
            }
        });
        contacts.forEach((role, node) -> {
            if (node.parentSlot() != weapon.nodeSlot()) {
                throw new IllegalArgumentException("motion contact " + prefix + role.key()
                        + " must be a weapon channel child");
            }
        });
        channels.keySet().forEach(key -> {
            if (key.grab() != null && contacts.containsKey(key.grab()) && !origins.containsKey(key)) {
                throw new IllegalArgumentException("motion channel " + prefix + key.key() + " with contact "
                        + prefix + key.grab().key() + " needs mineassaultMotionOrigin");
            }
        });
    }

    static void validateRigid(Matrix4f frame, String label) {
        float x = (float) Math.sqrt(frame.m00() * frame.m00() + frame.m01() * frame.m01() + frame.m02() * frame.m02());
        float y = (float) Math.sqrt(frame.m10() * frame.m10() + frame.m11() * frame.m11() + frame.m12() * frame.m12());
        float z = (float) Math.sqrt(frame.m20() * frame.m20() + frame.m21() * frame.m21() + frame.m22() * frame.m22());
        float determinant = frame.determinant3x3();
        if (!Float.isFinite(determinant) || Math.abs(determinant) < 1e-8F || x < 1e-6F || y < 1e-6F || z < 1e-6F) {
            throw new IllegalArgumentException(label + " has a degenerate frame");
        }
        if (Math.abs(x-y) > 1e-4F * Math.max(x,y) || Math.abs(x-z) > 1e-4F * Math.max(x,z)) {
            throw new IllegalArgumentException(label + " needs nonzero uniform scale");
        }
        float xy = frame.m00()*frame.m10() + frame.m01()*frame.m11() + frame.m02()*frame.m12();
        float xz = frame.m00()*frame.m20() + frame.m01()*frame.m21() + frame.m02()*frame.m22();
        float yz = frame.m10()*frame.m20() + frame.m11()*frame.m21() + frame.m12()*frame.m22();
        if (Math.abs(xy) > 1e-4F*x*y || Math.abs(xz) > 1e-4F*x*z || Math.abs(yz) > 1e-4F*y*z) {
            throw new IllegalArgumentException(label + " axes are not orthogonal");
        }
    }

    private static boolean identity(Matrix4f frame) {
        float[] values = new float[16];
        frame.get(values);
        for (int i = 0; i < values.length; i++) {
            float expected = i == 0 || i == 5 || i == 10 || i == 15 ? 1 : 0;
            if (Math.abs(values[i] - expected) > 1e-5F) return false;
        }
        return true;
    }
}
