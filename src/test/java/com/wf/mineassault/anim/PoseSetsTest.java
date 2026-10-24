package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PoseSetsTest {

    private static JsonObject file(ResourceLocation id) throws Exception {
        try (var in = PoseSetsTest.class.getResourceAsStream(
                "/assets/" + id.getNamespace() + "/player_animator/" + id.getPath() + ".json")) {
            assertNotNull(in, id.toString());
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void builtInSetsLoad() throws Exception {
        for (ResourceLocation id : PoseSets.IDS) {
            assertEquals(List.of(), PoseSets.problems(file(id)), id.toString());
        }
    }

    /** Prone fire tail: right arm authored at 226 deg spun through the body to PA's clamped -134. */
    @Test
    void endKeyATurnAwayIsAProblem() throws Exception {
        JsonObject f = file(PoseSets.RIFLE);
        JsonObject keys = f.getAsJsonObject("animations").getAsJsonObject("lie_aim_fire").getAsJsonObject("bones")
                .getAsJsonObject("right_arm").getAsJsonObject("rotation");
        String last = keys.keySet().stream().max(Comparator.comparingDouble(Double::parseDouble)).orElseThrow();
        keys.getAsJsonObject(last).getAsJsonArray("vector").set(0, new JsonPrimitive(226.5352));
        assertEquals(1, PoseSets.problems(f).size(), PoseSets.problems(f).toString());
    }
}
