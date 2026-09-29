package com.wf.mineassault.pack;


import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.net.ShotAck;
import com.wf.mineassault.pack.JsonIn.Obj;
import com.wf.mineassault.pack.JsonIn.Range;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.Named;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.wflib.ammo.AmmoVariant;
import com.wf.wflib.ammo.Calibre;
import com.wf.wflib.ammo.CalibreKind;
import com.wf.wflib.ammo.CaseMaterial;
import com.wf.wflib.ammo.Casing;
import com.wf.wflib.ammo.ProjectileLook;
import com.wf.wflib.round.effect.ImpactEffects;
import com.wf.wflib.round.effect.ImpactTrigger;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector2fc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** JSON -> def records; schema only. Cross-references: {@link Validator}. */
final class DefParser {
    static final Set<String> SOUND_KEYS = Set.of("fire", "fireSuppressed", "fireDistant", "fireLast", "dryFire",
            "fire3p", "fireSuppressed3p", "fireTail", "casing", "holster", "hit", "hitHead", "kill", "lockSeeking",
            "lockLocked");
    static final Set<String> SURFACES = Set.of("stone", "wood", "metal", "glass", "water", "flesh", "dirt");
    static final Set<String> ROUND_SOUND_KEYS = Set.of("impact", "flyby", "crack");
    private static final Pattern SEGMENT_SOUND = Pattern.compile("([A-Za-z]+)\\.(\\d+)");
    private static final Pattern RGB = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Range CHANCE = new Range(0, true, 1, false);
    private static final Range CONE = new Range(0, true, 90, false);
    private static final Range FOV = new Range(0, true, 180, false);

    private DefParser() {
    }

    /** {@code coopReload} as written; null => default rule. */
    /** Bare name => built-in namespace; null => not an RL. Pack sets checked by {@code Validator}. */
    @Nullable
    static ResourceLocation poseSet(String s) {
        String rl = s.indexOf(':') < 0 ? PoseSets.RIFLE.getNamespace() + ":" + s : s;
        return JsonIn.isRl(rl) ? ResourceLocation.parse(rl) : null;
    }

    record ParsedGun(GunDef def, @Nullable Boolean coopReload) {
    }

    // ------------------------------------------------------------------ display

    static Display display(Obj o) {
        ResourceLocation model = o.rl("model");
        List<Display.Skin> skins = o.list("skins", DefParser::skin, true, false);
        Obj d = o.obj("display");
        Transform gui = null, ground = null, frame = null, third = null;
        if (d != null) {
            gui = d.optTransform("gui");
            ground = d.optTransform("ground");
            frame = d.optTransform("frame");
            third = d.optTransform("thirdPerson");
            d.end();
        }
        return new Display(model, skins, gui, ground, frame, third);
    }

    @Nullable
    private static Display.Skin skin(JsonElement e, String path, Sink s) {
        Obj o = Obj.of(e, path, s);
        String name = o.reqStr("name");
        ResourceLocation texture = o.reqRl("texture");
        ResourceLocation glow = o.rl("glow");
        o.end();
        return texture == null ? null : new Display.Skin(name, texture, glow);
    }

    // ------------------------------------------------------------------ round

    static RoundDef round(ResourceLocation id, JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        if (o.has("variant")) {
            ResourceLocation ref = o.reqRl("variant");
            Map<String, GunDef.Sound> sounds = o.map("sounds", DefParser::roundSoundKey, DefParser::sound);
            o.end();
            return ref == null ? null : new RoundDef(id, ref, null, Map.copyOf(sounds));
        }
        ResourceLocation calibre = o.reqRl("calibre");
        String name = o.reqStr("name");
        float speed = o.reqNum("speed", Range.POS);
        float mass = o.reqNum("projectileMassKg", Range.POS);
        float drag = o.num("drag", 0, Range.UNIT_OPEN);
        float quadraticDrag = o.num("quadraticDrag", 0, Range.NONNEG);
        float gravity = o.num("gravity", 9.8, Range.NONNEG);
        float damagePerKJ = o.reqNum("damagePerKJ", Range.NONNEG);
        int pellets = o.integer("pellets", 1, 1);
        if (pellets > ShotAck.MAX_KEYS) {
            s.add("pellets", pellets + " above " + ShotAck.MAX_KEYS + " (keys one shot ack carries)");
            pellets = ShotAck.MAX_KEYS;
        }
        int tracer = rgb(o, "tracer", s, true);
        int tip = rgb(o, "tip", s, false);
        AmmoVariant.Pierce pierce = null;
        Obj po = o.obj("pierce");
        if (po != null) {
            pierce = new AmmoVariant.Pierce(po.reqNum("dt", Range.NONNEG), po.reqNum("dr", Range.UNIT));
            po.end();
        }
        AmmoVariant.Explosive explosive = null;
        Obj eo = o.obj("explosive");
        if (eo != null) {
            ResourceLocation warhead = eo.reqRl("warhead");
            float size = eo.reqNum("size", Range.ANY);
            eo.end();
            if (warhead != null) {
                explosive = new AmmoVariant.Explosive(warhead, size);
            }
        }
        AmmoVariant.Motor motor = null;
        Obj mo = o.obj("motor");
        if (mo != null) {
            motor = new AmmoVariant.Motor(mo.reqNum("accel", Range.NONNEG), mo.reqNum("burn", Range.NONNEG));
            mo.end();
        }
        float blockPen = o.num("blockPen", 0, Range.NONNEG);
        float armorPen = o.num("armorPenMm", 0, Range.NONNEG);
        List<AmmoVariant.Effect> effects = o.list("effects", DefParser::effect, false, false);
        ProjectileLook.Override look = look(o.obj("look"), s);
        Map<String, GunDef.Sound> sounds = o.map("sounds", DefParser::roundSoundKey, DefParser::sound);
        if (explosive != null && !sounds.isEmpty()) {
            s.add("sounds", "explosive round: impacts are the warhead's");
        }
        if (motor != null && explosive == null) {
            s.add("motor", "motor without explosive");
        }
        if (motor != null && blockPen > 0) {
            s.add("blockPen", "rockets never pierce");
        }
        o.end();
        if (calibre == null || name == null) {
            return null;
        }
        try {
            return new RoundDef(id, id, new AmmoVariant(id, calibre, name, speed, mass, drag, quadraticDrag, gravity,
                    damagePerKJ, pellets, tracer, tip, pierce, explosive, motor, blockPen, armorPen, effects, look),
                    Map.copyOf(sounds));
        } catch (IllegalArgumentException x) {
            s.add("", x.getMessage());
            return null;
        }
    }

