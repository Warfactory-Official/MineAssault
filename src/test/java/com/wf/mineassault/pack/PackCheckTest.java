package com.wf.mineassault.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import com.wf.wflib.packs.api.PackException;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Real loader + validator over a packs directory: {@code -PcheckPacks=<dir>}; every problem ->
 * {@code build/pack-check.txt}, empty => clean. Fails when any problem remains.
 */
class PackCheckTest {
    private static final String DIR = System.getProperty("mineassault.checkPacks", "");

    @Test
    void checkPacks() throws IOException {
        assumeFalse(DIR.isEmpty(), "set -PcheckPacks=<packs dir>");
        Path out = Path.of(System.getProperty("mineassault.checkPacksOut"));
        List<String> problems = List.of();
        try {
            PackLoader.link(PackTestHost.load(List.of(), Path.of(DIR), PackLoaderTest.MODS));
        } catch (PackException e) {
            problems = e.problems();
        }
        Files.write(out, problems);
        if (!problems.isEmpty()) {
            throw new AssertionError(problems.size() + " problem(s), see " + out);
        }
    }
}
