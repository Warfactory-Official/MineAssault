package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.wear.PartRole;
import com.wf.mineassault.wear.WearMath;
import com.wf.wflib.barrel.api.BarrelState;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Gun part wear. {@code serial}: pick seed, assigned by the server on first inventory tick (0 = unassigned).
 * {@code acc}: fractional point carry; {@code points}: points applied so far (pick index). {@code used}: dp lost per
 * fitted non-barrel part, absent = 0; barrel condition lives in {@code BarrelState.wear}. {@code dirt}: fouling in
 * {@code [0, 1]} per non-barrel part, absent = clean; removed by cleaning down to the part's wear.
 */
public record PartWear(long serial, float acc, int points, Map<PartRole, Float> used, Map<PartRole, Float> dirt) {
    public static final PartWear NEW = new PartWear(0, 0, 0, Map.of(), Map.of());

    static final Codec<PartRole> ROLE = Codecs.named(PartRole.values());
    public static final Codec<PartWear> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.optionalFieldOf("serial", 0L).forGetter(PartWear::serial),
            Codec.floatRange(0, 1).optionalFieldOf("acc", 0F).forGetter(PartWear::acc),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("points", 0).forGetter(PartWear::points),
            Codec.unboundedMap(ROLE, Codec.floatRange(0, Float.MAX_VALUE)).optionalFieldOf("used", Map.of())
                    .forGetter(PartWear::used),
            Codec.unboundedMap(ROLE, Codec.floatRange(0, 1)).optionalFieldOf("dirt", Map.of())
                    .forGetter(PartWear::dirt)
    ).apply(i, PartWear::new));

    public static final StreamCodec<ByteBuf, PartWear> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, PartWear::serial,
            ByteBufCodecs.FLOAT, PartWear::acc,
            ByteBufCodecs.VAR_INT, PartWear::points,
            ByteBufCodecs.<ByteBuf, PartRole, Float, Map<PartRole, Float>>map(HashMap::new,
                    Codecs.ordinal(PartRole.values()), ByteBufCodecs.FLOAT), PartWear::used,
            ByteBufCodecs.<ByteBuf, PartRole, Float, Map<PartRole, Float>>map(HashMap::new,
                    Codecs.ordinal(PartRole.values()), ByteBufCodecs.FLOAT), PartWear::dirt,
            PartWear::new);

    public PartWear {
        used = used.isEmpty() ? Map.of() : Map.copyOf(used);
        dirt = dirt.isEmpty() ? Map.of() : Map.copyOf(dirt);
    }

    public PartWear(long serial, float acc, int points, Map<PartRole, Float> used) {
        this(serial, acc, points, used, Map.of());
    }

    public PartWear withSerial(long s) {
        return new PartWear(s, acc, points, used, dirt);
    }

    public float dirt(PartRole r) {
        return dirt.getOrDefault(r, 0F);
    }

    public PartWear withDirt(PartRole r, float d) {
        Map<PartRole, Float> m = new EnumMap<>(PartRole.class);
        m.putAll(dirt);
        if (d <= 0) {
            m.remove(r);
        } else {
            m.put(r, Math.min(1, d));
        }
        return new PartWear(serial, acc, points, used, m);
    }

    public float used(PartRole r) {
        return used.getOrDefault(r, 0F);
    }

    public PartWear withUsed(PartRole r, float u) {
        Map<PartRole, Float> m = new EnumMap<>(PartRole.class);
        m.putAll(used);
        if (u <= 0) {
            m.remove(r);
        } else {
            m.put(r, u);
        }
        return new PartWear(serial, acc, points, m, dirt);
    }

    /** {@code [0, 1]}; barrel = {@code 1 - BarrelState.wear}; role absent from {@code m} => 1. */
    public static float condition(Maintenance m, GunState s, PartRole r) {
        Maintenance.PartSpec spec = m.parts().get(r);
        if (spec == null) {
            return 1;
        }
        if (r == PartRole.BARREL) {
            return 1 - s.barrel().wear();
        }
        return Math.clamp(1 - s.wear().used(r) / spec.dp(), 0, 1);
    }

    /**
     * {@code amount} points through the accumulator; each whole point to the seeded pick
     * {@code (serial, points)}: barrel => {@code BarrelState.wear += 1 / dp}, else {@code used += 1} (capped at dp).
     */
    public static GunState apply(Maintenance m, GunState s, float amount) {
        if (m.parts().isEmpty() || amount <= 0) {
            return s;
        }
        PartWear w = s.wear();
        WearMath.Step st = WearMath.accumulate(w.acc(), amount);
        PartRole[] roles = m.roles();
        float[] weights = m.weights(roles);
        BarrelState barrel = s.barrel();
        Map<PartRole, Float> used = new EnumMap<>(PartRole.class);
        used.putAll(w.used());
        int points = w.points();
        for (int k = 0; k < st.points(); k++, points++) {
            int i = WearMath.pick(w.serial(), points, weights);
            if (i < 0) {
                continue;
            }
            PartRole r = roles[i];
            float dp = m.parts().get(r).dp();
            if (r == PartRole.BARREL) {
                barrel = new BarrelState(barrel.temp(), barrel.at(), Math.min(1, barrel.wear() + 1 / dp));
            } else {
                used.put(r, Math.min(dp, used.getOrDefault(r, 0F) + 1));
            }
        }
        return s.withWear(new PartWear(w.serial(), st.acc(), points, used, w.dirt())).withBarrel(barrel);
    }

    /** {@code [0, 1]}: {@code 1 - dirt}. */
    public static float clean(GunState s, PartRole r) {
        return 1 - s.wear().dirt(r);
    }

    /** One shot's fouling on every non-barrel part. */
    public static GunState foul(Maintenance m, GunState s) {
        return soil(m, s, Maintenance.DIRT_SHOT, false);
    }

    /** One second of rain ({@code swimming} false) or water. */
    public static GunState moisten(Maintenance m, GunState s, boolean swimming) {
        return soil(m, s, swimming ? Maintenance.DIRT_SWIM : Maintenance.DIRT_RAIN, true);
    }

    private static GunState soil(Maintenance m, GunState s, float rate, boolean moist) {
        PartWear w = s.wear();
        for (PartRole r : m.roles()) {
            float share = moist ? r.moistFoul : r.shotFoul;
            if (share > 0) {
                w = w.withDirt(r, w.dirt(r) + rate * share * m.fragility());
            }
        }
        return s.withWear(w);
    }

    /** Cleaning: every part's cleanliness up to its wear condition (a worn part never cleans past it). */
    public static GunState cleaned(Maintenance m, GunState s) {
        PartWear w = s.wear();
        for (PartRole r : m.roles()) {
            if (r != PartRole.BARREL) {
                w = w.withDirt(r, Math.min(w.dirt(r), 1 - condition(m, s, r)));
            }
        }
        return s.withWear(w);
    }

    /** Some part is cleaner-able: its dirt exceeds {@code 1 - condition}. */
    public static boolean dirty(Maintenance m, GunState s) {
        for (PartRole r : m.roles()) {
            if (r != PartRole.BARREL && s.wear().dirt(r) > 1 - condition(m, s, r) + 1e-4F) {
                return true;
            }
        }
        return false;
    }

    /** Stoppage chance of the jam roles ({@link PartRole#jams}) at their conditions. */
    public static float jamChance(Maintenance m, GunState s) {
        float keep = 1;
        for (Map.Entry<PartRole, Maintenance.PartSpec> e : m.parts().entrySet()) {
            if (e.getKey().jams) {
                keep *= (1 - e.getValue().curve().at(condition(m, s, e.getKey())))
                        * (1 - Maintenance.CLEAN.at(clean(s, e.getKey())));
            }
        }
        return 1 - keep;
    }

    public static float misfireChance(Maintenance m, GunState s) {
        Maintenance.PartSpec fc = m.parts().get(PartRole.TRIGGER_GROUP);
        return fc == null ? 0 : WearMath.any(fc.curve().at(condition(m, s, PartRole.TRIGGER_GROUP)),
                Maintenance.CLEAN.at(clean(s, PartRole.TRIGGER_GROUP)));
    }
}
