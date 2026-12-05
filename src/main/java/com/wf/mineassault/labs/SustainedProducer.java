package com.wf.mineassault.labs;

import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunState;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.labs.api.LabContext;
import com.wf.wflib.labs.api.LabProducer;
import com.wf.wflib.labs.api.LabSink;
import com.wf.wflib.labs.api.LabTable;

import java.util.HashSet;
import java.util.Set;

/** Barrel heat, spread growth, jam chance and heat-shaped rate over continuous fire at the gun's fastest mode. */
public final class SustainedProducer implements LabProducer {

    static final LabTable TABLE = LabTable.of("mineassault:sustained")
            .dimStr("gun").dimNum("shots", "")
            .measure("seconds", "s").measure("temp_c", "C").measure("extra_spread_deg", "deg")
            .measure("jam_chance", "").measure("cycle_rpm", "rpm").measure("wear", "")
            .build();

    private static final int[] MARKS = {1, 5, 10, 20, 30, 45, 60, 90, 120, 200, 300, 500, 800, 1200};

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
        Set<String> seen = new HashSet<>();
        for (GunConfigs.Config c : GunConfigs.all()) {
            if (c.attachment() != null || !seen.add(c.gun().id().toString())) {
                continue;
            }
            var def = c.gun();
            GunState gs = GunConfigs.state(c);
            BarrelState barrel = BarrelState.NEW;
            double tick = 0;
            int mark = 0;
            for (int shot = 1; shot <= MARKS[MARKS.length - 1]; shot++) {
                long now = Math.round(tick);
                barrel = barrel.at(def.barrel(), now).fired(def.barrel(), now);
                GunState after = gs.withBarrel(barrel);
                if (shot == MARKS[mark]) {
                    mark++;
                    sink.row(def.id().toString(), shot, tick / 20.0, barrel.temp(), barrel.spread(def.barrel()),
                            barrel.jamChance(def.barrel()), CycleRate.nominal(def, after), barrel.wear());
                }
                tick += CycleRate.interval(def, after, 0);
            }
        }
    }
}
