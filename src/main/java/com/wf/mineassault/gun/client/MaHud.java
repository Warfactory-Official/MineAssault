package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.anim.debug.PoseTuner;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.barrel.api.BarrelSpec;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.core.api.OrderedRegistry;
import com.wf.wflib.ui.api.*;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.HudText;
import com.wf.wflib.ui.api.widget.Icon;
import com.wf.wflib.ui.api.widget.Point;
import com.wf.wflib.ui.api.widget.Sized;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.wf.wflib.ui.api.Ui.*;

/**
 * MineAssault's HUD: subject {@code gun} (the held gun, null otherwise) and the {@code mineassault:gun}
 * preset = hip crosshair + {@link #OVERLAYS}, ammo readout, key hints, debug overlays.
 */
public final class MaHud {
    public static final ResourceLocation GUN = MineAssault.id("gun");
    public static final Subject<GunItem> SUBJECT = Subject.register("gun", GunItem.class, MaHud::held);
    /** Drawn over the hip crosshair while a gun is held; layout built at client setup. */
    public static final OrderedRegistry<WidgetDef> OVERLAYS = OrderedRegistry.create("mineassault:hud_overlays");

    private static UiInstance instance;
    private static long memoFrame = -1;
    private static GunState memoHost;
    private static GunDef memoDef;
    private static Underbarrel.Armed memoArmed;
    private static Map<Slot, Mount> gearTree;
    private static GunDef gearDef;
    private static boolean magnifiable;
    private static boolean light;
    private static boolean under;
    private static BarrelState barrelFrom;
    private static long barrelTime;
    private static BarrelState barrelNow;

    private MaHud() {
    }

