package com.wf.mineassault.client.harness;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Flashback through its public API, by reflection: Flashback is a separate mod (remapped by Connector, so not a compile
 * dependency) and is never modified. Mirrors the calls of the editor's own UI: the replay server, the editor state
 * with its undoable scene history, and the screenshot window's one-frame export. Every method throws
 * {@link IllegalStateException} when Flashback is absent or its API differs.
 */
final class FlashbackBridge {
    private static final String P = "com.moulberry.flashback.";
    private static final Class<?> FLASHBACK = cls("Flashback");

    private FlashbackBridge() {
    }

    static boolean present() {
        return FLASHBACK != null;
    }

    private static Class<?> cls(String name) {
        try {
            return Class.forName(name.contains(".") && name.startsWith("com.") ? name : P + name);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    private static Class<?> need(String name) {
        Class<?> c = cls(name);
        if (c == null) {
            throw new IllegalStateException("Flashback is not installed (or " + name + " moved)");
        }
        return c;
    }

    private static Method method(Class<?> c, String name, int argc) {
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == argc) {
                return m;
            }
        }
        throw new IllegalStateException("Flashback API changed: " + c.getSimpleName() + "." + name + "/" + argc);
    }

    static Object call(Object target, String name, Object... args) {
        try {
            return method(target.getClass(), name, args.length).invoke(target, args);
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object callStatic(Class<?> c, String name, Object... args) {
        try {
            return method(c, name, args.length).invoke(null, args);
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object field(Object target, String name) {
        try {
            return target.getClass().getField(name).get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Flashback API changed: field " + name, e);
        }
    }

    private static RuntimeException unwrap(InvocationTargetException e) {
        Throwable t = e.getCause() == null ? e : e.getCause();
        return t instanceof RuntimeException r ? r : new IllegalStateException(t);
    }

    // --- replay ------------------------------------------------------------------------------------------------

    static Object replayServer() {
        return present() ? callStatic(FLASHBACK, "getReplayServer") : null;
    }

    static Object requireReplay() {
        Object rs = replayServer();
        if (rs == null) {
            throw new IllegalStateException("No replay is open; use open_replay first");
        }
        return rs;
    }

    static int localPlayerId() {
        return (int) call(requireReplay(), "getLocalPlayerId");
    }

    static boolean exporting() {
        return present() && (boolean) callStatic(FLASHBACK, "isExporting");
    }

    static Path replayFolder() {
        return (Path) callStatic(need("Flashback"), "getReplayFolder");
    }

    static void openReplay(Path path) {
        callStatic(need("Flashback"), "openReplayWorld", path);
    }

    static JsonObject replayStatus() {
        JsonObject o = new JsonObject();
        Object rs = replayServer();
        o.addProperty("inReplay", rs != null);
        o.addProperty("exporting", exporting());
        if (rs == null) {
            return o;
        }
        Object meta = call(rs, "getMetadata");
        o.addProperty("replay", String.valueOf(field(meta, "name")));
        o.addProperty("tick", (int) call(rs, "getReplayTick"));
        o.addProperty("totalTicks", (int) call(rs, "getTotalReplayTicks"));
        o.addProperty("paused", (boolean) field(rs, "replayPaused"));
        o.addProperty("speed", (float) call(rs, "getDesiredTickRate", true) / 20f);
        o.addProperty("fastForwarding", (boolean) field(rs, "fastForwarding"));
        o.addProperty("localPlayerId", (int) call(rs, "getLocalPlayerId"));
        return o;
    }

    static void playback(Integer tick, Boolean paused, Float speed) {
        Object rs = requireReplay();
        if (speed != null) {
            call(rs, "setDesiredTickRate", speed * 20f, true);
        }
        if (paused != null) {
            try {
                rs.getClass().getField("replayPaused").setBoolean(rs, paused);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        if (tick != null) {
            int total = (int) call(rs, "getTotalReplayTicks");
            call(rs, "goToReplayTick", Math.max(0, Math.min(total, tick)));
            // As the timeline does: a keyframed camera shows while paused.
            Object force = field(rs, "forceApplyKeyframes");
            call(force, "set", true);
        }
    }

    /** {@code eye}: x, y, z is where the camera is (the viewer entity's feet are an eye height lower). */
    static void setCamera(double x, double y, double z, double yaw, double pitch, double roll, boolean eye) {
        requireReplay();
        if (eye && Minecraft.getInstance().player != null) {
            y -= Minecraft.getInstance().player.getEyeHeight();
        }
        try {
            Object handler = need("keyframe.handler.MinecraftKeyframeHandler").getConstructor(Minecraft.class)
                    .newInstance(Minecraft.getInstance());
            call(handler, "applyCameraPosition", new Vector3d(x, y, z), yaw, pitch, roll);
            // A paused replay does not tick: the previous-tick position and rotation would stay what is rendered.
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.setOldPosAndRot();
                mc.player.yHeadRotO = mc.player.yHeadRot;
                mc.player.yBodyRotO = mc.player.yBodyRot;
            }
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- editor state ------------------------------------------------------------------------------------------

    private static Object editorState() {
        Object es = callStatic(need("state.EditorStateManager"), "getCurrent");
        if (es == null) {
            throw new IllegalStateException("No replay is open (no editor state)");
        }
        return es;
    }

    private static Gson gson() {
        try {
            return (Gson) need("FlashbackGson").getField("COMPRESSED").get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static String editorStateJson() {
        Object es = editorState();
        long stamp = (long) call(es, "acquireRead");
        try {
            JsonObject json = gson().toJsonTree(es, need("state.EditorState")).getAsJsonObject();
            json.addProperty("sceneIndex", (int) call(es, "getSceneIndex"));
            return json.toString();
        } finally {
            call(es, "release", stamp);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> tracks(Object scene) {
        return (List<Object>) field(scene, "keyframeTracks");
    }

    private static Object type(String id) {
        for (Object t : (List<?>) callStatic(need("keyframe.KeyframeRegistry"), "getTypes")) {
            if (call(t, "id").equals(id)) {
                return t;
            }
        }
        throw new IllegalArgumentException("Unknown keyframe type: " + id);
    }

    private static Object action(String kind, Object type, Object... rest) {
        Class<?> c = need("state.EditorSceneHistoryAction$" + kind);
        for (Constructor<?> k : c.getConstructors()) {
            if (k.getParameterCount() == 1 + rest.length) {
                try {
                    Object[] args = new Object[1 + rest.length];
                    args[0] = type;
                    System.arraycopy(rest, 0, args, 1, rest.length);
                    return k.newInstance(args);
                } catch (InvocationTargetException e) {
                    throw unwrap(e);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        throw new IllegalStateException("Flashback API changed: " + kind);
    }

    private static void push(Object scene, List<Object> undo, List<Object> redo, String description) {
        try {
            Object entry = need("state.EditorSceneHistoryEntry").getConstructors()[0].newInstance(undo, redo,
                    description);
            call(scene, "push", entry);
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static String setKeyframes(JsonObject args) {
        Object es = editorState();
        long stamp = (long) call(es, "acquireWrite");
        try {
            Object scene = call(es, "getCurrentScene", stamp);
            Class<?> keyframe = need("keyframe.Keyframe");
            // Parse everything first, so that a bad keyframe changes nothing.
            Map<Integer, Object> keyframes = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : args.getAsJsonObject("keyframes").entrySet()) {
                keyframes.put(Integer.parseInt(e.getKey()), gson().fromJson(e.getValue(), keyframe));
            }
            List<Object> tracks = tracks(scene);
            int existing = -1;
            Object trackType;
            if (args.has("track")) {
                existing = args.get("track").getAsInt();
                if (existing < 0 || existing >= tracks.size()) {
                    throw new IllegalArgumentException("No track " + existing + " in the current scene");
                }
                trackType = field(tracks.get(existing), "keyframeType");
            } else if (args.has("type")) {
                trackType = type(args.get("type").getAsString());
                for (int i = 0; i < tracks.size() && existing < 0; i++) {
                    if (field(tracks.get(i), "keyframeType") == trackType) {
                        existing = i;
                    }
                }
            } else {
                throw new IllegalArgumentException("Give either track or type");
            }
            for (Object k : keyframes.values()) {
                if (call(k, "keyframeType") != trackType) {
                    throw new IllegalArgumentException("The " + call(trackType, "id") + " track can't hold a "
                            + call(call(k, "keyframeType"), "id") + " keyframe");
                }
            }
            int index = existing;
            if (index < 0) {
                index = tracks.size();
                push(scene, List.of(action("RemoveTrack", trackType, index)),
                        List.of(action("AddTrack", trackType, index)), "Added " + call(trackType, "name") + " track");
            }
            for (Map.Entry<Integer, Object> e : keyframes.entrySet()) {
                call(scene, "setKeyframe", index, e.getKey(), e.getValue());
            }
            call(es, "markDirty");
            return "Set " + keyframes.size() + " keyframe(s) on track " + index;
        } finally {
            call(es, "release", stamp);
        }
    }

    @SuppressWarnings("unchecked")
    static String removeKeyframes(JsonObject args) {
        Object es = editorState();
        long stamp = (long) call(es, "acquireWrite");
        try {
            Object scene = call(es, "getCurrentScene", stamp);
            List<Object> tracks = tracks(scene);
            int index = args.get("track").getAsInt();
            if (index < 0 || index >= tracks.size()) {
                throw new IllegalArgumentException("No track " + index + " in the current scene");
            }
            Object track = tracks.get(index);
            Object trackType = field(track, "keyframeType");
            Map<Integer, Object> byTick = (Map<Integer, Object>) field(track, "keyframesByTick");
            List<Object> undo = new ArrayList<>();
            List<Object> redo = new ArrayList<>();
            JsonArray ticks = args.getAsJsonArray("ticks");
            for (JsonElement t : ticks) {
                int tick = t.getAsInt();
                Object old = byTick.get(tick);
                if (old != null) {
                    undo.add(action("SetKeyframe", trackType, index, tick, call(old, "copy")));
                    redo.add(action("RemoveKeyframe", trackType, index, tick));
                }
            }
            push(scene, undo, redo, "Removed " + redo.size() + " keyframe(s)");
            call(es, "markDirty");
            return "Removed " + redo.size() + " keyframe(s) from track " + index;
        } finally {
            call(es, "release", stamp);
        }
    }

    // --- Flashback's own screenshot export ---------------------------------------------------------------------

    /**
     * What the editor's screenshot window does: a one-frame PNG export of the replay's current tick from the current
     * camera, started by setting {@code Flashback.EXPORT_JOB}. The export runs on Flashback's own frame loop; poll the
     * status until {@code exporting} is false again.
     */
    static String exportScreenshot(Path output, Integer width, Integer height, boolean transparent) {
        Object rs = requireReplay();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            throw new IllegalStateException("No camera (no player)");
        }
        if (exporting()) {
            throw new IllegalStateException("An export is already running");
        }
        try {
            Object config = callStatic(need("Flashback"), "getConfig");
            Object internal = field(config, "internalExport");
            int[] resolution = (int[]) field(internal, "resolution");
            Object editor = call(editorState(), "copyWithoutKeyframes");
            int tick = (int) call(rs, "getReplayTick");
            Class<?> container = need("combo_options.VideoContainer");
            Object png = container.getField("PNG_SEQUENCE").get(null);
            Constructor<?> ctor = null;
            for (Constructor<?> k : need("exporting.ExportSettings").getConstructors()) {
                if (k.getParameterCount() == 23) {
                    ctor = k;
                }
            }
            if (ctor == null) {
                throw new IllegalStateException("Flashback API changed: ExportSettings constructor");
            }
            Object settings = ctor.newInstance(null, editor, mc.player.position(), mc.player.getYRot(),
                    mc.player.getXRot(), width != null ? width : resolution[0], height != null ? height : resolution[1],
                    tick, tick, 1.0, false, png, null, null, 0, transparent, (boolean) field(internal, "ssaa"),
                    (boolean) field(internal, "noGui"), false, false, null, output, null);
            Field count = need("Utils").getField("exportSequenceCount");
            count.setInt(null, count.getInt(null) + 1);
            Object job = need("exporting.ExportJob").getConstructors()[0].newInstance(settings);
            need("Flashback").getField("EXPORT_JOB").set(null, job);
            return "Exporting tick " + tick + " to " + output;
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The encoder the dialog would use: its own choice for the codec (the saved selection when it still works),
     * else the codec's first encoder. A null here crashes the export.
     */
    private static String encoderFor(Object config, Object codec) {
        try {
            Method m = need("editor.ui.windows.StartExportWindow").getDeclaredMethod("getSelectedEncoderForCodec",
                    need("configuration.FlashbackConfigV1"), need("combo_options.VideoCodec"));
            m.setAccessible(true);
            Object chosen = m.invoke(null, config, codec);
            if (chosen != null) {
                return (String) chosen;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // fall through to the codec's own list
        }
        String[] all = (String[]) call(codec, "getEncoders");
        if (all == null || all.length == 0) {
            throw new IllegalStateException("No working encoder for " + codec);
        }
        return all[0];
    }

    /**
     * What the editor's export dialog does with the settings it last saved (container, codec, encoder, frame rate,
     * audio): a video export of {@code start..end} from the current camera, started by setting
     * {@code Flashback.EXPORT_JOB}. Poll the status until {@code exporting} is false again.
     */
    static String exportVideo(Path output, Integer start, Integer end, Integer width, Integer height,
                              Boolean recordAudio) {
        Object rs = requireReplay();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            throw new IllegalStateException("No camera (no player)");
        }
        if (exporting()) {
            throw new IllegalStateException("An export is already running");
        }
        try {
            Object config = callStatic(need("Flashback"), "getConfig");
            Object in = field(config, "internalExport");
            int[] resolution = (int[]) field(in, "resolution");
            float[] framerate = (float[]) field(in, "framerate");
            int total = (int) call(rs, "getTotalReplayTicks");
            int from = start != null ? Math.max(0, start) : 0;
            int to = end != null ? Math.min(total, end) : total;
            Constructor<?> ctor = null;
            for (Constructor<?> k : need("exporting.ExportSettings").getConstructors()) {
                if (k.getParameterCount() == 23) {
                    ctor = k;
                }
            }
            if (ctor == null) {
                throw new IllegalStateException("Flashback API changed: ExportSettings constructor");
            }
            Object codec = field(in, "videoCodec");
            String encoder = encoderFor(config, codec);
            boolean audio = recordAudio != null ? recordAudio : (boolean) field(in, "recordAudio");
            Object settings = ctor.newInstance(null, call(editorState(), "copy"), mc.player.position(),
                    mc.player.getYRot(), mc.player.getXRot(), width != null ? width : resolution[0],
                    height != null ? height : resolution[1], from, to, (double) Math.max(1f, framerate[0]),
                    (boolean) field(in, "resetRng"), field(in, "container"), codec, encoder, 20000, (boolean) field(in, "transparentBackground"),
                    (boolean) field(in, "ssaa"), (boolean) field(in, "noGui"), audio, (boolean) field(in, "stereoAudio"),
                    field(in, "audioCodec"), output, null);
            Field count = need("Utils").getField("exportSequenceCount");
            count.setInt(null, count.getInt(null) + 1);
            Object job = need("exporting.ExportJob").getConstructors()[0].newInstance(settings);
            need("Flashback").getField("EXPORT_JOB").set(null, job);
            return "Exporting ticks " + from + ".." + to + " to " + output + (audio ? " (with audio)" : "");
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