    /** {@code #rrggbb} -> rgb; absent => -1. */
    private static int rgb(Obj o, String key, Sink s, boolean tracer) {
        JsonElement t = o.get(key);
        if (t == null) {
            return AmmoVariant.NONE;
        }
        if (t instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
            int v = Integer.parseInt(p.getAsString().substring(1), 16);
            if (tracer && v == 0) {
                s.add(key, "#000000 draws nothing; omit for no tracer");
            }
            return v;
        }
        s.add(key, "expected #rrggbb, got " + JsonIn.show(t));
        return AmmoVariant.NONE;
    }

    private static ProjectileLook.Override look(@Nullable Obj l, Sink s) {
        if (l == null) {
            return ProjectileLook.Override.NONE;
        }
        Boolean visible = l.optBool("visible");
        String shapeKey = l.str("shape");
        ProjectileLook.Shape shape = null;
        if (shapeKey != null) {
            try {
                shape = ProjectileLook.Shape.byKey(shapeKey);
            } catch (IllegalArgumentException x) {
                s.add(l.at("shape"), x.getMessage());
            }
        }
        ResourceLocation model = l.rl("model");
        Float length = l.has("length") ? l.reqNum("length", Range.POS) : null;
        Float diameter = l.has("diameter") ? l.reqNum("diameter", Range.POS) : null;
        Integer body = l.has("body") ? rgb(l, "body", s, false) : null;
        Integer band = l.has("band") ? rgb(l, "band", s, false) : null;
        Float spin = l.has("spin") ? l.reqNum("spin", Range.NONNEG) : null;
        Boolean trail = l.optBool("trail");
        Boolean flame = l.optBool("flame");
        l.end();
        return new ProjectileLook.Override(visible, shape, model, length, diameter, body, band, spin, trail, flame);
    }

    // ------------------------------------------------------------------ calibre

    static Calibre calibre(ResourceLocation id, JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        String name = o.reqStr("name");
        String kindKey = o.reqStr("kind");
        CalibreKind kind = null;
        if (kindKey != null) {
            try {
                kind = CalibreKind.byKey(kindKey);
            } catch (IllegalArgumentException x) {
                s.add("kind", x.getMessage());
            }
        }
        float bullet = o.reqNum("bulletMm", Range.POS);
        float caseLen = o.reqNum("caseLengthMm", Range.POS);
        float caseMm = o.reqNum("caseMm", Range.POS);
        float neck = o.num("neckMm", caseMm, Range.POS);
        float rim = o.num("rimMm", caseMm, Range.POS);
        float overall = o.reqNum("overallMm", Range.POS);
        float projectile = o.reqNum("projectileLengthMm", Range.POS);
        CaseMaterial material = CaseMaterial.BRASS;
        String mat = o.str("caseMaterial");
        if (mat != null) {
            try {
                material = CaseMaterial.byKey(mat);
            } catch (IllegalArgumentException x) {
                s.add("caseMaterial", x.getMessage());
            }
        }
        Casing casing = null;
        String cas = o.str("casing");
        if (cas != null) {
            try {
                casing = Casing.byKey(cas);
            } catch (IllegalArgumentException x) {
                s.add("casing", x.getMessage());
            }
        }
        float massKg = o.num("massKg", 0, Range.NONNEG);
        int stack = o.has("stackSize") ? o.integer("stackSize", 64, 1) : -1;
        o.end();
        if (name == null || kind == null) {
            return null;
        }
        try {
            return new Calibre(id, name, kind, bullet, caseLen, caseMm, neck, rim, overall, projectile, material,
                    casing != null ? casing : Calibre.defaultCasing(kind, bullet), massKg,
                    stack > 0 ? stack : Calibre.defaultStack(kind));
        } catch (IllegalArgumentException x) {
            s.add("", x.getMessage());
            return null;
        }
    }

