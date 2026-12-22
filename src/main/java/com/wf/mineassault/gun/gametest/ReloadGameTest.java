package com.wf.mineassault.gun.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.ContentReload;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.wflib.packs.api.PackException;
import com.wf.wflib.packs.api.PackHost;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Content reload; own batches: swaps {@link MineAssault#content} under every other test. */
@PrefixGameTestTemplate(false)
public final class ReloadGameTest {
    private static final String BATCH = "content_reload";
    private static final String GUNS = "matest_guns";

    private ReloadGameTest() {
    }

    static PackHost host(Path view) {
        PackHost live = MineAssault.packs();
        return PackHost.detached(live.spec(), live.providers(), view);
    }

    /** Packs dir view: every entry linked, {@code matest_guns} copied (editable). */
    static Path view() {
        try {
            Path dir = Files.createTempDirectory("ma-reload");
            try (Stream<Path> s = Files.list(MineAssault.packs().packsDir())) {
                for (Path e : s.toList()) {
                    Path to = dir.resolve(e.getFileName().toString());
                    if (e.getFileName().toString().equals(GUNS)) {
                        copy(e.toRealPath(), to);
                    } else {
                        Files.createSymbolicLink(to, e.toRealPath());
                    }
                }
            }
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path f : s.toList()) {
                Path t = to.resolve(from.relativize(f).toString());
                if (Files.isDirectory(f)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(f, t);
                }
            }
        }
    }

    /** Links deleted, never followed. */
    static void delete(Path view) throws IOException {
        try (Stream<Path> s = Files.walk(view)) {
            for (Path f : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }

    static void edit(Path file, String from, String to) throws IOException {
        String text = Files.readString(file);
        if (!text.contains(from)) {
            throw new IllegalStateException(file + ": no " + from);
        }
        Files.writeString(file, text.replace(from, to));
    }

    static Path def(Path view, String file) {
        return view.resolve(GUNS).resolve("mineassault/matestg/guns").resolve(file);
    }

    static String sha(Content c, String pack) {
        return c.packs().stream().filter(p -> p.id().equals(pack)).map(ContentPack::sha256).findFirst().orElseThrow();
    }

    /** Edited def -> item's def, handshake hash; reload from the real dir restores both. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = BATCH)
    public static void reloadAppliesEditedDefs(GameTestHelper h) throws IOException {
        Content before = MineAssault.content();
        GunItem rifle = (GunItem) BuiltInRegistries.ITEM.get(PackGameTest.RIFLE);
        Path view = view();
        edit(def(view, "rifle.json"), "\"rpm\": 750", "\"rpm\": 600");
        try {
            ContentReload.apply(ContentReload.read(host(view)));
            h.assertTrue(rifle.def().rpm() == 600
                    && MineAssault.content().guns().get(PackGameTest.RIFLE) == rifle.def(), "rpm " + rifle.def().rpm());
            h.assertFalse(sha(before, "matest.guns").equals(sha(MineAssault.content(), "matest.guns")), "hash");
            h.assertTrue(sha(before, "matest.base").equals(sha(MineAssault.content(), "matest.base")), "base hash");
        } finally {
            ContentReload.apply(ContentReload.read());
            delete(view);
        }
        h.assertTrue(rifle.def().rpm() == 750, "restored rpm " + rifle.def().rpm());
        h.assertTrue(sha(before, "matest.guns").equals(sha(MineAssault.content(), "matest.guns")), "restored hash");
        h.succeed();
    }

    /** Registry-bound change => refused, content untouched. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = BATCH)
    public static void reloadRefusesRegistryChanges(GameTestHelper h) throws IOException {
        Content before = MineAssault.content();
        Path view = view();
        try {
            Files.delete(def(view, "shotgun.json"));
            ContentReload.read(host(view));
            h.fail("removed gun accepted");
        } catch (PackException e) {
            h.assertTrue(e.problems().getFirst().equals("restart required: guns: added [], removed [matestg:shotgun]")
                    && e.problems().size() == 2 && e.problems().get(1).startsWith("restart required: part items")
                    && e.problems().get(1).contains("matestg:part/shotgun/bolt_group"), e.problems().toString());
        } finally {
            delete(view);
        }
        view = view();
        try {
            edit(def(view, "rifle.json"), "\"semi\",\n    \"auto\"", "\"auto\",\n    \"semi\"");
            ContentReload.read(host(view));
            h.fail("default fire mode change accepted");
        } catch (PackException e) {
            h.assertTrue(e.problems().equals(List.of("restart required: default gun state (slot defaults, fire modes,"
                    + " disposable load) changed: [matestg:rifle]")), e.problems().toString());
        } finally {
            delete(view);
        }
        h.assertTrue(MineAssault.content() == before, "content swapped");
        h.succeed();
    }

    /** {@code /reload} path: datapack reload runs the content listener. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = BATCH + "_datapack", timeoutTicks = 2400)
    public static void datapackReloadReloadsContent(GameTestHelper h) {
        Content before = MineAssault.content();
        GunItem rifle = (GunItem) BuiltInRegistries.ITEM.get(PackGameTest.RIFLE);
        MinecraftServer server = h.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds());
        h.succeedWhen(() -> {
            h.assertTrue(MineAssault.content() != before, "content not reloaded");
            h.assertTrue(rifle.def() == MineAssault.content().guns().get(PackGameTest.RIFLE)
                    && rifle.def() != before.guns().get(PackGameTest.RIFLE), "item not rebound");
            h.assertTrue(before.packs().equals(MineAssault.content().packs()), "packs differ");
        });
    }
}
