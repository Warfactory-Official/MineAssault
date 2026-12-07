package com.wf.mineassault.gun;

import com.wf.mineassault.gun.GunActions.Kind;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static com.wf.mineassault.gun.ActionAdmissionTest.plan;
import static com.wf.mineassault.gun.GunLogicTest.internal;
import static org.junit.jupiter.api.Assertions.*;

/** Cylinder feed: unload of empties alone; spent cases gone from the state at the eject stroke. */
public class CylinderTest {
    @TempDir
    Path dir;

    /** Test shotgun with a 4-chamber cylinder, {@code ejectDelay} 0.4 s. */
    public static GunDef revolver(Path dir) throws IOException {
        return cylinderGun(dir, 0.4F);
    }

    private static GunDef cylinderGun(Path dir, float ejectDelay) throws IOException {
        Path from = Path.of(System.getProperty("mineassault.testPacks"));
        try (Stream<Path> files = Files.walk(from)) {
            for (Path p : files.toList()) {
                Path to = dir.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(to);
                else Files.copy(p, to);
            }
        }
        Path gun = dir.resolve("matest_guns/mineassault/matestg/guns/shotgun.json");
        Files.writeString(gun, Files.readString(gun).replace("\"capacity\": 4,", "\"capacity\": 4, \"cylinder\": true,")
                .replace("\"rpm\": 60,", "\"rpm\": 60, \"ejectDelay\": " + ejectDelay + ","));
        GunDef def = PackLoader.link(PackTestHost.load(List.of(), dir, ns -> false)).guns()
                .get(ResourceLocation.parse("matestg:shotgun"));
        assertTrue(GunLogic.cylinder(def), "fixture");
        return def;
    }

    @Test
    void emptiesAloneCanBeUnloaded() throws IOException {
        GunDef d = revolver(dir);
        GunState empty = internal(d, com.wf.wflib.magazine.api.MagContents.EMPTY);
        ActionAdmissionTest.Fake f = new ActionAdmissionTest.Fake();
        assertNull(plan(Kind.UNLOAD, d, empty, null, f, -1));
        assertNotNull(plan(Kind.UNLOAD, d, empty.withSpent(3), null, f, -1));
    }

    @Test
    void unloadAndLoadCommitAtTheEjectStroke() throws IOException {
        GunDef d = revolver(dir);
        ActionClock c = ActionClock.unload(d, 30);
        assertEquals(8, ActionClockTest.ticksUntil(c, c::claimDueCommit));
        assertFalse(c.claimDueCommit(), "once");
        ActionClock load = ActionClock.load(d, false);
        assertEquals(4, load.left(), "loadStart 0.2 s");
        assertFalse(load.claimDueCommit(), "stroke past loadStart: left to the loop");
        ActionClock rifle = ActionClock.unload(GunLogicTest.gun("matestg:rifle"), 30);
        for (int t = 0; t < 30; t++) {
            rifle.countdown();
            assertFalse(rifle.claimDueCommit(), "no cylinder, no mid commit");
        }
    }

    /** An M320 has no {@code ejectDelay}: others still need the case in the synced stack as they play the load. */
    @Test
    void noEjectDelayStillCommitsAfterOthersSawTheCases() throws IOException {
        ActionClock c = ActionClock.unload(cylinderGun(dir, 0), 30);
        assertEquals(ActionClock.MIN_EJECT_TICKS, ActionClockTest.ticksUntil(c, c::claimDueCommit));
    }
}
