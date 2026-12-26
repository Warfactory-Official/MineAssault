package com.wf.mineassault.pack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.wf.mineassault.pack.JsonIn.JsonObjectReader;
import com.wf.mineassault.pack.JsonIn.Range;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.mineassault.pack.api.feature.PackFeature;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.mineassault.pack.def.Mechanics.Delivery;
import com.wf.mineassault.pack.def.Mechanics.Trigger;
import com.wf.wflib.fire.api.FireType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Gun {@code delivery}, {@code trigger}, {@code fireModes}, {@code altFire}, {@code oneHand}, {@code features}. */
final class MechanicsParser {
    private static final Range CONE = new Range(0, true, 90, false);
    private static final Pattern RGB = Pattern.compile("#[0-9a-fA-F]{6}");
    static final List<String> DELIVERIES = List.of("round", "guided", "beam", "spray");
    static final List<String> TRIGGERS = List.of("instant", "pull", "charge", "windup");

    private MechanicsParser() {
    }

    record Modes(List<GunDef.FireMode> list, Map<GunDef.FireMode, Mechanics.ModeDef> defs) {
    }

    /** Strings or {@code {"mode", "volley", "delivery", "trigger"}}; one entry per mode. */
    static Modes modes(JsonObjectReader o) {
        JsonElement e = o.required("fireModes");
        List<GunDef.FireMode> list = new ArrayList<>();
        Map<GunDef.FireMode, Mechanics.ModeDef> defs = new EnumMap<>(GunDef.FireMode.class);
        if (e == null) {
            return new Modes(List.of(GunDef.FireMode.SEMI), defs);
        }
        String path = o.at("fireModes");
        List<JsonElement> items = JsonIn.list(e, path, o.sink, (ie, ip, is) -> ie, true, false);
        for (int i = 0; i < items.size(); i++) {
            JsonElement ie = items.get(i);
            String ip = path + "[" + i + "]";
            GunDef.FireMode mode;
            if (ie instanceof JsonObject) {
                JsonObjectReader m = JsonObjectReader.of(ie, ip, o.sink);
                mode = m.reqChoice("mode", GunDef.FireMode.class, GunDef.FireMode.SEMI);
                Mechanics.ModeDef def = modeDef(m, false);
                m.end();
                defs.put(mode, def);
            } else {
                mode = JsonIn.choice(ie, ip, o.sink, GunDef.FireMode.class, GunDef.FireMode.SEMI);
            }
            if (list.contains(mode)) {
                o.sink.add(ip, "duplicate fire mode " + mode.key());
            }
            list.add(mode);
        }
        return new Modes(List.copyOf(list), defs);
    }

    /** {@code volley}, {@code delivery}, {@code trigger} of a mode entry / {@code altFire}. */
    private static Mechanics.ModeDef modeDef(JsonObjectReader m, boolean alt) {
        int volley = m.integer("volley", 1, 1);
        if (volley > Mechanics.ModeDef.MAX_VOLLEY) {
            m.sink.add(m.at("volley"), "at most " + Mechanics.ModeDef.MAX_VOLLEY);
        }
        Delivery d = delivery(m.obj("delivery"), true);
        Trigger t = trigger(m.obj("trigger"));
        return new Mechanics.ModeDef(volley, d, t);
    }

    @Nullable
    static Delivery delivery(@Nullable JsonObjectReader o, boolean override) {
        if (o == null) {
            return null;
        }
        String type = o.reqStr("type");
        Delivery d = switch (type) {
            case "round" -> new Delivery.Round();
            case "guided" -> {
                if (override) {
                    o.sink.add(o.at("type"), "guided only as the gun's delivery");
                }
                yield new Delivery.Guided(DefParser.guided(o));
            }
            case "beam" -> new Delivery.Beam(o.reqNum("dps", Range.POS), o.num("range", 64, Range.POS),
                    rgb(o, "color", 0xFF3020));
            case "spray" -> new Delivery.Spray(o.num("cone", 6, CONE), o.integer("count", 1, 1),
                    o.num("dps", 0, Range.NONNEG), fireType(o));
            default -> {
                o.sink.add(o.at("type"), "'" + type + "' not in " + DELIVERIES);
                yield new Delivery.Round();
            }
        };
        if (!(d instanceof Delivery.Guided)) {
            o.end();
        }
        return d;
    }

