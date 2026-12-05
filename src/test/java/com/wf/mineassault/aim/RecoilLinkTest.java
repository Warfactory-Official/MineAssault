package com.wf.mineassault.aim;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.recoil.api.RecoilRing;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Default packs, linked: every weapon's viewmodel / camera recoil finite (NaN camera roll => frustum spin). */
class RecoilLinkTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.contentPacks", "content/packs")), ns -> false));

    @Test
    void visualFiniteOnZeroAndFullShots() {
        Map<String, GunDef> all = new LinkedHashMap<>();
        C.guns().forEach((id, g) -> all.put(id.toString(), g));
        C.attachments().forEach((id, a) -> {
            if (a.weapon() != null) {
                all.put(id + " (underbarrel)", a.weapon());
            }
        });
        all.forEach((id, g) -> {
            GunDef.Recoil r = g.recoil();
            for (float w : new float[]{0, 1}) {
                RecoilRing ring = new RecoilRing();
                ring.shot(r.profile(), 0, 0.5F, 0.5F, w, w, w, 0, w);
                for (double t = 0; t < 0.3; t += 0.01) {
                    GunDef.Visual v = r.visual();
                    float[] out = {v.kick().back().at(ring, t, RecoilRing.PITCH),
                            v.roll().response().at(ring, t, RecoilRing.ROLL), v.shake().at(ring, t, RecoilRing.ROLL)};
                    for (float o : out) {
                        assertTrue(Float.isFinite(o), id + " w " + w + " t " + t + ": " + v);
                    }
                }
            }
        });
    }

    @Test
    void underbarrelRecoilsAsAShoulderedHost() {
        C.attachments().forEach((id, a) -> {
            if (a.weapon() == null) {
                return;
            }
            GunDef.Physics p = a.weapon().recoil().physics();
            assertEquals(GunDef.Brace.SHOULDER, p.brace(), id.toString());
            assertEquals(RecoilPhysics.UNDER_HOST_KG + a.massKg(), p.refMassKg(), 1e-4F, id.toString());
        });
    }
}
