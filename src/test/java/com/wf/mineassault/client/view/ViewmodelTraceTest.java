package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.Content;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewmodelTraceTest {
    @TempDir
    Path temporary;

    @Test
    void sessionWritesHeaderMarkersAndShutdownSummaryAsJsonLines() throws Exception {
        Path trace = ViewmodelTrace.start(temporary, Content.EMPTY);
        try {
            assertTrue(ViewmodelTrace.mark("SPAS hip"));
            assertTrue(ViewmodelTrace.mark("SPAS ADS"));
        } finally {
            assertEquals(trace, ViewmodelTrace.stop("test_shutdown"));
        }

        List<String> lines = Files.readAllLines(trace);
        assertEquals("session_start", JsonParser.parseString(lines.getFirst()).getAsJsonObject()
                .get("event").getAsString());
        assertEquals("user_mark", JsonParser.parseString(lines.get(1)).getAsJsonObject()
                .get("event").getAsString());
        assertEquals("SPAS ADS", JsonParser.parseString(lines.get(2)).getAsJsonObject()
                .get("label").getAsString());
        var summary = JsonParser.parseString(lines.getLast()).getAsJsonObject();
        assertEquals("session_end", summary.get("event").getAsString());
        assertEquals("test_shutdown", summary.get("reason").getAsString());
    }
}
