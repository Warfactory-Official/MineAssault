package com.wf.mineassault.fx.client;

import com.wf.mineassault.fx.GunSound;
import com.wf.wflib.audio.api.AudioCategory;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.audio.api.client.Emitter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Pack gun sounds as WFLib emitters: reach = pack {@code range}, loudness = pack {@code volume}. */
public final class RangedSounds {
    /** Of the bounding height: chest. At eye height a strafing listener's own shots pan hard to one side. */
    private static final double SOURCE_HEIGHT = 0.65;

    private RangedSounds() {
    }

    static Vec3 source(Entity e) {
        return e.position().add(0, e.getBbHeight() * SOURCE_HEIGHT, 0);
    }

    public static Emitter following(Entity e, SoundSpec s) {
        return Emitter.tracking(s, AudioCategory.WEAPONS, () -> e.isRemoved() ? null : source(e), false);
    }

    /** Pitch rolled by the server: one roll for every listener. */
    public static Emitter at(GunSound g) {
        return Emitter.at(new SoundSpec(g.event(), g.volume(), g.pitch(), 0, g.range(), 0), AudioCategory.WEAPONS,
                g.x(), g.y(), g.z(), g.seed());
    }
}
