package com.wf.mineassault.fx;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.Casing;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import com.wf.wflib.platform.ids.Ids;

/** Built-in case-landing clip set of a calibre: {@code gun.casing.<key>.<surface>}, grenade case surface-independent. */
public enum CasingSound {
    NINE_MM("9mm"), R556("556mm"), R762("762mm"), R338("338"), R127("127mm"), SHOTGUN("shotgun"), M209("m209");

    /** Soft landings play the {@code m209} {@code _quiet} clips. */
    private static final Set<String> SOFT = Set.of("dirt", "grass", "mud", "water");

    private final String key;

    CasingSound(String key) {
        this.key = key;
    }

    /** {@code mineassault:gun.casing.<set>[.<surface>]}. */
    public ResourceLocation event(String surface) {
        String path = this == M209 ? "gun.casing.m209" + (SOFT.contains(surface) ? "_quiet" : "")
                : "gun.casing." + key + "." + surface;
        return Ids.of("mineassault", path);
    }

    @Nullable
    public static CasingSound of(Calibre c) {
        if (c.casing() == Casing.NONE) {
            return null;
        }
        return switch (c.kind()) {
            case SHOTSHELL -> SHOTGUN;
            case GRENADE -> M209;
            case PISTOL -> NINE_MM;
            case AUTOCANNON, TANK -> R127;
            case RIFLE -> c.bulletMm() >= 12 ? R127 : c.caseLengthMm() >= 64 ? R338 : c.bulletMm() < 6.5F ? R556 : R762;
            case ROCKET -> null;
        };
    }

    /** Set of the gun's first calibre (internal feed, else its first magazine's); none known => null. */
    @Nullable
    public static CasingSound of(GunDef gun) {
        ResourceLocation id = null;
        if (gun.feed() instanceof GunDef.Feed.Internal in) {
            id = in.calibres().isEmpty() ? null : in.calibres().getFirst();
        } else if (!gun.magazines().isEmpty()) {
            MagazineDef m = MineAssault.content().magazines().get(gun.magazines().getFirst());
            id = m == null ? null : m.calibre();
        }
        return id == null ? null : of(Ammo.calibre(id));
    }
}
