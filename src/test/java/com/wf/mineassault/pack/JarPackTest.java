package com.wf.mineassault.pack;

import com.wf.wflib.packs.api.PackHosts;
import com.wf.wflib.packs.api.PackHost;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.client.ClientPacks;
import cpw.mods.jarhandling.JarContents;
import cpw.mods.jarhandling.SecureJar;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.IoSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Production path: mod jar through FML's union file system ({@code ModFile.findResource}), not zipfs. */
class JarPackTest {
    static final Path PACKS = PackLoaderTest.PACKS;
    static final List<String> DIRS = List.of("matest_base", "matest_guns");
    private static final String BENCH = System.getProperty("mineassault.bench.jar", "");

    @TempDir
    Path tmp;

    /** Gradle jar layout: directory entries included. */
    Path jar() throws IOException {
        Path jar = tmp.resolve("mineassault.jar");
        try (OutputStream os = Files.newOutputStream(jar); ZipOutputStream z = new ZipOutputStream(os)) {
            z.putNextEntry(new ZipEntry("META-INF/"));
            z.putNextEntry(new ZipEntry(MineAssault.packSpec().jarDir() + "/"));
            for (String p : DIRS) {
                Path dir = PACKS.resolve(p);
                try (Stream<Path> s = Files.walk(dir)) {
                    for (Path f : s.sorted().toList()) {
                        String rel = dir.relativize(f).toString().replace('\\', '/');
                        String name = MineAssault.packSpec().jarDir() + "/" + p + (rel.isEmpty() ? "" : "/" + rel);
                        if (Files.isDirectory(f)) {
                            z.putNextEntry(new ZipEntry(name + "/"));
                        } else {
                            z.putNextEntry(new ZipEntry(name));
                            z.write(Files.readAllBytes(f));
                        }
                        z.closeEntry();
                    }
                }
            }
        }
        return jar;
    }

    static List<PackHost.Provider> provider(Path jar) {
        return List.of(new PackHost.Provider("addon",
                SecureJar.from(JarContents.of(jar)).getPath(MineAssault.packSpec().jarDir())));
    }

    static PackResources open(ContentPack p) {
        return PackHosts.resources(p.pack()).openPrimary(PackHosts.info(MineAssault.packSpec(), p.pack()));
    }

    /** Every client resource of one namespace (listing per top-level dir of {@code assets/<ns>}): rl -> bytes. */
    static Map<ResourceLocation, byte[]> all(PackResources r, ContentPack p, String ns) throws IOException {
        Map<ResourceLocation, byte[]> out = new TreeMap<>();
        try (Stream<Path> s = Files.list(p.source().resolve("assets").resolve(ns))) {
            for (Path top : s.toList()) {
                String name = top.getFileName().toString().replace("/", "");
                if (Files.isDirectory(top)) {
                    r.listResources(PackType.CLIENT_RESOURCES, ns, name, (rl, io) -> out.put(rl, read(io)));
                } else {
                    ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(ns, name);
                    out.put(rl, read(r.getResource(PackType.CLIENT_RESOURCES, rl)));
                }
            }
        }
        return out;
    }

