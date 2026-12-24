package com.wf.mineassault.pack;


import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.pack.JsonIn.JsonObjectReader;
import com.wf.mineassault.pack.JsonIn.Range;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.mineassault.pack.api.feature.PackFeature;
import com.wf.mineassault.pack.def.*;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import com.wf.wflib.armor.api.module.ModuleSlot;
import com.wf.mineassault.wear.Curve;
import com.wf.mineassault.wear.GunClass;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.ammo.api.*;
import com.wf.wflib.armor.api.ArmorSounds;
import com.wf.wflib.armor.api.ArmorUnits;
import com.wf.wflib.armor.api.CoreFactors;
import com.wf.wflib.armor.api.ProtectionRow;
import com.wf.wflib.armor.api.ProtectionType;
import com.wf.wflib.armor.api.exo.ExoSpec;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.damage.api.Core;
import com.wf.wflib.damage.api.Penetrator;
import com.wf.wflib.armor.api.ViewOverlay;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.wflib.barrel.api.BarrelSpec;
import com.wf.wflib.recoil.api.RecoilProfile;
import com.wf.wflib.recoil.api.RecoilResponse;
import com.wf.wflib.round.api.ImpactEffects;
import com.wf.wflib.round.api.ImpactTrigger;
import com.wf.wflib.view.api.ArmLimits;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2f;
import org.joml.Vector2fc;
import org.joml.Vector3f;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import com.wf.wflib.platform.ids.Ids;

/**
 * Converts pack JSON into definition records and reports field-level schema errors.
 * Cross-definition references and pack-wide consistency are checked by {@link Validator}.
 */
final class DefParser {
    /** WFLib caps summed DR at {@link ArmorUnits#MAX_RESISTANCE}; exposure types at the piece's {@code exposureCap}. */
    /** WFLib garment popup grid ({@code ExoPopup.MAX_MODULES}). */
    static final int MAX_MODULE_SLOTS = com.wf.wflib.armor.api.exo.ExoPopup.MAX_MODULES;
    static final Range EXPOSURE_CAP = new Range(ArmorUnits.MAX_RESISTANCE, false, 1, false);
    static final Range CORE = new Range(0, true, CoreFactors.MAX, false);
    static final Range BLUNT = new Range(0, false, ProtectionRow.MAX_BLUNT, false);
    static final Set<String> SOUND_KEYS = Set.of("fire", "fireSuppressed", "fireDistant", "fireLast", "dryFire", "jam",
            "fire3p", "fireSuppressed3p", "fireTail", "casing", "holster", "hit", "hitHead", "kill", "lockSeeking",
            "lockLocked", "sprintLoop", "aimIn", "aimOut", "magSeated", "magSeatedEmpty",
            "gearDraw", "gearWalk", "heldLoop", "spinUp", "spinDown");
    static final Set<String> CASING_SURFACES = Set.of("concrete", "dirt", "grass", "metal", "mud", "water", "wood");
    static final Set<String> SURFACES = Set.of("stone", "wood", "metal", "glass", "water", "flesh", "dirt");
    static final Set<String> ROUND_SOUND_KEYS = Set.of("impact", "flyby", "crack", "whine", "fire", "fireSuppressed", "fire3p",
            "fireSuppressed3p", "fireDistant", "fireTail");
    /**
     * {@code <action>.<i>} at segment {@code i}'s start; {@code <action>.<i>.<k>}: k-th atom in that segment;
     * {@code <action>.<i>.t<j>.<k>}: atom k of take j (one take per play). Groups: action, i, j, k.
     */
    static final Pattern SEGMENT_SOUND = Pattern.compile("([A-Za-z]+)\\.(\\d+)(?:\\.(?:t(\\d+)\\.)?(\\d+))?");
    private static final Pattern RGB = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Range FIRST_EXTRA = new Range(-1, false, Double.POSITIVE_INFINITY, false);
    private static final Range DAMPING = new Range(0, true, 1, true);
    private static final Range CHANCE = new Range(0, true, 1, false);
    private static final Range CONE = new Range(0, true, 90, false);
    private static final Range PATTERN = new Range(0, false, 90, true);
    private static final Range CONE_MUL = new Range(AmmoVariant.MIN_CONE_MUL, false, AmmoVariant.MAX_CONE_MUL, false);
    private static final Range LIGHT = new Range(0, false, 256, false);
    private static final Range FOV = new Range(0, true, 180, false);
    /** Upper bound: {@code Jiggle.SUBSTEP} stability ({@code omega h < 2}) with margin. */
    private static final Range JIGGLE_HZ = new Range(0, true, 40, false);
    private static final Range JIGGLE_LIMIT = new Range(0, true, 180, false);

    private DefParser() {
    }

    /**
     * Resolves a pose-set name, using the built-in namespace when none is provided.
     * Returns {@code null} when the value is not a valid resource location.
     */
    @Nullable
    static ResourceLocation poseSet(String s) {
        String rl = s.indexOf(':') < 0 ? PoseSets.RIFLE.getNamespace() + ":" + s : s;
        return JsonIn.isRl(rl) ? Ids.parse(rl) : null;
    }

    /** The parsed gun and an optional explicit {@code coopReload} setting; null keeps the loader's default rule. */
    record ParsedGun(GunDef def, @Nullable Boolean coopReload, Maintenance.Authored maintenance) {
    }

    // ------------------------------------------------------------------ display

    static Display display(JsonObjectReader definitionObject) {
        ResourceLocation model = definitionObject.rl("model");
        List<Skinnable.Skin> skins = definitionObject.list("skins", DefParser::skin, true, false);
        JsonObjectReader displayObject = definitionObject.obj("display");
        Transform gui = null, ground = null, frame = null, third = null;
        if (displayObject != null) {
            gui = displayObject.optTransform("gui");
            ground = displayObject.optTransform("ground");
            frame = displayObject.optTransform("frame");
            third = displayObject.optTransform("thirdPerson");
            displayObject.end();
        }
        return new Display(model, skins, gui, ground, frame, third);
    }

