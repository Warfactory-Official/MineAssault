package com.wf.mineassault.labs;

import com.wf.ahf.stance.Posture;
import com.wf.mineassault.fire.ShotRules;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.Round;
import com.wf.wflib.labs.api.LabContents;
import com.wf.wflib.labs.api.LabLauncher;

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
        return ShotRules.launch(config.gun(), state(), round()).speed() * 20.0;
    }

    @Override
    public double dispersionMoa() {
        return ShotRules.cone(config.gun(), state(), round(), Posture.STAND, 1f, false, 0, 0, Durability.on()) * 60.0;
    }

    @Override
    public double damageScale() {
        return round().motor() != null ? 1.0 : ShotRules.launch(config.gun(), state(), round()).damage();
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
        out.put("pattern_deg", ShotRules.launch(config.gun(), state(), round()).pattern());
        return out;
    }
}
