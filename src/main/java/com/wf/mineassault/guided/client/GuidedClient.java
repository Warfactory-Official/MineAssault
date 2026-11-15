package com.wf.mineassault.guided.client;

import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.LockState;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.client.FireGates;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.gun.client.MaHud;
import com.wf.mineassault.guided.GuidedLock;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.audio.api.AudioCategory;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.audio.api.client.Cue;
import com.wf.wflib.cam.api.client.FeedPass;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;

/**
 * Shooter's lock mirror ({@link GuidedLock}): progress predicted between syncs, LOCKED only from the server. HUD
 * brackets on the target (seeking: closing in + pulsing; locked: solid), tones per beat.
 */
public final class GuidedClient {
    static final SoundSpec SEEKING = new SoundSpec(MineAssault.id("lock.seeking"), 0.5F, 1, 0, 4, 0);
    static final SoundSpec LOCKED = new SoundSpec(MineAssault.id("lock.locked"), 0.5F, 1, 0, 4, 0);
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

    public static void onLock(GuidedLock l) {
        target = l.target();
        progress = l.progress();
        locked = l.locked();
    }

    public static void register() {
        LockState.source = GuidedClient::lockState;
        FireGates.GATES.register(MineAssault.id("guided_lock"), 0, GuidedClient::mayFire);
        MaHud.OVERLAYS.register(MineAssault.id("lock_brackets"), 0, new Brackets());
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, GuidedClient::onTick);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, GuidedClient::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> reset());
    }

    /** Client trigger gate: {@code requireLock} without a server LOCKED => no shot sent. */
    static boolean mayFire(GunDef def) {
        return def.guided() == null || !def.guided().requireLock() || locked;
    }

    /** 0 no target, 1 seeking, 2 locked. */
    public static int lockState() {
        return target < 0 ? 0 : locked ? 2 : 1;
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
            SoundSpec s = LocalGun.held().def().sounds().get(locked ? "lockLocked" : "lockSeeking");
            mc.getSoundManager().play(new Cue(s != null ? s : locked ? LOCKED : SEEKING, AudioCategory.ALERTS, false));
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

    /** Corner brackets on the target: closing in while seeking (pulsing yellow), red and steady once locked. */
    public record Brackets() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float bx, float by, float bw, float bh) {
                    if (!shown || held() == null) {
                        return;
                    }
                    float a = locked ? 1 : 0.55F + 0.45F * (float) Math.abs(Math.sin((beat + ev.partialTick) * Math.PI / SEEK_BEAT));
                    int color = Math.round(a * 255) << 24 | (locked ? LOCK_RGB : SEEK_RGB);
                    int x0 = Math.round(sx - half);
                    int x1 = Math.round(sx + half);
                    int y0 = Math.round(sy - half);
                    int y1 = Math.round(sy + half);
                    int arm = Math.max(3, Math.round(half / 2));
                    Canvas c = ev.canvas;
                    corner(c, x0, y0, arm, 1, 1, color);
                    corner(c, x1, y0, arm, -1, 1, color);
                    corner(c, x0, y1, arm, 1, -1, color);
                    corner(c, x1, y1, arm, -1, -1, color);
                }
            };
        }
    }

    private static void corner(Canvas c, int x, int y, int arm, int dx, int dy, int color) {
        c.fill(Math.min(x, x + dx * arm), Math.min(y, y + dy), Math.max(x, x + dx * arm), Math.max(y, y + dy), color);
        c.fill(Math.min(x, x + dx), Math.min(y, y + dy * arm), Math.max(x, x + dx), Math.max(y, y + dy * arm), color);
    }

    public static void reset() {
        target = -1;
        progress = 0;
        locked = false;
        beat = 0;
        shown = false;
    }
}
