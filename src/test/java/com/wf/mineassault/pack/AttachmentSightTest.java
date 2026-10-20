package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.AttachmentDef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AttachmentSightTest {
    private static AttachmentDef.Sight sight(boolean pip) {
        return new AttachmentDef.Sight(List.of(4.5F, 10F), pip, null, null, List.of(100F), null,
                AttachmentDef.Sight.RETICLE_SIZE_MOA, AttachmentDef.Sight.WHITE, 0, 0, "main", 0);
    }

    @Test
    void pipSightKeepsTheGunZoomForTheWorld() {
        assertEquals(1.5F, sight(true).worldZoom(1.5F), "PiP: magnification in the picture");
        assertEquals(4.5F, sight(false).worldZoom(1.5F));
    }
}
