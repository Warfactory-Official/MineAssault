package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.debug.PoseTuner;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.NodePoints;
import com.wf.wflib.barrel.api.BarrelSpec;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.core.api.OrderedRegistry;
import com.wf.wflib.ui.api.Signals;
import com.wf.wflib.ui.api.Subject;
import com.wf.wflib.ui.api.UiHud;
import com.wf.wflib.ui.api.UiInstance;
import com.wf.wflib.ui.api.UiLayouts;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.Point;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

import static com.wf.wflib.ui.api.Ui.*;

/**
 * MineAssault's HUD: subject {@code gun} (the held gun, null otherwise) and the {@code mineassault:gun}
 * preset = hip crosshair + {@link #OVERLAYS}, ammo silhouettes, debug overlays.
 */
public final class MaHud {
    public static final ResourceLocation GUN = MineAssault.id("gun");
    public static final Subject<GunItem> SUBJECT = Subject.register("gun", GunItem.class, MaHud::held);
    /** Drawn over the hip crosshair while a gun is held; layout built at client setup. */
    public static final OrderedRegistry<WidgetDef> OVERLAYS = OrderedRegistry.create("mineassault:hud_overlays");

    private static UiInstance instance;

    private MaHud() {
    }

    private static WidgetDef[] overlays() {
        List<WidgetDef> out = new ArrayList<>();
        out.add(new Crosshair.Hip());
        out.addAll(OVERLAYS.values());
        return out.toArray(WidgetDef[]::new);
    }

    /** Held gun when the stack this frame still matches it (swap mid-tick => none). */
    static GunItem held() {
        LocalPlayer p = Minecraft.getInstance().player;
        GunItem held = LocalGun.held();
        return p == null || held == null || p.getMainHandItem().getItem() != held ? null : held;
    }

    /** Armed weapon ({@link Underbarrel}) of the held gun. */
    private static Underbarrel.Armed armed() {
        return LocalGun.armed(Minecraft.getInstance().player.getMainHandItem());
    }

    private static GunState state() {
        return armed().state();
    }

    /** Host barrel cooled to now. */
    private static BarrelState barrel(GunItem g) {
        LocalPlayer p = Minecraft.getInstance().player;
        return Guns.state(p.getMainHandItem()).barrel().at(g.def().barrel(), p.level().getGameTime());
    }

    /** Above the seated feed: JAMMED + reload key, heat bar (shown with the ammo HUD or while hazy). */
    private static WidgetDef barrelHud() {
        String vis = "max(gun.alpha, clamp(gun.haze * 3, 0, 1))";
        return place("ui.width - " + GunHud.MARGIN, "ui.height - " + (GunHud.MARGIN + GunHud.MAIN_H + 4),
                Point.BOTTOM_RIGHT, column(2, Align.END,
                        when("gun.jammed", text("{tr:hud.mineassault.jammed} [{key:key.mineassault.reload}]",
                                "blink(0.6) ? #FFFF5030 : #FFE8E2C8", true, "1")),
                        when("gun.heat > 0.02", bar(GunHud.MAIN_W, 3, "gun.heat",
                                "alpha(mixc(#E8E2C8, #FF4A20, gun.haze), " + vis + ")",
                                "alpha(#141412, 0.6 * " + vis + ")"))));
    }

    public static void register() {
        Signals.num(SUBJECT, "alpha", g -> LocalGun.hudAlpha(LocalGun.now(
                Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false))));
        Signals.num(SUBJECT, "ads", g -> LocalGun.ads(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false)));
        Signals.bool(SUBJECT, "internal", g -> armed().def().feed() instanceof GunDef.Feed.Internal);
        Signals.bool(SUBJECT, "mag", g -> state().mag().isPresent());
        Signals.num(SUBJECT, "rounds", g -> {
            GunState s = state();
            return armed().def().feed() instanceof GunDef.Feed.Internal ? s.internal().total()
                    : s.mag().isPresent() ? s.mag().get().live() : 0;
        });
        Signals.num(SUBJECT, "capacity", g -> {
            GunState s = state();
            if (armed().def().feed() instanceof GunDef.Feed.Internal in) {
                return in.capacity();
            }
            if (s.mag().isEmpty()) {
                return 0;
            }
            MagRef m = s.mag().get();
            return m.contents().capacity(m.def().capacity());
        });
        Signals.bool(SUBJECT, "chambered", g -> state().chamber().isPresent());
        Signals.bool(SUBJECT, "jammed", g -> state().bolt() == Bolt.JAMMED);
        Signals.num(SUBJECT, "heat", g -> {
            BarrelSpec spec = g.def().barrel();
            return (barrel(g).temp() - BarrelState.AMBIENT) / (spec.max() - BarrelState.AMBIENT);
        });
        Signals.num(SUBJECT, "haze", g -> barrel(g).haze());
        UiLayouts.register(layout(GUN, stack(
                when("gun.present", stack(absolute(stack(overlays())),
                        new GunHud.Ammo(), barrelHud())),
                absolute(stack(new NodePoints.Overlay(), new PoseTuner.Overlay())))));
        UiHud.addSource(UiHud.Layer.MAIN, MineAssault.id("hud_main"), 0, out -> {
            if (Minecraft.getInstance().player == null) {
                return;
            }
            if (instance == null || !instance.current()) {
                instance = UiLayouts.get(GUN).instantiate();
            }
            out.add(instance);
        });
    }
}
