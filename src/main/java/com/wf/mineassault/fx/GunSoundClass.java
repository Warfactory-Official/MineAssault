package com.wf.mineassault.fx;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.audio.api.SoundSpec;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Built-in sounds of the {@link GunSoundEvent}s a gun's {@code sounds} does not name. Class from the def id's
 * namespace; {@code ma_launch} => none.
 */
public enum GunSoundClass {
    PISTOL("hand", "pistol", "pistol"),
    SMG("light", "smg", "smg"),
    RIFLE("rifle", "rifle", "ar"),
    SNIPER("rifle", "sniper", "m14"),
    SHOTGUN("rifle", "shotgun", "generic"),
    MG("heavy", "mg", "generic"),
    BELT("belt", "mg", "generic");

    /** Gun path prefix -> {@code gun.mode.*} variant, ahead of the class default; first match wins. */
    private static final Map<Pattern, String> MODE_BY_NAME = new LinkedHashMap<>();

    static {
        for (String[] e : new String[][]{{"ak|aek|aks|akm|rk_|rpk", "ak"}, {"galil", "galil"}, {"mp5", "mp5"},
                {"g36", "g36"}, {"ppsh|pps43", "ppsh"}, {"m14", "m14"}, {"vss|vsk|9a91", "vss"}, {"mp7", "mp7"},
                {"aug", "aug"}, {"ump", "ump"}, {"scar|mk16|mk17|mk20", "scar"}, {"mac10", "mac"}}) {
            MODE_BY_NAME.put(Pattern.compile("(" + e[0] + ").*"), e[1]);
        }
    }

    private static final Map<String, GunSoundClass> NAMESPACE = Map.of(
            "ma_pistols", PISTOL, "ma_revolvers", PISTOL, "ma_smgs", SMG, "ma_snipers", SNIPER, "ma_bolt", SNIPER,
            "ma_shotguns", SHOTGUN, "ma_lmgs", MG, "ma_gpmg", MG);

    private final String sprint;
    private final String mag;
    private final String mode;

    GunSoundClass(String sprint, String mag, String mode) {
        this.sprint = sprint;
        this.mag = mag;
        this.mode = mode;
    }

    @Nullable
    public static GunSoundClass of(GunDef def) {
        if (def.id().getNamespace().equals("ma_launch")) {
            return null;
        }
        if (def.feed() instanceof GunDef.Feed.Belt) {
            return BELT;
        }
        return NAMESPACE.getOrDefault(def.id().getNamespace(), RIFLE);
    }

    /** Authored {@code event.key()} if any, else the class default; null => silent. */
    @Nullable
    public static SoundSpec resolve(GunDef def, GunSoundEvent event) {
        SoundSpec authored = def.sounds().get(event.key());
        if (authored != null) {
            return authored;
        }
        GunSoundClass c = of(def);
        return c == null ? null : c.defaultOf(def, event);
    }

    private SoundSpec defaultOf(GunDef def, GunSoundEvent event) {
        return switch (event) {
            case SPRINT_LOOP -> spec("gun.sprint." + sprint, 0.5F, 20);
            case AIM_IN -> spec("gun.aim_in", 0.5F, 12);
            case AIM_OUT -> spec("gun.aim_out", 0.5F, 12);
            case MAG_SEATED -> spec("gun.mag_seated." + mag, 0.6F, 12);
            case MAG_SEATED_EMPTY -> spec("gun.mag_empty." + mag, 0.6F, 12);
            case FIRE_MODE -> spec("gun.mode." + modeVariant(def), 0.6F, 10);
            case GEAR_DRAW -> spec("gun.gear.draw", 0.5F, 14);
            case GEAR_WALK -> spec("gun.gear.walk", 0.3F, 10);
        };
    }

    private String modeVariant(GunDef def) {
        String path = def.id().getPath();
        for (Map.Entry<Pattern, String> e : MODE_BY_NAME.entrySet()) {
            if (e.getKey().matcher(path).matches()) {
                return e.getValue();
            }
        }
        return mode;
    }

    private static SoundSpec spec(String event, float volume, float range) {
        return new SoundSpec(ResourceLocation.fromNamespaceAndPath("mineassault", event), volume, 1, 0.03F, range, 0);
    }
}
