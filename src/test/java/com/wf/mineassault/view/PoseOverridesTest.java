package com.wf.mineassault.view;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PoseOverridesTest {
    static final ResourceLocation A = Ids.parse("mwarchive:mac10");
    static final ResourceLocation B = Ids.parse("tcp:ak74");

    /** File schema = pack {@code pose}: written, read back equal. */
    @Test
    void roundTrip() {
        Map<ResourceLocation, PoseOverrides.Entry> in = new TreeMap<>();
        in.put(A, new PoseOverrides.Entry(new Vector3f(0.004F, -0.012F, 0.03F)));
        in.put(B, new PoseOverrides.Entry(new Vector3f(0, 0.01F, 0)));
        String text = PoseOverrides.json(in).toString();
        Map<ResourceLocation, PoseOverrides.Entry> out = new TreeMap<>();
        PoseOverrides.parse(JsonParser.parseString(text).getAsJsonObject(), out);
        assertEquals(in, out);
    }

    /** Out of bounds clamped; malformed entry skipped, others kept. */
    @Test
    void clampsAndSkips() {
        Map<ResourceLocation, PoseOverrides.Entry> out = new TreeMap<>();
        PoseOverrides.parse(JsonParser.parseString("{\"mwarchive:mac10\":{\"hip\":{\"offset\":[0.5,0,-0.2]}},"
                + "\"tcp:ak74\":{\"hip\":{\"offset\":\"x\"}}}").getAsJsonObject(), out);
        assertEquals(new Vector3f(GunDef.Pose.HIP_OFFSET_MAX, 0, -GunDef.Pose.HIP_OFFSET_MAX), out.get(A).offset());
        assertEquals(1, out.size());
    }
}
