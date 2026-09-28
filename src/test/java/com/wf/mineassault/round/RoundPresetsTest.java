package com.wf.mineassault.round;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.RoundDef;
import com.google.gson.JsonObject;
import com.wf.wflib.api.Threat;
import com.wf.wflib.api.ThreatKind;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.round.Rounds;
import com.wf.wflib.round.effect.ImpactEffects;
import com.wf.wflib.round.effect.ImpactTrigger;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoundPresetsTest {
    static final Content C = PackLoader.load(null, Path.of(System.getProperty("mineassault.testPacks")), ns -> false);

    static RoundDef round(String id) {
        return C.rounds().get(ResourceLocation.parse(id));
    }

    @Test
    void unitsConvert() {
        KineticPreset p = RoundPresets.preset(round("matest:r556"));
        assertEquals(ResourceLocation.parse("matest:r556"), p.id());
        assertEquals(45f, p.muzzleSpeed(), 1e-5);
        assertEquals(9.8f / 400f, p.gravity(), 1e-7);
        assertEquals(0f, p.drag());
        assertEquals(5.56f, p.caliberMm(), 1e-6);
        assertEquals(0xff8000, p.tracerColor());
        assertEquals(WarheadRegistry.rl("inert"), p.warheadId());
        assertFalse(p.loadsChunks());
        assertEquals(0, p.penetration());
        assertEquals(ThreatKind.SMALL_ARMS, Rounds.threat(p).kind());
    }

    /** WFLib energy damage {@code 0.5 m (20 v)^2 / 1000 * perKJ} == pack formula; pierce carried. */
    @Test
    void damageAndPierceCarried() {
        RoundDef r = round("matest:r556");
        KineticPreset p = RoundPresets.preset(r);
        assertEquals(r.projectileMassKg(), p.mass(), 1e-9);
        assertEquals(r.damagePerKJ(), p.damagePerKJ(), 1e-9);
        double v = p.muzzleSpeed() * 20;
        assertEquals(8.1, 0.5 * p.mass() * v * v / 1000 * p.damagePerKJ(), 1e-3);
        assertEquals(0f, p.pierceDT());
        KineticPreset ap = RoundPresets.preset(round("matest:r556_ap"));
        assertEquals(2f, ap.pierceDT(), 1e-6);
        assertEquals(0.3f, ap.pierceDR(), 1e-6);
        assertEquals(10f, ap.blockPen());
        assertEquals(0f, p.blockPen());
    }

    @Test
    void explosiveAndMotor() {
        KineticPreset he = RoundPresets.preset(round("matest:r40mm"));
        assertEquals(WarheadRegistry.rl("standard"), he.warheadId());
        assertEquals(3f, he.blastSize());
        KineticPreset rocket = RoundPresets.preset(round("matest:rocket"));
        assertEquals(0f, rocket.blastSize(), "size 0 => warhead's own");
        assertEquals(0.5f, rocket.motorAccel(), 1e-6);
        assertEquals(10, rocket.burnTicks());
        assertEquals(ThreatKind.HEAT, Rounds.threat(rocket).kind());
    }

    @Test
    void effectsBoundInOrder() {
        KineticPreset p = RoundPresets.preset(round("matest:fx_thermal"));
        assertEquals(1, p.effects().size());
        assertEquals(ImpactEffects.THERMAL, p.effects().get(0).id());
        assertTrue(p.hasEffects(ImpactTrigger.HIT));
        assertFalse(p.hasEffects(ImpactTrigger.BLOCK));
        assertEquals(new Threat(ThreatKind.SMALL_ARMS, 7.62f, 25f, 2f),
                p.effects().get(0).effect().threat(null, Rounds.threat(p)));
        assertTrue(RoundPresets.preset(round("matest:r556")).effects().isEmpty());
    }

    /** Parse leaves unregistered ids (other mods register later) to the preset build. */
    @Test
    void unregisteredEffectRefusedAtPresetBuild() {
        RoundDef r = round("matest:fx_ignite");
        RoundDef late = new RoundDef(r.id(), r.display(), r.calibre(), r.caliberMm(), r.speed(), r.projectileMassKg(),
                r.drag(), r.quadraticDrag(), r.gravity(), r.damagePerKJ(), r.pellets(), r.tracer(), r.pierce(),
                r.explosive(), r.motor(), r.massKg(), r.blockPen(), List.of(new RoundDef.Effect(
                ResourceLocation.parse("othermod:burn"), ImpactTrigger.HIT, 1f, new JsonObject())), r.casing(), r.sounds());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> RoundPresets.preset(late));
        assertTrue(e.getMessage().contains("othermod:burn"), e.getMessage());
    }
}