    private static WidgetDef[] debugOverlays() {
        List<WidgetDef> out = new ArrayList<>();
        ViewPort.get().debugOverlays(out::add);
        out.add(new PoseTuner.Overlay());
        return out.toArray(WidgetDef[]::new);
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

    private static void memo() {
        long frame = UiHud.frame();
        if (frame == memoFrame) {
            return;
        }
        memoFrame = frame;
        GunDef def = LocalGun.held().def();
        GunState host = LocalGun.state(Minecraft.getInstance().player.getMainHandItem());
        if (host != memoHost || def != memoDef) {
            memoHost = host;
            memoDef = def;
            memoArmed = Underbarrel.armed(def, host);
        }
        Map<Slot, Mount> tree = host.attachments();
        if (tree != gearTree || def != gearDef) {
            gearTree = tree;
            gearDef = def;
            magnifiable = Sights.magnifiable(host);
            light = WeaponLight.fitted(def, host);
            under = Underbarrel.path(tree) != null;
        }
    }

    /** Armed weapon ({@link Underbarrel}) of the held gun. */
    static Underbarrel.Armed armed() {
        memo();
        return memoArmed;
    }

    static GunState state() {
        return armed().state();
    }

    private static Sights.Sight sight(GunItem g) {
        memo();
        List<Sights.Sight> l = SightControl.list(g.def(), memoHost);
        return l.get(Sights.index(l, memoHost));
    }

    /** Host barrel cooled to now; per tick. */
    private static BarrelState barrel(GunItem g) {
        LocalPlayer p = Minecraft.getInstance().player;
        BarrelState from = Guns.state(p.getMainHandItem()).barrel();
        long time = p.level().getGameTime();
        if (from != barrelFrom || time != barrelTime) {
            barrelFrom = from;
            barrelTime = time;
            barrelNow = from.at(g.def().barrel(), time);
        }
        return barrelNow;
    }

    /** Zero + mode, loaded rounds, chamber over spares + feed; right-aligned rows. */
    private static WidgetDef readout() {
        String white = "alpha(#F4F4F2, gun.alpha)";
        String gray = "alpha(#D8D8D4, gun.alpha)";
        return when("gun.alpha > 0", place("ui.width - " + GunHud.MARGIN, "ui.height - " + GunHud.MARGIN,
                Point.BOTTOM_RIGHT, column(GunHud.ROW_GAP, Align.END,
                        sized(0, GunHud.MODE_H, place("0", "0", Point.TOP_RIGHT, row(5, Align.CENTER,
                                row(2.5F, Align.CENTER,
                                        when("gun.zeros > 1", new Icon(GunHud.svg("zero"), 4.5F, 8, gray, true)),
                                        new HudText("{gun.zero} m", white, true, "1")),
                                new GunHud.ModeIcon()))),
                        sized(0, GunHud.ROUND_ROW, when("gun.round_kinds > 0", place("0", "0", Point.TOP_RIGHT,
                                row(3, Align.CENTER, new HudText("{gun.ammo}", gray, true, "0.8"),
                                        repeat("gun.loads", false, 1, new AmmoGlyph(GunHud.ROUND_ROW, "gun.alpha", true)))))),
                        row(6, Align.END, column(3, Align.END, new GunHud.ChamberIcon(),
                                        when("gun.spares >= 0", new HudText("{gun.spares}", white, true, "2.2"))),
                                new GunHud.Feed()))));
    }

    /** Above the readout: JAMMED + reload key, heat bar (shown with the readout or while hazy). */
    private static WidgetDef barrelHud() {
        String vis = "max(gun.alpha, clamp(gun.haze * 3, 0, 1))";
        return place("ui.width - " + GunHud.MARGIN, "ui.height - " + (GunHud.MARGIN + GunHud.READOUT_H + 4),
                Point.BOTTOM_RIGHT, column(2, Align.END,
                        when("gun.jammed", new HudText("{tr:hud.mineassault.jammed} [{key:key.mineassault.reload}]",
                                "blink(0.6) ? #FFF4F4F2 : #FF9C9C98", true, "1")),
                        when("gun.heat > 0.02", bar(40, 2, "gun.heat", "alpha(mixc(#B4B4B0, #FFFFFF, gun.haze), " + vis + ")",
                                "alpha(#141412, 0.5 * " + vis + ")"))));
    }

    private static String hintLabel(String name) {
        return "{tr:hud.mineassault.hint." + name + "}";
    }

    private static String key(String name) {
        return "key.mineassault." + name;
    }

    /** Bottom left, handling; hidden aiming or riding. */
    private static WidgetDef handlingHints() {
        return when("gun.ads < 0.5 && !player.passenger", place(Integer.toString(GunHud.MARGIN),
                "ui.height - " + GunHud.MARGIN, Point.BOTTOM_LEFT, column(1.5F, Align.START,
                        keyHint("!gun.disposable", GunHud.svg("hint_reload"), hintLabel("reload"), false, key("reload")),
                        keyHint("gun.manual", GunHud.svg("hint_cycle"), hintLabel("cycle"), false, key("cycle")),
                        keyHint("gun.modes > 1", GunHud.svg("hint_mode"), hintLabel("mode"), false, key("fire_mode")),
                        keyHint("gun.alt", hintLabel("alt_fire"), false, key("alt_fire")),
                        keyHint("gun.alt_aim", hintLabel("alt_fire"), false, "key.use"),
                        keyHint("!gun.disposable", GunHud.svg("hint_mag_check"), hintLabel("mag_check"), false, key("mag_check")),
                        keyHint("gun.slots", GunHud.svg("hint_attachments"), hintLabel("attachments"), false, key("attachments")),
                        keyHint("true", GunHud.svg("hint_kneel"), hintLabel("kneel"), false, key("kneel")),
                        keyHint("true", GunHud.svg("hint_prone"), hintLabel("prone"), false, key("prone")),
                        keyHint("gun.zeros > 1", GunHud.svg("hint_zero"), hintLabel("zero"), false, key("zero_up"),
                                key("zero_down")))));
    }

    /** Above the barrel readout, optics and fitted gear: only keys the current gun answers. */
    private static WidgetDef gearHints() {
        return when("!player.passenger", place("ui.width - " + GunHud.MARGIN,
                "ui.height - " + (GunHud.MARGIN + GunHud.READOUT_H + 18), Point.BOTTOM_RIGHT, column(1.5F, Align.END,
                        keyHint("gun.rest_bipod", hintLabel("rest_bipod"), true, key("bipod")),
                        keyHint("gun.rest_brace", hintLabel("rest_brace"), true, key("bipod")),
                        keyHint("gun.rest_stow_bipod", hintLabel("rest_stow_bipod"), true, key("bipod")),
                        keyHint("gun.rest_unbrace", hintLabel("rest_unbrace"), true, key("bipod")),
                        keyHint("gun.ads >= 0.5 && gun.zeros > 1", GunHud.svg("hint_zero"), hintLabel("zero"), true,
                                key("zero_up"), key("zero_down")),
                        keyHint("gun.ads >= 0.5 && gun.sights > 1", hintLabel("sight"), true, key("sight")),
                        keyHint("gun.ads >= 0.5", hintLabel("breath"), true, "key.use"),
                        keyHint("gun.magnifiable", hintLabel("magnifier"), true, key("magnifier")),
                        keyHint("gun.sensors", hintLabel("sensor"), true, key("sight_sensor")),
                        keyHint("gun.rangefinder", hintLabel("rangefind"), true, key("rangefind")),
                        keyHint("gun.light", hintLabel("light"), true, key("light")),
                        keyHint("gun.under", hintLabel("underbarrel"), true, key("underbarrel")),
                        keyHint("gun.barrel_change", hintLabel("barrel"), true, key("barrel")),
                        keyHint("gun.service", hintLabel("service"), true, key("service")),
                        keyHint("gun.clean", hintLabel("clean"), true, key("clean")))));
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
        Signals.num(SUBJECT, "zero", g -> sight(g).zeroRange());
        Signals.num(SUBJECT, "zeros", g -> {
            Sights.Sight s = sight(g);
            return s.ranged() > 0 ? 0 : s.zeros().size();
        });
        Signals.num(SUBJECT, "sights", g -> {
            memo();
            return SightControl.list(g.def(), memoHost).size();
        });
        Signals.num(SUBJECT, "round_kinds", g -> GunHud.kinds(state(), armed().def()).size());
        Signals.items(SUBJECT, "loads", g -> GunHud.kinds(state(), armed().def()), AmmoGlyph.VARIANT);
        Signals.text(SUBJECT, "ammo", 40, g -> GunHud.names(state(), armed().def()));
        Signals.num(SUBJECT, "spares", g -> GunHud.spares(Minecraft.getInstance().player, armed().def()));
        Signals.num(SUBJECT, "modes", g -> armed().def().fireModes().size());
        Signals.bool(SUBJECT, "disposable", g -> armed().def().disposable() != null);
        Signals.bool(SUBJECT, "manual", g -> true);
        Signals.bool(SUBJECT, "slots", g -> !g.def().slots().isEmpty());
        Signals.bool(SUBJECT, "magnifiable", g -> {
            memo();
            return magnifiable;
        });
        Signals.bool(SUBJECT, "sensors", g -> {
            Sights.Sight s = sight(g);
            Mount m = s.path() == null || !s.pip() ? null : Tree.mount(memoHost.attachments(), s.path());
            return m != null && m.def().sensorModes() > 1;
        });
        Signals.bool(SUBJECT, "rangefinder", g -> {
            Sights.Sight s = sight(g);
            Mount m = s.path() == null ? null : Tree.mount(memoHost.attachments(), s.path());
            return m != null && m.def().rangefinder() != null;
        });
        Signals.bool(SUBJECT, "light", g -> {
            memo();
            return light;
        });
        Signals.bool(SUBJECT, "alt", g -> armed().def().mechanics().alt() != null && !armed().def().mechanics().alt().aim());
        Signals.bool(SUBJECT, "alt_aim", g -> armed().def().mechanics().alt() != null && armed().def().mechanics().alt().aim());
        Signals.bool(SUBJECT, "under", g -> {
            memo();
            return under;
        });
        for (RestKey.Action a : RestKey.Action.values()) {
            Signals.bool(SUBJECT, "rest_" + a.name().toLowerCase(Locale.ROOT),
                    g -> RestKey.HOOK.get().action(Minecraft.getInstance().player) == a);
        }
        Signals.bool(SUBJECT, "barrel_change", g -> g.def().barrel().quickChange() && g.def().maintenance().modularBarrel());
        Signals.bool(SUBJECT, "service", g -> Service.pick(g.def(), Guns.state(Minecraft.getInstance().player.getMainHandItem()),
                Minecraft.getInstance().player.getInventory().items) != null);
        Signals.bool(SUBJECT, "clean", g -> Cleaning.needed(g.def(), Guns.state(Minecraft.getInstance().player.getMainHandItem()))
                && Cleaning.kit(Minecraft.getInstance().player.getInventory().items) >= 0);
        UiLayouts.register(layout(GUN, stack(
                when("gun.present", stack(absolute(stack(overlays())),
                        readout(), barrelHud(), handlingHints(), gearHints())),
                absolute(stack(debugOverlays())))));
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