    @Nullable
    static Trigger trigger(@Nullable JsonObjectReader o) {
        if (o == null) {
            return null;
        }
        String type = o.reqStr("type");
        Trigger t = switch (type) {
            case "instant" -> new Trigger.Instant();
            case "pull" -> new Trigger.Pull(o.reqNum("time", Range.POS));
            case "charge" -> {
                float time = o.reqNum("time", Range.POS);
                float min = o.num("min", 0, Range.UNIT_OPEN);
                float over = o.num("overcharge", 0, Range.NONNEG);
                if (over != 0 && over < time) {
                    o.sink.add(o.at("overcharge"), "below time " + time);
                }
                yield new Trigger.Charge(time, min, over, o.num("damageMin", 1, Range.UNIT),
                        o.num("velocityMin", 1, Range.UNIT));
            }
            case "windup" -> {
                float up = o.reqNum("spinUp", Range.POS);
                yield new Trigger.Windup(up, o.num("spinDown", up, Range.POS));
            }
            default -> {
                o.sink.add(o.at("type"), "'" + type + "' not in " + TRIGGERS);
                yield new Trigger.Instant();
            }
        };
        o.end();
        return t;
    }

    @Nullable
    static Mechanics.AltFire alt(@Nullable JsonObjectReader o, Map<ResourceLocation, FeatureConfig> features) {
        if (o == null) {
            return null;
        }
        ResourceLocation feature = o.rl("feature");
        boolean aim = o.bool("aim", false);
        Mechanics.AltFire alt;
        if (feature != null) {
            if (!features.containsKey(feature)) {
                o.sink.add(o.at("feature"), feature + " not in this def's features");
            }
            alt = new Mechanics.AltFire(null, feature, aim);
        } else {
            alt = new Mechanics.AltFire(modeDef(o, true), null, aim);
        }
        o.end();
        return alt;
    }

    /** {@code "features": {"<id>": <config>}}; resolved later ({@link FeatureConfig}). */
    static Map<ResourceLocation, FeatureConfig> features(JsonObjectReader o, PackFeature.Target target) {
        Map<ResourceLocation, FeatureConfig> out = new LinkedHashMap<>();
        o.map("features", JsonIn::rl, (ve, vp, vs) -> ve)
                .forEach((id, config) -> out.put(id, new FeatureConfig(id, config, target)));
        return out;
    }

    static Mechanics mechanics(JsonObjectReader o, Modes modes, GunDef.Feed feed) {
        Map<ResourceLocation, FeatureConfig> features = features(o, PackFeature.Target.GUN);
        Delivery delivery = delivery(o.obj("delivery"), false);
        Trigger trigger = trigger(o.obj("trigger"));
        Mechanics m = new Mechanics(delivery == null ? new Delivery.Round() : delivery,
                trigger == null ? new Trigger.Instant() : trigger, modes.defs(), alt(o.obj("altFire"), features),
                o.optBool("oneHand"), features);
        check(o, m, modes.list(), feed);
        return m;
    }

    private static void check(JsonObjectReader o, Mechanics m, List<GunDef.FireMode> modes, GunDef.Feed feed) {
        Sink s = o.sink;
        for (GunDef.FireMode mode : modes) {
            check(s, "fireModes." + mode.key(), m.delivery(mode), m.trigger(mode), m.volley(mode), feed);
        }
        if (m.alt() != null && m.alt().mode() != null) {
            Mechanics.ModeDef a = m.alt().mode();
            check(s, "altFire", a.delivery() == null ? m.delivery() : a.delivery(),
                    a.trigger() == null ? m.trigger() : a.trigger(), a.volley(), feed);
        }
        if (m.delivery() instanceof Delivery.Guided && !(feed instanceof GunDef.Feed.Internal)) {
            s.add("delivery", "guided needs feed.internal");
        }
    }

