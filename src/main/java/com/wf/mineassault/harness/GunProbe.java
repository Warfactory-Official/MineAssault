package com.wf.mineassault.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import java.util.EnumMap;
import java.util.Map;

/**
 * Held gun probe (harness {@code gun_state}): what the player's gun holds, which clip plays, and where the hand
 * anchors ({@code ma_grip_right} / {@code ma_grip_left}) land on screen. Anchors are tracked as normalised device
 * coordinates over every drawn frame since {@link #reset()}: a grip outside [-1, 1] (or behind the camera) is a
 * hand out of frame, the failure of a clip or a view angle that throws the gun off screen.
 */
public final class GunProbe implements ViewObserver {
    public static final GunProbe INSTANCE = new GunProbe();
    private static final RigRole[] ANCHORS = {RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT};

    private final Map<RigRole, Track> tracks = new EnumMap<>(RigRole.class);
    private final Matrix4f clip = new Matrix4f();
    private final Vector4f p = new Vector4f();
    private boolean registered;
    private int frames;
    /** Per drawn frame: sprint, ads and both palms' NDC (x, y, w); the last {@link #LOG} frames. */
    private static final int LOG = 900;
    private final java.util.ArrayDeque<float[]> log = new java.util.ArrayDeque<>();
    private float lastSprint, lastAds, lastLayerTime;
    /** Node watched by {@code gun_trace}: per drawn frame [ms, 3x3 rotation of its palette matrix]. */
    private volatile String watch;
    private final java.util.ArrayDeque<float[]> watchLog = new java.util.ArrayDeque<>();
    private final long t0 = System.nanoTime();

    private GunProbe() {
    }

    private static final class Track {
        float minX = 9, maxX = -9, minY = 9, maxY = -9;
        int out, behind;
    }

    public void reset() {
        if (!registered) {
            ViewObservers.register(this);
            registered = true;
        }
        tracks.clear();
        synchronized (log) {
            log.clear();
        }
        frames = 0;
    }

    @Override
    public void gunFrame(com.wf.mineassault.pack.def.GunDef def, GunState state, com.wf.mineassault.view.GunRig rig,
                         com.wf.mineassault.anim.GunAnimator.Sample animation, ItemStack stack,
                         net.minecraft.client.multiplayer.ClientLevel level, float ads, float sprint, float pull, float tilt,
                         float fov, float cameraYaw, float cameraPitch, float cameraRoll, int windowWidth, int windowHeight,
                         Matrix4fc adsPlacement, Matrix4fc weaponPose, Matrix4fc cameraPose, Matrix4fc renderMatrix,
                         org.joml.Vector3fc pocket, org.joml.Vector3fc hipGrip, String gripSource, boolean pistolHold,
                         float[] clearance, boolean unloadPending) {
        lastSprint = sprint;
        lastAds = ads;
        lastLayerTime = animation.stateLayerCount > 0 ? animation.stateLayerTime[0] : -1F;
    }

    @Override
    public void armBones(Matrix4fc modelToPose, org.joml.Vector3fc rightShoulder, org.joml.Vector3fc rightElbow,
                         org.joml.Vector3fc rightPalm, org.joml.Vector3fc leftShoulder, org.joml.Vector3fc leftElbow,
                         org.joml.Vector3fc leftPalm) {
        if (!registered) {
            return;
        }
        Matrix4f m = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(modelToPose);
        float[] e = new float[10];
        e[0] = (System.nanoTime() - t0) / 1e6F;
        e[1] = lastSprint;
        e[2] = lastAds;
        org.joml.Vector3fc[] palms = {rightPalm, leftPalm};
        for (int i = 0; i < 2; i++) {
            Vector4f q = new Vector4f(palms[i].x(), palms[i].y(), palms[i].z(), 1);
            m.transform(q);
            e[3 + i * 3] = q.w > 1e-4F ? q.x / q.w : 9F;
            e[4 + i * 3] = q.w > 1e-4F ? q.y / q.w : 9F;
            e[5 + i * 3] = q.w;
        }
        synchronized (log) {
            log.addLast(e);
            if (log.size() > LOG) {
                log.removeFirst();
            }
        }
    }

