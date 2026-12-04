package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import org.jetbrains.annotations.Nullable;

/**
 * Magazine a gun shows at MAG_SOCKET: the seated one; while a reload plays with none seated or the seated one out
 * (dropping, or an {@link #inStep}), the incoming one ({@code incoming}).
 * {@code render}: the gun's {@code magazineRender} entry for it, if any.
 */
public record MagDraw(MagazineDef def, int rounds, int half, @Nullable GunDef.MagRender render, boolean incoming) {
    /** Magazine the running reload seats (local prediction of the server's pick). */
    public record Incoming(MagazineDef def, int rounds) {
    }

    /**
     * {@code seated}: magazine in the gun ({@code rounds} held, fed {@code half}); null => none. {@code out}: the
     * seated one is leaving on MAG_DROP or already out ({@link #inStep}) => the incoming one shows here.
     */
    @Nullable
    public static MagDraw of(GunDef gun, @Nullable MagazineDef seated, int rounds, int half, @Nullable Incoming incoming,
                             boolean reloading, boolean out) {
        if (reloading && incoming != null && (seated == null || out)) {
            return new MagDraw(incoming.def(), incoming.rounds(), 0, gun.parts().magazineRender().get(incoming.def().id()),
                    true);
        }
        return seated == null ? null
                : new MagDraw(seated, rounds, half, gun.parts().magazineRender().get(seated.id()), false);
    }

    /**
     * Reload step after the seated magazine came out ({@code GunActions.magazineSteps}: box-out / beltRemove first);
     * server swap commits inside it or at its start => seated drawn until then = old box carried in.
     */
    public static boolean inStep(@Nullable GunAction a) {
        return a == GunAction.MAG_IN_TACTICAL || a == GunAction.MAG_IN_EMPTY || a == GunAction.LOAD_START
                || a == GunAction.LOAD_END || a == GunAction.BELT_FEED;
    }

    /** Own model seated at MAG_SOCKET; else the gun's mesh stands for it. */
    public boolean modelled() {
        return def.display().model() != null;
    }
}
