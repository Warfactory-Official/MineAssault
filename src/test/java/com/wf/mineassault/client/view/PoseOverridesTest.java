package com.wf.mineassault.client.view;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PoseOverridesTest {
    static final ResourceLocation A = ResourceLocation.parse("mwarchive:mac10");
    static final ResourceLocation B = ResourceLocation.parse("tcp:ak74");

    /** File schema = pack {@code pose}: written, read back equal; absent fields stay absent. */
    @Test
    void roundTrip() {
        Map<ResourceLocation, PoseOverrides.Entry> in = new TreeMap<>();
        in.put(A, new PoseOverrides.Entry(new Vector3f(0.004F, -0.012F, 0.03F), 0.085F));
        in.put(B, new PoseOverrides.Entry(null, 0.07F));
        String text = PoseOverrides.json(in).toString();
        Map<ResourceLocation, PoseOverrides.Entry> out = new TreeMap<>();
        PoseOverrides.parse(JsonParser.parseString(text).getAsJsonObject(), out);
        assertEquals(in, out);
        assertNull(out.get(B).offset());
    }

    /** Out of bounds clamped; malformed entry skipped, others kept. */
    @Test
    void clampsAndSkips() {
        Map<ResourceLocation, PoseOverrides.Entry> out = new TreeMap<>();
        PoseOverrides.parse(JsonParser.parseString("{\"mwarchive:mac10\":{\"hip\":{\"offset\":[0.5,0,-0.2]},"
                + "\"ads\":{\"eyeRelief\":2}},\"tcp:ak74\":{\"hip\":{\"offset\":\"x\"}}}").getAsJsonObject(), out);
        assertEquals(new Vector3f(GunDef.Pose.HIP_OFFSET_MAX, 0, -GunDef.Pose.HIP_OFFSET_MAX), out.get(A).offset());
        assertEquals(GunDef.Pose.RELIEF_MAX, out.get(A).eyeRelief());
        assertEquals(1, out.size());
    }
}
