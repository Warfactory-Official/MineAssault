package com.wf.mineassault.anim;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PoseSetsTest {

    private static byte[] file(ResourceLocation id) throws Exception {
        try (var in = PoseSetsTest.class.getResourceAsStream(
                "/assets/" + id.getNamespace() + "/animations/" + id.getPath() + ".glb")) {
            assertNotNull(in, id.toString());
            return in.readAllBytes();
        }
    }

    @Test
    void builtInSetsLoad() throws Exception {
        for (ResourceLocation id : PoseSets.IDS) {
            assertEquals(List.of(), PoseSets.problems(file(id)), id.toString());
        }
    }

    @Test
    void anUnreadableFileIsAProblem() {
        assertEquals(List.of("invalid clip: not a glTF 2 binary"), PoseSets.problems("not a glb".getBytes()));
    }
}