    /** Registered id => params bound now (WFLib built-ins always); else at preset build. */
    @Nullable
    private static AmmoVariant.Effect effect(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonObject j)) {
            s.add(path, "expected object, got " + JsonIn.show(e));
            return null;
        }
        JsonObject params = j.deepCopy();
        JsonElement idE = params.remove("id");
        JsonElement onE = params.remove("on");
        JsonElement chanceE = params.remove("chance");
        ResourceLocation id = null;
        if (idE == null) {
            s.add(path, "missing required 'id'");
        } else {
            id = JsonIn.rl(idE, JsonIn.at(path, "id"), s);
        }
        ImpactTrigger on = null;
        if (onE == null) {
            s.add(path, "missing required 'on'");
        } else {
            on = onE instanceof JsonPrimitive p && p.isString() ? ImpactTrigger.byKey(p.getAsString()) : null;
            if (on == null) {
                s.add(JsonIn.at(path, "on"), "expected one of " + Arrays.stream(ImpactTrigger.VALUES)
                        .map(t -> t.key).collect(Collectors.joining("|")) + ", got " + JsonIn.show(onE));
            }
        }
        float chance = chanceE == null ? 1 : (float) JsonIn.num(chanceE, JsonIn.at(path, "chance"), s, CHANCE, 1);
        if (id == null || on == null) {
            return null;
        }
        if (ImpactEffects.exists(id)) {
            try {
                ImpactEffects.bind(id, on, chance, params);
            } catch (IllegalArgumentException x) {
                s.add(path, x.getMessage());
                return null;
            }
        }
        return new AmmoVariant.Effect(id, on, chance, params);
    }

    // ------------------------------------------------------------------ magazine

    static MagazineDef magazine(ResourceLocation id, JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        Display display = display(o);
        ResourceLocation calibre = o.reqRl("calibre");
        int capacity = o.reqInt("capacity", 1);
        MagazineDef.Feed feed = o.choice("feed", MagazineDef.Feed.class, MagazineDef.Feed.BOX);
        int maxLinks = o.integer("maxLinks", 1, 1);
        int coupled = o.integer("coupled", 1, 1);
        if (coupled > MagazineDef.MAX_COUPLED) {
            s.add("coupled", coupled + " above " + MagazineDef.MAX_COUPLED);
        }
        if (coupled > 1 && feed == MagazineDef.Feed.BELT) {
            s.add("coupled", "coupled belt");
        }
        Map<String, Integer> roundNodes = nodeCounts(o, "roundNodes");
        float massKg = o.num("massKg", 0, Range.NONNEG);
        List<Vector2fc> hud = List.of();
        JsonElement h = o.get("hudShape");
        if (h != null) {
            hud = JsonIn.list(h, o.at("hudShape"), s, DefParser::point, false, false);
            if (h instanceof JsonArray a && (a.size() < 3 || a.size() > MagazineDef.MAX_HUD_POINTS)) {
                s.add("hudShape", "polygon needs 3.." + MagazineDef.MAX_HUD_POINTS + " points");
            }
        }
        o.end();
        return new MagazineDef(id, display, calibre, capacity, feed, maxLinks, massKg, hud, coupled, roundNodes);
    }

    /** {@code node -> count >= 0}. */
    private static Map<String, Integer> nodeCounts(Obj o, String key) {
        return Map.copyOf(o.map(key, JsonIn::string, (ve, vp, vs) -> JsonIn.integer(ve, vp, vs, 0, 0)));
    }

    @Nullable
    private static Vector2fc point(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonArray a) || a.size() != 2) {
            s.add(path, "expected [x, y], got " + JsonIn.show(e));
            return null;
        }
        return new Vector2f((float) JsonIn.num(a.get(0), path + "[0]", s, Range.UNIT, 0),
                (float) JsonIn.num(a.get(1), path + "[1]", s, Range.UNIT, 0));
    }

    // ------------------------------------------------------------------ attachment

    static AttachmentDef attachment(ResourceLocation id, JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        Display display = display(o);
        Slot slot = o.reqChoice("slot", Slot.class, Slot.SIGHT);
        Map<AttachmentDef.Stat, AttachmentDef.Modifier> modifiers = new EnumMap<>(AttachmentDef.Stat.class);
        modifiers.putAll(o.map("modifiers", named(AttachmentDef.Stat.class), (me, mp, ms) -> {
            Obj m = Obj.of(me, mp, ms);
            AttachmentDef.Modifier mod = new AttachmentDef.Modifier(m.num("addend", 0, Range.ANY),
                    m.num("percent", 0, Range.ANY), m.num("multiplier", 1, Range.ANY));
            m.end();
            return mod;
        }));
        AttachmentDef.Sight sight = null;
        Obj so = o.obj("sight");
        if (so != null) {
            List<Float> zoom = so.reqList("zoom", (ze, zp, zs) -> (float) JsonIn.num(ze, zp, zs, Range.GE1, 1), true,
                    false);
            Float eyeRelief = so.has("eyeRelief") ? so.num("eyeRelief", 0, Range.POS) : null;
            boolean pip = so.bool("pip", false);
            ResourceLocation mask = so.rl("mask");
            if (mask != null && !pip) {
                s.add("sight.mask", "mask without pip");
            }
            String lensNode = so.str("lensNode");
            if (pip && lensNode != null && (so.has("reticleSize") || so.has("reticleColor"))) {
                s.add("sight.reticleSize", "reticleSize / reticleColor with pip (reticle fills the picture)");
            }
            float reticleSize = so.num("reticleSize", AttachmentDef.Sight.RETICLE_SIZE_MOA, Range.POS);
            int reticleColor = AttachmentDef.Sight.WHITE;
            JsonElement rc = so.get("reticleColor");
            if (rc != null) {
                if (rc instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
                    reticleColor = Integer.parseInt(p.getAsString().substring(1), 16);
                } else {
                    s.add("sight.reticleColor", "expected #rrggbb, got " + JsonIn.show(rc));
                }
            }
            sight = new AttachmentDef.Sight(zoom, pip, so.str("aimNode"), lensNode, so.rl("reticle"), mask,
                    so.num("height", 0, Range.NONNEG), zeros(so), eyeRelief, reticleSize, reticleColor);
            so.end();
        }
        AttachmentDef.Magnifier magnifier = null;
        Obj mo = o.obj("magnifier");
        if (mo != null) {
            magnifier = new AttachmentDef.Magnifier(mo.reqNum("zoom", Range.GE1), mo.transform("folded"));
            mo.end();
        }
        boolean suppressor = o.bool("suppressor", false);
        boolean hideFlash = o.bool("hideFlash", false);
        float massKg = o.num("massKg", 0, Range.NONNEG);
        float mount = 0;
        Obj mt = o.obj("mount");
        if (mt != null) {
            mount = mt.reqNum("length", Range.POS);
            mt.end();
        }
        Map<Slot, GunDef.SlotDef> slots = new EnumMap<>(Slot.class);
        slots.putAll(o.map("slots", named(Slot.class), (se, sp, ss) -> slot(se, sp, ss, null)));
        slots.forEach((k, sd) -> {
            if (sd.rail() != null) {
                s.add("slots." + k.key() + ".rail", "rails on attachment slots unsupported");
            }
        });
        o.end();
        return new AttachmentDef(id, display, slot, Map.copyOf(modifiers), sight, magnifier, suppressor, hideFlash,
                massKg, mount, Map.copyOf(slots));
    }

    /** {@code zeros}: m, strictly ascending, non-empty; absent => {@link GunDef.Ads#DEFAULT_ZEROS}. */
    private static List<Float> zeros(Obj o) {
        if (!o.has("zeros")) {
            return GunDef.Ads.DEFAULT_ZEROS;
        }
        List<Float> z = o.list("zeros", (ze, zp, zs) -> (float) JsonIn.num(ze, zp, zs, Range.POS, 100), true, true);
        for (int i = 1; i < z.size(); i++) {
            if (z.get(i) <= z.get(i - 1)) {
                o.sink.add(o.at("zeros"), "not strictly ascending");
                break;
            }
        }
        return List.copyOf(z);
    }

    private static GunDef.Rail rail(JsonElement e, String path, Sink s) {
        Obj o = Obj.of(e, path, s);
        GunDef.Rail r = new GunDef.Rail(o.reqStr("start"), o.reqStr("end"), o.reqNum("length", Range.POS),
                o.num("height", GunDef.Ads.DEFAULT_HEIGHT_MM, Range.NONNEG));
        o.end();
        return r;
    }

    // ------------------------------------------------------------------ gun

    static ParsedGun gun(ResourceLocation id, JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        Display display = display(o);
        GunDef.Feed feed = feed(o);
        GunDef.Action action = o.choice("action", GunDef.Action.class, GunDef.Action.CLOSED);
        List<GunDef.FireMode> modes = o.reqList("fireModes",
                (me, mp, ms) -> JsonIn.choice(me, mp, ms, GunDef.FireMode.class, null), true, true);
        int burst = o.integer("burst", 3, 2);
        if (o.has("burst") && !modes.contains(GunDef.FireMode.BURST)) {
            s.add("burst", "burst without burst fire mode");
        }
        float rpm = o.reqNum("rpm", Range.POS);
        float velocityFactor = 1, damageFactor = 1;
        Obj b = o.obj("ballistics");
        if (b != null) {
            velocityFactor = b.num("velocityFactor", 1, Range.POS);
            damageFactor = b.num("damageFactor", 1, Range.NONNEG);
            b.end();
        }
        Obj sp = o.reqObj("spread");
        GunDef.Spread spread = new GunDef.Spread(sp.reqNum("stand", Range.NONNEG), sp.reqNum("kneel", Range.NONNEG),
                sp.reqNum("prone", Range.NONNEG), sp.reqNum("move", Range.NONNEG), sp.reqNum("ads", Range.NONNEG));
        sp.end();
        GunDef.Recoil recoil = recoil(o.reqObj("recoil"));
        Obj a = o.reqObj("ads");
        GunDef.Ads ads = new GunDef.Ads(a.reqNum("time", Range.POS), a.num("zoom", 1, Range.GE1), a.str("aimNode"),
                a.num("heightOverBore", GunDef.Ads.DEFAULT_HEIGHT_MM, Range.NONNEG), zeros(a));
        a.end();
        GunDef.Viewmodel viewmodel;
        Obj v = o.obj("viewmodel");
        if (v != null) {
            viewmodel = new GunDef.Viewmodel(v.transform("base"), v.transform("hip"), v.transform("aim"),
                    v.transform("sprint"));
            v.end();
        } else {
            viewmodel = new GunDef.Viewmodel(Transform.IDENTITY, Transform.IDENTITY, Transform.IDENTITY,
                    Transform.IDENTITY);
        }
        List<String> hide = o.list("hide", JsonIn::string, false, true);
        Map<String, GunDef.Rail> rails = Map.copyOf(o.map("rails", JsonIn::string, DefParser::rail));
        Map<Slot, GunDef.SlotDef> slots = new EnumMap<>(Slot.class);
        slots.putAll(o.map("slots", named(Slot.class), (se, sep, ss) -> slot(se, sep, ss, "gunModel")));
        Map<GunAction, List<GunDef.Segment>> animations = new EnumMap<>(GunAction.class);
        GunDef.Sprint[] sprint = {GunDef.Sprint.BASE};
        animations.putAll(o.map("animations", named(GunAction.class), (se, sp2, ss) -> se instanceof JsonArray
                ? JsonIn.list(se, sp2, ss, DefParser::segment, true, false)
                : single(segment(se, sp2, ss, sp2.equals("animations." + GunAction.SPRINT.key()) ? sprint : null))));
        Map<String, GunDef.Sound> sounds = o.map("sounds", DefParser::soundKey, DefParser::sound);
        float massKg = o.reqNum("massKg", Range.NONNEG);
        Boolean coop = o.optBool("coopReload");
        boolean bipod = o.bool("bipod", false);
        GunDef.Flash flash = o.choice("flash", GunDef.Flash.class, GunDef.Flash.RIFLE);
        GunDef.Crosshair crosshair = o.choice("crosshair", GunDef.Crosshair.class, null);
        GunDef.Camera camera = null;
        Obj co = o.obj("camera");
        if (co != null) {
            String node = co.reqStr("node");
            camera = node == null ? null : new GunDef.Camera(node, co.num("scale", 0.25, Range.UNIT));
            co.end();
        }
        Map<ResourceLocation, GunDef.MagRender> magRender = Map.copyOf(o.map("magazineRender", JsonIn::rl,
                (me, mp, ms) -> {
                    Obj m = Obj.of(me, mp, ms);
                    GunDef.MagRender r = new GunDef.MagRender(m.list("transforms", JsonIn::transform, true, false),
                            m.list("hide", JsonIn::string, false, true), m.list("show", JsonIn::string, false, true));
                    m.end();
                    return r;
                }));
        GunDef.Parts parts = new GunDef.Parts(camera, nodeCounts(o, "roundNodes"), nodeCounts(o, "shellNodes"),
                magRender);
        GunDef.Effects effects = new GunDef.Effects(o.num("ejectDelay", 0, Range.NONNEG), o.bool("ejectSmoke", false),
                o.num("smoke", 1, Range.NONNEG));
        ResourceLocation poseSet = PoseSets.RIFLE;
        Obj tp = o.obj("thirdPerson");
        if (tp != null) {
            String anim = tp.str("animation");
            if (anim != null) {
                ResourceLocation set = poseSet(anim);
                if (set == null || set.getNamespace().equals(PoseSets.RIFLE.getNamespace())
                        && !PoseSets.IDS.contains(set)) {
                    s.add("thirdPerson.animation", "unknown pose set " + anim + ", built-in " + PoseSets.IDS);
                } else {
                    poseSet = set;
                }
            }
            tp.end();
        }
        GuidedDef guided = guided(o.obj("guided"));
        GunDef.Pose pose = pose(o.obj("pose"), s);
        GunDef.Disposable disposable = o.bool("disposable", false) ? new GunDef.Disposable(o.rl("spent")) : null;
        if (disposable == null && o.has("spent")) {
            s.add("spent", "spent without disposable");
        }
        o.end();
        boolean internal = feed instanceof GunDef.Feed.Internal;
        if (guided != null && !internal) {
            s.add("guided", "needs feed.internal");
        }
        if (disposable != null && !internal) {
            s.add("disposable", "needs feed.internal");
        }
        if (disposable != null && Boolean.TRUE.equals(coop)) {
            s.add("coopReload", "disposable launcher never reloads");
        }
        for (String axis : new String[]{"pitch", "yaw"}) {
            List<GunDef.CurveKey> c = axis.equals("pitch") ? recoil.pitch() : recoil.yaw();
            for (int i = 1; i < c.size(); i++) {
                if (c.get(i).time() <= c.get(i - 1).time()) {
                    s.add("recoil." + axis, "times not strictly ascending");
                    break;
                }
            }
        }
        JsonElement rawAnims = o.json.get("animations");
        sounds.keySet().forEach(k -> {
            var m = SEGMENT_SOUND.matcher(k);
            if (m.matches()) {
                int idx = Integer.parseInt(m.group(2));
                JsonElement segs = rawAnims instanceof JsonObject ao ? ao.get(m.group(1)) : null;
                if (!(segs instanceof JsonArray arr) || idx >= arr.size()) {
                    s.add("sounds." + k, "no segment " + idx + " in animations." + m.group(1));
                }
            }
        });
        animations.forEach((act, segs) -> {
            for (int i = 0; i < segs.size(); i++) {
                if (segs.get(i).end() < segs.get(i).start()) {
                    s.add("animations." + act.key() + "[" + i + "]", "end < start");
                }
            }
            if ((act == GunAction.BIPOD || act == GunAction.SELECTOR)
                    && segs.stream().anyMatch(g -> !g.clip().equals(segs.getFirst().clip()))) {
                s.add("animations." + act.key(), "additive layer: one clip (base = its first frame)");
            }
        });
        if (animations.containsKey(GunAction.SELECTOR) && modes.size() < 2) {
            s.add("animations.selector", "needs 2+ fireModes");
        }
        GunDef def = new GunDef(id, display, feed, action, modes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, Map.copyOf(slots), Map.copyOf(animations), Map.copyOf(sounds), massKg,
                false, bipod, poseSet, flash, parts, effects, crosshair, List.of(), guided, disposable, sprint[0], pose);
        return new ParsedGun(def, coop);
    }

    @Nullable
    static final Range RELIEF = new Range(GunDef.Pose.RELIEF_MIN, false, GunDef.Pose.RELIEF_MAX, false);

    /** {@code pose: {hip: {offset: [x,y,z]}, ads: {eyeRelief}, hold}}; offset per axis within the tuner bound. */
    static GunDef.Pose pose(@Nullable Obj p, Sink s) {
        if (p == null) {
            return GunDef.Pose.NONE;
        }
        Vector3f offset = new Vector3f();
        Obj hip = p.obj("hip");
        if (hip != null) {
            offset = hip.vec3("offset", offset);
            hip.end();
            if (Math.max(Math.abs(offset.x), Math.max(Math.abs(offset.y), Math.abs(offset.z)))
                    > GunDef.Pose.HIP_OFFSET_MAX) {
                s.add(p.at("hip") + ".offset", "each axis within +-" + GunDef.Pose.HIP_OFFSET_MAX + " m");
            }
        }
        Float relief = null;
        Obj ads = p.obj("ads");
        if (ads != null) {
            relief = ads.has("eyeRelief") ? ads.num("eyeRelief", 0, RELIEF) : null;
            ads.end();
        }
        GunDef.Hold hold = p.choice("hold", GunDef.Hold.class, null);
        p.end();
        return new GunDef.Pose(offset, relief, hold);
    }

    private static GuidedDef guided(@Nullable Obj g) {
        if (g == null) {
            return null;
        }
        GuidedDef.Seeker seeker = g.reqChoice("seeker", GuidedDef.Seeker.class, GuidedDef.Seeker.INFRARED);
        GuidedDef.Missile missile = missile(g);
        GuidedDef def = new GuidedDef(seeker, missile, g.num("lockTime", 2.5, Range.POS),
                g.num("lockCone", 4, CONE), g.num("lockRange", 512, Range.POS), g.num("lockGrace", 0.5, Range.NONNEG),
                g.bool("requireLock", true), g.num("minSignature", 0.1, Range.NONNEG),
                g.choice("targets", GuidedDef.Targets.class, GuidedDef.Targets.ANY),
                g.num("decoyChance", 0.9, Range.UNIT), g.num("seekerFov", 30, FOV),
                g.num("launchSpeed", 25, Range.NONNEG));
        g.end();
        return def;
    }

    /** RL => WFLib preset; object => inline airframe. */
    private static GuidedDef.Missile missile(Obj g) {
        JsonElement e = g.required("missile");
        GuidedDef.Missile fallback = new GuidedDef.Preset(ResourceLocation.withDefaultNamespace("none"));
        if (e == null) {
            return fallback;
        }
        if (e instanceof JsonPrimitive) {
            ResourceLocation id = JsonIn.rl(e, g.at("missile"), g.sink);
            return id == null ? fallback : new GuidedDef.Preset(id);
        }
        Obj m = Obj.of(e, g.at("missile"), g.sink);
        ResourceLocation model = m.rl("model");
        ResourceLocation warhead = m.rl("warhead");
        float blast = 0;
        boolean breaks = true;
        Obj b = m.obj("blast");
        if (b != null) {
            blast = b.num("size", 0, Range.NONNEG);
            breaks = b.bool("breaksBlocks", true);
            b.end();
        }
        GuidedDef.Inline in = new GuidedDef.Inline(
                model == null ? ResourceLocation.fromNamespaceAndPath("wflib", "guided_rocket") : model,
                warhead == null ? ResourceLocation.fromNamespaceAndPath("wflib", "standard") : warhead,
                m.reqNum("speed", Range.POS), m.num("accel", 200, Range.POS), m.num("burn", 3, Range.POS),
                m.num("drag", 0, Range.NONNEG), m.num("maxG", 20, Range.POS), m.num("gSpeed", 50, Range.POS),
                m.num("proximity", 0, Range.NONNEG),
                m.num("impactDamage", 0, Range.NONNEG), blast, breaks, m.num("health", 10, Range.POS));
        m.end();
        return in;
    }

    @Nullable
    private static <T> List<T> single(@Nullable T t) {
        return t == null ? null : List.of(t);
    }

    private static GunDef.Feed feed(Obj o) {
        JsonElement e = o.required("feed");
        GunDef.Feed fallback = new GunDef.Feed.Internal(1, List.of(), true);
        if (e == null) {
            return fallback;
        }
        String path = o.at("feed");
        if (!(e instanceof JsonObject f) || f.size() != 1) {
            o.sink.add(path, "expected exactly one of [belt, internal, magazine]");
            return fallback;
        }
        Map.Entry<String, JsonElement> en = f.entrySet().iterator().next();
        String p = path + "." + en.getKey();
        switch (en.getKey()) {
            case "magazine", "belt" -> {
                Obj a = Obj.of(en.getValue(), p, o.sink);
                GunDef.Accepts accepts = accepts(a);
                a.end();
                return en.getKey().equals("belt") ? new GunDef.Feed.Belt(accepts) : new GunDef.Feed.Magazine(accepts);
            }
            case "internal" -> {
                Obj i = Obj.of(en.getValue(), p, o.sink);
                GunDef.Feed.Internal in = new GunDef.Feed.Internal(i.reqInt("capacity", 1),
                        i.reqList("calibres", JsonIn::rl, true, true), i.bool("perRound", true));
                i.end();
                return in;
            }
            default -> {
                o.sink.add(path, "'" + en.getKey() + "' not in [belt, internal, magazine]");
                return fallback;
            }
        }
    }

    private static GunDef.Accepts accepts(Obj a) {
        JsonElement e = a.required("accepts");
        if (e == null) {
            return new GunDef.Accepts(null, List.of());
        }
        if (e instanceof JsonPrimitive) {
            return new GunDef.Accepts(JsonIn.tag(e, a.at("accepts"), a.sink), List.of());
        }
        return new GunDef.Accepts(null, JsonIn.list(e, a.at("accepts"), a.sink, JsonIn::rl, true, true));
    }

    private static GunDef.Recoil recoil(Obj r) {
        List<GunDef.CurveKey> pitch = r.reqList("pitch", DefParser::curveKey, true, false);
        List<GunDef.CurveKey> yaw = r.reqList("yaw", DefParser::curveKey, true, false);
        float ads = r.num("ads", 1, Range.NONNEG);
        float kneel = r.num("kneel", 1, Range.NONNEG);
        float pp = 1, py = 1, delay = 0, rate = 0;
        Obj p = r.obj("prone");
        if (p != null) {
            pp = p.reqNum("pitch", Range.NONNEG);
            py = p.reqNum("yaw", Range.NONNEG);
            p.end();
        }
        Obj rec = r.obj("recovery");
        if (rec != null) {
            delay = rec.reqNum("delay", Range.NONNEG);
            rate = rec.reqNum("rate", Range.NONNEG);
            rec.end();
        }
        r.end();
        return new GunDef.Recoil(pitch, yaw, ads, kneel, pp, py, delay, rate);
    }

    @Nullable
    private static GunDef.CurveKey curveKey(JsonElement e, String path, Sink s) {
        Obj o = Obj.of(e, path, s);
        float time = o.reqNum("time", Range.NONNEG);
        JsonElement v = o.required("value");
        o.end();
        if (v == null) {
            return null;
        }
        if (!(v instanceof JsonArray a) || a.size() != 2) {
            s.add(o.at("value"), "expected [min, max], got " + JsonIn.show(v));
            return null;
        }
        return new GunDef.CurveKey(time, (float) JsonIn.num(a.get(0), o.at("value") + "[0]", s, Range.ANY, 0),
                (float) JsonIn.num(a.get(1), o.at("value") + "[1]", s, Range.ANY, 0));
    }

    /** {@code defaultNode}: absent {@code node}; null => attachment root. */
    private static GunDef.SlotDef slot(JsonElement e, String path, Sink s, @Nullable String defaultNode) {
        Obj o = Obj.of(e, path, s);
        List<ResourceLocation> accepts = o.reqList("accepts", JsonIn::rl, true, true);
        String node = o.str("node");
        Transform transform = o.transform("transform");
        ResourceLocation def = o.rl("default");
        Map<ResourceLocation, GunDef.Placement> placement = o.map("placement", JsonIn::rl, (pe, pp, ps) -> {
            Obj p = Obj.of(pe, pp, ps);
            GunDef.Placement pl = new GunDef.Placement(p.str("node"), p.transform("transform"), p.str("aimNode"),
                    p.optVec3("aimOffset"), p.optVec3("aimRotate"), p.list("hide", JsonIn::string, false, false),
                    p.list("show", JsonIn::string, false, false));
            p.end();
            return pl;
        });
        String rail = o.str("rail");
        Float height = o.has("height") ? o.num("height", 0, Range.NONNEG) : null;
        float cant = o.num("cant", 0, new Range(-180, false, 180, false));
        o.end();
        return new GunDef.SlotDef(accepts, node == null ? defaultNode : node, transform, def, Map.copyOf(placement),
                rail, height, cant);
    }

    @Nullable
    private static GunDef.Segment segment(JsonElement e, String path, Sink s) {
        return segment(e, path, s, null);
    }

    /** {@code sprint} non-null: {@code nodes} / {@code phase} read into {@code sprint[0]}, else unknown fields. */
    @Nullable
    private static GunDef.Segment segment(JsonElement e, String path, Sink s, @Nullable GunDef.Sprint[] sprint) {
        Obj o = Obj.of(e, path, s);
        GunDef.Segment seg = new GunDef.Segment(o.reqStr("clip"), o.reqNum("start", Range.NONNEG),
                o.reqNum("end", Range.NONNEG), o.num("speed", 1, Range.POS));
        if (sprint != null) {
            sprint[0] = new GunDef.Sprint(o.list("nodes", JsonIn::string, true, true),
                    o.choice("phase", Phase.class, Phase.TIME) == Phase.MOVE);
        }
        o.end();
        return seg;
    }

    private enum Phase implements Named {
        TIME("time"), MOVE("move");

        private final String key;

        Phase(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    @Nullable
    private static String soundKey(JsonElement e, String path, Sink s) {
        String k = e.getAsString();
        var m = SEGMENT_SOUND.matcher(k);
        if (SOUND_KEYS.contains(k) || action(k) != null || (m.matches() && action(m.group(1)) != null)) {
            return k;
        }
        s.add(path, "sound key '" + k + "' invalid");
        return null;
    }

    @Nullable
    private static String roundSoundKey(JsonElement e, String path, Sink s) {
        String k = e.getAsString();
        if (ROUND_SOUND_KEYS.contains(k) || k.startsWith("impact.") && SURFACES.contains(k.substring(7))) {
            return k;
        }
        s.add(path, "round sound key '" + k + "' invalid");
        return null;
    }

    @Nullable
    static GunAction action(String key) {
        for (GunAction a : GunAction.values()) {
            if (a.key().equals(key)) {
                return a;
            }
        }
        return null;
    }

    @Nullable
    private static GunDef.Sound sound(JsonElement e, String path, Sink s) {
        Obj o = Obj.of(e, path, s);
        ResourceLocation event = o.reqRl("event");
        GunDef.Sound snd = new GunDef.Sound(event, o.num("volume", 1, Range.NONNEG), o.num("pitch", 1, Range.POS),
                o.num("pitchRandom", 0, Range.NONNEG), o.num("range", 16, Range.NONNEG), o.num("delay", 0, Range.NONNEG));
        o.end();
        return event == null ? null : snd;
    }

    private static <E extends Enum<E> & Named> JsonIn.Item<E> named(Class<E> type) {
        return (e, path, s) -> JsonIn.choice(e, path, s, type, null);
    }

    // ------------------------------------------------------------------ tag

    /** {@code values}: RL or {@code #RL}; tag entries prefixed '#'. */
    static List<String> tag(JsonElement e, Sink s) {
        Obj o = Obj.of(e, "", s);
        List<String> values = o.reqList("values", (ve, vp, vs) -> {
            if (ve instanceof JsonPrimitive p && p.isString() && p.getAsString().startsWith("#")) {
                ResourceLocation t = JsonIn.tag(ve, vp, vs);
                return t == null ? null : "#" + t;
            }
            ResourceLocation r = JsonIn.rl(ve, vp, vs);
            return r == null ? null : r.toString();
        }, true, true);
        o.end();
        return new ArrayList<>(values);
    }
}
