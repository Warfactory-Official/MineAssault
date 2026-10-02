package com.wf.mineassault.client.view;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/**
 * Client pose overrides by gun id, {@code config/mineassault/pose_overrides.json}, pack {@code pose} schema
 * ({@code hip.offset}, {@code ads.eyeRelief}); each present field wins over the pack's. Out of bounds => clamped +
 * warned. Read at startup + resource reload; written by the tuner.
 */
public final class PoseOverrides {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Present fields only; null => pack value. */
    public record Entry(@Nullable Vector3fc offset, @Nullable Float eyeRelief) {
    }

    private static final Map<ResourceLocation, Entry> ENTRIES = new TreeMap<>();
    @Nullable
    private static Path file;

    private PoseOverrides() {
    }

    public static void init(Path configDir) {
        file = configDir.resolve("mineassault").resolve("pose_overrides.json");
        load();
    }

    public static Path file() {
        return file;
    }

    /** Pack pose with the override's present fields. */
    public static GunDef.Pose effective(GunDef def) {
        Entry e = ENTRIES.get(def.id());
        if (e == null) {
            return def.pose();
        }
        GunDef.Pose p = def.pose();
        return new GunDef.Pose(e.offset() != null ? e.offset() : p.hipOffset(),
                e.eyeRelief() != null ? e.eyeRelief() : p.eyeRelief(), p.hold(), p.hipGripNode());
    }

    @Nullable
    public static Entry get(ResourceLocation id) {
        return ENTRIES.get(id);
    }

    /** Clamped; null fields removed; both null => entry removed. Saved. */
    public static void set(ResourceLocation id, @Nullable Vector3fc offset, @Nullable Float relief) {
        Entry e = clamp(id, offset, relief);
        if (e.offset() == null && e.eyeRelief() == null) {
            ENTRIES.remove(id);
        } else {
            ENTRIES.put(id, e);
        }
        save();
    }

    public static void load() {
        ENTRIES.clear();
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            if (!root.isJsonObject()) {
                LOG.warn("{}: not a JSON object; ignored", file);
                return;
            }
            parse(root.getAsJsonObject(), ENTRIES);
        } catch (IOException | RuntimeException ex) {
            LOG.warn("{}: unreadable, ignored: {}", file, ex.toString());
        }
    }

    /** Entries of {@code root} into {@code out}; malformed entries skipped + warned. */
    static void parse(JsonObject root, Map<ResourceLocation, Entry> out) {
        for (var en : root.entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(en.getKey());
            try {
                if (id == null) {
                    throw new IllegalArgumentException("bad gun id");
                }
                JsonObject o = en.getValue().getAsJsonObject();
                Vector3f offset = null;
                Float relief = null;
                if (o.has("hip")) {
                    JsonArray a = o.getAsJsonObject("hip").getAsJsonArray("offset");
                    offset = new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
                }
                if (o.has("ads")) {
                    relief = o.getAsJsonObject("ads").get("eyeRelief").getAsFloat();
                }
                out.put(id, clamp(id, offset, relief));
            } catch (RuntimeException ex) {
                LOG.warn("{}: entry {} skipped: {}", file, en.getKey(), ex.toString());
            }
        }
    }

    private static Entry clamp(ResourceLocation id, @Nullable Vector3fc offset, @Nullable Float relief) {
        Vector3f o = null;
        if (offset != null) {
            o = new Vector3f();
            if (WeaponPose.clampOffset(offset, o)) {
                LOG.warn("pose override {}: hip offset {} clamped to +-{} m", id, offset, GunDef.Pose.HIP_OFFSET_MAX);
            }
        }
        Float r = relief;
        if (r != null && (r < GunDef.Pose.RELIEF_MIN || r > GunDef.Pose.RELIEF_MAX)) {
            r = Math.clamp(r, GunDef.Pose.RELIEF_MIN, GunDef.Pose.RELIEF_MAX);
            LOG.warn("pose override {}: eyeRelief {} clamped to {}", id, relief, r);
        }
        return new Entry(o, r);
    }

    static JsonObject json(Map<ResourceLocation, Entry> entries) {
        JsonObject root = new JsonObject();
        entries.forEach((id, e) -> root.add(id.toString(), pose(e.offset(), e.eyeRelief())));
        return root;
    }

    /** Pack {@code pose} object of the given fields (null => left out). */
    static JsonObject pose(@Nullable Vector3fc offset, @Nullable Float relief) {
        JsonObject o = new JsonObject();
        if (offset != null) {
            JsonArray a = new JsonArray();
            a.add(round(offset.x()));
            a.add(round(offset.y()));
            a.add(round(offset.z()));
            JsonObject hip = new JsonObject();
            hip.add("offset", a);
            o.add("hip", hip);
        }
        if (relief != null) {
            JsonObject ads = new JsonObject();
            ads.addProperty("eyeRelief", round(relief));
            o.add("ads", ads);
        }
        return o;
    }

    /** 0.1 mm. */
    private static float round(float m) {
        return Math.round(m * 1e4F) / 1e4F;
    }

    /** {@code "pose": {...}} of {@code def}'s effective pose, for the gun json. */
    public static String snippet(GunDef def) {
        GunDef.Pose p = effective(def);
        JsonObject o = pose(p.hipOffset().lengthSquared() == 0 ? null : p.hipOffset(), p.eyeRelief());
        if (p.hold() != null) {
            o.addProperty("hold", p.hold().key());
        }
        return "\"pose\": " + GSON.toJson(o);
    }

    private static void save() {
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(json(ENTRIES)));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            LOG.warn("{}: not saved: {}", file, ex.toString());
        }
    }
}