    private static void check(Sink s, String path, Delivery d, Trigger t, int volley, GunDef.Feed feed) {
        if (d.held()) {
            if (!(feed instanceof GunDef.Feed.Cell c)) {
                s.add(path, "held delivery needs feed.energy / feed.fluid");
            } else if (c.perSecond() == 0) {
                s.add(path, "held delivery needs feed.*.perSecond");
            }
            if (d instanceof Delivery.Spray && !(feed instanceof GunDef.Feed.Fluid)) {
                s.add(path, "spray needs feed.fluid");
            }
            if (t instanceof Trigger.Pull || t instanceof Trigger.Charge) {
                s.add(path, "held delivery: trigger instant / windup only");
            }
            if (volley > 1) {
                s.add(path, "held delivery: no volley");
            }
        } else if (feed instanceof GunDef.Feed.Cell c && c.round() == null) {
            s.add(path, "shot delivery from a cell feed needs feed.*.round");
        }
        if (d instanceof Delivery.Guided && volley > 1) {
            s.add(path, "guided: no volley");
        }
    }

    /** {@code "energy"} / {@code "fluid"} feed body. */
    static GunDef.Feed cell(String kind, JsonObjectReader f) {
        if (kind.equals("energy") && f.bool("endless", false)) {
            ResourceLocation round = f.rl("round");
            if (round == null) {
                f.sink.add(f.at("round"), "endless needs a round");
            }
            f.end();
            return new GunDef.Feed.Energy(new GunDef.Accepts(null, List.of()), 0, 0, round, false, 1);
        }
        GunDef.Accepts accepts = DefParser.accepts(f);
        ResourceLocation fluids = null;
        if (kind.equals("fluid")) {
            JsonElement fe = f.get("fluids");
            fluids = fe == null ? null : JsonIn.tag(fe, f.at("fluids"), f.sink);
        }
        long perShot = f.integer("perShot", 0, 0);
        long perSecond = f.integer("perSecond", 0, 0);
        ResourceLocation round = f.rl("round");
        boolean inventory = f.bool("inventory", false);
        int count = f.integer("count", 1, 1);
        if (perShot == 0 && perSecond == 0) {
            f.sink.add(f.path, "needs perShot and / or perSecond");
        }
        if (round != null && perShot == 0) {
            f.sink.add(f.at("perShot"), "round needs perShot");
        }
        f.end();
        return kind.equals("energy") ? new GunDef.Feed.Energy(accepts, perShot, perSecond, round, inventory, count)
                : new GunDef.Feed.Fluid(accepts, fluids, perShot, perSecond, round, inventory, count);
    }

    @Nullable
    private static FireType fireType(JsonObjectReader o) {
        String key = o.str("ignite");
        if (key == null) {
            return null;
        }
        for (FireType t : FireType.values()) {
            if (t.name().toLowerCase(Locale.ROOT).equals(key)) {
                return t;
            }
        }
        o.sink.add(o.at("ignite"), "'" + key + "' not in [normal, phosphorus, thermite]");
        return null;
    }

    private static int rgb(JsonObjectReader o, String key, int def) {
        JsonElement e = o.get(key);
        if (e == null) {
            return def;
        }
        if (!(e instanceof JsonPrimitive p) || !p.isString() || !RGB.matcher(p.getAsString()).matches()) {
            o.sink.add(o.at(key), "expected #rrggbb, got " + JsonIn.show(e));
            return def;
        }
        return Integer.parseInt(p.getAsString().substring(1), 16);
    }
}
