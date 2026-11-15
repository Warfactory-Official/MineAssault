package com.wf.mineassault.labs;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.labs.api.LabContext;
import com.wf.wflib.labs.api.LabProducer;
import com.wf.wflib.labs.api.LabSink;
import com.wf.wflib.labs.api.LabTable;

import java.util.List;
import java.util.Locale;

/**
 * Gun x round x attachment x stance x ads x moving x fire mode. Shot as {@code ServerFire.launch} builds it: muzzle
 * speed {@code BarrelVelocity}, cone {@code ServerFire.spread} x round cone factor, damage scale as launched
 * (0 when the round has no {@code damagePerKJ}), cycle rate {@code CycleRate.nominal}.
 */
public final class GunProducer implements LabProducer {

    static final LabTable TABLE = LabTable.of("mineassault:guns")
            .dimStr("launcher").dimStr("gun").dimStr("round").dimStr("attachment").dimStr("stance")
            .dimNum("ads", "").dimNum("moving", "").dimStr("mode")
            .measureStr("pack").measureStr("content_origin")
            .measure("muzzle_velocity_mps", "m/s").measure("cycle_rpm", "rpm").measure("cone_deg", "deg")
            .measure("dispersion_moa", "moa").measure("spread_100m_m", "m").measure("pellets", "")
            .measure("pattern_deg", "deg").measure("damage_scale", "").measure("recoil_pitch_factor", "")
            .measure("recoil_yaw_factor", "").measure("burst", "").measure("mass_kg", "kg").measure("barrel_mm", "mm")
            .build();

    private static final Posture[] POSTURES = {Posture.STAND, Posture.KNEEL, Posture.PRONE};

    @Override
    public String id() {
        return TABLE.name();
    }

    @Override
    public LabTable table() {
        return TABLE;
    }

    @Override
    public void produce(LabContext ctx, LabSink sink) {
        List<GunConfigs.Config> configs = GunConfigs.all();
        for (GunConfigs.Config c : configs) {
            if (!ctx.rounds().test(c.round().toString())) {
                continue;
            }
            GunLauncher launcher = new GunLauncher(c);
            GunDef def = c.gun();
            GunState base = launcher.state();
            Round rd = launcher.round();
            String pack = String.valueOf(launcher.extra().get("pack"));
            String origin = String.valueOf(launcher.extra().get("content_origin"));
            double velocity = launcher.muzzleVelocity();
            double scale = launcher.damageScale();
            for (GunDef.FireMode mode : def.fireModes()) {
                GunState gs = base.withMode(mode);
                float rpm = CycleRate.nominal(def, gs);
                for (Posture posture : POSTURES) {
                    for (int ads = 0; ads <= 1; ads++) {
                        for (int moving = 0; moving <= 1; moving++) {
                            float cone = ServerFire.spread(def, gs, posture, ads, moving == 1, 0) * rd.coneMul();
                            float pitch = Recoil.pitchFactor(def.recoil(), ads, posture, Rest.NONE)
                                    * Stats.eval(gs, AttachmentDef.Stat.RECOIL_PITCH, 1);
                            float yaw = Recoil.yawFactor(def.recoil(), ads, posture, Rest.NONE)
                                    * Stats.eval(gs, AttachmentDef.Stat.RECOIL_YAW, 1);
                            sink.row(launcher.id(), def.id().toString(), c.round().toString(),
                                    c.attachment() == null ? "" : c.attachment().toString(), posture.name().toLowerCase(Locale.ROOT),
                                    ads, moving, mode.key(), pack, origin, velocity, rpm, cone, cone * 60.0,
                                    100.0 * Math.tan(Math.toRadians(cone)), rd.pellets(), rd.patternDeg(), scale, pitch, yaw,
                                    def.burst(), def.massKg(), def.barrelMm());
                        }
                    }
                }
            }
        }
    }
}
