package com.wf.mineassault.harness;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HarnessStageTest {
    @Test
    void stagingCannotAddressNormalSavesOrEscapeTheSaveDirectory() {
        for (String name : new String[]{"Survival", "../wf_showcase_test", "wf_showcase_../../Survival", "wf_showcase_a/b", ""}) {
            assertThrows(IllegalArgumentException.class, () -> HarnessStage.checkWorldName(name));
        }
    }

    @Test
    void aNamedFilmingSaveIsAccepted() {
        assertDoesNotThrow(() -> HarnessStage.checkWorldName("wf_showcase_cast02"));
    }
}
