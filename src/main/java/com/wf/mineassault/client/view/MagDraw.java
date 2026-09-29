package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import org.jetbrains.annotations.Nullable;

/**
 * Magazine a gun shows at its magazine node ({@code ammoModel}): the seated one; while a reload plays, the incoming
 * one from the clip's first hidden magazine frame ({@code swapAt}), and from the start when none is seated.
 * {@code render}: the gun's {@code magazineRender} entry for it, if any.
 */
public record MagDraw(MagazineDef def, int rounds, int half, @Nullable GunDef.MagRender render) {
    /** Magazine the running reload seats (local prediction of the server's pick). */
    public record Incoming(MagazineDef def, int rounds) {
    }

    /** {@code seated}: magazine in the gun ({@code rounds} held, fed {@code half}); null => none. */
    @Nullable
    public static MagDraw of(GunDef gun, @Nullable MagazineDef seated, int rounds, int half, @Nullable Incoming incoming,
                             boolean reloading, float clipTime, float swapAt) {
        if (reloading && incoming != null && (seated == null || clipTime >= swapAt)) {
            return new MagDraw(incoming.def(), incoming.rounds(), 0, gun.parts().magazineRender().get(incoming.def().id()));
        }
        return seated == null ? null : new MagDraw(seated, rounds, half, gun.parts().magazineRender().get(seated.id()));
    }

    /** Own model drawn at the magazine node (the gun's mesh there hidden); else the gun's mesh stands for it. */
    public boolean modelled() {
        return def.display().model() != null;
    }
}