    @Override
    public void nodes(String prefix, NodeTable table, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
        String w = watch;
        if (w != null && "gun".equals(prefix)) {
            int slot = table.slotOfName(w);
            if (slot >= 0 && slot < palette.length) {
                Matrix4f m = palette[slot];
                float[] e = {(System.nanoTime() - t0) / 1e6F, m.m00(), m.m01(), m.m02(), m.m10(), m.m11(), m.m12(), m.m20(), m.m21(), m.m22(), lastLayerTime};
                synchronized (watchLog) {
                    watchLog.addLast(e);
                    if (watchLog.size() > 6000) {
                        watchLog.removeFirst();
                    }
                }
            }
        }
        if (!registered || !"gun".equals(prefix)) {
            return;
        }
        clip.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(modelToPose);
        frames++;
        for (RigRole role : ANCHORS) {
            var node = rig.get(role);
            if (node == null || node.nodeSlot() < 0 || node.nodeSlot() >= palette.length) {
                continue;
            }
            var t = palette[node.nodeSlot()].getTranslation(new org.joml.Vector3f());
            p.set(t.x, t.y, t.z, 1);
            clip.transform(p);
            Track tr = tracks.computeIfAbsent(role, r -> new Track());
            if (p.w <= 1e-4F) {
                tr.behind++;
                continue;
            }
            float x = p.x / p.w, y = p.y / p.w;
            tr.minX = Math.min(tr.minX, x);
            tr.maxX = Math.max(tr.maxX, x);
            tr.minY = Math.min(tr.minY, y);
            tr.maxY = Math.max(tr.maxY, y);
            if (Math.abs(x) > 1F || Math.abs(y) > 1F) {
                tr.out++;
            }
        }
    }

    /** One JSON object: held gun, its feed state and the hand tracks since the last reset. */
    public static String state(boolean reset) {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        ItemStack stack = mc.player == null ? ItemStack.EMPTY : mc.player.getMainHandItem();
        if (!(stack.getItem() instanceof GunItem gun)) {
            o.addProperty("gun", "none");
            return o.toString();
        }
        GunState s = LocalGun.state(stack);
        o.addProperty("gun", gun.def().id().toString());
        o.addProperty("magItem", s.mag().map(m -> m.item().value().toString()).orElse(""));
        o.addProperty("mag", s.mag().map(m -> m.contents().total()).orElse(-1));
        o.addProperty("magReserve", s.mag().map(m -> m.reserve()).orElse(-1));
        o.addProperty("internal", s.internal().total());
        o.addProperty("chamber", s.chamber().map(Object::toString).orElse(""));
        o.addProperty("cell", s.cell().map(c -> c.stack().getItem().toString() + " x" + c.stack().getCount()).orElse(""));
        o.addProperty("bolt", s.bolt().toString());
        o.addProperty("busy", LocalGun.previewBusy());
        o.addProperty("clipTime", LocalGun.previewTime());
        o.addProperty("clipLength", LocalGun.previewLength());
        INSTANCE.tracksTo(o);
        if (reset) {
            INSTANCE.reset();
        }
        return o.toString();
    }

    public static void watch(@org.jetbrains.annotations.Nullable String node) {
        synchronized (INSTANCE.watchLog) {
            INSTANCE.watchLog.clear();
        }
        INSTANCE.watch = node;
    }

    public static String watchTrace() {
        JsonArray rows = new JsonArray();
        synchronized (INSTANCE.watchLog) {
            for (float[] e : INSTANCE.watchLog) {
                JsonArray r = new JsonArray();
                for (float v : e) {
                    r.add(Math.round(v * 10000F) / 10000F);
                }
                rows.add(r);
            }
        }
        return rows.toString();
    }

    /** The palm trace as [ms, sprint, ads, rx, ry, rw, lx, ly, lw] rows. */
    public static String trace() {
        JsonArray rows = new JsonArray();
        synchronized (INSTANCE.log) {
            for (float[] e : INSTANCE.log) {
                JsonArray r = new JsonArray();
                for (int i = 0; i < 9; i++) {
                    r.add(Math.round(e[i] * 1000F) / 1000F);
                }
                rows.add(r);
            }
        }
        return rows.toString();
    }

    private void tracksTo(JsonObject o) {
        o.addProperty("frames", frames);
        JsonObject hands = new JsonObject();
        tracks.forEach((role, t) -> {
            JsonObject h = new JsonObject();
            JsonArray box = new JsonArray();
            for (float v : new float[]{t.minX, t.maxX, t.minY, t.maxY}) {
                box.add(Math.round(v * 100F) / 100F);
            }
            h.add("ndcBox", box);
            h.addProperty("framesOutside", t.out);
            h.addProperty("framesBehind", t.behind);
            hands.add(role.key(), h);
        });
        o.add("hands", hands);
    }
}
