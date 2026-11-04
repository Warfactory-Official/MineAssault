package com.wf.mineassault.labs;

import com.norwood.ahf.stance.Posture;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.wflib.labs.api.LabContents;
import com.wf.wflib.labs.api.LabLauncher;
import com.wf.wflib.round.api.KineticPresets;

import java.util.LinkedHashMap;
import java.util.Map;

/** A gun in its default fit (or with one attachment) firing one round: values from the real fire path, computed on first read. */
final class GunLauncher implements LabLauncher {

    private final GunConfigs.Config config;
    private volatile GunState state;
    private volatile Round round;

    GunLauncher(GunConfigs.Config config) {
        this.config = config;
    }

    GunConfigs.Config config() {
        return config;
    }

    GunState state() {
        GunState s = state;
        if (s == null) {
            s = state = GunConfigs.state(config);
        }
        return s;
    }

    Round round() {
        Round r = round;
        if (r == null) {
            r = round = GunConfigs.round(config);
        }
        return r;
    }

    @Override
    public String id() {
        return config.launcherId();
    }

    @Override
    public String roundId() {
        return config.round().toString();
    }

    @Override
    public double muzzleVelocity() {
        Round rd = round();
        var preset = KineticPresets.get(config.round());
        return (rd.motor() != null ? preset.muzzleSpeed()
                : BarrelVelocity.muzzleSpeed(preset, rd, config.gun(), state())) * 20.0;
    }

    @Override
    public double dispersionMoa() {
        return ServerFire.spread(config.gun(), state(), Posture.STAND, 1f, false, 0) * round().coneMul() * 60.0;
    }

    @Override
    public double damageScale() {
        Round rd = round();
        return rd.motor() != null ? 1.0
                : rd.damagePerKJ() > 0 ? Stats.eval(state(), AttachmentDef.Stat.DAMAGE, config.gun().damageFactor()) : 0.0;
    }

    @Override
    public Map<String, Object> extra() {
        ContentPack pack = GunConfigs.packOf(config.gun().id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("gun", config.gun().id().toString());
        out.put("attachment", config.attachment() == null ? "" : config.attachment().toString());
        out.put("pack", pack == null ? "" : pack.id());
        out.put("content_origin", GunConfigs.dev(pack)
                ? LabContents.DEV_ORIGIN : LabContents.SHIPPED);
        out.put("rpm", CycleRate.nominal(config.gun(), state()));
        out.put("pellets", round().pellets());
        out.put("pattern_deg", round().patternDeg());
        return out;
    }
}
