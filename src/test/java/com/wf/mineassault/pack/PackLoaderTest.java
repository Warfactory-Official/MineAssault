package com.wf.mineassault.pack;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.wflib.ammo.AmmoVariant;
import com.wf.wflib.ammo.Calibre;
import com.wf.wflib.ammo.CalibreKind;
import com.wf.wflib.ammo.Casing;
import com.wf.wflib.round.effect.ImpactTrigger;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackLoaderTest {
    static final Path PACKS = Path.of(System.getProperty("mineassault.testPacks"));
    static final String BASE = "matest_base/";
    static final String GUNS = "matest_guns/";
    static final String R556 = BASE + "mineassault/matest/rounds/r556.json";
    static final String STANAG = BASE + "mineassault/matest/magazines/stanag.json";
    static final String RIFLE = GUNS + "mineassault/matestg/guns/rifle.json";
    static final String PISTOL = GUNS + "mineassault/matestg/guns/pistol.json";
    static final String LAUNCHER = GUNS + "mineassault/matestg/guns/launcher.json";
    static final String TAG = BASE + "mineassault/matest/tags/stanag_like.json";
    static final String RED_DOT = BASE + "mineassault/matest/attachments/red_dot.json";
    static final String OPTIC = BASE + "mineassault/matest/attachments/optic.json";
    static final String MAGNIFIER = BASE + "mineassault/matest/attachments/magnifier.json";
    static final String CARBINE = GUNS + "mineassault/matestg/guns/carbine.json";
    static final String SPREAD = GUNS + "assets/matestg/player_animator/spread.json";
    static final String FX_IGNITE = BASE + "mineassault/matest/rounds/fx_ignite.json";
    static final String FX_DAMAGE = BASE + "mineassault/matest/rounds/fx_damage.json";
    static final String FX_EXPLODE = BASE + "mineassault/matest/rounds/fx_explode.json";
    static final String DUAL = GUNS + "mineassault/matestg/guns/dual.json";
    static final String STINGER = GUNS + "mineassault/matestg/guns/stinger_placeholder.json";
    static final String DISPOSABLE = GUNS + "mineassault/matestg/guns/disposable.json";
    static final String MCMETA = "{\"pack\":{\"pack_format\":34,\"description\":\"d\"},\"mineassault\":{\"id\":\"%s\"%s}}";

    static {
        if (!com.wf.wflib.round.effect.ImpactEffects.exists(com.wf.mineassault.round.PotionEffect.ID)) {
            com.wf.mineassault.round.PotionEffect.register();
        }
    }

    @TempDir
    Path tmp;

    static final Predicate<String> MODS = Set.of("minecraft", "neoforge", "mineassault", "wflib")::contains;

    static Content load(Path dir) {
        return PackLoader.link(PackLoader.load(null, dir, MODS));
    }

    static ResourceLocation rl(String s) {
        return ResourceLocation.parse(s);
    }

    @Test
    void stagedAnchoredPackSmoke() {
        Path staged = PACKS.getParent().getParent().getParent().resolve("run/client/mineassault/packs");
        Assumptions.assumeTrue(Files.isDirectory(staged));
        Content content = PackLoader.load(null, staged, MODS);
        assertTrue(content.packs().stream().anyMatch(p -> p.id().equals("tz_tacz.tacz_default_gun")));
        AttachmentDef vudu = content.attachments().get(rl("tz_tacz:attachment/scope_vudu"));
        assertEquals(1, vudu.alternateSights().size());
        assertTrue(vudu.alternateSights().getFirst().pip());
        assertEquals(rl("tz_tacz:textures/reticle/sight_deltapoint_pistol.png"),
                vudu.alternateSights().getFirst().reticle());
    }

    @Test
    void loadsTestPacks() {
        Content c = load(PACKS);
        assertEquals(List.of("matest.base", "matest.guns"), c.packs().stream().map(ContentPack::id).toList());
        assertEquals(List.of("matest.base"), c.packs().get(1).requires());
        assertEquals(12, c.rounds().size());
        assertEquals(11, c.rounds().values().stream().filter(RoundDef::adds).count());
        assertEquals(Set.of(rl("matest:12g"), rl("matest:40mm"), rl("matest:fx"), rl("matest:rocket84"),
                        rl("matest:stinger70")),
                c.calibres().keySet());
        assertEquals(5, c.magazines().size());
        assertEquals(13, c.guns().size());
        assertEquals(7, c.attachments().size());
        assertTrue(c.packs().get(0).sha256().matches("[0-9a-f]{64}"));
        assertEquals(Set.of(rl("matestg:spread")), c.poseSets().keySet());
        assertEquals(rl("matestg:spread"), c.guns().get(rl("matestg:carbine")).poseSet());
        assertEquals(rl("mineassault:minigun"), c.guns().get(rl("matestg:lmg")).poseSet());
        assertEquals(rl("mineassault:rifle_default"), c.guns().get(rl("matestg:rifle")).poseSet());

        RoundDef rd = c.rounds().get(rl("matest:r556"));
        AmmoVariant r = rd.variant();
        assertEquals(rl("matest:r556"), r.id());
        assertEquals(rl("wflib:5.56x45"), r.calibre(), "pack variant of a WFLib calibre");
        assertEquals("r556", r.name());
        assertEquals(0xff8000, r.tracer());
        assertEquals(0f, r.drag());
        assertEquals(9.8f, r.gravity());
        assertEquals(1, r.pellets());
        assertNull(r.explosive());
        assertEquals(-1, c.rounds().get(rl("matest:r556_ap")).variant().tracer());
        assertEquals(new AmmoVariant.Pierce(2, 0.3f), c.rounds().get(rl("matest:r556_ap")).variant().pierce());
        assertEquals(new AmmoVariant.Motor(200, 0.5f), c.rounds().get(rl("matest:rocket")).variant().motor());
        assertEquals(List.of(), r.effects());
        assertEquals(List.of(new AmmoVariant.Effect(rl("wflib:ignite"), ImpactTrigger.HIT, 1f,
                obj("{\"seconds\":3}"))), c.rounds().get(rl("matest:fx_ignite")).variant().effects());
        assertEquals(List.of(new AmmoVariant.Effect(rl("wflib:explode"), ImpactTrigger.BLOCK, 1f,
                obj("{\"warhead\":\"wflib:standard\",\"size\":3}"))),
                c.rounds().get(rl("matest:fx_explode")).variant().effects());
        Calibre g12 = c.calibres().get(rl("matest:12g"));
        assertEquals(CalibreKind.SHOTSHELL, g12.kind());
        assertEquals(Casing.SHOTSHELL, g12.casing(), "absent casing => kind default");
        assertEquals(22.8f, g12.rimMm());
        assertEquals(g12.caseMm(), g12.neckMm(), "absent neck => case");
        assertEquals(Casing.NONE, c.calibres().get(rl("matest:40mm")).casing());

        MagazineDef stanag = c.magazines().get(rl("matest:stanag"));
        assertEquals(MagazineDef.Feed.BOX, stanag.feed());
        assertEquals(4, stanag.hudShape().size());
        assertEquals(3, c.magazines().get(rl("matest:belt100")).maxLinks());

        GunDef rifle = c.guns().get(rl("matestg:rifle"));
        assertEquals(List.of(rl("matest:stanag")), rifle.magazines());
        assertEquals(rl("matest:stanag_like"), ((GunDef.Feed.Magazine) rifle.feed()).accepts().tag());
        assertEquals(GunDef.Action.CLOSED, rifle.action());
        assertEquals(1.1f, rifle.damageFactor());
        assertEquals(1f, rifle.velocityFactor());
        assertEquals(Transform.IDENTITY, rifle.viewmodel().aim());
        assertEquals(rl("matest:red_dot"), rifle.slots().get(Slot.SIGHT).defaultAttachment());
        assertEquals("gunModel", rifle.slots().get(Slot.SIGHT).node());
        assertEquals(2, rifle.animations().get(GunAction.RELOAD_TACTICAL).size());
        assertEquals(1.2f, rifle.animations().get(GunAction.RELOAD_TACTICAL).get(1).speed());
        assertEquals(64f, rifle.sounds().get("fire").range());
        assertEquals(16f, rifle.sounds().get("reloadTactical.1").range());
        assertFalse(rifle.coopReload());
        assertTrue(c.guns().get(rl("matestg:lmg")).coopReload(), "belt => coop");
        assertTrue(c.guns().get(rl("matestg:launcher")).coopReload(), "all accepted rounds explosive => coop");
        assertEquals(List.of(), c.guns().get(rl("matestg:launcher")).magazines());
        assertFalse(c.guns().get(rl("matestg:pistol")).coopReload());
        assertEquals(2, c.guns().get(rl("matestg:pistol")).burst());
        assertEquals(rl("mineassault:rifle_default"), rifle.poseSet(), "absent thirdPerson => rifle set");
        assertEquals(GunDef.Flash.RIFLE, rifle.flash(), "absent flash => rifle");
        assertEquals(GunDef.Flash.PISTOL, c.guns().get(rl("matestg:pistol")).flash());
        assertNull(rifle.crosshair(), "absent crosshair => derived");
        assertEquals(GunDef.Crosshair.CIRCLE, c.guns().get(rl("matestg:carbine")).crosshair());
        assertEquals(0.5f, rifle.sounds().get("casing").delay());
        assertEquals(Set.of("impact", "impact.stone", "crack", "flyby"), rd.sounds().keySet());
        RoundDef ref = c.rounds().get(rl("matest:ref_ball"));
        assertFalse(ref.adds());
        assertEquals(rl("wflib:5.56x45/ball"), ref.ref());
        assertEquals(7f, c.roundSounds().get(rl("wflib:5.56x45/ball")).get("impact").range(), "reference sounds");
        assertEquals(rd.sounds(), c.roundSounds().get(rl("matest:r556")));
        assertEquals(24f, rd.sounds().get("crack").range());
        assertEquals(rl("mineassault:minigun"), c.guns().get(rl("matestg:lmg")).poseSet());

        assertEquals(2, c.magazines().get(rl("matest:dual")).coupled());
        assertEquals(1, stanag.coupled());
        GunDef dual = c.guns().get(rl("matestg:dual"));
        assertEquals(new GunDef.Camera("gunModel", 0.5F), dual.parts().camera());
        assertEquals(java.util.Map.of("mount", 0), dual.parts().roundNodes());
        assertEquals(java.util.Map.of("mount", 3), dual.parts().shellNodes());
        assertEquals(List.of("mount"), dual.parts().magazineRender().get(rl("matest:dual")).hide());
        assertEquals(new GunDef.Effects(0.05F, true, 2), dual.effects());
        assertEquals(2, dual.animations().get(GunAction.RELOAD_QUICK).size());
        assertTrue(dual.animations().containsKey(GunAction.TAKEDOWN));
        assertEquals(GunDef.Parts.NONE, rifle.parts());
        assertEquals(GunDef.Effects.NONE, rifle.effects());
    }

    @Test
    void partialAnchorsLeaveLegacyGunsUsable() {
        Path dir = copy();
        edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                .addProperty("anchors", true)).accept(dir);
        Content content = PackLoader.load(null, dir, MODS);
        assertNull(content.guns().get(rl("matestg:rifle")).anchors());
    }

    /** Roles are explicit metadata; a model's original node names never serve as aliases. */
    @Test
    void semanticRigLoadsAndChecksFeedThenSpentCases() {
        Path dir = copy();
        edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                .addProperty("anchors", true)).accept(dir);
        // The shared test model is for this loader case only; the shotgun's per-round mechanism is covered separately.
        edit(GUNS + "mineassault/matestg/guns/shotgun.json", o -> o.getAsJsonObject("feed")
                .getAsJsonObject("internal").addProperty("perRound", false)).accept(dir);
        String model = GUNS + "assets/matestg/models/rifle.gltf";
        edit(model, o -> semanticRifle(o, false, false)).accept(dir);
        edit(GUNS + "mineassault/matestg/guns/rifle.json", o ->
                o.getAsJsonObject("ads").remove("aimNode")).accept(dir);
        // This test isolates bore/feed/eject capabilities; fixed-slot interfaces are covered separately.
        edit(GUNS + "mineassault/matestg/guns/rifle.json", gunJson -> gunJson.remove("slots")).accept(dir);
        PackException missingMount = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(missingMount.getMessage().contains("mag_socket required because feed.type = detachable magazine"),
                missingMount.getMessage());

        edit(model, o -> {
            JsonArray nodes = o.getAsJsonArray("nodes");
            roleNode(nodes, "feedPort", RigRole.MAG_SOCKET, 0, -0.5F, 4);
        }).accept(dir);
        Content unlinked = PackLoader.load(null, dir, MODS);
        assertEquals("feedPort", unlinked.semanticRigs().get(rl("matestg:rifle"))
                .require(RigRole.MAG_SOCKET).gltfNodeName());
        PackException missingEject = assertThrows(PackException.class, () -> PackLoader.link(unlinked));
        assertTrue(missingEject.getMessage().contains("eject required because accepted ammunition produces a spent case"),
                missingEject.getMessage());

        edit(model, o -> role(o.getAsJsonArray("nodes").get(4).getAsJsonObject(), RigRole.EJECT)).accept(dir);
        Content linked = load(dir);
        assertTrue(linked.semanticRigs().get(rl("matestg:rifle")).has(RigRole.EJECT));
    }

    @Test
    void declaredMechanicalOperationsRequireSemanticFrames() {
        Path dir = copy();
        edit(GUNS + "mineassault/matestg/guns/rifle.json", gun -> {
            JsonArray operations = new JsonArray();
            operations.add("pump");
            gun.add("operations", operations);
        }).accept(dir);
        PackException error = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(error.getMessage().contains("operations: declared mechanical operations require a role-annotated model"),
                error.getMessage());
    }

    @Test
    void motionAssetBytesJoinPackHandshakeHashWithoutAnchorOptIn() throws IOException {
        Path pack = tmp.resolve("packs/motion_pack");
        String motionModel = "assets/testmotion/models/ak_inspect.gltf";
        String motionDef = "mineassault/testmotion/motions/ak_inspect.json";
        Files.createDirectories(pack.resolve(Path.of(motionModel).getParent()));
        Files.createDirectories(pack.resolve(Path.of(motionDef).getParent()));
        Files.writeString(pack.resolve("pack.mcmeta"), MCMETA.formatted("motion", ""));
        Files.writeString(pack.resolve(motionModel), """
                {"asset":{"version":"2.0"},
                 "extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v1"}},"nodes":[
                  {"name":"weapon","extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"left","extras":{"mineassaultMotionChannel":"hand_left"}},
                  {"name":"right","extras":{"mineassaultMotionChannel":"hand_right"}}],
                 "accessors":[{"max":[1]}],
                 "animations":[{"name":"inspect","channels":[],"samplers":[{"input":0}]}]}
                """);
        Files.writeString(pack.resolve(motionDef), """
                {"family":"testmotion:ak","action":"inspect","model":"testmotion:models/ak_inspect.gltf",
                 "clip":"inspect","start":0,"end":1,"speed":1}
                """);

        String before = PackLoader.load(null, pack.getParent(), MODS).packs().getFirst().sha256();
        Files.writeString(pack.resolve(motionModel), Files.readString(pack.resolve(motionModel))
                .replace("\"canonicalFrame\":\"mineassault-v1\"",
                        "\"canonicalFrame\":\"mineassault-v1\",\"provenance\":\"updated\""));
        String after = PackLoader.load(null, pack.getParent(), MODS).packs().getFirst().sha256();
        assertNotEquals(before, after, "motion frames are pack-handshake content even without anchors opt-in");
    }

    @Test
    void completeSemanticSightRejectsLegacyAimNode() {
        Path dir = copy();
        edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                .addProperty("anchors", true)).accept(dir);
        edit(GUNS + "assets/matestg/models/rifle.gltf", o -> semanticRifle(o, true, false)).accept(dir);
        PackException error = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(error.getMessage().contains("ads.aimNode: derive sight geometry from semantic frames"),
                error.getMessage());
    }

    @Test
    void semanticRoleMetadataNeedsHashedAnchorOptIn() {
        Path dir = copy();
        edit(GUNS + "assets/matestg/models/rifle.gltf", o ->
                role(o.getAsJsonArray("nodes").get(0).getAsJsonObject(), RigRole.ROOT)).accept(dir);
        PackException e = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(e.getMessage().contains("mineassaultRole metadata but pack lacks anchors opt-in"), e.getMessage());
    }

    @Test
    void canonicalMagazinePairUsesMountFramesWithoutManualOffsets() {
        Path dir = copy();
        for (String meta : List.of(BASE + "pack.mcmeta", GUNS + "pack.mcmeta")) {
            edit(meta, o -> o.getAsJsonObject("mineassault").addProperty("anchors", true)).accept(dir);
        }
        edit(GUNS + "assets/matestg/models/magtest.gltf", o -> {
            JsonArray nodes = o.getAsJsonArray("nodes");
            role(nodes.get(0).getAsJsonObject(), RigRole.ROOT);
            role(nodes.get(3).getAsJsonObject(), RigRole.MUZZLE);
            role(nodes.get(4).getAsJsonObject(), RigRole.EJECT);
            roleNode(nodes, "barrelOrigin", RigRole.BREECH, 0, 0, 0);
            JsonObject breech = nodes.get(nodes.size() - 1).getAsJsonObject();
            breech.add("rotation", JsonParser.parseString("[0,-0.70710678,0,0.70710678]"));
            roleNode(nodes, "primaryHand", RigRole.GRIP_RIGHT, 0, -0.1F, 0);
            roleNode(nodes, "magazineWell", RigRole.MAG_SOCKET, 0.1F, -0.12F, 0);
        }).accept(dir);
        for (String name : List.of("mag_box", "mag_drum")) {
            edit(BASE + "assets/matest/models/" + name + ".gltf", o -> {
                JsonArray nodes = o.getAsJsonArray("nodes");
                role(nodes.get(0).getAsJsonObject(), RigRole.ROOT);
                roleNode(nodes, "magazineLip", RigRole.MOUNT, 0, 0.1F, 0);
            }).accept(dir);
        }
        PackException manual = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(manual.getMessage().contains("semantic MAG_SOCKET/MOUNT seating replaces manual offsets"),
                manual.getMessage());
        edit(GUNS + "mineassault/matestg/guns/magtest.json", o -> o.remove("magazineRender")).accept(dir);
        Content content = load(dir);
        var gun = content.semanticRigs().get(rl("matestg:magtest"));
        assertTrue(SemanticMount.canSeat(gun, content.semanticRigs().get(rl("matest:mag_box"))));
        assertTrue(SemanticMount.canSeat(gun, content.semanticRigs().get(rl("matest:mag_drum"))));
        assertEquals("magazineWell", gun.require(RigRole.MAG_SOCKET).gltfNodeName());
    }

    private static void semanticRifle(JsonObject gltf, boolean mount, boolean eject) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        role(nodes.get(0).getAsJsonObject(), RigRole.ROOT);
        role(nodes.get(3).getAsJsonObject(), RigRole.MUZZLE);
        if (eject) role(nodes.get(4).getAsJsonObject(), RigRole.EJECT);
        roleNode(nodes, "chamberBack", RigRole.BREECH, 0, 0.2F, 6);
        roleNode(nodes, "rightPalm", RigRole.GRIP_RIGHT, 0, -0.2F, 5);
        roleNode(nodes, "rearBlade", RigRole.SIGHT_REAR, 0, 1, 3);
        roleNode(nodes, "frontBlade", RigRole.SIGHT_FRONT, 0, 1, 2);
        if (mount) roleNode(nodes, "feedPort", RigRole.MAG_SOCKET, 0, -0.5F, 4);
    }

    private static void roleNode(JsonArray nodes, String name, RigRole role, float x, float y, float z) {
        JsonObject node = new JsonObject();
        node.addProperty("name", name);
        JsonArray t = new JsonArray();
        t.add(x);
        t.add(y);
        t.add(z);
        node.add("translation", t);
        role(node, role);
        nodes.add(node);
    }

    private static void role(JsonObject node, RigRole role) {
        JsonObject extras = new JsonObject();
        extras.addProperty("mineassaultRole", role.key());
        node.add("extras", extras);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bakedAnchors", "sightHints"})
    void oldAnchorSwitchesAreRejected(String old) {
        Path dir = copy();
        edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                .addProperty(old, true)).accept(dir);
        PackException error = assertThrows(PackException.class, () -> PackLoader.load(null, dir, MODS));
        assertTrue(error.getMessage().contains(old), error.getMessage());
    }

    @Test
    void bakedFramesLoadOnBothSidesAndJoinTheHandshakeHash() throws IOException {
        Path pack = tmp.resolve("baked");
        Path model = pack.resolve("assets/baked/models/demo.gltf");
        Path lang = pack.resolve("assets/baked/lang/en_us.json");
        Path gun = pack.resolve("mineassault/baked/guns/demo.json");
        Files.createDirectories(model.getParent());
        Files.createDirectories(lang.getParent());
        Files.createDirectories(gun.getParent());
        Files.writeString(pack.resolve("pack.mcmeta"), MCMETA.formatted("baked", ",\"anchors\":true"));
        Files.writeString(lang, "{\"item.baked.demo\":\"Demo\"}");
        Files.writeString(model, """
                {"asset":{"version":"2.0"},"nodes":[
                  {"name":"socket_breech"},
                  {"name":"socket_muzzle","translation":[0,0,-10]},
                  {"name":"sight_rear","translation":[0,1,2]},
                  {"name":"sight_front","translation":[0,1,-8]},
                  {"name":"socket_butt","translation":[0,0,3]},
                  {"name":"socket_cheek","translation":[0,1,2.5]},
                  {"name":"grip_r","translation":[1,0,0]},
                  {"name":"grip_l","translation":[-1,0,-3]},
                  {"name":"socket_eject","translation":[0,1,0]}
                ]}
                """);
        Files.writeString(gun, """
                {"model":"baked:models/demo.gltf",
                 "feed":{"internal":{"capacity":1,"calibres":["wflib:5.56x45"]}},
                 "fireModes":["semi"],"rpm":60,
                 "spread":{"stand":0,"kneel":0,"prone":0,"move":0,"ads":0},
                 "recoil":{"pitch":[{"time":0,"value":[0,0]}],"yaw":[{"time":0,"value":[0,0]}]},
                 "ads":{"time":0.2},"massKg":1}
                """);
        Content before = PackLoader.load(null, tmp, MODS);
        GunDef def = before.guns().get(rl("baked:demo"));
        assertTrue(def.anchors().has("sight_rear"));
        assertEquals(-10, def.anchors().point("socket_muzzle").z, 1e-6);
        Files.writeString(model, Files.readString(model) + " ");
        Content after = PackLoader.load(null, tmp, MODS);
        assertNotEquals(before.packs().getFirst().sha256(), after.packs().getFirst().sha256());
        Files.writeString(model, Files.readString(model).replace(
                "\"socket_muzzle\",\"translation\":[0,0,-10]",
                "\"socket_muzzle\",\"translation\":[0,0,-10],\"rotation\":[0,1,0,0]"));
        PackException wrongAxis = assertThrows(PackException.class, () -> PackLoader.load(null, tmp, MODS));
        assertTrue(wrongAxis.getMessage().contains("socket_muzzle -Z does not point along bore"), wrongAxis.getMessage());
    }

    @Test
    void missingDirIsEmpty() {
        assertSame(Content.EMPTY, PackLoader.load(null, tmp.resolve("absent"), MODS));
    }

    @Test
    void zipLoadsLikeDir() throws IOException {
        Path dir = tmp.resolve("zips");
        Files.createDirectories(dir);
        for (String p : List.of("matest_base", "matest_guns")) {
            zip(PACKS.resolve(p), dir.resolve(p + ".zip"));
        }
        Content z = load(dir), d = load(PACKS);
        assertEquals(d.packs().stream().map(ContentPack::sha256).toList(),
                z.packs().stream().map(ContentPack::sha256).toList());
        assertEquals(d.guns(), z.guns());
        assertEquals(d.rounds().keySet(), z.rounds().keySet());
        assertTrue(z.packs().getFirst().zip());
    }

    /** Jar = zip file system; packs under {@code mineassault_packs/<dir>}. */
    FileSystem jar(String... packs) throws IOException {
        Path jar = tmp.resolve("mod.jar");
        try (OutputStream os = Files.newOutputStream(jar); ZipOutputStream z = new ZipOutputStream(os)) {
            z.putNextEntry(new ZipEntry("META-INF/x"));
            z.closeEntry();
            for (String p : packs) {
                Path dir = PACKS.resolve(p);
                try (Stream<Path> s = Files.walk(dir)) {
                    for (Path f : s.filter(Files::isRegularFile).sorted().toList()) {
                        z.putNextEntry(new ZipEntry("mineassault_packs/" + p + "/"
                                + dir.relativize(f).toString().replace('\\', '/')));
                        z.write(Files.readAllBytes(f));
                        z.closeEntry();
                    }
                }
            }
        }
        return FileSystems.newFileSystem(jar);
    }

    @Test
    void builtInLoadsLikeDir() throws IOException {
        try (FileSystem fs = jar("matest_base", "matest_guns")) {
            Content b = PackLoader.link(PackLoader.load(fs.getPath("/mineassault_packs"), tmp.resolve("absent"), MODS));
            Content d = load(PACKS);
            assertEquals(d.packs().stream().map(ContentPack::sha256).toList(),
                    b.packs().stream().map(ContentPack::sha256).toList());
            assertEquals(d.guns(), b.guns());
            assertEquals(d.poseSets(), b.poseSets());
            assertTrue(b.packs().stream().allMatch(p -> p.builtin() && !p.zip()));
            assertFalse(d.packs().stream().anyMatch(ContentPack::builtin));
        }
    }

    /** Built-ins first; an external pack may require one. */
    @Test
    void externalPackRequiresBuiltIn() throws IOException {
        Path dir = copy();
        Files.move(dir.resolve("matest_base"), tmp.resolve("moved_base"));
        try (FileSystem fs = jar("matest_base")) {
            Content c = PackLoader.load(fs.getPath("/mineassault_packs"), dir, MODS);
            assertEquals(List.of("matest.base", "matest.guns"), c.packs().stream().map(ContentPack::id).toList());
            assertEquals(List.of(true, false), c.packs().stream().map(ContentPack::builtin).toList());
            assertEquals(25, c.defCount());
        }
    }

    @Test
    void builtInIdClashIsAnError() throws IOException {
        try (FileSystem fs = jar("matest_base")) {
            PackException e = assertThrows(PackException.class,
                    () -> PackLoader.load(fs.getPath("/mineassault_packs"), copy(), MODS));
            assertEquals(List.of("matest.base: pack.mcmeta: id matest.base also used by built-in pack matest_base "
                    + "(mod jar; remove matest_base)"), e.problems());
        }
    }

    @Test
    void builtInEntryMustBeADir() throws IOException {
        Path b = tmp.resolve("builtin");
        write("stray.zip", "x").accept(b);
        PackException e = assertThrows(PackException.class,
                () -> PackLoader.load(b, tmp.resolve("absent"), MODS));
        assertEquals(List.of("built-in stray.zip: not a pack directory"), e.problems());
    }

    @Test
    void hashTracksDefBytes() throws IOException {
        Path dir = copy();
        String before0 = load(dir).packs().get(0).sha256();
        String before1 = load(dir).packs().get(1).sha256();
        Files.writeString(dir.resolve(R556), Files.readString(dir.resolve(R556)) + " ");
        Content after = load(dir);
        assertNotEquals(before0, after.packs().get(0).sha256());
        assertEquals(before1, after.packs().get(1).sha256());
    }

    @Test
    void hashTracksPoseSets() {
        Path dir = copy();
        String before = load(dir).packs().get(1).sha256();
        edit(SPREAD, o -> o.addProperty("format_version", "1.8.1")).accept(dir);
        assertNotEquals(before, load(dir).packs().get(1).sha256());
    }

    @Test
    void sprintMaskAndPhase() {
        Path dir = copy();
        assertEquals(GunDef.Sprint.BASE, load(dir).guns().get(rl("matestg:rifle")).sprint());
        edit(RIFLE, o -> o.getAsJsonObject("animations").add("sprint", obj(
                "{\"clip\":\"shots\",\"start\":0,\"end\":0.1,\"nodes\":[\"gunModel\"],\"phase\":\"move\"}"))).accept(dir);
        assertEquals(new GunDef.Sprint(List.of("gunModel"), true), load(dir).guns().get(rl("matestg:rifle")).sprint());
    }

    @Test
    void bareBuiltInPoseSet() {
        Path dir = copy();
        edit(PISTOL, o -> o.add("thirdPerson", obj("{\"animation\":\"pistol_default\"}"))).accept(dir);
        assertEquals(rl("mineassault:pistol_default"), load(dir).guns().get(rl("matestg:pistol")).poseSet());
    }

    static JsonObject slotOf(JsonObject gun, String slot) {
        return gun.getAsJsonObject("slots").getAsJsonObject(slot);
    }

    // ------------------------------------------------------------------ one case per error class

    record Case(String name, Consumer<Path> mutate, String where, String expect) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> errors() {
        return Stream.of(
                new Case("missing required", edit(R556, o -> o.remove("speed")), R556, "missing required 'speed'"),
                new Case("unknown field", edit(R556, o -> o.addProperty("bogus", 1)), R556, "unknown field 'bogus'"),
                new Case("out of range", edit(R556, o -> o.addProperty("drag", 1.0)), R556, "drag: 1.0 above 1.0)"),
                new Case("wrong type", edit(R556, o -> o.addProperty("speed", "fast")), R556,
                        "speed: expected number"),
                new Case("float for int", edit(R556, o -> o.addProperty("pellets", 1.5)), R556,
                        "pellets: expected int"),
                new Case("bad tracer", edit(R556, o -> o.addProperty("tracer", "red")), R556,
                        "tracer: expected #rrggbb"),
                new Case("bad warhead", edit(R556, o -> explosive(o, obj("{\"warhead\":\"wflib:nope\",\"size\":1}"))),
                        R556, "explosive.warhead: warhead wflib:nope unknown"),
                new Case("black tracer", edit(R556, o -> o.addProperty("tracer", "#000000")), R556,
                        "tracer: #000000 draws nothing"),
                new Case("duplicate key", write(R556, "{\"calibre\":\"matest:556\",\"calibre\":\"matest:556\"}"), R556,
                        "invalid JSON: duplicate key 'calibre'"),
                new Case("mod namespace", move(R556, BASE + "mineassault/wflib/rounds/r556.json"),
                        BASE + "mineassault/wflib/rounds/r556.json", "namespace wflib is a mod id"),
                new Case("reticle", edit(RED_DOT, o -> o.getAsJsonObject("sight").addProperty("reticle", "matest:textures/nope.png")),
                        RED_DOT, "sight.reticle: matest:textures/nope.png missing"),
                new Case("sight node", copyFile(GUNS + "assets/matestg/models/rifle.gltf", BASE + "assets/matest/models/dot.gltf", false)
                        .andThen(edit(RED_DOT, o -> {
                            o.addProperty("model", "matest:models/dot.gltf");
                            o.getAsJsonObject("sight").addProperty("lensNode", "noLens");
                        })), RED_DOT, "sight.lensNode: node 'noLens' not in model"),
                new Case("motor alone", edit(R556, o -> o.add("motor", obj("{\"accel\":1,\"burn\":1}"))), R556,
                        "motor without explosive"),
                new Case("negative blockPen", edit(R556, o -> o.addProperty("blockPen", -1)), R556,
                        "blockPen: -1.0 below [0.0"),
                new Case("rocket blockPen", edit(BASE + "mineassault/matest/rounds/rocket.json",
                        o -> o.addProperty("blockPen", 5)), BASE + "mineassault/matest/rounds/rocket.json",
                        "blockPen: rockets never pierce"),
                new Case("pellets over the ack", edit(R556, o -> o.addProperty("pellets", 257)), R556,
                        "pellets: 257 above 256"),
                new Case("orphan calibre", edit(STANAG, o -> o.addProperty("calibre", "matest:none")), STANAG,
                        "calibre: calibre matest:none unknown (no pack calibre, not in WFLib)"),
                new Case("round calibre", edit(R556, o -> o.addProperty("calibre", "matest:none")), R556,
                        "calibre: calibre matest:none unknown (no pack calibre, not in WFLib)"),
                new Case("calibre without round", write(BASE + "mineassault/matest/calibres/lonely.json",
                        "{\"name\":\"x\",\"kind\":\"rifle\",\"bulletMm\":5,\"caseLengthMm\":40,\"caseMm\":9,"
                                + "\"overallMm\":55,\"projectileLengthMm\":20}"),
                        BASE + "mineassault/matest/calibres/lonely.json", "no round of calibre matest:lonely in any pack"),
                new Case("calibre kind", edit(BASE + "mineassault/matest/calibres/12g.json",
                        o -> o.addProperty("kind", "cannon")), BASE + "mineassault/matest/calibres/12g.json",
                        "kind: calibre kind 'cannon' not one of"),
                new Case("calibre casing", edit(BASE + "mineassault/matest/calibres/12g.json",
                        o -> o.addProperty("casing", "brass")), BASE + "mineassault/matest/calibres/12g.json",
                        "casing: casing 'brass' not one of none, pistol, rifle, large, shotshell"),
                new Case("calibre dims", edit(BASE + "mineassault/matest/calibres/12g.json",
                        o -> o.addProperty("overallMm", 10)), BASE + "mineassault/matest/calibres/12g.json",
                        "overallMm 10.0 < caseLengthMm 65.0"),
                new Case("round name", edit(R556, o -> o.remove("name")), R556, "missing required 'name'"),
                new Case("caliberMm gone", edit(R556, o -> o.addProperty("caliberMm", 5.56)), R556,
                        "unknown field 'caliberMm'"),
                new Case("look model", edit(R556, o -> o.add("look", obj("{\"model\":\"matest:models/nope.gltf\"}"))),
                        R556, "look.model: matest:models/nope.gltf missing"),
                new Case("look shape", edit(R556, o -> o.add("look", obj("{\"shape\":\"cube\"}"))), R556,
                        "look.shape: look shape 'cube' not one of"),
                new Case("reference unknown", edit(BASE + "mineassault/matest/rounds/ref_ball.json",
                        o -> o.addProperty("variant", "wflib:5.56x45/nope")), BASE + "mineassault/matest/rounds/ref_ball.json",
                        "variant: wflib:5.56x45/nope unknown (no pack round, not in WFLib)"),
                new Case("reference to a reference", edit(BASE + "mineassault/matest/rounds/ref_ball.json",
                        o -> o.addProperty("variant", "matest:ref_ball")), BASE + "mineassault/matest/rounds/ref_ball.json",
                        "variant: matest:ref_ball is itself a reference"),
                new Case("reference with ballistics", edit(BASE + "mineassault/matest/rounds/ref_ball.json",
                        o -> o.addProperty("speed", 900)), BASE + "mineassault/matest/rounds/ref_ball.json",
                        "unknown field 'speed'"),
                new Case("round redefined by another pack", write("aaa/pack.mcmeta", MCMETA.formatted("aaa", ""))
                        .andThen(copyFile(R556, "aaa/mineassault/matest/rounds/r556.json", false)),
                        R556, "id matest:r556 also defined as rounds in aaa"),
                new Case("box maxLinks", edit(STANAG, o -> o.addProperty("maxLinks", 2)), STANAG,
                        "maxLinks on a box magazine"),
                new Case("bad hudShape", edit(STANAG, o -> o.add("hudShape", JsonParser.parseString("[[0,0],[1,1]]"))),
                        STANAG, "polygon needs 3..32"),
                new Case("hudShape too many points", edit(STANAG, o -> o.add("hudShape", JsonParser.parseString(
                        "[" + "[0,0],".repeat(32) + "[1,1]]"))), STANAG, "polygon needs 3..32"),
                new Case("hudShape range", edit(STANAG, o -> o.add("hudShape", JsonParser.parseString("[[0,0],[1,0],[2,1]]"))),
                        STANAG, "hudShape[2][0]: 2.0 above 1.0]"),
                new Case("missing magazine", edit(PISTOL, o -> o.add("feed", obj("{\"magazine\":{\"accepts\":[\"matest:nope\"]}}"))),
                        PISTOL, "feed.magazine.accepts matest:nope: no such magazine"),
                new Case("two feeds", edit(PISTOL, o -> o.getAsJsonObject("feed").add("belt", obj("{\"accepts\":[\"x:y\"]}"))),
                        PISTOL, "feed: expected exactly one of"),
                new Case("feed kind", edit(PISTOL, o -> o.add("feed", obj("{\"magazine\":{\"accepts\":[\"matest:belt100\"]}}"))),
                        PISTOL, "matest:belt100: magazine feed belt"),
                new Case("internal calibre", edit(LAUNCHER, o -> o.add("feed", obj("{\"internal\":{\"capacity\":1,\"calibres\":[\"matest:none\"]}}"))),
                        LAUNCHER, "feed.internal calibre matest:none: calibre matest:none unknown"),
                new Case("pose set", edit(RIFLE, o -> o.add("thirdPerson", obj("{\"animation\":\"mineassault:nope\"}"))),
                        RIFLE, "thirdPerson.animation: unknown pose set mineassault:nope"),
                new Case("bad clip", edit(RIFLE, o -> anim(o, "fire").addProperty("clip", "nope")), RIFLE,
                        "animations.fire[0]: clip 'nope' not in model"),
                new Case("bad action", edit(RIFLE, o -> o.getAsJsonObject("animations").add("dance", anim(o, "fire"))),
                        RIFLE, "animations key: \"dance\" not in"),
                new Case("end before start", edit(RIFLE, o -> anim(o, "fire").addProperty("start", 5)), RIFLE,
                        "animations.fire[0]: end < start"),
                new Case("bipod two clips", edit(RIFLE, o -> o.getAsJsonObject("animations").add("bipod", JsonParser.parseString(
                        "[{\"clip\":\"shots\",\"start\":0,\"end\":0.1},{\"clip\":\"reload\",\"start\":0,\"end\":1}]"))),
                        RIFLE, "animations.bipod: additive layer: one clip"),
                new Case("selector one mode", edit(RIFLE, o -> {
                    o.add("fireModes", JsonParser.parseString("[\"semi\"]"));
                    o.getAsJsonObject("animations").add("selector", obj("{\"clip\":\"shots\",\"start\":0,\"end\":0.1}"));
                }), RIFLE, "animations.selector: needs 2+ fireModes"),
                new Case("mask off sprint", edit(RIFLE, o -> anim(o, "fire").add("nodes", JsonParser.parseString("[\"gunModel\"]"))),
                        RIFLE, "animations.fire: unknown field 'nodes'"),
                new Case("sprint node", edit(RIFLE, o -> o.getAsJsonObject("animations").add("sprint", obj(
                        "{\"clip\":\"shots\",\"start\":0,\"end\":0.1,\"nodes\":[\"nope\"]}"))),
                        RIFLE, "animations.sprint.nodes: node 'nope' not in model"),
                new Case("sprint phase", edit(RIFLE, o -> o.getAsJsonObject("animations").add("sprint", obj(
                        "{\"clip\":\"shots\",\"start\":0,\"end\":0.1,\"phase\":\"walk\"}"))),
                        RIFLE, "animations.sprint.phase"),
                new Case("bad node", edit(RIFLE, o -> placement(o).addProperty("node", "noSuchNode")), RIFLE,
                        "node 'noSuchNode' not in model"),
                new Case("placement aimNode", copyFile(GUNS + "assets/matestg/models/rifle.gltf", BASE + "assets/matest/models/dot.gltf", false)
                        .andThen(edit(RED_DOT, o -> o.addProperty("model", "matest:models/dot.gltf")))
                        .andThen(edit(RIFLE, o -> placement(o).addProperty("aimNode", "noAim"))), RIFLE,
                        "slots.sight.placement.matest:red_dot.aimNode: node 'noAim' not in model"),
                new Case("sound event", edit(RIFLE, o -> sound(o, "fire").addProperty("event", "matest:missing")), RIFLE,
                        "sounds.fire: event matest:missing in no sounds.json"),
                new Case("sound segment", edit(RIFLE, o -> o.getAsJsonObject("sounds").add("reloadTactical.5", sound(o, "fire"))),
                        RIFLE, "sounds.reloadTactical.5: no segment 5"),
                new Case("sound segment of single", edit(RIFLE, o -> o.getAsJsonObject("sounds").add("fire.0", sound(o, "fire"))),
                        RIFLE, "sounds.fire.0: no segment 0 in animations.fire"),
                new Case("int overflow", edit(STANAG, o -> o.addProperty("capacity", 3000000000L)), STANAG,
                        "capacity: 3000000000 above"),
                new Case("sound key", edit(RIFLE, o -> o.getAsJsonObject("sounds").add("bang", sound(o, "fire"))),
                        RIFLE, "sound key 'bang' invalid"),
                new Case("sound file", del(BASE + "assets/matest/sounds/gun/fire.ogg"), RIFLE,
                        "matest:gun/fire.ogg missing"),
                new Case("recoil order", edit(RIFLE, o -> o.getAsJsonObject("recoil").getAsJsonArray("pitch")
                        .add(o.getAsJsonObject("recoil").getAsJsonArray("pitch").get(0))), RIFLE,
                        "recoil.pitch: times not strictly ascending"),
                new Case("burst mode", edit(RIFLE, o -> o.addProperty("burst", 3)), RIFLE,
                        "burst without burst fire mode"),
                new Case("duplicate mode", edit(RIFLE, o -> o.getAsJsonArray("fireModes").add("semi")), RIFLE,
                        "fireModes: duplicates"),
                new Case("slot mismatch", edit(BASE + "mineassault/matest/attachments/red_dot.json",
                        o -> o.addProperty("slot", "grip")), RIFLE, "matest:red_dot: attachment slot grip"),
                new Case("default", edit(RIFLE, o -> o.getAsJsonObject("slots").getAsJsonObject("sight")
                        .addProperty("default", "matest:other")), RIFLE, "slots.sight.default: not in accepts"),
                new Case("missing tag", edit(RIFLE, o -> o.add("feed", obj("{\"magazine\":{\"accepts\":\"#matest:nope\"}}"))),
                        RIFLE, "tag #matest:nope missing"),
                new Case("unreferenced tag cycle", write(BASE + "mineassault/matest/tags/a.json", "{\"values\":[\"#matest:b\"]}")
                        .andThen(write(BASE + "mineassault/matest/tags/b.json", "{\"values\":[\"#matest:a\"]}")),
                        BASE + "mineassault/matest/tags/a.json", "values: tag cycle matest:a -> matest:b -> matest:a"),
                new Case("tag member", write(TAG, "{\"values\":[\"matest:r556\"]}"), TAG,
                        "values: matest:r556: no such magazine"),
                new Case("unreferenced tag member", write(BASE + "mineassault/matest/tags/lonely.json", "{\"values\":[\"matest:nope\"]}"),
                        BASE + "mineassault/matest/tags/lonely.json", "values: matest:nope: no such magazine"),
                new Case("unreferenced nested tag", write(BASE + "mineassault/matest/tags/lonely.json", "{\"values\":[\"#matest:nope\"]}"),
                        BASE + "mineassault/matest/tags/lonely.json", "values: tag #matest:nope missing"),
                new Case("upper id", move(R556, BASE + "mineassault/matest/rounds/R556.json"),
                        BASE + "mineassault/matest/rounds/R556.json", "not [a-z0-9_.-]:[a-z0-9_.-/]"),
                new Case("layout", write(BASE + "mineassault/matest/stuff/x.json", "{}"),
                        BASE + "mineassault/matest/stuff/x.json", "not mineassault/<ns>/<type>/<path>.json"),
                new Case("invalid json", write(R556, "{\"calibre\": \"matest:556\",}"), R556, "invalid JSON"),
                new Case("requires missing", edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault").remove("requires")),
                        RIFLE, "references pack matest.base not in mineassault.requires"),
                new Case("requires absent", edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                        .add("requires", JsonParser.parseString("[\"matest.base\",\"matest.nope\"]"))),
                        GUNS + "pack.mcmeta", "requires matest.nope not installed"),
                new Case("pack format", edit(BASE + "pack.mcmeta", o -> o.getAsJsonObject("pack").addProperty("pack_format", 15)),
                        BASE + "pack.mcmeta", "pack.pack_format: 15 != 34"),
                new Case("duplicate pack id", edit(GUNS + "pack.mcmeta", o -> o.getAsJsonObject("mineassault")
                        .addProperty("id", "matest.base")), BASE + "pack.mcmeta", "id matest.base also used by matest_base"),
                new Case("duplicate def id", write(BASE + "mineassault/matest/magazines/r556.json",
                        "{\"calibre\":\"matest:556\",\"capacity\":1}"), R556,
                        "id matest:r556 also defined as magazines in matest.base"),
                new Case("lang", edit(BASE + "assets/matest/lang/en_us.json", o -> o.remove("item.matest.stanag")), STANAG,
                        "lang key item.matest.stanag missing"),
                new Case("model", edit(RIFLE, o -> o.addProperty("model", "matestg:models/nope.gltf")), RIFLE,
                        "model: matestg:models/nope.gltf missing"),
                new Case("skins without model", edit(PISTOL, o -> o.add("skins",
                        JsonParser.parseString("[{\"name\":\"a\",\"texture\":\"matestg:textures/rifle.png\"}]"))),
                        PISTOL, "skins without model"),
                new Case("skin size", copyFile(GUNS + "assets/matestg/textures/rifle.png", GUNS + "assets/matestg/textures/rifle_tan.png", true),
                        RIFLE, "skin tan texture size != glTF texture image [4, 2]"),
                new Case("model file", edit(GUNS + "assets/matestg/models/rifle.gltf", o -> o.getAsJsonArray("images").get(0)
                        .getAsJsonObject().getAsJsonObject("extras").addProperty("resourceLocation", "matestg:textures/nope.png")),
                        RIFLE, "model: file matestg:textures/nope.png missing"),
                new Case("effect param", edit(FX_IGNITE, o -> effect0(o).addProperty("secs", 3)), FX_IGNITE,
                        "effects[0]: wflib:ignite: unknown param 'secs'"),
                new Case("effect trigger", edit(FX_IGNITE, o -> effect0(o).addProperty("on", "impact")), FX_IGNITE,
                        "effects[0].on: expected one of hit|block|pierceIn|pierceOut|end"),
                new Case("effect chance", edit(FX_IGNITE, o -> effect0(o).addProperty("chance", 0)), FX_IGNITE,
                        "effects[0].chance: 0.0 below"),
                new Case("effect id", edit(FX_IGNITE, o -> effect0(o).remove("id")), FX_IGNITE,
                        "effects[0]: missing required 'id'"),
                new Case("damage on a block", edit(FX_DAMAGE, o -> effect0(o).addProperty("on", "block")), FX_DAMAGE,
                        "wflib:damage: needs on: hit"),
                new Case("pierce trigger without blockPen", edit(FX_IGNITE, o -> effect0(o).addProperty("on",
                        "pierceOut")), FX_IGNITE, "effects[0].on: pierceOut never fires without blockPen"),
                new Case("effect warhead", edit(FX_EXPLODE, o -> effect0(o).addProperty("warhead", "wflib:nope")),
                        FX_EXPLODE, "effects[0].warhead: warhead wflib:nope unknown"),
                new Case("round sound key", edit(R556, o -> o.getAsJsonObject("sounds").add("impact.lava",
                        o.getAsJsonObject("sounds").get("impact"))), R556, "round sound key 'impact.lava' invalid"),
                new Case("gun sound key on a round", edit(R556, o -> o.getAsJsonObject("sounds").add("fire3p",
                        o.getAsJsonObject("sounds").get("impact"))), R556, "round sound key 'fire3p' invalid"),
                new Case("round sound event", edit(R556, o -> o.getAsJsonObject("sounds").getAsJsonObject("crack")
                        .addProperty("event", "matest:missing")), R556,
                        "sounds.crack: event matest:missing in no sounds.json"),
                new Case("explosive round sounds", edit(BASE + "mineassault/matest/rounds/r40mm.json",
                        o -> o.add("sounds", obj("{\"impact\":{\"event\":\"matest:round.impact\"}}"))),
                        BASE + "mineassault/matest/rounds/r40mm.json", "explosive round: impacts are the warhead's"),
                new Case("casing on a round", edit(R556, o -> o.addProperty("casing", "rifle")), R556,
                        "unknown field 'casing'"),
                new Case("magazineRender not accepted", edit(DUAL, o -> o.add("magazineRender",
                        obj("{\"matest:belt100\":{\"hide\":[\"mount\"]}}"))), DUAL, "not an accepted magazine"),
                new Case("magazineRender transforms per half", edit(DUAL, o -> o.getAsJsonObject("magazineRender")
                        .getAsJsonObject("matest:dual").add("transforms", JsonParser.parseString("[{}]"))), DUAL,
                        "1 for coupled 2"),
                new Case("magazineRender without model", edit(DUAL, o -> o.getAsJsonObject("magazineRender")
                        .getAsJsonObject("matest:dual").add("transforms", JsonParser.parseString("[{},{}]"))), DUAL,
                        "magazine has no model"),
                new Case("magazine model without ammoModel", edit(BASE + "mineassault/matest/magazines/dual.json",
                        o -> o.addProperty("model", "matestg:models/rifle.gltf")), DUAL,
                        "magazineRender.matest:dual: magazine model drawn at ammoModel, not in gun model"),
                new Case("reloadQuick uncoupled", edit(DUAL, o -> {
                    o.add("feed", obj("{\"magazine\":{\"accepts\":[\"matest:stanag\"]}}"));
                    o.remove("magazineRender");
                }),
                        DUAL, "no coupled magazine accepted"),
                new Case("camera node", edit(DUAL, o -> o.getAsJsonObject("camera").addProperty("node", "nope")), DUAL,
                        "camera.node: node 'nope' not in model"),
                new Case("camera scale", edit(DUAL, o -> o.getAsJsonObject("camera").addProperty("scale", 2)), DUAL,
                        "camera.scale"),
                new Case("round node", edit(DUAL, o -> o.add("roundNodes", obj("{\"nope\":1}"))), DUAL,
                        "roundNodes: node 'nope' not in model"),
                new Case("round node count", edit(DUAL, o -> o.add("roundNodes", obj("{\"mount\":-1}"))), DUAL,
                        "roundNodes.mount"),
                new Case("coupled belt", edit(BASE + "mineassault/matest/magazines/belt100.json",
                        o -> o.addProperty("coupled", 2)), BASE + "mineassault/matest/magazines/belt100.json",
                        "coupled belt"),
                new Case("mask without pip", edit(RED_DOT, o -> o.getAsJsonObject("sight").addProperty("mask",
                        "matest:textures/nope.png")), RED_DOT, "mask without pip"),
                new Case("reticle colour", edit(RED_DOT, o -> o.getAsJsonObject("sight").addProperty("reticleColor",
                        "red")), RED_DOT, "sight.reticleColor: expected #rrggbb"),
                new Case("reticle size", edit(RED_DOT, o -> o.getAsJsonObject("sight").addProperty("reticleSize", 0)),
                        RED_DOT, "reticleSize: 0.0 below"),
                new Case("reticle size pip", copyFile(GUNS + "assets/matestg/models/rifle.gltf",
                        BASE + "assets/matest/models/scope.gltf", false).andThen(edit(OPTIC, o -> {
                            o.addProperty("model", "matest:models/scope.gltf");
                            o.getAsJsonObject("sight").addProperty("pip", true);
                            o.getAsJsonObject("sight").addProperty("lensNode", "gunModel");
                            o.getAsJsonObject("sight").addProperty("reticleSize", 4);
                        })), OPTIC, "reticleSize / reticleColor with pip"),
                new Case("built-in reticle", edit(RED_DOT, o -> o.getAsJsonObject("sight").addProperty("reticle",
                        "mineassault:textures/reticle/nope.png")), RED_DOT,
                        "sight.reticle: mineassault:textures/reticle/nope.png not built in"),
                new Case("lens without mesh", copyFile(GUNS + "assets/matestg/models/rifle.gltf",
                        BASE + "assets/matest/models/dot.gltf", false).andThen(edit(RED_DOT, o -> {
                            o.addProperty("model", "matest:models/dot.gltf");
                            o.getAsJsonObject("sight").addProperty("lensNode", "socket_muzzle");
                        })), RED_DOT, "sight.lensNode: node 'socket_muzzle' has no mesh"),
                new Case("texture slot", edit(GUNS + "assets/matestg/models/rifle.gltf", o -> o.getAsJsonArray("materials")
                        .get(0).getAsJsonObject().add("extras", obj("{\"textureSlot\":\"player_tail\"}"))), RIFLE,
                        "texture slot 'player_tail' unknown"),
                new Case("potion trigger", edit(FX_DAMAGE, o -> o.add("effects", JsonParser.parseString(
                        "[{\"id\":\"mineassault:potion\",\"on\":\"block\",\"effect\":\"minecraft:slowness\"}]"))),
                        FX_DAMAGE, "on hit only"),
                new Case("crosshair shape", edit(RIFLE, o -> o.addProperty("crosshair", "dot")), RIFLE,
                        "crosshair: \"dot\" not in [plus, circle, none]"),
                new Case("flash preset", edit(RIFLE, o -> o.addProperty("flash", "laser")), RIFLE,
                        "flash: \"laser\" not in [none, pistol, rifle, shotgun, mg, sniper, launcher, suppressed]"),
                new Case("flash without muzzle socket", edit(GUNS + "assets/matestg/models/rifle.gltf",
                        o -> o.getAsJsonArray("nodes").asList().removeIf(n -> n.getAsJsonObject().get("name")
                                .getAsString().equals("socket_muzzle"))), RIFLE,
                        "flash rifle: model has no node socket_muzzle"),
                new Case("socket mesh", edit(GUNS + "assets/matestg/models/rifle.gltf", o -> o.getAsJsonArray("nodes")
                        .add(obj("{\"name\":\"socket_eject\",\"mesh\":0}"))), RIFLE,
                        "model: socket node 'socket_eject' carries a mesh (drawn)"),
                new Case("unknown rail", edit(CARBINE, o -> slotOf(o, "magnifier").addProperty("rail", "side")),
                        CARBINE, "slots.magnifier.rail: no rail 'side'"),
                new Case("rail slot height", edit(CARBINE, o -> slotOf(o, "magnifier").addProperty("height", 5)),
                        CARBINE, "slots.magnifier.height: rail slot takes the rail's height"),
                    new Case("rail without mount", edit(MAGNIFIER, o -> o.remove("mount")), CARBINE,
                        "slots.magnifier.accepts matest:magnifier: mount footprint 0.0 mm off rail top (200.0 mm)"),
                new Case("mount past rail", edit(MAGNIFIER, o -> o.add("mount", obj("{\"length\":201}"))), CARBINE,
                        "slots.magnifier.accepts matest:magnifier: mount footprint 201.0 mm off rail top (200.0 mm)"),
                new Case("defaults overflow rail", edit(CARBINE, o -> {
                    slotOf(o, "sight").addProperty("default", "matest:optic");
                    slotOf(o, "magnifier").addProperty("default", "matest:magnifier");
                    o.getAsJsonObject("rails").getAsJsonObject("top").addProperty("length", 100);
                }), CARBINE, "slots: defaults on rail top need 110.0 mm, rail 100.0"),
                new Case("attachment rail", edit(OPTIC, o -> o.getAsJsonObject("slots").getAsJsonObject("sight")
                        .addProperty("rail", "top")), OPTIC, "slots.sight.rail: rails on attachment slots unsupported"),
                new Case("nested slot kind", edit(OPTIC, o -> o.getAsJsonObject("slots").getAsJsonObject("sight")
                        .getAsJsonArray("accepts").add("matest:suppressor")), OPTIC,
                        "slots.sight.accepts matest:suppressor: attachment slot barrel"),
                new Case("zeros order", edit(OPTIC, o -> o.getAsJsonObject("sight").add("zeros",
                        JsonParser.parseString("[300, 100]"))), OPTIC, "sight.zeros: not strictly ascending"),
                new Case("magnifier slot", edit(MAGNIFIER, o -> o.addProperty("slot", "sight")), MAGNIFIER,
                        "magnifier: slot sight (magnifier slot only)"),
                new Case("pose clip missing", edit(SPREAD, o -> o.getAsJsonObject("animations").remove("hold_lower")),
                        SPREAD, "missing clip 'hold_lower'"),
                new Case("pose bone", edit(SPREAD, o -> o.getAsJsonObject("animations").getAsJsonObject("hold_upper")
                        .getAsJsonObject("bones").add("tail", obj("{\"rotation\":[0,0,0]}"))), SPREAD,
                        "invalid clip: hold_upper: unknown bone tail"),
                new Case("pose no animations", write(SPREAD, "{}"), SPREAD, "no 'animations' object"),
                new Case("pose built-in namespace", move(SPREAD, GUNS + "assets/mineassault/player_animator/rifle_default.json"),
                        GUNS + "assets/mineassault/player_animator/rifle_default.json",
                        "namespace mineassault is a mod id"),
                new Case("pose set twice", copyFile(SPREAD, BASE + "assets/matestg/player_animator/spread.json", false),
                        SPREAD, "pose set matestg:spread also in matest.base"),
                new Case("pose set unknown", edit(CARBINE, o -> o.getAsJsonObject("thirdPerson")
                        .addProperty("animation", "matestg:nope")), CARBINE,
                        "thirdPerson.animation: no pose set matestg:nope (assets/matestg/player_animator/nope.json)"),
                new Case("pose built-in unknown", edit(CARBINE, o -> o.getAsJsonObject("thirdPerson")
                        .addProperty("animation", "nope")), CARBINE, "thirdPerson.animation: unknown pose set nope"),
                new Case("pose set unrequired", write("aaa/pack.mcmeta", MCMETA.formatted("aaa", ""))
                        .andThen(move(SPREAD, "aaa/assets/matestg/player_animator/spread.json")), CARBINE,
                        "thirdPerson.animation: references pack aaa not in mineassault.requires"),
                new Case("guided seeker", edit(STINGER, o -> guided(o).addProperty("seeker", "beam_riding")), STINGER,
                        "guided.seeker: \"beam_riding\" not in"),
                new Case("guided missile", edit(STINGER, o -> guided(o).remove("missile")), STINGER,
                        "guided: missing required 'missile'"),
                new Case("guided inline speed", edit(STINGER, o -> guided(o).getAsJsonObject("missile").remove("speed")),
                        STINGER, "guided.missile: missing required 'speed'"),
                new Case("guided cone", edit(STINGER, o -> guided(o).addProperty("lockCone", 90.5)), STINGER,
                        "guided.lockCone: 90.5 above"),
                new Case("guided decoy chance", edit(STINGER, o -> guided(o).addProperty("decoyChance", 1.5)), STINGER,
                        "guided.decoyChance: 1.5 above"),
                new Case("guided unknown field", edit(STINGER, o -> guided(o).addProperty("fov", 3)), STINGER,
                        "guided: unknown field 'fov'"),
                new Case("guided magazine feed", edit(RIFLE, o -> o.add("guided", guided(obj(read(STINGER))))), RIFLE,
                        "guided: needs feed.internal"),
                new Case("disposable magazine feed", edit(RIFLE, o -> o.addProperty("disposable", true)), RIFLE,
                        "disposable: needs feed.internal"),
                new Case("disposable coop", edit(DISPOSABLE, o -> o.addProperty("coopReload", true)), DISPOSABLE,
                        "coopReload: disposable launcher never reloads"),
                new Case("spent alone", edit(RIFLE, o -> o.addProperty("spent", "minecraft:stick")), RIFLE,
                        "spent: spent without disposable"),
                new Case("pose hip offset", edit(RIFLE, o -> o.add("pose", obj("{\"hip\":{\"offset\":[0,0.2,0]}}"))),
                        RIFLE, "pose.hip.offset: each axis within +-0.1 m"),
                new Case("pose eye relief", edit(RIFLE, o -> o.add("pose", obj("{\"ads\":{\"eyeRelief\":0.5}}"))),
                        RIFLE, "pose.ads.eyeRelief: 0.5 above"),
                new Case("pose hold", edit(RIFLE, o -> o.add("pose", obj("{\"hold\":\"hip\"}"))), RIFLE,
                        "pose.hold: \"hip\" not in"),
                new Case("pose grip node", edit(RIFLE, o -> o.add("pose", obj("{\"hip\":{\"gripNode\":\"missingGrip\"}}"))),
                        RIFLE, "pose.hip.gripNode: node 'missingGrip' not in model"),
                new Case("pose unknown field", edit(RIFLE, o -> o.add("pose", obj("{\"hip\":{\"offset\":[0,0,0],"
                        + "\"rotate\":[0,0,0]}}"))), RIFLE, "pose.hip: unknown field 'rotate'"),
                new Case("not a pack", write("stray.txt", "x"), "stray.txt", "not a pack"));
    }

    /** {@code pose}: absent => none; hip offset, eye relief, hold parsed. */
    @Test
    void poseParses() {
        Path dir = copy();
        assertEquals(com.wf.mineassault.pack.def.GunDef.Pose.NONE, load(dir).guns().get(rl("matestg:rifle")).pose());
        edit(RIFLE, o -> o.add("pose", obj("{\"hip\":{\"offset\":[0.01,-0.02,0.03],\"gripNode\":\"aim\"},\"ads\":{\"eyeRelief\":0.09},"
                + "\"hold\":\"pistol\"}"))).accept(dir);
        var p = load(dir).guns().get(rl("matestg:rifle")).pose();
        assertEquals(new org.joml.Vector3f(0.01F, -0.02F, 0.03F), p.hipOffset());
        assertEquals(0.09F, p.eyeRelief(), 1e-6F);
        assertEquals(com.wf.mineassault.pack.def.GunDef.Hold.PISTOL, p.hold());
        assertEquals("aim", p.hipGripNode());
    }

    @Test
    void reverseAnimationSegmentParses() {
        Path dir = copy();
        edit(RIFLE, gun -> anim(gun, "fire").addProperty("reverse", true)).accept(dir);
        var segment = load(dir).guns().get(rl("matestg:rifle")).animations()
                .get(com.wf.mineassault.pack.def.GunAction.FIRE).getFirst();
        assertTrue(segment.reverse());
        assertEquals(0.2F, segment.playbackStart(), 1e-6F);
        assertEquals(0.0F, segment.playbackEnd(), 1e-6F);
    }

    /** Guided block defaults + both missile forms; disposable default coop off, spent item kept. */
    @Test
    void guidedAndDisposableParse() {
        Content c = load(PACKS);
        GuidedDef g = c.guns().get(rl("matestg:stinger_placeholder")).guided();
        assertEquals(GuidedDef.Seeker.INFRARED, g.seeker());
        assertEquals(30, g.lockTicks());
        assertEquals(10, g.graceTicks());
        assertEquals(5f, g.lockCone());
        assertEquals(256f, g.lockRange());
        assertTrue(g.requireLock());
        assertEquals(0.9f, g.decoyChance());
        assertEquals(GuidedDef.Targets.ANY, g.targets(), "default");
        assertEquals(30f, g.seekerFov(), "default");
        assertEquals(25f, g.launchSpeed(), "default");
        assertEquals(new GuidedDef.Inline(rl("wflib:guided_rocket"), rl("wflib:standard"), 200, 400, 4, 0, 30, 50, 1.5f,
                40, 1, false, 10), g.missile());
        GuidedDef free = c.guns().get(rl("matestg:guided_free")).guided();
        assertEquals(new GuidedDef.Preset(rl("wflib:cruise")), free.missile());
        assertFalse(free.requireLock());
        assertEquals(2.5f, free.lockTime(), "default");
        assertEquals(0.9f, free.decoyChance(), "default");
        assertNull(c.guns().get(rl("matestg:rpg")).guided());
        assertNull(c.guns().get(rl("matestg:rpg")).disposable());
        GunDef d = c.guns().get(rl("matestg:disposable"));
        assertEquals(new GunDef.Disposable(null), d.disposable());
        assertFalse(d.coopReload(), "disposable => no coop default (rocket84 rounds explosive)");
        assertTrue(c.guns().get(rl("matestg:rpg")).coopReload(), "control: same calibre, reloadable");
        assertEquals(new GunDef.Disposable(rl("minecraft:stick")), c.guns().get(rl("matestg:disposable_spent"))
                .disposable());
    }

    /** Preset / warhead / model / spent item checked after common setup, one entry per def file. */
    @Test
    void launcherRefsCheckedLater() {
        Path dir = copy();
        edit(STINGER, o -> guided(o).getAsJsonObject("missile").addProperty("warhead", "wflib:nope")).accept(dir);
        edit(GUNS + "mineassault/matestg/guns/guided_free.json", o -> guided(o).addProperty("missile", "wflib:nope"))
                .accept(dir);
        Content c = load(dir);
        PackException e = assertThrows(PackException.class, () -> PackLoader.checkLaunchers(c, id -> false,
                WarheadRegistry::exists, id -> false, id -> false));
        assertEquals(List.of(
                "matest.guns: mineassault/matestg/guns/disposable_spent.json: spent: item minecraft:stick unknown",
                "matest.guns: mineassault/matestg/guns/guided_free.json: guided.missile: WFLib missile preset "
                        + "wflib:nope unknown",
                "matest.guns: mineassault/matestg/guns/stinger_placeholder.json: guided.missile.model: WFLib missile "
                        + "model wflib:guided_rocket unknown",
                "matest.guns: mineassault/matestg/guns/stinger_placeholder.json: guided.missile.warhead: warhead "
                        + "wflib:nope unknown"), e.problems().stream().sorted().toList());
        PackLoader.checkLaunchers(load(PACKS), id -> true, WarheadRegistry::exists, id -> true, id -> true);
    }

    @Test
    void baselineCopyLoads() {
        assertEquals(25, load(copy()).defCount());
    }

    /** {@code load} runs at construction, before warheads finish registering => must not check them. */
    @Test
    void warheadCheckedLater() {
        Path dir = copy();
        edit(R556, o -> explosive(o, obj("{\"warhead\":\"wflib:not_yet\",\"size\":1}"))).accept(dir);
        ResourceLocation late = rl("wflib:not_yet");
        Content c = load(dir);
        PackLoader.checkWarheads(c, id -> id.equals(late) || WarheadRegistry.exists(id));
        PackException e = assertThrows(PackException.class, () -> PackLoader.checkWarheads(c, WarheadRegistry::exists));
        assertEquals(List.of("matest.base: mineassault/matest/rounds/r556.json: explosive.warhead: warhead "
                + "wflib:not_yet unknown"), e.problems());
    }

    /** WFLib references resolve at link (every mod's ammo registered), not at load; coop default likewise. */
    @Test
    void wflibReferencesResolveAtLink() {
        Path dir = copy();
        String ref = BASE + "mineassault/matest/rounds/ref_ball.json";
        edit(ref, o -> o.addProperty("variant", "wflib:5.56x45/late")).accept(dir);
        Content c = PackLoader.load(null, dir, MODS);
        String problem = "matest.base: mineassault/matest/rounds/ref_ball.json: variant: wflib:5.56x45/late unknown (no"
                + " pack round, not in WFLib)";
        assertTrue(c.unlinked().refs().contains(new Content.WflibRef(problem, rl("wflib:5.56x45/late"), false)),
                c.unlinked().refs().toString());
        assertFalse(c.guns().get(rl("matestg:launcher")).coopReload(), "coop default waits for link");
        PackException e = assertThrows(PackException.class, () -> PackLoader.link(c));
        assertEquals(List.of(problem), e.problems());
        Content linked = PackLoader.link(PackLoader.load(null, PACKS, MODS));
        assertNull(linked.unlinked());
        assertThrows(IllegalStateException.class, () -> PackLoader.link(linked));
    }

    /** Pack id already registered (here the catalogue) => entry on the def file naming both sources. */
    @Test
    void duplicateAmmoIdNamesTheDefFileAndBothSources() {
        Path dir = copy();
        copyFile(R556, BASE + "mineassault/wflib/rounds/5.56x45/ball.json", false).accept(dir);
        Content c = PackLoader.link(PackLoader.load(null, dir, ns -> false));
        PackException e = assertThrows(PackException.class, () -> PackLoader.registerAmmo(c));
        assertTrue(e.problems().contains("matest.base: mineassault/wflib/rounds/5.56x45/ball.json: variant"
                + " wflib:5.56x45/ball: registered by matest.base and by wflib"), e.problems().toString());
    }

    /** WFLib refusals (duplicate id from another mod, registry frozen: this JUnit game) => one entry per def file. */
    @Test
    void ammoRefusalNamesTheDefFile() {
        PackException e = assertThrows(PackException.class, () -> PackLoader.registerAmmo(load(copy())));
        assertTrue(e.problems().contains("matest.base: mineassault/matest/rounds/r556.json: variant matest:r556 from"
                + " matest.base: registry frozen at item registration"), e.problems().toString());
        assertTrue(e.problems().contains("matest.base: mineassault/matest/calibres/12g.json: calibre matest:12g from"
                + " matest.base: registry frozen at item registration"), e.problems().toString());
        assertEquals(16, e.problems().size(), "11 variants + 5 calibres; the reference registers nothing");
    }

    /** Two packs name one variant's sound: first pack (dir order) wins per key, other keys merge. */
    @Test
    void referenceSoundsFirstPackWins() {
        Path dir = copy();
        write("aaa/pack.mcmeta", MCMETA.formatted("aaa", ",\"requires\":[\"matest.base\"]")).accept(dir);
        write("aaa/mineassault/aaa/rounds/b.json", "{\"variant\":\"wflib:5.56x45/ball\",\"sounds\":{\"impact\":"
                + "{\"event\":\"matest:round.impact\",\"range\":3},\"flyby\":{\"event\":\"matest:round.impact\"}}}")
                .accept(dir);
        Map<String, GunDef.Sound> s = load(dir).roundSounds().get(rl("wflib:5.56x45/ball"));
        assertEquals(3f, s.get("impact").range(), "aaa sorts first");
        assertEquals(Set.of("impact", "flyby"), s.keySet());
    }

    /** Pack B's tag nests pack C's: B requires C; A (gun) requires only B. */
    @Test
    void nestedTagChargedToItsPack() {
        Path dir = copy();
        write("matest_c/pack.mcmeta", MCMETA.formatted("matest.c", ",\"requires\":[\"matest.base\"]")).accept(dir);
        write("matest_c/mineassault/matestc/tags/x.json", "{\"values\":[\"matest:stanag\"]}").accept(dir);
        write(TAG, "{\"values\":[\"#matestc:x\"]}").accept(dir);
        edit(BASE + "pack.mcmeta", o -> o.getAsJsonObject("mineassault").add("requires",
                JsonParser.parseString("[\"matest.c\"]"))).accept(dir);
        assertEquals(List.of(rl("matest:stanag")), load(dir).guns().get(rl("matestg:rifle")).magazines());
    }

    /** Pack sorted first ships the same model path: the def's own pack owns it, no requires error. */
    @Test
    void ownPackOwnsSharedAssetPath() {
        Path dir = copy();
        write("aaa/pack.mcmeta", MCMETA.formatted("aaa", "")).accept(dir);
        copyFile(GUNS + "assets/matestg/models/rifle.gltf", "aaa/assets/matestg/models/rifle.gltf", false).accept(dir);
        assertEquals(25, load(dir).defCount());
    }

    @Test
    void reticleFields() {
        AttachmentDef.Sight plain = load(PACKS).attachments().get(rl("matest:red_dot")).sight();
        assertNull(plain.reticle());
        assertEquals(AttachmentDef.Sight.RETICLE_SIZE_MOA, plain.reticleSize());
        assertEquals(AttachmentDef.Sight.WHITE, plain.reticleColor());
        Path dir = copy();
        edit(RED_DOT, o -> {
            JsonObject sight = o.getAsJsonObject("sight");
            sight.addProperty("reticle", "mineassault:textures/reticle/red_dot.png");
            sight.addProperty("reticleSize", 8);
            sight.addProperty("reticleColor", "#20ff40");
        }).accept(dir);
        AttachmentDef.Sight s = load(dir).attachments().get(rl("matest:red_dot")).sight();
        assertEquals(rl("mineassault:textures/reticle/red_dot.png"), s.reticle(), "built-in reticle resolves");
        assertEquals(8F, s.reticleSize());
        assertEquals(0x20ff40, s.reticleColor());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void rejects(Case c) {
        Path dir = copy();
        c.mutate.accept(dir);
        PackException e = assertThrows(PackException.class,
                () -> PackLoader.checkWarheads(load(dir), WarheadRegistry::exists));
        String pack = c.where.startsWith(GUNS) ? "matest.guns" : c.where.startsWith(BASE) ? "matest.base" : "";
        String file = c.where.contains("/") ? c.where.substring(c.where.indexOf('/') + 1) : c.where;
        String prefix = pack.isEmpty() ? file : pack + ": " + file;
        assertTrue(e.problems().stream().anyMatch(p -> p.startsWith(prefix) && p.contains(c.expect)),
                () -> "expected '" + prefix + "' ... '" + c.expect + "' in:\n" + String.join("\n", e.problems()));
        assertTrue(e.getMessage().contains(c.expect));
    }

    // ------------------------------------------------------------------ fixture helpers

    Path copy() {
        Path dir = tmp.resolve("packs");
        if (!Files.exists(dir)) {
            try (Stream<Path> s = Files.walk(PACKS)) {
                for (Path p : s.toList()) {
                    Path t = dir.resolve(PACKS.relativize(p).toString());
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(t);
                    } else {
                        Files.copy(p, t);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return dir;
    }

    static JsonObject guided(JsonObject gun) {
        return gun.getAsJsonObject("guided");
    }

    static String read(String file) {
        try {
            return Files.readString(PACKS.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static JsonObject effect0(JsonObject round) {
        return round.getAsJsonArray("effects").get(0).getAsJsonObject();
    }

    static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    /** Sounds dropped: an explosive round has none. */
    static void explosive(JsonObject round, JsonObject explosive) {
        round.remove("sounds");
        round.add("explosive", explosive);
    }

    static JsonObject anim(JsonObject gun, String action) {
        return gun.getAsJsonObject("animations").getAsJsonObject(action);
    }

    static JsonObject sound(JsonObject gun, String key) {
        return gun.getAsJsonObject("sounds").getAsJsonObject(key);
    }

    static JsonObject placement(JsonObject gun) {
        return gun.getAsJsonObject("slots").getAsJsonObject("sight").getAsJsonObject("placement")
                .getAsJsonObject("matest:red_dot");
    }

    static Consumer<Path> edit(String file, Consumer<JsonObject> f) {
        return dir -> {
            try {
                Path p = dir.resolve(file);
                JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
                f.accept(o);
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(o));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    static Consumer<Path> write(String file, String text) {
        return dir -> {
            try {
                Files.createDirectories(dir.resolve(file).getParent());
                Files.writeString(dir.resolve(file), text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    static Consumer<Path> del(String file) {
        return dir -> {
            try {
                Files.delete(dir.resolve(file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    static Consumer<Path> move(String from, String to) {
        return dir -> {
            try {
                Files.createDirectories(dir.resolve(to).getParent());
                Files.move(dir.resolve(from), dir.resolve(to));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** {@code resize}: target becomes a 2x2 PNG. */
    static Consumer<Path> copyFile(String from, String to, boolean resize) {
        return dir -> {
            try {
                byte[] b = Files.readAllBytes(dir.resolve(from));
                if (resize) {
                    b[19] = 2;
                }
                Files.createDirectories(dir.resolve(to).getParent());
                Files.write(dir.resolve(to), b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    static void zip(Path dir, Path out) throws IOException {
        try (OutputStream os = Files.newOutputStream(out); ZipOutputStream z = new ZipOutputStream(os);
             Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                z.putNextEntry(new ZipEntry(dir.relativize(p).toString().replace('\\', '/')));
                z.write(Files.readAllBytes(p));
                z.closeEntry();
            }
        }
    }
}
