package com.wf.mineassault.view.debug;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.wflib.cam.api.client.FeedPass;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.client.ClientRounds;
import com.wf.wflib.round.api.client.RoundObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Harness ({@link ViewProbe#barrelOn}): per own shot, window px every level frame until the round ends or {@link #TICKS}, against a
 * flight along the barrel ray the gun was drawn with in the last hand frame (drawn muzzle, crosshair direction, same
 * recurrence and speed): {@code maxPx} = the round as drawn until the server re-aims it onto its spread round;
 * {@code idealPx} = the unspread launch (origin, direction) flown by the same recurrence; {@code spreadPx} = drawn
 * after the re-aim; {@code crossPx} = crosshair of the shot's drawn frame vs the launch direction's vanishing point
 * through that frame's level projection (hurt, bob in it). One {@code MA_BARREL} log line per shot.
 */
public final class BarrelProbe implements RoundObserver {
    private static final Logger LOG = LogUtils.getLogger();
    static final int TICKS = 20;
    /** Last finished shot: {@code {maxPx, originPx, dirDeg, frames, launchM, idealPx, spreadPx, crossPx (-1: no crosshair)}}. */
    public static final float[] LAST = new float[8];
    /**
     * Harness: range along the sight line (m); per shot {@link #EXPECT} = where the unspread launch crosses it,
     * {@code {right, up}} MOA off the sight line (WFLib recurrence: bore parallax + drop); never reached => 1e6.
     */
    public static final float[] EXPECT = new float[2];

    private static final class Track {
        final int seq;
        final Vec3 muzzle;
        final Vec3 dir;
        final Vec3 origin;
        final Vec3 launch;
        boolean resynced;
        float idealPx;
        float spreadPx;
        final double speed;
        final KineticPreset preset;
        final float launchPx;
        final String view;
        float maxPx;
        float originPx = Float.NaN;
        float crossPx = -1;
        final double dirDeg;
        int frames;

        Track(int seq, Vec3 muzzle, Vec3 dir, Vec3 origin, Vec3 launch, double speed, KineticPreset preset,
              double dirDeg, float launchPx, String view) {
            this.seq = seq;
            this.origin = origin;
            this.launch = launch;
            this.muzzle = muzzle;
            this.dir = dir;
            this.speed = speed;
            this.preset = preset;
            this.dirDeg = dirDeg;
            this.launchPx = launchPx;
            this.view = view;
        }
    }

    private static final List<Track> TRACKS = new ArrayList<>();
    private static final Vector4f P = new Vector4f();
    private static final Matrix4f PV = new Matrix4f();
    /** Last hand frame: drawn muzzle + barrel direction (world), launch point projected there. */
    private static Vec3 drawnMuzzle;
    private static Vec3 drawnDir;
    private static final float[] PX = new float[2];
    private static final float[] PX2 = new float[2];
    /** Level projection x view of the last level frame / of the last hand frame; crosshair of that frame. */
    private static final Matrix4f LEVEL_PV = new Matrix4f();
    private static final Matrix4f DRAWN_PV = new Matrix4f();
    private static final float[] DRAWN_CROSS = new float[3];

    private BarrelProbe() {
    }

    /** Hand pass: what this frame drew (world). */
    public static void drawn(Vec3 muzzle, Vec3 dir) {
        if (ViewProbe.PROBE.barrelOn) {
            drawnMuzzle = muzzle;
            drawnDir = dir;
            DRAWN_PV.set(LEVEL_PV);
            System.arraycopy(ViewmodelRenderer.CROSS, 0, DRAWN_CROSS, 0, 3);
        }
    }

    /** Own shot launched at {@code origin} along {@code dir} (unit), {@code speed} blocks/tick; sight line {@code aim}. */
    public static void shot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset,
                            Vec3 aim) {
        if (!ViewProbe.PROBE.barrelOn || drawnMuzzle == null) {
            return;
        }
        Vec3 a = aim.normalize(), eye = p.getEyePosition();
        Vec3 hit = Zeroing.cross(origin.subtract(eye), dir, a, ViewProbe.PROBE.expectRange,
                Zeroing.Flight.of(preset, speed));
        Vec3 right = a.cross(new Vec3(0, 1, 0)).normalize(), up = right.cross(a);
        EXPECT[0] = hit == null ? 1e6F : (float) Math.toDegrees(Math.atan2(hit.dot(right), ViewProbe.PROBE.expectRange)) * 60;
        EXPECT[1] = hit == null ? 1e6F : (float) Math.toDegrees(Math.atan2(hit.dot(up), ViewProbe.PROBE.expectRange)) * 60;
        double deg = Math.toDegrees(Math.atan2(dir.cross(drawnDir).length(), dir.dot(drawnDir)));
        String view = String.format(Locale.ROOT, "fov=%.1f ads=%.2f", ViewmodelRenderer.worldFovNow(),
                LocalGun.shouldered(1));
        Track t = new Track(seq, drawnMuzzle, drawnDir, origin, dir, speed, preset, deg,
                (float) origin.distanceTo(drawnMuzzle), view);
        var win = Minecraft.getInstance().getWindow();
        P.set((float) dir.x, (float) dir.y, (float) dir.z, 0);
        DRAWN_PV.transform(P);
        if (DRAWN_CROSS[2] > 0 && P.w > 1e-6F) {
            t.crossPx = (float) Math.hypot((P.x / P.w + 1) / 2 * win.getWidth() - DRAWN_CROSS[0],
                    (1 - P.y / P.w) / 2 * win.getHeight() - DRAWN_CROSS[1]);
        }
        TRACKS.add(t);
    }

    public static void register() {
        ClientRounds.OBSERVERS.register(MineAssault.id("barrel_probe"), 0, new BarrelProbe());
    }

    @Override
    public void tick(ClientRounds.Round round) {
    }

    @Override
    public void resynced(ClientRounds.Round round, Vec3 before) {
        Minecraft mc = Minecraft.getInstance();
        if (!ViewProbe.PROBE.barrelOn || mc.player == null || round.shooterId() != mc.player.getId()) {
            return;
        }
        for (Track t : TRACKS) {
            if (t.seq == round.seq()) {
                t.resynced = true;
            }
        }
    }

    public static void onRenderLevel(RenderLevelStageEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (!ViewProbe.PROBE.barrelOn || e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || mc.player == null
                || FeedPass.active()) {
            return;
        }
        LEVEL_PV.set(e.getProjectionMatrix()).mul(e.getModelViewMatrix());
        if (TRACKS.isEmpty()) {
            return;
        }
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 cam = e.getCamera().getPosition();
        PV.set(LEVEL_PV);
        var win = mc.getWindow();
        for (int i = TRACKS.size() - 1; i >= 0; i--) {
            Track t = TRACKS.get(i);
            List<ClientRounds.Round> rs = ClientRounds.byShot(mc.player.getId(), t.seq);
            ClientRounds.Round r = rs.isEmpty() ? null : rs.getFirst();
            if (r == null || r.ended() || r.age() > TICKS) {
                finish(t);
                TRACKS.remove(i);
                continue;
            }
            float f = r.age() == 0 ? 0 : pt;
            Vec3 at = new Vec3(r.ix(pt), r.iy(pt), r.iz(pt));
            Vec3 want = expected(t.muzzle, t.dir, t, r.age(), f);
            Vec3 ideal = expected(t.origin, t.launch, t, r.age(), f);
            if (!project(want.subtract(cam), win.getWidth(), win.getHeight(), PX2)) {
                continue;
            }
            if (project(ideal.subtract(cam), win.getWidth(), win.getHeight(), PX)) {
                t.idealPx = Math.max(t.idealPx, (float) Math.hypot(PX[0] - PX2[0], PX[1] - PX2[1]));
            }
            if (!project(at.subtract(cam), win.getWidth(), win.getHeight(), PX)) {
                continue;
            }
            float d = (float) Math.hypot(PX[0] - PX2[0], PX[1] - PX2[1]);
            if (t.frames == 0) {
                t.originPx = d;
            }
            if (t.resynced) {
                t.spreadPx = Math.max(t.spreadPx, d);
            } else {
                t.maxPx = Math.max(t.maxPx, d);
                t.frames++;
            }
        }
    }

    /** Barrel-ray flight at tick {@code age} + {@code pt}: {@code x += v; v *= decay(|v|); vy -= g} (doubles). */
    static Vec3 expected(Vec3 from, Vec3 dir, Track t, int age, float pt) {
        double x = from.x, y = from.y, z = from.z;
        double vx = dir.x * t.speed, vy = dir.y * t.speed, vz = dir.z * t.speed;
        double px = x, py = y, pz = z;
        for (int n = 0; n < age; n++) {
            px = x;
            py = y;
            pz = z;
            x += vx;
            y += vy;
            z += vz;
            double k = t.preset.decay(Math.sqrt(vx * vx + vy * vy + vz * vz));
            vx *= k;
            vy = vy * k - t.preset.gravity();
            vz *= k;
        }
        return age == 0 ? new Vec3(x, y, z) : new Vec3(px + (x - px) * pt, py + (y - py) * pt, pz + (z - pz) * pt);
    }

    private static boolean project(Vec3 rel, int w, int h, float[] out) {
        P.set((float) rel.x, (float) rel.y, (float) rel.z, 1);
        PV.transform(P);
        if (P.w <= 1e-4F) {
            return false;
        }
        out[0] = (P.x / P.w + 1) / 2 * w;
        out[1] = (1 - P.y / P.w) / 2 * h;
        return true;
    }

    private static void finish(Track t) {
        LAST[0] = t.maxPx;
        LAST[1] = t.originPx;
        LAST[2] = (float) t.dirDeg;
        LAST[3] = t.frames;
        LAST[4] = t.launchPx;
        LAST[5] = t.idealPx;
        LAST[6] = t.spreadPx;
        LAST[7] = t.crossPx;
        ViewProbe.PROBE.barrelFinished++;
        Vec3 d = t.origin.subtract(t.muzzle);
        LOG.info(String.format(Locale.ROOT, "MA_BARREL seq=%d %s frames=%d maxPx=%.3f originPx=%.3f dirDeg=%.4f "
                + "launchM=%.5f (%.4f %.4f %.4f) idealPx=%.3f spreadPx=%.3f crossPx=%.3f", t.seq, t.view, t.frames,
                t.maxPx, t.originPx, t.dirDeg, t.launchPx, d.x, d.y, d.z, t.idealPx, t.spreadPx, t.crossPx));
    }
}