    @Nullable
    private static Skinnable.Skin skin(JsonElement e, String path, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, path, s);
        String name = definitionObject.reqStr("name");
        ResourceLocation texture = definitionObject.reqRl("texture");
        ResourceLocation glow = definitionObject.rl("glow");
        definitionObject.end();
        return texture == null ? null : new Skinnable.Skin(name, texture, glow);
    }

    // ------------------------------------------------------------------ round

    static RoundDef round(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        if (definitionObject.has("variant")) {
            ResourceLocation ref = definitionObject.reqRl("variant");
            Map<String, SoundSpec> sounds = definitionObject.map("sounds", DefParser::roundSoundKey, DefParser::sound);
            definitionObject.end();
            return ref == null ? null : new RoundDef(id, ref, null, Map.copyOf(sounds), null);
        }
        ResourceLocation calibre = definitionObject.reqRl("calibre");
        String name = definitionObject.reqStr("name");
        float speed = definitionObject.reqNum("speed", Range.POS);
        float mass = definitionObject.reqNum("projectileMassKg", Range.POS);
        float drag = definitionObject.num("drag", 0, Range.UNIT_OPEN);
        float quadraticDrag = definitionObject.num("quadraticDrag", 0, Range.NONNEG);
        float gravity = definitionObject.num("gravity", 9.8, Range.NONNEG);
        float damagePerKJ = definitionObject.reqNum("damagePerKJ", Range.NONNEG);
        int pellets = definitionObject.integer("pellets", 1, 1);
        if (pellets > GunDef.MAX_PELLETS) {
            s.add("pellets", pellets + " above " + GunDef.MAX_PELLETS + " (keys one shot ack carries)");
            pellets = GunDef.MAX_PELLETS;
        }
        float pattern = definitionObject.num("patternDeg", 0, PATTERN);
        float coneMul = definitionObject.num("coneMul", 1, CONE_MUL);
        int tracer = rgb(definitionObject, "tracer", s, true);
        int tip = rgb(definitionObject, "tip", s, false);
        float light = definitionObject.num("light", 0, LIGHT);
        AmmoVariant.Pierce pierce = null;
        JsonObjectReader pierceObject = definitionObject.obj("pierce");
        if (pierceObject != null) {
            pierce = new AmmoVariant.Pierce(pierceObject.reqNum("dt", Range.NONNEG),
                    pierceObject.reqNum("dr", Range.UNIT));
            pierceObject.end();
        }
        AmmoVariant.Explosive explosive = null;
        JsonObjectReader explosiveObject = definitionObject.obj("explosive");
        if (explosiveObject != null) {
            ResourceLocation warhead = explosiveObject.reqRl("warhead");
            float size = explosiveObject.reqNum("size", Range.ANY);
            explosiveObject.end();
            if (warhead != null) {
                explosive = new AmmoVariant.Explosive(warhead, size);
            }
        }
        AmmoVariant.Motor motor = null;
        JsonObjectReader motorObject = definitionObject.obj("motor");
        if (motorObject != null) {
            motor = new AmmoVariant.Motor(motorObject.reqNum("accel", Range.NONNEG),
                    motorObject.reqNum("burn", Range.NONNEG));
            motorObject.end();
        }
        float blockPen = definitionObject.num("blockPen", 0, Range.NONNEG);
        float armorPen = definitionObject.num("armorPenMm", 0, Range.NONNEG);
        Core core = core(definitionObject.str("core"), s);
        List<AmmoVariant.Effect> effects = definitionObject.list("effects", DefParser::effect, false, false);
        ProjectileLook.Override look = look(definitionObject.obj("look"), s);
        ResourceLocation heldModel = definitionObject.rl("heldModel");
        Map<String, SoundSpec> sounds = definitionObject.map("sounds", DefParser::roundSoundKey, DefParser::sound);
        if (explosive != null && !sounds.isEmpty()) {
            s.add("sounds", "explosive round: impacts are the warhead's");
        }
        if (motor != null && explosive == null) {
            s.add("motor", "motor without explosive");
        }
        if (motor != null && blockPen > 0) {
            s.add("blockPen", "rockets never pierce");
        }
        definitionObject.end();
        if (calibre == null || name == null) {
            return null;
        }
        try {
            return new RoundDef(id, id, new AmmoVariant(id, calibre, name, speed, mass, drag, quadraticDrag, gravity,
                    damagePerKJ, pellets, pattern, coneMul, tracer, tip, light, pierce, explosive, motor, blockPen, armorPen,
                    effects, look, null, Penetrator.SMALL_ARMS.penExponent, Float.NaN, Float.NaN, Float.NaN, 0.0f, core),
                    Map.copyOf(sounds), heldModel);
        } catch (IllegalArgumentException x) {
            s.add("", x.getMessage());
            return null;
        }
    }

    /** Parses a hexadecimal {@code #rrggbb} color; returns {@link AmmoVariant#NONE} when absent or invalid. */
    private static int rgb(JsonObjectReader definitionObject, String key, Sink s, boolean tracer) {
        JsonElement colorElement = definitionObject.get(key);
        if (colorElement == null) {
            return AmmoVariant.NONE;
        }
        if (colorElement instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
            int v = Integer.parseInt(p.getAsString().substring(1), 16);
            if (tracer && v == 0) {
                s.add(key, "#000000 draws nothing; omit for no tracer");
            }
            return v;
        }
        s.add(key, "expected #rrggbb, got " + JsonIn.show(colorElement));
        return AmmoVariant.NONE;
    }

    private static ProjectileLook.Override look(@Nullable JsonObjectReader lookObject, Sink s) {
        if (lookObject == null) {
            return ProjectileLook.Override.NONE;
        }
        Boolean visible = lookObject.optBool("visible");
        String shapeKey = lookObject.str("shape");
        ProjectileLook.Shape shape = null;
        if (shapeKey != null) {
            try {
                shape = ProjectileLook.Shape.byKey(shapeKey);
            } catch (IllegalArgumentException x) {
                s.add(lookObject.at("shape"), x.getMessage());
            }
        }
        ResourceLocation model = lookObject.rl("model");
        Float length = lookObject.has("length") ? lookObject.reqNum("length", Range.POS) : null;
        Float diameter = lookObject.has("diameter") ? lookObject.reqNum("diameter", Range.POS) : null;
        Integer body = lookObject.has("body") ? rgb(lookObject, "body", s, false) : null;
        Integer band = lookObject.has("band") ? rgb(lookObject, "band", s, false) : null;
        Float spin = lookObject.has("spin") ? lookObject.reqNum("spin", Range.NONNEG) : null;
        Boolean trail = lookObject.optBool("trail");
        Boolean flame = lookObject.optBool("flame");
        Boolean sparks = lookObject.optBool("sparks");
        lookObject.end();
        return new ProjectileLook.Override(visible, shape, model, length, diameter, body, band, spin, trail, flame,
                sparks);
    }

    // ------------------------------------------------------------------ calibre

    static Calibre calibre(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        String name = definitionObject.reqStr("name");
        String kindKey = definitionObject.reqStr("kind");
        CalibreKind kind = null;
        if (kindKey != null) {
            try {
                kind = CalibreKind.byKey(kindKey);
            } catch (IllegalArgumentException x) {
                s.add("kind", x.getMessage());
            }
        }
        float bullet = definitionObject.reqNum("bulletMm", Range.POS);
        float caseLen = definitionObject.reqNum("caseLengthMm", Range.POS);
        float caseMm = definitionObject.reqNum("caseMm", Range.POS);
        float neck = definitionObject.num("neckMm", caseMm, Range.POS);
        float rim = definitionObject.num("rimMm", caseMm, Range.POS);
        float overall = definitionObject.reqNum("overallMm", Range.POS);
        float projectile = definitionObject.reqNum("projectileLengthMm", Range.POS);
        CaseMaterial material = CaseMaterial.BRASS;
        String mat = definitionObject.str("caseMaterial");
        if (mat != null) {
            try {
                material = CaseMaterial.byKey(mat);
            } catch (IllegalArgumentException x) {
                s.add("caseMaterial", x.getMessage());
            }
        }
        Casing casing = null;
        String cas = definitionObject.str("casing");
        if (cas != null) {
            try {
                casing = Casing.byKey(cas);
            } catch (IllegalArgumentException x) {
                s.add("casing", x.getMessage());
            }
        }
        float massKg = definitionObject.num("massKg", 0, Range.NONNEG);
        int stack = definitionObject.has("stackSize") ? definitionObject.integer("stackSize", 64, 1) : -1;
        definitionObject.end();
        if (name == null || kind == null) {
            return null;
        }
        try {
            return new Calibre(id, name, kind, bullet, caseLen, caseMm, neck, rim, overall, projectile, material,
                    casing != null ? casing : Calibre.defaultCasing(kind, bullet, material), massKg,
                    stack > 0 ? stack : Calibre.defaultStack(kind));
        } catch (IllegalArgumentException x) {
            s.add("", x.getMessage());
            return null;
        }
    }

    /**
     * Parses an impact effect. Registered effects are bound immediately to validate their parameters;
     * parameters for effects registered later are retained for validation when the preset is built.
     */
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
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        ResourceLocation calibre = definitionObject.reqRl("calibre");
        int capacity = definitionObject.reqInt("capacity", 1);
        MagazineDef.Feed feed = definitionObject.choice("feed", MagazineDef.Feed.class, MagazineDef.Feed.BOX);
        int maxLinks = definitionObject.integer("maxLinks", 1, 1);
        int coupled = definitionObject.integer("coupled", 1, 1);
        if (coupled > MagazineDef.MAX_COUPLED) {
            s.add("coupled", coupled + " above " + MagazineDef.MAX_COUPLED);
        }
        if (coupled > 1 && feed == MagazineDef.Feed.BELT) {
            s.add("coupled", "coupled belt");
        }
        Map<String, Integer> roundNodes = nodeCounts(definitionObject, "roundNodes");
        float massKg = definitionObject.num("massKg", 0, Range.NONNEG);
        MassProperties massProperties = massProperties(definitionObject, massKg, s);
        List<Vector2fc> hud = List.of();
        JsonElement h = definitionObject.get("hudShape");
        if (h != null) {
            hud = JsonIn.list(h, definitionObject.at("hudShape"), s, DefParser::point, false, false);
            if (h instanceof JsonArray a && (a.size() < 3 || a.size() > MagazineDef.MAX_HUD_POINTS)) {
                s.add("hudShape", "polygon needs 3.." + MagazineDef.MAX_HUD_POINTS + " points");
            }
        }
        JsonObjectReader beltObject = definitionObject.obj("belt");
        MagazineDef.Belt belt = null;
        if (beltObject != null) {
            if (feed != MagazineDef.Feed.BELT) {
                s.add("belt", "belt link on a box magazine");
            }
            belt = new MagazineDef.Belt(beltObject.reqRl("link"), beltObject.reqNum("pitch", Range.POS),
                    beltObject.reqRl("empty"), beltObject.bool("disintegrating", false));
            beltObject.end();
        }
        float loadSeconds = definitionObject.num("loadSecondsPerRound", 0, Range.POS);
        JsonObjectReader loadObject = definitionObject.obj("load");
        MagazineDef.Load load = null;
        if (loadObject != null) {
            load = new MagazineDef.Load(loadObject.vec3("at", new Vector3f()), loadObject.vec3("up", new Vector3f(0, 1, 0)),
                    loadObject.vec3("nose", new Vector3f(0, 0, -1)));
            loadObject.end();
            if (Math.abs(load.up().dot(load.nose())) > 1e-3F || load.up().lengthSquared() < 1e-6F
                    || load.nose().lengthSquared() < 1e-6F) {
                s.add("load", "up and nose must be square to each other");
            }
        }
        definitionObject.end();
        return new MagazineDef(id, display, calibre, capacity, feed, maxLinks, massKg, hud, coupled, roundNodes,
                massProperties, belt, loadSeconds, load);
    }

    static GrenadeDef grenade(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        float weight = definitionObject.reqNum("weight", Range.POS);
        boolean sticky = definitionObject.bool("sticky", false);
        float bounce = definitionObject.num("bounce", 0.3, Range.UNIT);
        ResourceLocation warhead = definitionObject.reqRl("warhead");
        int fuse = definitionObject.reqTicks("fuse");
        boolean impact = definitionObject.bool("impactDetonation", false);
        float size = definitionObject.num("size", 0, Range.NONNEG);
        int fragments = definitionObject.integer("fragments", 0, 0);
        int stack = definitionObject.integer("stack", 4, 1);
        if (stack > 64) {
            s.add("stack", stack + " above 64");
        }
        if (fuse <= 0 && !impact) {
            s.add("fuse", "0 without impactDetonation goes off in the hand");
        }
        definitionObject.end();
        return new GrenadeDef(id, display, weight, sticky, bounce, warhead, Math.max(1, fuse), impact, size, fragments,
                Math.min(64, stack));
    }

    static ArmorDef armor(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        ArmorDef.ArmorSlot slot = definitionObject.reqChoice("slot", ArmorDef.ArmorSlot.class, ArmorDef.ArmorSlot.CHEST);
        int durability = definitionObject.reqInt("durability", 1);
        if (durability > Integer.MAX_VALUE / ArmorUnits.POINTS_PER_DAMAGE) {
            s.add("durability", durability + " above " + Integer.MAX_VALUE / ArmorUnits.POINTS_PER_DAMAGE
                    + " (condition = x" + ArmorUnits.POINTS_PER_DAMAGE + ")");
            durability = Integer.MAX_VALUE / ArmorUnits.POINTS_PER_DAMAGE;
        }
        Map<ProtectionType, ProtectionRow> protection = new LinkedHashMap<>();
        protection.putAll(definitionObject.map("protection", DefParser::protectionType, DefParser::protectionRow));
        JsonElement capJson = definitionObject.get("exposureCap");
        double exposureCap = capJson == null ? ArmorUnits.MAX_RESISTANCE
                : JsonIn.num(capJson, definitionObject.at("exposureCap"), s, EXPOSURE_CAP, ArmorUnits.MAX_RESISTANCE);
        protection.forEach((type, row) -> {
            float cap = (float) (type.takesExposure() ? exposureCap : ArmorUnits.MAX_RESISTANCE);
            if (row.dr() > cap) {
                s.add("protection." + type.key() + ".dr", row.dr() + " above " + cap);
            }
        });
        boolean unbreakable = definitionObject.bool("unbreakable", false);
        float wornFloor = definitionObject.num("wornFloor", 0, Range.UNIT);
        int insertSlots = 0;
        Set<ProtectionType> accepts = new LinkedHashSet<>();
        JsonObjectReader insertsObject = definitionObject.obj("inserts");
        if (insertsObject != null) {
            insertSlots = insertsObject.reqInt("slots", 1);
            accepts.addAll(insertsObject.list("accepts", DefParser::protectionType, false, true));
            insertsObject.end();
        }
        boolean nvgMount = definitionObject.bool("nvgMount", false);
        if (nvgMount && slot != ArmorDef.ArmorSlot.HEAD) {
            s.add("nvgMount", "nvgMount on slot " + slot.key());
        }
        ResourceLocation nvg = definitionObject.rl("nvg");
        if (nvg != null && slot != ArmorDef.ArmorSlot.HEAD) {
            s.add("nvg", "nvg on slot " + slot.key());
        }
        if (nvg != null && nvgMount) {
            s.add("nvg", "with nvgMount");
        }
        List<ArmorDef.ArmorSlot> occupies = definitionObject.list("occupies",
                (oe, op, os) -> JsonIn.choice(oe, op, os, ArmorDef.ArmorSlot.class, null), false, true);
        if (occupies.contains(slot)) {
            s.add("occupies", "own slot " + slot.key());
        }
        if (nvgMount && !occupies.isEmpty()) {
            s.add("occupies", "with nvgMount");
        }
        ExoSpec exo = ExoParser.parse(definitionObject, s);
        boolean selfDress = definitionObject.bool("selfDress", true);
        double massKg = definitionObject.num("weight", 0, Range.NONNEG);
        boolean unworn = slot == ArmorDef.ArmorSlot.INSERT || slot == ArmorDef.ArmorSlot.FILTER;
        if (unworn) {
            if (nvgMount || !occupies.isEmpty() || exo != null) {
                s.add("slot", slot.key() + " takes no nvgMount, occupies or exo");
            }
            if (insertSlots > 0) {
                s.add("inserts", slot.key() + " cannot take inserts");
            }
        }
        for (ArmorDef.ArmorSlot o : List.of(ArmorDef.ArmorSlot.INSERT, ArmorDef.ArmorSlot.FILTER)) {
            if (occupies.contains(o)) {
                s.add("occupies", o.key() + " is not a worn slot");
            }
        }
        Map<ResourceLocation, Double> rating = Map.of();
        if (slot == ArmorDef.ArmorSlot.FILTER) {
            if (!protection.isEmpty()) {
                s.add("protection", "filter: use rating");
            }
            rating = Map.copyOf(definitionObject.map("rating", DefParser::threat,
                    (re, rp, rs) -> (double) JsonIn.num(re, rp, rs, Range.UNIT, 0)));
            if (rating.isEmpty()) {
                s.add("rating", "filter needs at least one threat");
            }
        }
        for (ArmorDef.ArmorSlot o : occupies) {
            if (o != null && o.gear != null) {
                s.add("occupies", o.key() + " is not an equipment slot");
            }
        }
        int slots = 0;
        int filters = slot == ArmorDef.ArmorSlot.MASK ? definitionObject.integer("filters", 0, 0) : 0;
        List<PouchDef> pouches = List.of();
        if (slot.gear != null) {
            if (insertSlots > 0 || nvgMount || !occupies.isEmpty() || exo != null || !selfDress) {
                s.add("slot", slot.key() + " takes no inserts, nvgMount, occupies, exo or selfDress");
            }
            pouches = definitionObject.list("pouches", DefParser::pouch, false, false);
            if (slot.gear != WornGear.CARRIER && pouches.stream().anyMatch(PouchDef::armor)) {
                s.add("pouches", "armor: carrier only");
            }
            slots = slots(definitionObject, pouches, filters, null, slot.gear.maxSlots, s);
        }
        Map<WornGear, GearDef> gear = unworn ? Map.of() : gear(definitionObject, slot.gear, s);
        ViewOverlay overlay = overlay(definitionObject, s);
        if (overlay != null && slot != ArmorDef.ArmorSlot.HEAD && slot != ArmorDef.ArmorSlot.MASK) {
            s.add("overlay", "head / mask only");
        }
        ArmorSounds.Builder sounds = ArmorSounds.builder();
        definitionObject.map("sounds", armorCue(), DefParser::sound).forEach(sounds::cue);
        Map<ResourceLocation, FeatureConfig> features = MechanicsParser.features(definitionObject,
                PackFeature.Target.ARMOR);
        List<ArmorBonus.Attribute> attributes = definitionObject.list("attributes", DefParser::attributeBonus, false, false);
        List<ArmorBonus.Effect> effects = definitionObject.list("effects", DefParser::effectBonus, false, false);
        ArmorBonus.Set set = armorSet(definitionObject.obj("set"));
        List<ModuleSlot> modules = List.of();
        JsonObjectReader modulesObject = definitionObject.obj("modules");
        if (modulesObject != null) {
            modules = modulesObject.reqList("slots", DefParser::moduleSlot, true, false).stream()
                    .filter(Objects::nonNull).toList();
            modulesObject.end();
            if (unworn || slot.gear != null) {
                s.add("modules", slot.key() + " takes no module slots");
            }
            int total = modules.stream().mapToInt(ModuleSlot::count).sum();
            if (total > MAX_MODULE_SLOTS) {
                s.add("modules", total + " slots above " + MAX_MODULE_SLOTS);
            }
        }
        if (!features.isEmpty() && slot == ArmorDef.ArmorSlot.INSERT) {
            s.add("features", "insert: never worn");
        }
        if (unworn && (!attributes.isEmpty() || !effects.isEmpty() || set != null || unbreakable && slot == ArmorDef.ArmorSlot.FILTER)) {
            s.add("slot", slot.key() + " takes no attributes, effects, set" + (slot == ArmorDef.ArmorSlot.FILTER ? " or unbreakable" : ""));
        }
        definitionObject.end();
        return new ArmorDef(id, display, slot, durability, Map.copyOf(protection), wornFloor, insertSlots,
                Set.copyOf(accepts), nvgMount, occupies.stream().filter(Objects::nonNull)
                        .collect(Collectors.toUnmodifiableSet()), exo, selfDress, sounds.build(), massKg, slots, pouches,
                gear, overlay, filters, rating, features, attributes.stream().filter(Objects::nonNull).toList(),
                effects.stream().filter(Objects::nonNull).toList(), set, exposureCap, unbreakable, nvg, modules);
    }

    @Nullable
    private static ModuleSlot moduleSlot(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        ResourceLocation kind = o.reqRl("kind");
        int count = o.integer("count", 1, 1);
        o.end();
        return kind == null ? null : new ModuleSlot(kind, count);
    }

    @Nullable
    private static ArmorBonus.Attribute attributeBonus(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        ResourceLocation attribute = o.reqRl("attribute");
        float amount = o.reqNum("amount", Range.ANY);
        String op = o.str("operation");
        AttributeModifier.Operation operation = AttributeModifier.Operation.ADD_VALUE;
        if (op != null) {
            operation = java.util.Arrays.stream(AttributeModifier.Operation.values())
                    .filter(v -> v.getSerializedName().equals(op)).findFirst().orElse(null);
            if (operation == null) {
                s.add(o.at("operation"), "operation '" + op + "' invalid, expected add_value, add_multiplied_base or add_multiplied_total");
            }
        }
        o.end();
        return attribute == null || operation == null ? null : new ArmorBonus.Attribute(attribute, amount, operation);
    }

    @Nullable
    private static ArmorBonus.Effect effectBonus(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        ResourceLocation effect = o.reqRl("effect");
        int amplifier = o.integer("amplifier", 0, 0);
        o.end();
        return effect == null ? null : new ArmorBonus.Effect(effect, Math.min(amplifier, 255));
    }

    @Nullable
    private static ArmorBonus.Set armorSet(@Nullable JsonObjectReader o) {
        if (o == null) {
            return null;
        }
        ResourceLocation id = o.reqRl("id");
        int pieces = o.integer("pieces", 0, 0);
        List<ArmorBonus.Attribute> attributes = o.list("attributes", DefParser::attributeBonus, false, false);
        List<ArmorBonus.Effect> effects = o.list("effects", DefParser::effectBonus, false, false);
        Map<ResourceLocation, FeatureConfig> features = MechanicsParser.features(o, PackFeature.Target.ARMOR);
        boolean bonus = !attributes.isEmpty() || !effects.isEmpty() || !features.isEmpty();
        if (bonus && pieces < 2) {
            o.sink.add(o.at("pieces"), "set bonus needs pieces >= 2");
        }
        if (!bonus && pieces > 0) {
            o.sink.add(o.at("pieces"), "pieces without attributes, effects or features");
        }
        o.end();
        return id == null ? null : new ArmorBonus.Set(id, bonus ? Math.max(2, pieces) : 0,
                attributes.stream().filter(Objects::nonNull).toList(), effects.stream().filter(Objects::nonNull).toList(),
                features);
    }

    /** Threat id: bare name => {@code wflib:} built-in ({@code AirThreats}). */
    @Nullable
    private static ResourceLocation threat(JsonElement e, String path, Sink s) {
        String v = JsonIn.string(e, path, s);
        if (v == null) {
            return null;
        }
        ResourceLocation rl = Ids.tryParse(v.contains(":") ? v : "wflib:" + v);
        if (rl == null) {
            s.add(path, "threat id '" + v + "' invalid");
        }
        return rl;
    }

    private static JsonIn.Item<ArmorSounds.Cue> armorCue() {
        return (e, path, s) -> {
            String k = e.getAsString();
            for (ArmorSounds.Cue c : ArmorSounds.Cue.values()) {
                if (c.key.equals(k)) {
                    return c;
                }
            }
            s.add(path, "armour sound key '" + k + "' invalid");
            return null;
        };
    }

    static BackpackDef backpack(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        List<PouchDef> pouches = definitionObject.list("pouches", DefParser::pouch, false, false);
        if (pouches.stream().anyMatch(PouchDef::armor)) {
            s.add("pouches", "armor: carrier only");
        }
        int slots = slots(definitionObject, pouches, 0, definitionObject.reqInt("slots", 1), WornGear.BACKPACK.maxSlots,
                s);
        float mass = definitionObject.num("massKg", 0, Range.NONNEG);
        float maxLoad = definitionObject.num("maxLoadKg", 0, Range.NONNEG);
        float contentWeight = definitionObject.num("contentWeight", 1, Range.UNIT);
        int maxWeapons = definitionObject.integer("maxWeapons", -1, 0);
        Map<WornGear, GearDef> gear = gear(definitionObject, WornGear.BACKPACK, s);
        definitionObject.end();
        return new BackpackDef(id, display, slots, mass, maxLoad, contentWeight, maxWeapons, pouches, gear);
    }

    @Nullable
    private static ProtectionType protectionType(JsonElement e, String path, Sink s) {
        String v = JsonIn.string(e, path, s);
        ProtectionType t = v == null ? null : ProtectionType.byName(v);
        if (t != null) {
            return t;
        }
        if (v != null) {
            s.add(path, "unknown protection type " + v);
        }
        return null;
    }

    private static Core core(@Nullable String key, Sink s) {
        if (key == null) {
            return Core.SOFT;
        }
        try {
            return Core.parse(key);
        } catch (IllegalArgumentException x) {
            s.add("core", x.getMessage());
            return Core.SOFT;
        }
    }

    private static CoreFactors coreFactors(JsonObjectReader o) {
        JsonObjectReader c = o.obj("cores");
        if (c == null) {
            return CoreFactors.NONE;
        }
        CoreFactors f = new CoreFactors(c.num("tip", 1, CORE), c.num("hard", 1, CORE), c.num("tungsten", 1, CORE));
        c.end();
        return f;
    }

    private static ProtectionRow protectionRow(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        ProtectionRow row = new ProtectionRow(o.num("dt", 0, Range.NONNEG), o.num("dr", 0, Range.UNIT),
                o.num("hardness", 0, Range.NONNEG), o.num("tier", 0, Range.NONNEG), o.num("blunt", 0, BLUNT),
                o.num("rating", 0, Range.NONNEG), coreFactors(o));
        o.end();
        return row;
    }

    /** Reads optional model-node counts, requiring every count to be a non-negative integer. */
    private static Map<String, Integer> nodeCounts(JsonObjectReader definitionObject, String key) {
        return Map.copyOf(definitionObject.map(key, JsonIn::string, (ve, vp, vs) -> JsonIn.integer(ve, vp, vs, 0, 0)));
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
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        String kindKey = definitionObject.reqStr("slot");
        Slot slot = Slot.kind(kindKey);
        if (slot == null) {
            if (!kindKey.isEmpty()) s.add("slot", "unknown attachment kind " + kindKey + ", expected one of " + Slot.KINDS);
            slot = Slot.SIGHT;
        }
        Map<AttachmentDef.Stat, AttachmentDef.Modifier> modifiers = new EnumMap<>(AttachmentDef.Stat.class);
        modifiers.putAll(definitionObject.map("modifiers", named(AttachmentDef.Stat.class), (me, mp, ms) -> {
            JsonObjectReader modifierObject = JsonObjectReader.of(me, mp, ms);
            AttachmentDef.Modifier modifier = new AttachmentDef.Modifier(modifierObject.num("addend", 0, Range.ANY),
                    modifierObject.num("percent", 0, Range.ANY), modifierObject.num("multiplier", 1, Range.ANY));
            modifierObject.end();
            return modifier;
        }));
        AttachmentDef.Sight sight = null;
        List<AttachmentDef.Sight> alternateSights = List.of();
        List<Sensor> sensors = List.of();
        boolean daylight = true;
        AttachmentDef.Rangefinder rangefinder = null;
        JsonObjectReader sightObject = definitionObject.obj("sight");
        if (sightObject != null) {
            List<Float> zoom = sightObject.reqList("zoom", (ze, zp, zs) -> (float) JsonIn.num(ze, zp, zs, Range.GE1, 1), true,
                    false);
            Float eyeRelief = sightObject.has("eyeRelief") ? sightObject.num("eyeRelief", 0, Range.POS) : null;
            boolean pip = sightObject.bool("pip", false);
            ResourceLocation mask = sightObject.rl("mask");
            if (mask != null && !pip) {
                s.add("sight.mask", "mask without pip");
            }
            if (pip && sightObject.has("reticleColor")) {
                s.add("sight.reticleColor", "reticleColor with pip");
            }
            float reticleSize = sightObject.num("reticleSize", pip ? 0 : AttachmentDef.Sight.RETICLE_SIZE_MOA,
                    Range.POS);
            int reticleColor = AttachmentDef.Sight.WHITE;
            JsonElement rc = sightObject.get("reticleColor");
            if (rc != null) {
                if (rc instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
                    reticleColor = Integer.parseInt(p.getAsString().substring(1), 16);
                } else {
                    s.add("sight.reticleColor", "expected #rrggbb, got " + JsonIn.show(rc));
                }
            }
            boolean nvgCompatible = sightObject.bool("nvgCompatible", false);
            if (nvgCompatible && !pip) {
                s.add("sight.nvgCompatible", "nvgCompatible without pip");
            }
            boolean collimated = sightObject.bool("collimated", true);
            if (!collimated && pip) {
                s.add("sight.collimated", "collimated false with pip");
            }
            boolean fullscreen = sightObject.bool("fullscreen", false);
            if (fullscreen && !pip) {
                s.add("sight.fullscreen", "fullscreen without pip");
            }
            AttachmentDef.Sight defaults = new AttachmentDef.Sight(zoom, pip, sightObject.rl("reticle"), mask,
                    zeros(sightObject), eyeRelief, reticleSize, reticleColor, 0, 0, null,
                    reticleZoom(sightObject, pip, reticleSize, 0, s), nvgCompatible, collimated, fullscreen);
            sensors = sightObject.list("sensors", named(Sensor.class), false, true);
            if (!sensors.isEmpty() && !pip) {
                s.add("sight.sensors", "sensors without pip");
            }
            daylight = sightObject.bool("daylight", true);
            if (!daylight && sensors.isEmpty()) {
                s.add("sight.daylight", "false without sensors");
            }
            JsonObjectReader rangeObject = sightObject.obj("rangefinder");
            if (rangeObject != null) {
                rangefinder = new AttachmentDef.Rangefinder(
                        rangeObject.reqChoice("mode", RangefinderMode.class, RangefinderMode.PASSIVE)
                                == RangefinderMode.ACTIVE,
                        rangeObject.num("maxRange", AttachmentDef.Rangefinder.MAX_RANGE, Range.POS),
                        rangeScreen(rangeObject, s));
                rangeObject.end();
            }
            List<AttachmentDef.Sight> channels = sightObject.reqList("channels",
                    (ce, cp, cs) -> sightChannel(ce, cp, cs, defaults), true, false);
            if (!channels.isEmpty()) {
                if (channels.size() > 16) {
                    s.add("sight.channels", "at most 16 channels");
                }
                Set<String> ids = new HashSet<>();
                for (AttachmentDef.Sight channel : channels) {
                    if (!ids.add(channel.channelId())) {
                        s.add("sight.channels", "duplicate channel id '" + channel.channelId() + "'");
                    }
                }
                sight = channels.getFirst();
                alternateSights = List.copyOf(channels.subList(1, channels.size()));
            }
            sightObject.end();
        }
        AttachmentDef.Magnifier magnifier = null;
        JsonObjectReader magnifierObject = definitionObject.obj("magnifier");
        if (magnifierObject != null) {
            String channel = magnifierObject.str("channel");
            magnifier = channel != null ? new AttachmentDef.Magnifier(1, Transform.IDENTITY, channel)
                    : new AttachmentDef.Magnifier(magnifierObject.reqNum("zoom", Range.GE1),
                    magnifierObject.transform("folded"), null);
            magnifierObject.end();
        }
        boolean suppressor = definitionObject.bool("suppressor", false);
        boolean hideFlash = definitionObject.bool("hideFlash", false);
        GunDef.Device device = definitionObject.choice("device", GunDef.Device.class,
                suppressor ? GunDef.Device.SUPPRESSOR : null);
        float massKg = definitionObject.num("massKg", 0, Range.NONNEG);
        MassProperties massProperties = massProperties(definitionObject, massKg, s);
        float rear = definitionObject.num("rear", 0, Range.ANY);
        Map<Slot, GunDef.SlotDef> slots = Slot.sorted(definitionObject.map("slots", DefParser::slotKey, DefParser::slot));
        boolean hostUnits = definitionObject.bool("hostUnits", false);
        Laser laser = laser(definitionObject, s);
        Flashlight flashlight = flashlight(definitionObject, slot, s);
        GunDef weapon = weapon(id, display, definitionObject, s);
        AttachmentDef.Durability durability = suppressor ? AttachmentDef.Durability.SUPPRESSOR : null;
        JsonObjectReader durabilityObject = definitionObject.obj("durability");
        if (durabilityObject != null) {
            if (!suppressor) {
                s.add("durability", "durability without suppressor");
            }
            durability = new AttachmentDef.Durability(
                    durabilityObject.num("dp", AttachmentDef.Durability.SUPPRESSOR.dp(), Range.POS),
                    durabilityObject.num("wear", AttachmentDef.Durability.SUPPRESSOR.wear(), Range.NONNEG));
            durabilityObject.end();
        }
        definitionObject.end();
        return new AttachmentDef(id, display, slot, Map.copyOf(modifiers), sight, magnifier, suppressor, hideFlash,
                massKg, rear, slots, alternateSights, null, massProperties, hostUnits, laser, sensors, daylight,
                rangefinder, flashlight, weapon, durability, device);
    }

    @Nullable
    private static AttachmentDef.Screen rangeScreen(JsonObjectReader parent, Sink s) {
        JsonObjectReader o = parent.obj("screen");
        if (o == null) {
            return null;
        }
        AttachmentDef.Screen screen = new AttachmentDef.Screen(o.vec3("at", new Vector3f()),
                o.reqNum("height", Range.POS), rgb(o, "color", s, false));
        o.end();
        return screen;
    }

    @Nullable
    private static Flashlight flashlight(JsonObjectReader parent, @Nullable Slot slot, Sink s) {
        JsonObjectReader o = parent.obj("flashlight");
        if (o == null) {
            return Slot.FLASHLIGHT.equals(slot) ? Flashlight.DEFAULT : null;
        }
        Flashlight d = Flashlight.DEFAULT;
        int color = d.color();
        JsonElement c = o.get("color");
        if (c != null) {
            if (c instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
                color = Integer.parseInt(p.getAsString().substring(1), 16);
            } else {
                s.add("flashlight.color", "expected #rrggbb, got " + JsonIn.show(c));
            }
        }
        Range cone = new Range(0, true, 89, true);
        float outer = o.num("outer", d.outer(), cone);
        float inner = o.num("inner", Math.min(d.inner(), outer), cone);
        if (inner > outer) {
            s.add("flashlight.inner", "inner " + inner + " > outer " + outer);
        }
        ResourceLocation cookie = o.rl("cookie");
        Flashlight f = new Flashlight(color, o.num("range", d.range(), Range.POS),
                o.num("intensity", d.intensity(), Range.POS), inner, outer, cookie == null ? d.cookie() : cookie,
                o.bool("ir", false));
        o.end();
        return f;
    }

    @Nullable
    private static GunDef.Jiggle jiggle(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        Vector3f axis = o.optVec3("axis");
        if (axis != null && !(axis.lengthSquared() > 1e-12F)) {
            s.add(o.at("axis"), "zero vector");
            axis = null;
        }
        GunDef.Jiggle j = new GunDef.Jiggle(o.num("hz", 6, JIGGLE_HZ), o.num("damping", 0.15, Range.POS),
                o.num("limit", 10, JIGGLE_LIMIT), axis == null ? null : axis.normalize(),
                o.num("gravity", 0, Range.NONNEG), o.bool("open", false), o.num("belt", 0, Range.NONNEG),
                o.bool("feed", false));
        if (j.belt() > 0 && axis == null) s.add(o.at("belt"), "needs axis");
        if (j.feed() && j.belt() == 0) s.add(o.at("feed"), "needs belt");
        o.end();
        return j;
    }

    private static Laser laser(JsonObjectReader parent, Sink s) {
        JsonObjectReader laserObject = parent.obj("laser");
        if (laserObject == null) {
            return null;
        }
        int color = 0xFF0000;
        JsonElement c = laserObject.get("color");
        if (c instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
            color = Integer.parseInt(p.getAsString().substring(1), 16);
        } else {
            s.add("laser.color", "expected #rrggbb, got " + JsonIn.show(c));
        }
        Laser laser = new Laser(color, laserObject.num("range", Laser.RANGE_M, Range.POS));
        laserObject.end();
        return laser;
    }

    private static AttachmentDef.Sight sightChannel(JsonElement e, String path, Sink s,
                                                     AttachmentDef.Sight defaults) {
        JsonObjectReader channelObject = JsonObjectReader.of(e, path, s);
        String id = channelObject.reqStr("id");
        List<Float> zoom = channelObject.reqList("zoom", (ze, zp, zs) ->
                (float) JsonIn.num(ze, zp, zs, Range.GE1, 1), true, false);
        boolean pip = channelObject.bool("pip", defaults.pip());
        ResourceLocation reticle = channelObject.rl("reticle");
        if (reticle == null && !channelObject.has("reticle")) reticle = defaults.reticle();
        ResourceLocation mask = channelObject.rl("mask");
        if (mask == null && !channelObject.has("mask")) mask = defaults.mask();
        float size = channelObject.num("reticleSize", pip == defaults.pip() ? defaults.reticleSize()
                : pip ? 0 : AttachmentDef.Sight.RETICLE_SIZE_MOA, Range.POS);
        int color = defaults.reticleColor();
        JsonElement rc = channelObject.get("reticleColor");
        if (rc != null) {
            if (rc instanceof JsonPrimitive p && p.isString() && RGB.matcher(p.getAsString()).matches()) {
                color = Integer.parseInt(p.getAsString().substring(1), 16);
            } else {
                s.add(channelObject.at("reticleColor"), "expected #rrggbb, got " + JsonIn.show(rc));
            }
        }
        float yaw = defaults.misalignmentYaw(), pitch = defaults.misalignmentPitch();
        JsonElement alignment = channelObject.get("misalignment");
        if (alignment != null) {
            if (!(alignment instanceof JsonArray a) || a.size() != 2) {
                s.add(channelObject.at("misalignment"), "expected [yaw, pitch]");
            } else {
                yaw = (float) JsonIn.num(a.get(0), channelObject.at("misalignment") + "[0]", s,
                        new Range(-0.25, false, 0.25, false), 0);
                pitch = (float) JsonIn.num(a.get(1), channelObject.at("misalignment") + "[1]", s,
                        new Range(-0.25, false, 0.25, false), 0);
            }
        }
        if (mask != null && !pip) s.add(channelObject.at("mask"), "mask requires pip");
        if (pip && channelObject.has("reticleColor")) {
            s.add(path, "reticleColor with pip");
        }
        float reticleZoom = reticleZoom(channelObject, pip, size, pip == defaults.pip() ? defaults.reticleZoom() : 0, s);
        boolean collimated = channelObject.bool("collimated", defaults.collimated());
        if (!collimated && pip) {
            s.add(path, "collimated false with pip");
        }
        channelObject.end();
        return new AttachmentDef.Sight(zoom, pip, reticle, mask, defaults.zeros(), defaults.eyeRelief(), size, color,
                yaw, pitch, id, reticleZoom, defaults.nvgCompatible(), collimated, pip && defaults.fullscreen());
    }

    /** {@code reticleZoom}: PiP with a {@code reticleSize} only. */
    private static float reticleZoom(JsonObjectReader o, boolean pip, float reticleSize, float fallback, Sink s) {
        if (o.has("reticleZoom") && !(pip && reticleSize > 0)) {
            s.add(o.at("reticleZoom"), "reticleZoom needs pip + reticleSize");
        }
        return o.num("reticleZoom", fallback, Range.GE1);
    }

    /** Reads zeroing distances in meters; absent values use defaults, while provided values must ascend. */
    private static List<Float> zeros(JsonObjectReader definitionObject) {
        if (!definitionObject.has("zeros")) {
            return GunDef.Ads.DEFAULT_ZEROS;
        }
        List<Float> z = definitionObject.list("zeros", (ze, zp, zs) -> (float) JsonIn.num(ze, zp, zs, Range.NONNEG, 100), true, true);
        for (int i = 1; i < z.size(); i++) {
            if (z.get(i) <= z.get(i - 1)) {
                definitionObject.sink.add(definitionObject.at("zeros"), "not strictly ascending");
                break;
            }
        }
        return List.copyOf(z);
    }

    private static List<Float> drum(JsonObjectReader ads, List<Float> zeros) {
        if (!ads.has("drum")) {
            return List.of();
        }
        List<Float> d = ads.list("drum", (de, dp, ds) -> (float) JsonIn.num(de, dp, ds, Range.ANY, 0), true, true);
        if (d.size() != zeros.size()) {
            ads.sink.add(ads.at("drum"), "one turn per zero step (" + zeros.size() + ")");
        }
        if (!ads.has("ladder")) {
            ads.sink.add(ads.at("drum"), "requires ladder");
        }
        return List.copyOf(d);
    }

    private static GunDef.Rail rail(JsonElement e, String path, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, path, s);
        GunDef.Rail r = new GunDef.Rail(definitionObject.has("eye") ? definitionObject.num("eye", 0, Range.ANY) : null,
                definitionObject.has("seat") ? definitionObject.num("seat", 0, Range.NONNEG) : null);
        definitionObject.end();
        return r;
    }

    /** {@code [velocityFactor, damageFactor, barrelLength mm]}; absent => 1, 1, 0. */
    private static float[] ballistics(JsonObjectReader definitionObject) {
        float[] out = {1, 1, 0};
        JsonObjectReader ballisticsObject = definitionObject.obj("ballistics");
        if (ballisticsObject != null) {
            out[0] = ballisticsObject.num("velocityFactor", 1, Range.POS);
            out[1] = ballisticsObject.num("damageFactor", 1, Range.NONNEG);
            out[2] = ballisticsObject.num("barrelLength", 0, Range.POS);
            ballisticsObject.end();
        }
        return out;
    }

    private static GunDef.Spread spread(JsonObjectReader definitionObject) {
        JsonObjectReader spreadObject = definitionObject.reqObj("spread");
        GunDef.Spread spread = new GunDef.Spread(spreadObject.reqNum("stand", Range.NONNEG),
                spreadObject.reqNum("kneel", Range.NONNEG), spreadObject.reqNum("prone", Range.NONNEG),
                spreadObject.reqNum("move", Range.NONNEG), spreadObject.reqNum("ads", Range.NONNEG));
        spreadObject.end();
        return spread;
    }

    /**
     * Attachment {@code weapon}: firing fields of a gun; internal feed, {@code open} / {@code closed}, one
     * {@code fireMode}. Ads, slots, pose: none (host's sight; no clips => {@code ActionTimes} fallback).
     * {@code animationFamily}: underbarrel motions (gun + hands bound on the host, parts on this model).
     */
    @Nullable
    private static GunDef weapon(ResourceLocation id, Display display, JsonObjectReader parent, Sink s) {
        JsonObjectReader o = parent.obj("weapon");
        if (o == null) {
            return null;
        }
        GunDef.Feed feed = feed(o);
        if (!(feed instanceof GunDef.Feed.Internal)) {
            s.add(o.at("feed"), "underbarrel weapon needs feed.internal");
        }
        GunDef.Action action = o.choice("action", GunDef.Action.class, GunDef.Action.OPEN);
        GunDef.FireMode mode = o.choice("fireMode", GunDef.FireMode.class, GunDef.FireMode.SEMI);
        int burst = o.integer("burst", 3, 2);
        float rpm = o.reqNum("rpm", Range.POS);
        float[] ballistics = ballistics(o);
        GunDef.Spread spread = spread(o);
        GunDef.Recoil recoil = recoil(o.reqObj("recoil"));
        Map<String, SoundSpec> sounds = o.map("sounds", DefParser::soundKey, DefParser::sound);
        GunDef.Flash flash = o.choice("flash", GunDef.Flash.class, GunDef.Flash.LAUNCHER);
        GunDef.Crosshair crosshair = o.choice("crosshair", GunDef.Crosshair.class, null);
        GunDef.Effects effects = new GunDef.Effects(o.num("ejectDelay", 0, Range.NONNEG), false,
                o.num("smoke", 1, Range.NONNEG));
        JsonObjectReader adsObject = o.obj("ads");
        GunDef.Ads ads = new GunDef.Ads(1, 1, adsObject == null ? GunDef.Ads.DEFAULT_ZEROS : zeros(adsObject),
                adsObject == null ? null : adsObject.rl("ladder"));
        if (adsObject != null) {
            adsObject.end();
        }
        Map<GunAction, List<GunDef.Segment>> animations = new EnumMap<>(GunAction.class);
        animations.putAll(o.map("animations", named(GunAction.class), (se, sp, ss) -> se instanceof JsonArray
                ? JsonIn.list(se, sp, ss, DefParser::segment, true, false) : single(segment(se, sp, ss, null))));
        Map<GunAction, Float> commits = commits(o, animations, s);
        BarrelSpec barrel = barrel(o, s);
        ResourceLocation animationFamily = o.rl("animationFamily");
        o.end();
        return new GunDef(id, display, feed, action, List.of(mode), burst, rpm, ballistics[0], ballistics[1], ballistics[2],
                spread, recoil, ads, List.of(), Map.of(), Map.of(), Map.copyOf(animations), Map.copyOf(sounds), 0, false, false, PoseSets.RIFLE, flash, GunDef.Parts.NONE, effects,
                crosshair, List.of(), Mechanics.NONE, null, GunDef.Sprint.BASE, GunDef.Pose.NONE, null, Map.of(), null,
                List.of(), animationFamily, commits, Map.of(), barrel, GunDef.Cycle.NONE);
    }

    // ------------------------------------------------------------------ gun

    static ParsedGun gun(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        Display display = display(definitionObject);
        GunDef.Feed feed = feed(definitionObject);
        boolean cell = feed instanceof GunDef.Feed.Cell;
        GunDef.Action action = definitionObject.choice("action", GunDef.Action.class,
                cell ? GunDef.Action.OPEN : GunDef.Action.CLOSED);
        if (cell && action != GunDef.Action.OPEN) {
            s.add("action", "cell feed: open only");
        }
        MechanicsParser.Modes modeDefs = MechanicsParser.modes(definitionObject);
        List<GunDef.FireMode> modes = modeDefs.list();
        int burst = definitionObject.integer("burst", 3, 2);
        if (definitionObject.has("burst") && !modes.contains(GunDef.FireMode.BURST)) {
            s.add("burst", "burst without burst fire mode");
        }
        float rpm = definitionObject.reqNum("rpm", Range.POS);
        float[] ballistics = ballistics(definitionObject);
        float velocityFactor = ballistics[0], damageFactor = ballistics[1], barrelMm = ballistics[2];
        GunDef.Spread spread = spread(definitionObject);
        GunDef.Recoil recoil = recoil(definitionObject.reqObj("recoil"));
        JsonObjectReader adsObject = definitionObject.reqObj("ads");
        List<Float> zeros = zeros(adsObject);
        GunDef.Ads ads = new GunDef.Ads(adsObject.reqNum("time", Range.POS), adsObject.num("zoom", 1, Range.GE1),
                zeros, adsObject.rl("ladder"), drum(adsObject, zeros));
        adsObject.end();
        List<String> hide = definitionObject.list("hide", JsonIn::string, false, true);
        Map<String, GunDef.Rail> rails = Map.copyOf(definitionObject.map("rails", JsonIn::string, DefParser::rail));
        Map<Slot, GunDef.SlotDef> slots = Slot.sorted(definitionObject.map("slots", DefParser::slotKey, DefParser::slot));
        Map<GunAction, List<GunDef.Segment>> animations = new EnumMap<>(GunAction.class);
        GunDef.Sprint[] sprintState = {GunDef.Sprint.BASE};
        animations.putAll(definitionObject.map("animations", named(GunAction.class), (se, sp2, ss) -> se instanceof JsonArray
                ? JsonIn.list(se, sp2, ss, DefParser::segment, true, false)
                : single(segment(se, sp2, ss,
                        sp2.equals("animations." + GunAction.SPRINT.key()) ? sprintState : null))));
        Map<String, GunDef.AnimationLayer> layers = Map.copyOf(
                definitionObject.map("layers", JsonIn::string, DefParser::animationLayer));
        if (layers.size() > GunDef.MAX_ANIMATION_LAYERS) {
            s.add("layers", "at most " + GunDef.MAX_ANIMATION_LAYERS + " persistent layers");
        }
        Map<String, SoundSpec> sounds = definitionObject.map("sounds", DefParser::soundKey, DefParser::sound);
        List<GunOperation> operations = definitionObject.list("operations",
                (operation, path, sink) -> JsonIn.choice(operation, path, sink, GunOperation.class, null), false, true);
        ResourceLocation animationFamily = definitionObject.rl("animationFamily");
        float massKg = definitionObject.reqNum("massKg", Range.NONNEG);
        MassProperties massProperties = massProperties(definitionObject, massKg, s);
        Boolean coop = definitionObject.optBool("coopReload");
        boolean bipod = definitionObject.bool("bipod", false);
        GunDef.Flash flash = definitionObject.choice("flash", GunDef.Flash.class, GunDef.Flash.RIFLE);
        GunDef.Crosshair crosshair = definitionObject.choice("crosshair", GunDef.Crosshair.class, null);
        GunDef.Camera camera = null;
        JsonObjectReader cameraObject = definitionObject.obj("camera");
        if (cameraObject != null) {
            String node = cameraObject.reqStr("node");
            camera = node == null ? null : new GunDef.Camera(node, cameraObject.num("scale", 0.25, Range.UNIT));
            cameraObject.end();
        }
        Map<ResourceLocation, GunDef.MagRender> magRender = Map.copyOf(definitionObject.map("magazineRender", JsonIn::rl,
                (me, mp, ms) -> {
                    JsonObjectReader magazineRenderObject = JsonObjectReader.of(me, mp, ms);
                    GunDef.MagRender magazineRender = new GunDef.MagRender(
                            magazineRenderObject.list("hide", JsonIn::string, false, true),
                            magazineRenderObject.list("show", JsonIn::string, false, true));
                    magazineRenderObject.end();
                    return magazineRender;
                }));
        GunDef.Parts parts = new GunDef.Parts(camera, nodeCounts(definitionObject, "roundNodes"), nodeCounts(definitionObject, "shellNodes"),
                magRender, laser(definitionObject, s), flashlight(definitionObject, null, s),
                Map.copyOf(definitionObject.map("jiggle", JsonIn::string, DefParser::jiggle)));
        GunDef.Effects effects = new GunDef.Effects(definitionObject.num("ejectDelay", 0, Range.NONNEG), definitionObject.bool("ejectSmoke", false),
                definitionObject.num("smoke", 1, Range.NONNEG));
        ResourceLocation poseSet = null;
        JsonObjectReader thirdPersonObject = definitionObject.obj("thirdPerson");
        if (thirdPersonObject != null) {
            String animationName = thirdPersonObject.str("animation");
            if (animationName != null) {
                ResourceLocation set = poseSet(animationName);
                if (set == null || set.getNamespace().equals(PoseSets.RIFLE.getNamespace())
                        && !PoseSets.IDS.contains(set)) {
                    s.add("thirdPerson.animation", "unknown pose set " + animationName + ", built-in " + PoseSets.IDS);
                } else {
                    poseSet = set;
                }
            }
            thirdPersonObject.end();
        }
        Mechanics mechanics = MechanicsParser.mechanics(definitionObject, modeDefs, feed);
        GunDef.Pose pose = pose(definitionObject.obj("pose"), s);
        GunDef.Disposable disposable = definitionObject.bool("disposable", false) ? new GunDef.Disposable(definitionObject.rl("spent")) : null;
        if (disposable == null && definitionObject.has("spent")) {
            s.add("spent", "spent without disposable");
        }
        Map<GunAction, Float> commits = commits(definitionObject, animations, s);
        BarrelSpec barrel = barrel(definitionObject, s);
        GunDef.Cycle cycle = cycle(definitionObject, modes, s);
        Maintenance.Authored maintenance = maintenance(definitionObject.obj("maintenance"));
        definitionObject.end();
        boolean internal = feed instanceof GunDef.Feed.Internal;
        if (disposable != null && !internal) {
            s.add("disposable", "needs feed.internal");
        }
        if (disposable != null && Boolean.TRUE.equals(coop)) {
            s.add("coopReload", "disposable launcher never reloads");
        }
        JsonElement rawAnims = definitionObject.json.get("animations");
        sounds.keySet().forEach(k -> {
            var m = SEGMENT_SOUND.matcher(k);
            // Family segments join at link: Validator.validateMotionFamilies checks those guns.
            if (m.matches() && animationFamily == null) {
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
                    s.add("animations." + act.key() + "[" + i + "]", "end < start; use reverse:true");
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
        GunDef def = new GunDef(id, display, feed, action, modes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, Map.copyOf(animations), Map.copyOf(sounds), massKg,
                false, bipod, poseSet, flash, parts, effects, crosshair, List.of(), mechanics, disposable,
                sprintState[0], pose, null, layers, massProperties, operations, animationFamily, commits, Map.of(), barrel, cycle);
        return new ParsedGun(def, coop, maintenance);
    }

    @Nullable
    private static MotionDef.Held window(JsonObjectReader o, String key, Sink s) {
        if (!o.has(key)) return null;
        List<Float> span = o.list(key, (ce, cp, cs) -> (float) JsonIn.num(ce, cp, cs, Range.NONNEG, 0), false, true);
        if (span.size() == 2) return new MotionDef.Held(span.get(0), span.get(1));
        s.add(key, "[from, to]");
        return null;
    }

    static MotionDef motion(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        ResourceLocation family = definitionObject.reqRl("family");
        GunAction action = definitionObject.choice("action", GunAction.class, null);
        ResourceLocation model = definitionObject.reqRl("model");
        String clip = definitionObject.reqStr("clip");
        float start = definitionObject.num("start", 0, Range.NONNEG);
        float end = definitionObject.reqNum("end", Range.POS);
        float speed = definitionObject.num("speed", 1, Range.POS);
        List<Float> cuts = definitionObject.list("cuts", (ce, cp, cs) -> (float) JsonIn.num(ce, cp, cs, Range.POS, 0),
                true, true);
        Float commit = definitionObject.has("commit") ? definitionObject.num("commit", 0, Range.POS) : null;
        float tail = definitionObject.num("tail", 0, Range.NONNEG);
        boolean reverse = definitionObject.bool("reverse", false);
        boolean framed = definitionObject.bool("framed", false);
        MotionDef.Held held = null, drawn = null, lever = window(definitionObject, "lever", s), stock = window(definitionObject, "stock", s);
        Float swap = definitionObject.has("swap") ? definitionObject.num("swap", 0, Range.NONNEG) : null;
        if (definitionObject.has("belt")) {
            JsonObjectReader belt = definitionObject.obj("belt");
            held = span(belt, "held", s);
            if (belt.has("drawn")) drawn = span(belt, "drawn", s);
            belt.end();
        }
        definitionObject.end();
        try {
            return family == null || action == null || model == null || clip == null ? null
                    : new MotionDef(id, family, action, model, clip, start, end, speed, cuts, commit, tail, reverse,
                    held, drawn, swap, lever, stock, framed);
        } catch (IllegalArgumentException error) {
            s.add("motion", error.getMessage());
            return null;
        }
    }

    @Nullable
    private static MotionDef.Held span(JsonObjectReader belt, String key, Sink s) {
        List<Float> span = belt.list(key, (ce, cp, cs) -> (float) JsonIn.num(ce, cp, cs, Range.NONNEG, 0), false, true);
        if (span.size() == 2) return new MotionDef.Held(span.get(0), span.get(1));
        s.add("belt." + key, "[from, to]");
        return null;
    }

    /** Reads physical center (m) and diagonal principal inertia (kg m^2); mass remains the existing massKg field. */
    @Nullable
    private static MassProperties massProperties(JsonObjectReader definitionObject, float massKg, Sink sink) {
        JsonElement centerElement = definitionObject.get("centerOfMass");
        JsonElement inertiaElement = definitionObject.get("inertia");
        if (centerElement == null && inertiaElement == null) {
            return null;
        }
        if (centerElement == null || inertiaElement == null) {
            sink.add(definitionObject.path, "centerOfMass and inertia must be authored together");
            return null;
        }
        Vector3f center = JsonIn.vec3(centerElement, definitionObject.at("centerOfMass"), sink);
        Vector3f inertia = JsonIn.vec3(inertiaElement, definitionObject.at("inertia"), sink);
        if (center == null || inertia == null) {
            return null;
        }
        try {
            return new MassProperties(massKg, center, inertia);
        } catch (IllegalArgumentException error) {
            sink.add(definitionObject.at("inertia"), error.getMessage());
            return null;
        }
    }

    private static GunDef.AnimationLayer animationLayer(JsonElement e, String path, Sink s) {
        JsonObjectReader layerObject = JsonObjectReader.of(e, path, s);
        GunDef.Segment enter = layerObject.get("enter") == null ? null
                : segment(layerObject.json.get("enter"), layerObject.at("enter"), s);
        GunDef.Segment loop = layerObject.get("loop") == null ? null
                : segment(layerObject.json.get("loop"), layerObject.at("loop"), s);
        GunDef.Segment exit = layerObject.get("exit") == null ? null
                : segment(layerObject.json.get("exit"), layerObject.at("exit"), s);
        GunDef.LayerActivation activation = layerObject.reqChoice("activation", GunDef.LayerActivation.class,
                GunDef.LayerActivation.TRIGGER_HELD);
        GunDef.LayerBlend blend = layerObject.reqChoice("blend", GunDef.LayerBlend.class,
                GunDef.LayerBlend.ADDITIVE);
        float fadeIn = layerObject.num("fadeIn", 0, Range.NONNEG);
        float fadeOut = layerObject.num("fadeOut", 0, Range.NONNEG);
        layerObject.end();
        if (enter == null && loop == null && exit == null) {
            s.add(path, "layer needs an enter, loop, or exit motion");
        }
        if (activation == GunDef.LayerActivation.TRIGGER_PROGRESS && (loop == null || enter != null || exit != null)) {
            s.add(path, "trigger_progress: loop only");
        }
        return new GunDef.AnimationLayer(enter, loop, exit, activation, blend, fadeIn, fadeOut);
    }

    /** Reads the optional hip offset and hold style for the gun pose. */
    static GunDef.Pose pose(@Nullable JsonObjectReader poseObject, Sink s) {
        if (poseObject == null) {
            return GunDef.Pose.NONE;
        }
        Vector3f offset = new Vector3f();
        JsonObjectReader hipObject = poseObject.obj("hip");
        if (hipObject != null) {
            offset = hipObject.vec3("offset", offset);
            hipObject.end();
            if (Math.max(Math.abs(offset.x), Math.max(Math.abs(offset.y), Math.abs(offset.z)))
                    > GunDef.Pose.HIP_OFFSET_MAX) {
                s.add(poseObject.at("hip") + ".offset", "each axis within +-" + GunDef.Pose.HIP_OFFSET_MAX + " m");
            }
        }
        GunDef.Hold hold = poseObject.choice("hold", GunDef.Hold.class, null);
        ArmLimits arms = ArmLimits.DEFAULT;
        JsonObjectReader armsObject = poseObject.obj("arms");
        if (armsObject != null) {
            arms = new ArmLimits(
                    degrees(armsObject, "elbowIn", ArmLimits.DEFAULT.elbowIn(), 170),
                    degrees(armsObject, "elbowOut", ArmLimits.DEFAULT.elbowOut(), 170),
                    degrees(armsObject, "twist", ArmLimits.DEFAULT.twist(), 180));
            armsObject.end();
        }
        poseObject.end();
        return new GunDef.Pose(offset, hold, arms);
    }

    /** Degrees in the pack, radians out; absent => {@code def} rad; positive up to {@code max}. */
    private static float degrees(JsonObjectReader o, String key, float def, double max) {
        return (float) Math.toRadians(o.num(key, Math.toDegrees(def), new Range(0, true, max, false)));
    }

    @Nullable
    static GuidedDef guided(@Nullable JsonObjectReader guidedObject) {
        if (guidedObject == null) {
            return null;
        }
        GuidedDef.Seeker seeker = guidedObject.reqChoice("seeker", GuidedDef.Seeker.class, GuidedDef.Seeker.INFRARED);
        GuidedDef.Missile missile = missile(guidedObject);
        GuidedDef guidedDefinition = new GuidedDef(seeker, missile, guidedObject.num("lockTime", 2.5, Range.POS),
                guidedObject.num("lockCone", 4, CONE), guidedObject.num("lockRange", 512, Range.POS),
                guidedObject.num("lockGrace", 0.5, Range.NONNEG), guidedObject.bool("requireLock", true),
                guidedObject.num("minSignature", 0.1, Range.NONNEG),
                guidedObject.choice("targets", GuidedDef.Targets.class, GuidedDef.Targets.ANY),
                guidedObject.num("decoyChance", 0.9, Range.UNIT), guidedObject.num("seekerFov", 30, FOV),
                guidedObject.num("launchSpeed", 25, Range.NONNEG));
        guidedObject.end();
        return guidedDefinition;
    }

    /** Reads either a WFLib missile preset resource location or an inline missile airframe object. */
    private static GuidedDef.Missile missile(JsonObjectReader guidedObject) {
        JsonElement missileElement = guidedObject.required("missile");
        GuidedDef.Missile fallback = new GuidedDef.Preset(Ids.withDefaultNamespace("none"));
        if (missileElement == null) {
            return fallback;
        }
        if (missileElement instanceof JsonPrimitive) {
            ResourceLocation id = JsonIn.rl(missileElement, guidedObject.at("missile"), guidedObject.sink);
            return id == null ? fallback : new GuidedDef.Preset(id);
        }
        JsonObjectReader missileObject = JsonObjectReader.of(missileElement, guidedObject.at("missile"), guidedObject.sink);
        ResourceLocation model = missileObject.rl("model");
        ResourceLocation warhead = missileObject.rl("warhead");
        float blast = 0;
        boolean breaks = true;
        JsonObjectReader blastObject = missileObject.obj("blast");
        if (blastObject != null) {
            blast = blastObject.num("size", 0, Range.NONNEG);
            breaks = blastObject.bool("breaksBlocks", true);
            blastObject.end();
        }
        GuidedDef.Inline in = new GuidedDef.Inline(
                model == null ? Ids.of("wflib", "guided_rocket") : model,
                warhead == null ? Ids.of("wflib", "standard") : warhead,
                missileObject.reqNum("speed", Range.POS), missileObject.num("accel", 200, Range.POS),
                missileObject.num("burn", 3, Range.POS), missileObject.num("drag", 0, Range.NONNEG),
                missileObject.num("maxG", 20, Range.POS), missileObject.num("gSpeed", 50, Range.POS),
                missileObject.num("proximity", 0, Range.NONNEG), missileObject.num("impactDamage", 0, Range.NONNEG),
                blast, breaks, missileObject.num("health", 10, Range.POS));
        missileObject.end();
        return in;
    }

    @Nullable
    private static <T> List<T> single(@Nullable T t) {
        return t == null ? null : List.of(t);
    }

    private static GunDef.Feed feed(JsonObjectReader definitionObject) {
        JsonElement e = definitionObject.required("feed");
        GunDef.Feed fallback = new GunDef.Feed.Internal(1, List.of(), true, false);
        if (e == null) {
            return fallback;
        }
        String path = definitionObject.at("feed");
        if (!(e instanceof JsonObject f) || f.size() != 1) {
            definitionObject.sink.add(path, "expected exactly one of [belt, energy, fluid, internal, magazine]");
            return fallback;
        }
        Map.Entry<String, JsonElement> en = f.entrySet().iterator().next();
        String p = path + "." + en.getKey();
        switch (en.getKey()) {
            case "magazine", "belt" -> {
                JsonObjectReader feedObject = JsonObjectReader.of(en.getValue(), p, definitionObject.sink);
                GunDef.Accepts accepts = accepts(feedObject);
                feedObject.end();
                return en.getKey().equals("belt") ? new GunDef.Feed.Belt(accepts) : new GunDef.Feed.Magazine(accepts);
            }
            case "internal" -> {
                JsonObjectReader internalFeedObject = JsonObjectReader.of(en.getValue(), p, definitionObject.sink);
                GunDef.Feed.Internal internalFeed = new GunDef.Feed.Internal(
                        internalFeedObject.reqInt("capacity", 1),
                        internalFeedObject.reqList("calibres", JsonIn::rl, true, true),
                        internalFeedObject.bool("perRound", true),
                        internalFeedObject.bool("cylinder", false));
                internalFeedObject.end();
                return internalFeed;
            }
            case "energy", "fluid" -> {
                return MechanicsParser.cell(en.getKey(), JsonObjectReader.of(en.getValue(), p, definitionObject.sink));
            }
            default -> {
                definitionObject.sink.add(path, "'" + en.getKey() + "' not in [belt, energy, fluid, internal, magazine]");
                return fallback;
            }
        }
    }

    static GunDef.Accepts accepts(JsonObjectReader feedObject) {
        JsonElement acceptsElement = feedObject.required("accepts");
        if (acceptsElement == null) {
            return new GunDef.Accepts(null, List.of());
        }
        if (acceptsElement instanceof JsonPrimitive) {
            return new GunDef.Accepts(JsonIn.tag(acceptsElement, feedObject.at("accepts"), feedObject.sink), List.of());
        }
        return new GunDef.Accepts(null, JsonIn.list(acceptsElement, feedObject.at("accepts"), feedObject.sink,
                JsonIn::rl, true, true));
    }

    private static GunDef.Recoil recoil(JsonObjectReader recoilObject) {
        GunDef.Mechanism mechanism = recoilObject.reqChoice("mechanism", GunDef.Mechanism.class,
                GunDef.Mechanism.SHORT_STROKE);
        GunDef.Device device = recoilObject.choice("device", GunDef.Device.class, GunDef.Device.BARE);
        GunDef.Brace brace = recoilObject.choice("brace", GunDef.Brace.class, null);
        ResourceLocation character = recoilObject.rl("character");
        float feel = recoilObject.num("feel", 1, Range.POS);
        float ads = recoilObject.num("ads", 1, Range.NONNEG);
        float kneel = recoilObject.num("kneel", GunDef.Recoil.KNEEL, Range.NONNEG);
        float pp = 1, py = 1;
        GunDef.Human h = GunDef.Human.DEFAULT;
        JsonObjectReader proneObject = recoilObject.obj("prone");
        if (proneObject != null) {
            pp = proneObject.reqNum("pitch", Range.NONNEG);
            py = proneObject.reqNum("yaw", Range.NONNEG);
            proneObject.end();
        }
        float rested = recoilObject.num("rested", GunDef.Recoil.RESTED, Range.NONNEG);
        float bipod = recoilObject.num("bipod", GunDef.Recoil.BIPOD, Range.NONNEG);
        GunDef.Visual visual = null;
        JsonObjectReader visualObject = recoilObject.obj("visual");
        if (visualObject != null) {
            visual = visual(visualObject);
        }
        float extra = h.firstExtra(), settle = h.firstSettle();
        JsonObjectReader firstObject = recoilObject.obj("firstShot");
        if (firstObject != null) {
            extra = firstObject.reqNum("extra", FIRST_EXTRA);
            settle = firstObject.num("settle", settle, Range.POS);
            firstObject.end();
        }
        float wander = recoilObject.num("wander", 1, Range.ONE_UP);
        h = new GunDef.Human(recoilObject.num("fatigue", h.fatigue(), Range.NONNEG), extra, settle);
        recoilObject.end();
        return new GunDef.Recoil(new GunDef.Physics(mechanism, device, brace, character, feel, wander, visual, 0, 0),
                GunDef.Recoil.UNLINKED, ads, kneel, pp, py, rested, bipod,
                visual == null ? GunDef.Visual.DEFAULT : visual, h);
    }

    /** {@code recoils/<id>.json}: {@code shape} / {@code drift} = {@code [[x, y], ..]}, x strictly ascending. */
    static RecoilDef recoilDef(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, "", s);
        List<RecoilProfile.CurveKey> shape = o.has("shape") ? o.reqList("shape", DefParser::pairKey, true, false)
                : List.of();
        List<RecoilProfile.CurveKey> drift = o.has("drift") ? o.reqList("drift", DefParser::pairKey, true, false)
                : List.of();
        for (String axis : new String[]{"shape", "drift"}) {
            List<RecoilProfile.CurveKey> c = axis.equals("shape") ? shape : drift;
            for (int i = 1; i < c.size(); i++) {
                if (c.get(i).time() <= c.get(i - 1).time()) {
                    s.add(o.at(axis), "x not strictly ascending");
                    break;
                }
            }
        }
        if (!shape.isEmpty() && shape.stream().allMatch(k -> k.min() == 0)) {
            s.add(o.at("shape"), "all zero");
        }
        o.end();
        return new RecoilDef(id, shape, drift);
    }

    @Nullable
    private static RecoilProfile.CurveKey pairKey(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonArray a) || a.size() != 2) {
            s.add(path, "expected [x, y], got " + JsonIn.show(e));
            return null;
        }
        float y = (float) JsonIn.num(a.get(1), path + "[1]", s, Range.ANY, 0);
        return new RecoilProfile.CurveKey((float) JsonIn.num(a.get(0), path + "[0]", s, Range.NONNEG, 0), y, y);
    }

    private static GunDef.Visual visual(JsonObjectReader visualObject) {
        GunDef.Visual d = GunDef.Visual.DEFAULT;
        GunDef.Visual.Kick kick = d.kick();
        JsonObjectReader kickObject = visualObject.obj("kick");
        if (kickObject != null) {
            RecoilResponse.Pulse k = (RecoilResponse.Pulse) kick.back().kernel();
            float attack = kickObject.num("attack", k.attack(), Range.POS);
            float decay = kickObject.num("decay", k.decay(), Range.POS);
            if (attack >= decay) {
                kickObject.sink.add(kickObject.at("decay"), "must exceed attack");
            }
            kick = new GunDef.Visual.Kick(response(kickObject, kick.back(), new RecoilResponse.Pulse(attack, decay)),
                    kickObject.num("rise", kick.rise(), Range.NONNEG), kickObject.num("tilt", kick.tilt(), Range.NONNEG));
            kickObject.end();
        }
        GunDef.Visual.Roll roll = d.roll();
        JsonObjectReader rollObject = visualObject.obj("roll");
        if (rollObject != null) {
            roll = new GunDef.Visual.Roll(spring(rollObject, roll.response()),
                    rollObject.num("jitter", roll.jitter(), Range.UNIT));
            rollObject.end();
        }
        RecoilResponse shake = d.shake();
        JsonObjectReader shakeObject = visualObject.obj("shake");
        if (shakeObject != null) {
            shake = spring(shakeObject, shake);
            shakeObject.end();
        }
        visualObject.end();
        return new GunDef.Visual(kick, roll, shake);
    }

    /** {@code omega} / {@code zeta} over {@code d}'s spring. */
    private static RecoilResponse spring(JsonObjectReader o, RecoilResponse d) {
        RecoilResponse.Spring k = (RecoilResponse.Spring) d.kernel();
        return response(o, d, new RecoilResponse.Spring(o.num("omega", k.omega(), Range.POS),
                o.num("zeta", k.zeta(), DAMPING)));
    }

    private static RecoilResponse response(JsonObjectReader o, RecoilResponse d, RecoilResponse.Kernel kernel) {
        return new RecoilResponse(o.num("gain", d.gain(), Range.NONNEG), kernel, o.num("max", d.max(), Range.NONNEG));
    }

    private static GunDef.SlotDef slot(JsonElement e, String path, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, path, s);
        List<ResourceLocation> accepts = definitionObject.reqList("accepts", JsonIn::rl, true, true);
        ResourceLocation def = definitionObject.rl("default");
        Map<ResourceLocation, GunDef.Placement> placement = definitionObject.map("placement", JsonIn::rl, (pe, pp, ps) -> {
            JsonObjectReader placementObject = JsonObjectReader.of(pe, pp, ps);
            GunDef.Placement placementDefinition = new GunDef.Placement(
                    placementObject.list("hide", JsonIn::string, false, false),
                    placementObject.list("show", JsonIn::string, false, false));
            placementObject.end();
            return placementDefinition;
        });
        String rail = definitionObject.str("rail");
        List<Slot> excludes = definitionObject.list("excludes", DefParser::slotKey, false, true);
        List<String> hide = definitionObject.list("hide", JsonIn::string, false, true);
        definitionObject.end();
        return new GunDef.SlotDef(accepts, def, Map.copyOf(placement), rail, List.copyOf(excludes),
                List.copyOf(hide));
    }

    @Nullable
    private static GunDef.Segment segment(JsonElement e, String path, Sink s) {
        return segment(e, path, s, null);
    }

    /** Reads sprint-only node and phase fields into {@code sprintState} when supplied; otherwise reports them unknown. */
    @Nullable
    private static GunDef.Segment segment(JsonElement e, String path, Sink s, @Nullable GunDef.Sprint[] sprint) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, path, s);
        GunDef.Segment seg = new GunDef.Segment(definitionObject.reqStr("clip"), definitionObject.reqNum("start", Range.NONNEG),
                definitionObject.reqNum("end", Range.NONNEG), definitionObject.num("speed", 1, Range.POS),
                definitionObject.bool("reverse", false));
        if (sprint != null) {
            sprint[0] = new GunDef.Sprint(definitionObject.list("nodes", JsonIn::string, true, true),
                    definitionObject.choice("phase", Phase.class, Phase.TIME) == Phase.MOVE);
        }
        definitionObject.end();
        return seg;
    }

    private enum RangefinderMode implements Named {
        PASSIVE("passive"), ACTIVE("active");

        private final String key;

        RangefinderMode(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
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
        if (SOUND_KEYS.contains(k) || action(k) != null || (m.matches() && action(m.group(1)) != null)
                || k.startsWith("casing.") && CASING_SURFACES.contains(k.substring(7))) {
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
    private static SoundSpec sound(JsonElement e, String path, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, path, s);
        ResourceLocation event = definitionObject.reqRl("event");
        SoundSpec snd = new SoundSpec(event, definitionObject.num("volume", 1, Range.NONNEG), definitionObject.num("pitch", 1, Range.POS),
                definitionObject.num("pitchRandom", 0, Range.NONNEG), definitionObject.num("range", 16, Range.POS), definitionObject.num("delay", 0, Range.NONNEG));
        definitionObject.end();
        return event == null ? null : snd;
    }

    /** {@code commit}: {@link GunDef#COMMITS} action -> s, {@code 0 < t <=} its own clip's length when authored. */
    private static Map<GunAction, Float> commits(JsonObjectReader o, Map<GunAction, List<GunDef.Segment>> animations,
                                                 Sink s) {
        Map<GunAction, Float> commits = new EnumMap<>(GunAction.class);
        commits.putAll(o.map("commit", named(GunAction.class),
                (e, path, ss) -> (float) JsonIn.num(e, path, ss, Range.POS, 0)));
        commits.forEach((a, t) -> {
            if (!GunDef.COMMITS.contains(a)) {
                s.add("commit." + a.key(), "only " + GunDef.COMMITS.stream().map(GunAction::key).toList());
            } else if (animations.containsKey(a) && t > GunDef.Segment.seconds(animations.get(a)) + 1e-4F) {
                s.add("commit." + a.key(), "past the action's end (" + GunDef.Segment.seconds(animations.get(a)) + " s)");
            }
        });
        return Map.copyOf(commits);
    }

    /** {@code barrel}: wflib {@link BarrelSpec#CODEC}; absent => {@link BarrelSpec#DEFAULT}. */
    private static GunDef.Cycle cycle(JsonObjectReader o, List<GunDef.FireMode> available, Sink s) {
        JsonObjectReader c = o.obj("cycle");
        if (c == null) {
            return GunDef.Cycle.NONE;
        }
        Map<GunDef.FireMode, Float> modes = new EnumMap<>(GunDef.FireMode.class);
        JsonObjectReader rpm = c.obj("rpm");
        if (rpm != null) {
            for (GunDef.FireMode m : GunDef.FireMode.values()) {
                if (rpm.has(m.key())) {
                    float v = rpm.reqNum(m.key(), Range.POS);
                    if (!available.contains(m)) {
                        s.add(rpm.at(m.key()), "mode not in fireModes");
                    }
                    modes.put(m, v);
                }
            }
            rpm.end();
        }
        float heat = c.num("heat", 0, new Range(-0.75, false, 3, false));
        float load = c.num("load", 0, Range.NONNEG);
        float jitter = c.num("jitter", 0, Range.UNIT_OPEN);
        float leadRpm = 0;
        int leadShots = 0;
        JsonObjectReader lead = c.obj("lead");
        if (lead != null) {
            leadRpm = lead.reqNum("rpm", Range.POS);
            leadShots = lead.integer("shots", 2, 2);
            lead.end();
            if (!available.contains(GunDef.FireMode.AUTO)) {
                s.add(c.at("lead"), "lead without auto fire mode");
            }
        }
        c.end();
        return new GunDef.Cycle(modes, heat, load, jitter, leadRpm, leadShots);
    }

    private static BarrelSpec barrel(JsonObjectReader o, Sink s) {
        JsonElement e = o.get("barrel");
        if (e == null) {
            return BarrelSpec.DEFAULT;
        }
        return BarrelSpec.CODEC.parse(JsonOps.INSTANCE, e).resultOrPartial(m -> s.add(o.at("barrel"), m))
                .orElse(BarrelSpec.DEFAULT);
    }

    @Nullable
    private static Slot slotKey(JsonElement e, String path, Sink s) {
        String key = JsonIn.string(e, path, s);
        if (key != null && !Slot.valid(key)) {
            s.add(path, "slot key must match [a-z0-9_]{1," + Slot.MAX_KEY + "}, got " + key);
            return null;
        }
        return key == null ? null : new Slot(key);
    }

    private static <E extends Enum<E> & Named> JsonIn.Item<E> named(Class<E> type) {
        return (e, path, s) -> JsonIn.choice(e, path, s, type, null);
    }

    // ------------------------------------------------------------------ maintenance

    /** Gun / family {@code maintenance} block; absent => {@link Maintenance.Authored#NONE}. */
    static Maintenance.Authored maintenance(@Nullable JsonObjectReader o) {
        if (o == null) {
            return Maintenance.Authored.NONE;
        }
        Maintenance.Authored m = new Maintenance.Authored(o.choice("class", GunClass.class, null),
                optNum(o, "wear", Range.NONNEG), optNum(o, "rainRate", Range.NONNEG),
                optNum(o, "swimRate", Range.NONNEG), o.optBool("modularBarrel"),
                Map.copyOf(o.map("parts", named(PartRole.class), DefParser::partOverride)),
                o.has("barrelType") ? o.reqStr("barrelType") : null, optNum(o, "fragility", Range.POS));
        o.end();
        return m;
    }

    @Nullable
    private static Float optNum(JsonObjectReader o, String key, Range r) {
        return o.has(key) ? o.num(key, 0, r) : null;
    }

    private static Maintenance.PartOverride partOverride(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        Curve curve = null;
        JsonObjectReader c = o.obj("curve");
        if (c != null) {
            float ok = c.num("ok", Curve.DEFAULT.ok(), new Range(0, true, 1, false));
            float max = c.num("max", Curve.DEFAULT.max(), Range.UNIT);
            float k = c.num("k", Curve.DEFAULT.k(), Range.POS);
            c.end();
            curve = ok > 0 && k > 0 ? new Curve(ok, Math.clamp(max, 0, 1), k) : Curve.DEFAULT;
        }
        Maintenance.PartOverride p = new Maintenance.PartOverride(optNum(o, "dp", Range.POS),
                optNum(o, "weight", Range.NONNEG), optNum(o, "swap", Range.NONNEG), curve);
        o.end();
        return p;
    }

    static FamilyDef family(ResourceLocation id, JsonElement e, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, "", s);
        String name = o.reqStr("name");
        List<ResourceLocation> members = o.reqList("members", JsonIn::rl, true, true);
        Maintenance.Authored m = maintenance(o.obj("maintenance"));
        o.end();
        return new FamilyDef(id, name == null ? "" : name, members, m);
    }

    // ------------------------------------------------------------------ tag

    /** Reads resource-location values; values beginning with {@code #} refer to resource tags. */
    static List<String> tag(JsonElement e, Sink s) {
        JsonObjectReader definitionObject = JsonObjectReader.of(e, "", s);
        List<String> values = definitionObject.reqList("values", DefParser::tagValue, true, true);
        definitionObject.end();
        return new ArrayList<>(values);
    }

    /** {@code ns:path} or {@code #ns:path}. */
    @Nullable
    private static String tagValue(JsonElement e, String path, Sink s) {
        if (e instanceof JsonPrimitive p && p.isString() && p.getAsString().startsWith("#")) {
            ResourceLocation t = JsonIn.tag(e, path, s);
            return t == null ? null : "#" + t;
        }
        ResourceLocation r = JsonIn.rl(e, path, s);
        return r == null ? null : r.toString();
    }

    private static PouchDef pouch(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        int count = o.reqInt("count", 1);
        List<String> accepts = o.reqList("accepts", DefParser::tagValue, true, true);
        boolean armor = o.bool("armor", false);
        String name = o.str("name");
        o.end();
        return new PouchDef(count, List.copyOf(accepts), armor, name, Set.of(), Set.of());
    }

    /**
     * {@code gear: {<WornGear.key>: "blocked" | {slots, pouches, maxLoadKg, contentWeight}}}, every kind but {@code own};
     * other keys => unknown field. {@code armor} pouches: carrier only. Built-in mask may have 0 slots.
     */
    private static Map<WornGear, GearDef> gear(JsonObjectReader o, @Nullable WornGear own, Sink s) {
        JsonObjectReader g = o.obj("gear");
        if (g == null) {
            return Map.of();
        }
        Map<WornGear, GearDef> out = new EnumMap<>(WornGear.class);
        for (WornGear kind : WornGear.values()) {
            if (kind == own) {
                continue;
            }
            String k = kind.key;
            JsonElement e = g.get(k);
            if (e == null) {
                continue;
            }
            if (e instanceof JsonPrimitive p && p.isString()) {
                if (p.getAsString().equals("blocked")) {
                    out.put(kind, GearDef.BLOCKED);
                } else {
                    s.add(g.at(k), "\"blocked\" or a built-in object");
                }
                continue;
            }
            JsonObjectReader b = JsonObjectReader.of(e, g.at(k), s);
            List<PouchDef> pouches = b.list("pouches", DefParser::pouch, false, false);
            if (kind != WornGear.CARRIER && pouches.stream().anyMatch(PouchDef::armor)) {
                s.add(g.at(k), "armor pouches: carrier only");
            }
            int filters = kind == WornGear.MASK ? b.integer("filters", 0, 0) : 0;
            int slots = slots(b, pouches, filters, null, kind.maxSlots, s);
            if (slots < 1 && kind != WornGear.MASK) {
                s.add(g.at(k), "built-in gear needs slots >= 1");
            }
            float maxLoad = b.num("maxLoadKg", 0, Range.NONNEG);
            float contentWeight = b.num("contentWeight", 1, Range.UNIT);
            b.end();
            out.put(kind, new GearDef(false, slots, pouches, maxLoad, contentWeight, filters));
        }
        g.end();
        return Collections.unmodifiableMap(out);
    }

    /** {@code overlay: RL | [{texture: RL, minCondition: [0, 1] = 0}]} non-empty, {@code minCondition} unique. */
    @Nullable
    private static ViewOverlay overlay(JsonObjectReader o, Sink s) {
        JsonElement e = o.get("overlay");
        if (e == null) {
            return null;
        }
        if (e instanceof JsonPrimitive) {
            ResourceLocation t = JsonIn.rl(e, o.at("overlay"), s);
            return t == null ? null : ViewOverlay.of(t);
        }
        List<ViewOverlay.Stage> stages = JsonIn.list(e, o.at("overlay"), s, (se, sp, ss) -> {
            JsonObjectReader r = JsonObjectReader.of(se, sp, ss);
            ResourceLocation t = r.reqRl("texture");
            double min = r.num("minCondition", 0, Range.UNIT);
            r.end();
            return t == null ? null : new ViewOverlay.Stage(t, min);
        }, true, false).stream().filter(Objects::nonNull).toList();
        if (stages.stream().map(ViewOverlay.Stage::minCondition).distinct().count() < stages.size()) {
            s.add("overlay", "minCondition repeated");
            return null;
        }
        return stages.isEmpty() ? null : new ViewOverlay(stages);
    }

    /** {@code slots} (default + min = filters + pouch total, <= {@code max}) with filters, then {@code pouches} leading. */
    private static int slots(JsonObjectReader o, List<PouchDef> pouches, int filters, @Nullable Integer required, int max,
                             Sink s) {
        int lead = filters + pouches.stream().mapToInt(PouchDef::count).sum();
        int slots = required != null ? required : o.integer("slots", lead, lead);
        if (slots < lead) {
            s.add("pouches", "filters + pouches hold " + lead + " > slots " + slots);
        }
        if (slots > max) {
            s.add("slots", "slots " + slots + " > " + max);
        }
        return Math.min(slots, max);
    }
}