    static byte[] read(IoSupplier<InputStream> io) {
        try (InputStream in = io.get()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void loaderMatchesDir() throws IOException {
        Content j = PackLoader.link(PackTestHost.load(provider(jar()), tmp.resolve("absent"), PackLoaderTest.MODS));
        Content d = PackLoaderTest.load(PACKS);
        assertEquals(d.packs().stream().map(ContentPack::id).toList(), j.packs().stream().map(ContentPack::id).toList());
        assertEquals(d.packs().stream().map(ContentPack::sha256).toList(),
                j.packs().stream().map(ContentPack::sha256).toList());
        assertEquals(PackLoaderTest.rigless(d), PackLoaderTest.rigless(j));
        assertEquals(d.poseSets(), j.poseSets());
        assertTrue(j.packs().stream().allMatch(p -> p.origin() == com.wf.wflib.packs.api.Pack.Origin.JAR 
                && p.mod().equals("addon")));
    }

    /** ClientPacks: same supplier over the union path; namespaces, listing and bytes as the dir. */
    @Test
    void clientResourcesMatchDir() throws IOException {
        Content j = PackTestHost.load(provider(jar()), tmp.resolve("absent"), PackLoaderTest.MODS);
        Content d = PackLoaderTest.load(PACKS);
        for (int i = 0; i < j.packs().size(); i++) {
            ContentPack jp = j.packs().get(i), dp = d.packs().get(i);
            try (PackResources jr = open(jp); PackResources dr = open(dp)) {
                assertEquals(dr.getNamespaces(PackType.CLIENT_RESOURCES), jr.getNamespaces(PackType.CLIENT_RESOURCES),
                        jp.id());
                assertFalse(jr.getNamespaces(PackType.CLIENT_RESOURCES).isEmpty(), jp.id());
                for (String ns : dr.getNamespaces(PackType.CLIENT_RESOURCES)) {
                    Map<ResourceLocation, byte[]> jm = all(jr, jp, ns), dm = all(dr, dp, ns);
                    assertEquals(dm.keySet(), jm.keySet(), jp.id() + " " + ns);
                    assertFalse(jm.isEmpty(), jp.id() + " " + ns);
                    dm.forEach((rl, b) -> assertArrayEquals(b, jm.get(rl), rl.toString()));
                    ResourceLocation one = dm.keySet().iterator().next();
                    IoSupplier<InputStream> io = jr.getResource(PackType.CLIENT_RESOURCES, one);
                    assertNotNull(io, one.toString());
                    assertArrayEquals(dm.get(one), read(io), one.toString());
                }
            }
            Pack pack = Pack.readMetaAndCreate(PackHosts.info(MineAssault.packSpec(), jp.pack()), PackHosts.resources(jp.pack()),
                    PackType.CLIENT_RESOURCES, new PackSelectionConfig(true, Pack.Position.TOP, false));
            assertNotNull(pack, jp.id());
        }
    }

    /** -PbenchJar=<built jar>: loader + full client-resource read, union vs extracted dir. */
    @Test
    void benchRealJar() throws IOException {
        if (BENCH.isEmpty()) {
            return;
        }
        Path jar = Path.of(BENCH);
        Path extracted = tmp.resolve("x");
        Path root = provider(jar).getFirst().root();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path f : s.toList()) {
                Path t = extracted;
                for (Path part : root.relativize(f)) {
                    t = t.resolve(part.toString().replace("/", ""));
                }
                if (Files.isDirectory(f)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(f, t);
                }
            }
        }
        StringBuilder r = new StringBuilder("| source | load ms (min of 5) | client read ms (min of 3) | files | MB |\n"
                + "|---|---:|---:|---:|---:|\n");
        for (boolean union : new boolean[]{true, false}) {
            long load = Long.MAX_VALUE, readNs = Long.MAX_VALUE;
            int files = 0;
            long bytes = 0;
            Content c = null;
            for (int k = 0; k < 5; k++) {
                long t0 = System.nanoTime();
                c = PackTestHost.load(List.of(new PackHost.Provider("addon", union ? root : extracted)),
                        tmp.resolve("absent"), PackLoaderTest.MODS);
                load = Math.min(load, System.nanoTime() - t0);
            }
            for (int k = 0; k < 3; k++) {
                long t0 = System.nanoTime();
                int n = 0;
                long b = 0;
                for (ContentPack p : c.packs()) {
                    try (PackResources pr = open(p)) {
                        for (String ns : pr.getNamespaces(PackType.CLIENT_RESOURCES)) {
                            for (byte[] v : all(pr, p, ns).values()) {
                                n++;
                                b += v.length;
                            }
                        }
                    }
                }
                readNs = Math.min(readNs, System.nanoTime() - t0);
                files = n;
                bytes = b;
            }
            r.append(String.format("| %s | %.0f | %.0f | %d | %.1f |%n", union ? "jar (union fs)" : "extracted dir",
                    load / 1e6, readNs / 1e6, files, bytes / 1e6));
            assertTrue(files > 0);
        }
        Files.writeString(Path.of(System.getProperty("mineassault.bench.out")).resolveSibling("builtin-bench.md"),
                r.toString());
    }
}
