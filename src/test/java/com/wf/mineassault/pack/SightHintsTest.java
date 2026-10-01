package com.wf.mineassault.pack;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.AttachmentDef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SightHintsTest {
    private static final AttachmentDef.Sight FALLBACK = new AttachmentDef.Sight(List.of(4F), false, null, null,
            null, null, 0, List.of(100F), null, 60, 0xFFFFFF);
    private static final String MODEL = """
            {"nodes":[
              {"name":"mount_base"},
              {"name":"main_eye","extras":{"mineassaultSight":{
                "id":"main","role":"primary","zoom":[6.5,1.35],"pip":true,"lensNode":"main_lens"}}},
              {"name":"main_lens","mesh":0},
              {"name":"side_eye","translation":[0.1,-0.05,0],
               "rotation":[0,0,-0.38268343,0.92387953],"extras":{"mineassaultSight":{
                "id":"side","role":"alternate","zoom":[1],"pip":false,"lensNode":"side_lens",
                "misalignment":[0.1,-0.05]}}},
              {"name":"side_lens","mesh":1},
              {"name":"socket_division_illuminated","mesh":2}]}
            """;

    @Test
    void vuduLikeChannelsReadFromNodeExtras() {
        var model = JsonParser.parseString(MODEL).getAsJsonObject();
        ModelAnchors frames = ModelAnchors.readForPack(model);
        SightHints.Result hints = SightHints.read(model, frames, FALLBACK);
        assertEquals("main_eye", hints.primary().aimNode());
        assertEquals("main_lens", hints.primary().lensNode());
        assertEquals(true, hints.primary().pip());
        assertEquals(List.of(6.5F, 1.35F), hints.primary().zoom());
        assertEquals("side_eye", hints.alternates().getFirst().aimNode());
        assertEquals(false, hints.alternates().getFirst().pip());
        assertEquals(0.1F, hints.alternates().getFirst().misalignmentYaw());
        assertEquals(-0.05F, hints.alternates().getFirst().misalignmentPitch());
        assertEquals(-45, Math.toDegrees(Math.atan2(frames.require("side_eye").m01(),
                frames.require("side_eye").m00())), 0.001);
    }

    @Test
    void rejectsDuplicatePrimary() {
        String broken = MODEL.replace("\"role\":\"alternate\"", "\"role\":\"primary\"");
        assertThrows(IllegalArgumentException.class,
                () -> SightHints.read(JsonParser.parseString(broken).getAsJsonObject(),
                        ModelAnchors.readForPack(JsonParser.parseString(broken).getAsJsonObject()), FALLBACK));
    }

    @Test
    void rejectsExcessiveMisalignment() {
        String broken = MODEL.replace("[0.1,-0.05]", "[0.3,0]");
        var model = JsonParser.parseString(broken).getAsJsonObject();
        assertThrows(IllegalArgumentException.class,
                () -> SightHints.read(model, ModelAnchors.readForPack(model), FALLBACK));
    }
}
