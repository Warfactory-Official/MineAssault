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
 * Client hip offset overrides by gun id, {@code config/mineassault/pose_overrides.json}, pack {@code pose} schema
 * ({@code hip.offset}); wins over the pack's. Out of bounds => clamped + warned. Read at startup + resource reload;
 * written by the tuner.
 */
public final class PoseOverrides {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record Entry(Vector3fc offset) {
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

    /** Pack pose with the override's hip offset. */
    public static GunDef.Pose effective(GunDef def) {
        Entry e = ENTRIES.get(def.id());
        if (e == null) {
            return def.pose();
        }
        GunDef.Pose p = def.pose();
        return new GunDef.Pose(e.offset(), p.hold(), p.arms());
    }

    @Nullable
    public static Entry get(ResourceLocation id) {
        return ENTRIES.get(id);
    }

    /** Clamped; null => entry removed. Saved. */
    public static void set(ResourceLocation id, @Nullable Vector3fc offset) {
        if (offset == null) {
            ENTRIES.remove(id);
        } else {
            ENTRIES.put(id, clamp(id, offset));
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
                JsonArray a = en.getValue().getAsJsonObject().getAsJsonObject("hip").getAsJsonArray("offset");
                out.put(id, clamp(id, new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(),
                        a.get(2).getAsFloat())));
            } catch (RuntimeException ex) {
                LOG.warn("{}: entry {} skipped: {}", file, en.getKey(), ex.toString());
            }
        }
    }

    private static Entry clamp(ResourceLocation id, Vector3fc offset) {
        Vector3f o = new Vector3f();
        if (WeaponPose.clampOffset(offset, o)) {
            LOG.warn("pose override {}: hip offset {} clamped to +-{} m", id, offset, GunDef.Pose.HIP_OFFSET_MAX);
        }
        return new Entry(o);
    }

    static JsonObject json(Map<ResourceLocation, Entry> entries) {
        JsonObject root = new JsonObject();
        entries.forEach((id, e) -> root.add(id.toString(), pose(e.offset())));
        return root;
    }

    /** Pack {@code pose} object of the given fields (null => left out). */
    static JsonObject pose(@Nullable Vector3fc offset) {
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
        return o;
    }

    /** 0.1 mm. */
    private static float round(float m) {
        return Math.round(m * 1e4F) / 1e4F;
    }

    /** {@code "pose": {...}} of {@code def}'s effective pose, for the gun json. */
    public static String snippet(GunDef def) {
        GunDef.Pose p = effective(def);
        JsonObject o = pose(p.hipOffset().lengthSquared() == 0 ? null : p.hipOffset());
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
