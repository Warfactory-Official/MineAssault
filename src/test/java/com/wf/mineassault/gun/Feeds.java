package com.wf.mineassault.gun;

import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import com.wf.wflib.platform.ids.Ids;

/** Variant ids; the math only compares them. */
final class Feeds {
    static final ResourceLocation BALL = Ids.parse("wflib:5.56x45/ball");
    static final ResourceLocation AP = Ids.parse("wflib:5.56x45/ap");

    private Feeds() {
    }

    static MagContents mag(int links, Object... kindCount) {
        List<Run> runs = new ArrayList<>();
        for (int i = 0; i < kindCount.length; i += 2) {
            runs.add(new Run((ResourceLocation) kindCount[i], (Integer) kindCount[i + 1]));
        }
        return MagContents.of(runs, links);
    }
}
