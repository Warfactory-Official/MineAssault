package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.gemrender.ui.Canvas;
import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.mineassault.gun.GunItem;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.Round;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/**
 * Hip crosshair sized by the current spread cone ({@code ServerFire.spread}): plus (gap = cone radius) or circle
 * (radius = cone radius), at the barrel vanishing point. GUI px.
 */
public final class Crosshair {
    /** Plus gap / circle radius floor: ticks never merge. */
    static final float MIN_GAP = 2;
    static final float TICK = 4;
    static final float TAU_S = 0.08F;
    private static final int FILL = 0xE6F2F2EA;
    private static final int RIM = 0x99141412;

    /** Server rule ({@link ServerRulesEvent}); true until the server says otherwise. */
    static boolean hipAllowed = true;
    @Nullable
    private static GunState shapeState;
    private static GunDef.Crosshair shape = GunDef.Crosshair.PLUS;
    /** {@link #shapeState}'s armed weapon. */
    @Nullable
    private static Underbarrel.Armed armed;
    @Nullable
    private static Round shapeRound;
    private static float radius = -1;
    private static long lastNanos;

    private Crosshair() {
    }

    static void onRules(ServerRulesEvent r) {
        hipAllowed = r.hipCrosshair();
    }

    /** Pack override, else circle for pellets or an unpowered explosive, else plus (rifles, rockets). */
    static GunDef.Crosshair shape(@Nullable GunDef.Crosshair pack, int pellets, boolean motor, boolean explosive) {
        if (pack != null) {
            return pack;
        }
        return pellets > 1 || explosive && !motor ? GunDef.Crosshair.CIRCLE : GunDef.Crosshair.PLUS;
    }

    /** Screen radius of a cone of half-angle {@code deg} at vertical FOV {@code fovDeg}, {@code height} px tall. */
    static float px(float deg, float fovDeg, float height) {
        return (float) (Math.tan(Math.toRadians(deg)) / Math.tan(Math.toRadians(fovDeg) / 2) * height / 2);
    }

    static float approach(float cur, float target, float dt) {
        return cur < 0 ? target : target + (cur - target) * (float) Math.exp(-dt / TAU_S);
    }

    /**
     * At hip in first person when the server allows it, at the barrel ray's vanishing point
     * ({@code ViewmodelRenderer.CROSS}; none this frame => centre; shots blocked => none).
     */
    public record Hip() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float bx, float by, float bw, float bh) {
                    Minecraft mc = Minecraft.getInstance();
                    GunItem held = LocalGun.held();
                    LocalPlayer p = mc.player;
                    float[] c = ViewmodelRenderer.CROSS;
                    if (held == null || p == null || !hipAllowed || LocalGun.ads(ev.partialTick) > 0 || c[2] < 0
                            || !mc.options.getCameraType().isFirstPerson() || p.getMainHandItem().getItem() != held) {
                        return;
                    }
                    var win = mc.getWindow();
                    double k = win.getGuiScale();
                    float x = c[2] == 0 ? win.getGuiScaledWidth() / 2F : (float) (c[0] / k);
                    float y = c[2] == 0 ? win.getGuiScaledHeight() / 2F : (float) (c[1] / k);
                    Crosshair.draw(ev.canvas, p, held.def(), LocalGun.state(p.getMainHandItem()), ev.partialTick, x, y);
                }
            };
        }
    }

    /** At GUI {@code (x, y)}; {@code def} + {@code s} = host gun, shape + spread of its armed weapon. */
    static void draw(Canvas c, LocalPlayer p, GunDef def, GunState s, float pt, float x, float y) {
        if (s != shapeState) {
            shapeState = s;
            armed = Underbarrel.armed(def, s);
            Round r = next(armed.def(), armed.state());
            shapeRound = r;
            shape = shape(armed.def().crosshair(), r == null ? 1 : r.pellets(), r != null && r.motor() != null,
                    r != null && r.explosive() != null);
        }
        if (shape == GunDef.Crosshair.NONE) {
            return;
        }
        boolean moving = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) > ServerFire.MOVING;
        float cone = ServerFire.spread(armed.def(), armed.state(), AhfStance.posture(p), LocalGun.ads(pt), moving,
                LocalGun.air(), p.level().getGameTime(), Durability.client())
                * (shapeRound == null ? 1 : shapeRound.coneMul());
        var win = Minecraft.getInstance().getWindow();
        float target = Math.max(px(cone, ViewmodelRenderer.worldFovNow(), win.getHeight()) / (float) win.getGuiScale(),
                MIN_GAP);
        long now = System.nanoTime();
        radius = approach(radius, target, Mth.clamp((now - lastNanos) / 1e9F, 0, 0.25F));
        lastNanos = now;
        if (shape == GunDef.Crosshair.CIRCLE) {
            c.ring(x, y, radius, 2, RIM);
            c.ring(x, y, radius, 1, FILL);
        } else {
            for (int i = 0; i < 4; i++) {
                float dx = i == 0 ? 1 : i == 1 ? -1 : 0, dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                c.line(x + dx * (radius - 0.5F), y + dy * (radius - 0.5F), x + dx * (radius + TICK + 0.5F),
                        y + dy * (radius + TICK + 0.5F), 2, RIM);
                c.line(x + dx * radius, y + dy * radius, x + dx * (radius + TICK), y + dy * (radius + TICK), 1, FILL);
            }
        }
    }

    /** Round of the next shot, else chambered, else top of the feed; none loaded => null. */
    @Nullable
    private static Round next(GunDef def, GunState s) {
        GunLogic.Shot sh = GunLogic.consume(def, s);
        ResourceLocation id = sh != null ? sh.round() : s.chamber().orElse(null);
        if (id == null) {
            MagContents feed = s.mag().map(MagRef::contents).orElse(s.internal());
            id = feed.isEmpty() ? null : feed.top();
        }
        return id == null ? null : Round.orNull(id);
    }
}
