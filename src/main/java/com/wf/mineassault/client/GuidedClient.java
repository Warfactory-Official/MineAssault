package com.wf.mineassault.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.fx.GunFx;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.GuidedLock;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.client.cam.FeedPass;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;

/**
 * Shooter's lock mirror ({@link GuidedLock}): progress predicted between syncs, LOCKED only from the server. HUD
 * brackets on the target (seeking: closing in + pulsing; locked: solid), tones per beat.
 */
public final class GuidedClient {
    static final GunDef.Sound SEEKING = new GunDef.Sound(MineAssault.id("lock.seeking"), 0.5F, 1, 0, 4, 0);
    static final GunDef.Sound LOCKED = new GunDef.Sound(MineAssault.id("lock.locked"), 0.5F, 1, 0, 4, 0);
    /** Tone period, ticks. */
    static final int SEEK_BEAT = 6;
    static final int LOCK_BEAT = 3;
    /** Bracket half-size floor, GUI px; seeking starts {@code 1 + SPREAD} times the final size. */
    static final float MIN_HALF = 7;
    static final float SPREAD = 1.5F;
    private static final int SEEK_RGB = 0xE8E070;
    private static final int LOCK_RGB = 0xFF3030;

    private static int target = -1;
    private static int progress;
    private static boolean locked;
    private static int beat;
    private static boolean shown;
    private static float sx;
    private static float sy;
    private static float half;

    private GuidedClient() {
    }

    public static void register(RegisterGuiLayersEvent e) {
        e.registerAbove(VanillaGuiLayers.CROSSHAIR, MineAssault.id("lock"), GuidedClient::render);
    }

    public static void onLock(GuidedLock l) {
        target = l.target();
        progress = l.progress();
        locked = l.locked();
    }

    /** Client trigger gate: {@code requireLock} without a server LOCKED => no shot sent. */
    public static boolean mayFire(GunDef def) {
        return def.guided() == null || !def.guided().requireLock() || locked;
    }

    @Nullable
    private static GuidedDef held() {
        GunItem g = LocalGun.held();
        return g == null ? null : g.def().guided();
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        GuidedDef g = held();
        if (g == null || mc.player == null) {
            reset();
            return;
        }
        if (mc.isPaused() || target < 0) {
            return;
        }
        if (!locked) {
            progress = Math.min(progress + 1, g.lockTicks() - 1);
        }
        if (beat++ % (locked ? LOCK_BEAT : SEEK_BEAT) == 0) {
            GunDef.Sound s = LocalGun.held().def().sounds().get(locked ? "lockLocked" : "lockSeeking");
            GunFx.play(mc.player, s != null ? s : locked ? LOCKED : SEEKING);
        }
    }

    /** Target centre -> GUI coordinates with this frame's matrices; offscreen feed passes skipped. */
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || FeedPass.active()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        GuidedDef g = held();
        Entity t = g == null || target < 0 || mc.level == null ? null : mc.level.getEntity(target);
        shown = false;
        if (t == null) {
            return;
        }
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 c = t.getPosition(pt).add(0, t.getBbHeight() / 2, 0).subtract(e.getCamera().getPosition());
        Vector4f v = new Vector4f((float) c.x, (float) c.y, (float) c.z, 1).mul(e.getModelViewMatrix())
                .mul(e.getProjectionMatrix());
        if (v.w <= 1e-3F) {
            return;
        }
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        sx = (v.x / v.w + 1) / 2 * w;
        sy = (1 - v.y / v.w) / 2 * h;
        float r = Math.max(t.getBbWidth(), t.getBbHeight()) / 2;
        float size = Math.max(MIN_HALF, r * e.getProjectionMatrix().m11() / v.w * h / 2);
        half = locked ? size : size * (1 + SPREAD * (1 - progress / (float) g.lockTicks()));
        shown = true;
    }

    static void render(GuiGraphics gg, DeltaTracker dt) {
        if (!shown || held() == null || Minecraft.getInstance().options.hideGui) {
            return;
        }
        float a = locked ? 1 : 0.55F + 0.45F * (float) Math.abs(Math.sin((beat + dt.getGameTimeDeltaPartialTick(false))
                * Math.PI / SEEK_BEAT));
        int color = Math.round(a * 255) << 24 | (locked ? LOCK_RGB : SEEK_RGB);
        int x0 = Math.round(sx - half);
        int x1 = Math.round(sx + half);
        int y0 = Math.round(sy - half);
        int y1 = Math.round(sy + half);
        int arm = Math.max(3, Math.round(half / 2));
        corner(gg, x0, y0, arm, 1, 1, color);
        corner(gg, x1, y0, arm, -1, 1, color);
        corner(gg, x0, y1, arm, 1, -1, color);
        corner(gg, x1, y1, arm, -1, -1, color);
    }

    private static void corner(GuiGraphics gg, int x, int y, int arm, int dx, int dy, int color) {
        gg.fill(Math.min(x, x + dx * arm), Math.min(y, y + dy), Math.max(x, x + dx * arm), Math.max(y, y + dy), color);
        gg.fill(Math.min(x, x + dx), Math.min(y, y + dy * arm), Math.max(x, x + dx), Math.max(y, y + dy * arm), color);
    }

    public static void reset() {
        target = -1;
        progress = 0;
        locked = false;
        beat = 0;
        shown = false;
    }
}
