package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.magazine.api.Magazine;
import net.minecraft.world.item.ItemStack;

/** One round into / out of a magazine in the hands. */
public final class PackingSound {
    /** Share of the round's time at which it snaps in; out: lifts off. */
    public static final float SEATED = 0.86F, OUT = 0.2F;
    private static final float RANGE = 10, VOLUME = 0.8F, PITCH_RANDOM = 0.12F;
    private static final float BIG_MM = 80;

    private PackingSound() {
    }

    public static SoundSpec of(ItemStack mag, boolean unload) {
        String key = unload ? "out" : kind(mag);
        return new SoundSpec(MineAssault.id("load." + key), VOLUME, 1, PITCH_RANDOM, RANGE, 0, 0, false);
    }

    private static String kind(ItemStack mag) {
        if (mag.getItem() instanceof PackMagazineItem m && m.def().feed() == MagazineDef.Feed.BELT) return "belt";
        Calibre c = Ammo.calibre(((Magazine) mag.getItem()).calibre());
        if (c.kind() == CalibreKind.SHOTSHELL) return "shell";
        if (c.overallMm() > BIG_MM) return "big";
        return c.kind() == CalibreKind.PISTOL ? "pistol" : "rifle";
    }
}
