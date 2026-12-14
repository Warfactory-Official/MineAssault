package com.wf.mineassault.pack;

import com.google.gson.JsonElement;
import com.wf.mineassault.pack.JsonIn.JsonObjectReader;
import com.wf.mineassault.pack.JsonIn.Range;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.wflib.armor.api.exo.ExoFeature;
import com.wf.wflib.armor.api.exo.ExoPart;
import com.wf.wflib.armor.api.exo.ExoSpec;
import com.wf.wflib.armor.api.exo.ExoStats;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import com.wf.wflib.platform.ids.Ids;

/** {@code exo} block of an armour def. */
final class ExoParser {
    private static final Set<String> LIMBS = Set.of("head", "torso", "left_arm", "right_arm", "left_leg", "right_leg");

    private ExoParser() {
    }

    @Nullable
    static ExoSpec parse(JsonObjectReader def, Sink s) {
        JsonObjectReader o = def.obj("exo");
        if (o == null) {
            return null;
        }
        ExoStats powered = stats(o.obj("powered"), ExoStats.NONE, s);
        ExoStats unpowered = stats(o.obj("unpowered"), new ExoStats(false, 0, Map.of(), 0, 0, false, false), s);
        float draw = o.num("drawPerSecond", 0, Range.NONNEG);
        ExoSpec.Cell cell = cell(o.obj("cell"), s);
        if (cell != null && o.has("battery") && o.bool("battery", false)) {
            s.add("exo.battery", "with cell");
        }
        boolean battery = cell == null && o.bool("battery", true);
        boolean belt = o.bool("belt", false);
        List<ResourceLocation> tags = o.list("repairTags", (e, p, sink) -> {
            String v = JsonIn.string(e, p, sink);
            ResourceLocation rl = v == null ? null : Ids.tryParse(v);
            if (v != null && rl == null) {
                sink.add(p, "bad tag id " + v);
            }
            return rl;
        }, false, true);
        List<ExoPart> parts = o.list("parts", ExoParser::part, false, true);
        o.end();
        Set<String> ids = new HashSet<>();
        for (ExoPart p : parts) {
            if (p != null && !ids.add(p.id())) {
                s.add("exo.parts", "duplicate part " + p.id());
            }
        }
        try {
            return new ExoSpec(powered, unpowered, draw, parts.stream().filter(Objects::nonNull).toList(),
                    battery, belt, Set.copyOf(tags.stream().filter(Objects::nonNull).toList()), cell);
        } catch (IllegalArgumentException ex) {
            s.add("exo", ex.getMessage());
            return null;
        }
    }

    /** FE units: NTM HE / GTCEu-converted batteries are FE-equivalent. */
    @Nullable
    private static ExoSpec.Cell cell(@Nullable JsonObjectReader o, Sink s) {
        if (o == null) {
            return null;
        }
        JsonElement c = o.required("capacity");
        long capacity = c == null ? 0 : (long) JsonIn.num(c, o.at("capacity"), s, Range.POS, 0);
        long rate = fe(o, "chargeRate", s);
        long perDamage = fe(o, "perDamage", s);
        o.end();
        return capacity <= 0 ? null : new ExoSpec.Cell(capacity, rate, perDamage);
    }

    /** Double read: float {@code num} loses integers above 2^24. */
    private static long fe(JsonObjectReader o, String key, Sink s) {
        JsonElement e = o.get(key);
        return e == null ? 0 : (long) JsonIn.num(e, o.at(key), s, Range.NONNEG, 0);
    }

    private static ExoStats stats(@Nullable JsonObjectReader o, ExoStats def, Sink s) {
        if (o == null) {
            return def;
        }
        boolean sprint = o.bool("canSprint", def.canSprint());
        float carry = o.num("carryBonusKg", def.carryBonusKg(), Range.ANY);
        Map<String, Integer> groups = Map.copyOf(o.map("groupLimits", JsonIn::string,
                (e, p, sink) -> JsonIn.integer(e, p, sink, -1000, 0)));
        float recoil = o.num("recoilComp", def.recoilComp(), Range.UNIT);
        float sway = o.num("swayComp", def.swayComp(), Range.UNIT);
        boolean life = o.bool("lifeSupport", def.lifeSupport());
        boolean shoulder = o.bool("shoulder", def.shoulder());
        o.end();
        if (recoil > ExoStats.MAX_COMP || sway > ExoStats.MAX_COMP) {
            s.add("exo", "recoilComp/swayComp above " + ExoStats.MAX_COMP);
            recoil = Math.min(recoil, (float) ExoStats.MAX_COMP);
            sway = Math.min(sway, (float) ExoStats.MAX_COMP);
        }
        return new ExoStats(sprint, carry, groups, recoil, sway, life, shoulder);
    }

    @Nullable
    private static ExoPart part(JsonElement e, String path, Sink s) {
        JsonObjectReader o = JsonObjectReader.of(e, path, s);
        String id = o.reqStr("id");
        int hp = o.reqInt("hp", 1);
        Set<ExoFeature> binds = EnumSet.noneOf(ExoFeature.class);
        binds.addAll(o.list("binds", (be, bp, bs) -> {
            String v = JsonIn.string(be, bp, bs);
            if (v == null) {
                return null;
            }
            try {
                return ExoFeature.valueOf(v.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                bs.add(bp, "unknown feature " + v);
                return null;
            }
        }, false, true).stream().filter(Objects::nonNull).toList());
        List<String> limbs = o.list("limbs", (le, lp, ls) -> {
            String v = JsonIn.string(le, lp, ls);
            if (v != null && !LIMBS.contains(v)) {
                ls.add(lp, "unknown limb " + v + ", expected " + LIMBS);
                return null;
            }
            return v;
        }, false, true).stream().filter(Objects::nonNull).toList();
        o.end();
        if (id.isEmpty()) {
            return null;
        }
        return new ExoPart(id, hp, binds, Set.copyOf(limbs));
    }
}
