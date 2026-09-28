package com.wf.mineassault.pack;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.wflib.round.effect.ImpactTrigger;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
        return PackLoader.load(dir, MODS);
    }

    static ResourceLocation rl(String s) {
        return ResourceLocation.parse(s);
    }

    @Test
    void loadsTestPacks() {
        Content c = load(PACKS);
        assertEquals(List.of("matest.base", "matest.guns"), c.packs().stream().map(ContentPack::id).toList());
        assertEquals(List.of("matest.base"), c.packs().get(1).requires());
        assertEquals(10, c.rounds().size());
        assertEquals(3, c.magazines().size());
        assertEquals(8, c.guns().size());
        assertEquals(7, c.attachments().size());
        assertTrue(c.packs().get(0).sha256().matches("[0-9a-f]{64}"));
        assertEquals(Set.of(rl("matestg:spread")), c.poseSets().keySet());
        assertEquals(rl("matestg:spread"), c.guns().get(rl("matestg:carbine")).poseSet());
        assertEquals(rl("mineassault:minigun"), c.guns().get(rl("matestg:lmg")).poseSet());
        assertEquals(rl("mineassault:rifle_default"), c.guns().get(rl("matestg:rifle")).poseSet());

        RoundDef r = c.rounds().get(rl("matest:r556"));
        assertEquals(0xff8000, r.tracer());
        assertEquals(0f, r.drag());
        assertEquals(9.8f, r.gravity());
        assertEquals(1, r.pellets());
        assertNull(r.explosive());
        assertEquals(-1, c.rounds().get(rl("matest:r556_ap")).tracer());
        assertEquals(new RoundDef.Pierce(2, 0.3f), c.rounds().get(rl("matest:r556_ap")).pierce());
        assertEquals(new RoundDef.Motor(200, 0.5f), c.rounds().get(rl("matest:rocket")).motor());
        assertEquals(List.of(), r.effects());
        assertEquals(List.of(new RoundDef.Effect(rl("wflib:ignite"), ImpactTrigger.HIT, 1f, obj("{\"seconds\":3}"))),
                c.rounds().get(rl("matest:fx_ignite")).effects());
        assertEquals(List.of(new RoundDef.Effect(rl("wflib:explode"), ImpactTrigger.BLOCK, 1f,
                obj("{\"warhead\":\"wflib:standard\",\"size\":3}"))), c.rounds().get(rl("matest:fx_explode")).effects());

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
        assertEquals(0.5f, rifle.sounds().get("casing").delay());
        assertEquals(RoundDef.Casing.RIFLE, r.casing());
        assertEquals(RoundDef.Casing.NONE, c.rounds().get(rl("matest:r556_ap")).casing(), "absent casing => none");
        assertEquals(Set.of("impact", "impact.stone", "crack", "flyby"), r.sounds().keySet());
        assertEquals(24f, r.sounds().get("crack").range());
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
    void missingDirIsEmpty() {
        assertSame(Content.EMPTY, load(tmp.resolve("absent")));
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
                        "calibre: no round of calibre matest:none"),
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
                        LAUNCHER, "feed.internal calibre matest:none: no round of calibre"),
                new Case("pose set", edit(RIFLE, o -> o.add("thirdPerson", obj("{\"animation\":\"mineassault:nope\"}"))),
                        RIFLE, "thirdPerson.animation: unknown pose set mineassault:nope"),
                new Case("bad clip", edit(RIFLE, o -> anim(o, "fire").addProperty("clip", "nope")), RIFLE,
                        "animations.fire[0]: clip 'nope' not in model"),
                new Case("bad action", edit(RIFLE, o -> o.getAsJsonObject("animations").add("dance", anim(o, "fire"))),
                        RIFLE, "animations key: \"dance\" not in"),
                new Case("end before start", edit(RIFLE, o -> anim(o, "fire").addProperty("start", 5)), RIFLE,
                        "animations.fire[0]: end < start"),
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
                new Case("lang", edit(BASE + "assets/matest/lang/en_us.json", o -> o.remove("item.matest.r556")), R556,
                        "lang key item.matest.r556 missing"),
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
                new Case("texture slot", edit(GUNS + "assets/matestg/models/rifle.gltf", o -> o.getAsJsonArray("materials")
                        .get(0).getAsJsonObject().add("extras", obj("{\"textureSlot\":\"player_tail\"}"))), RIFLE,
                        "texture slot 'player_tail' unknown"),
                new Case("potion trigger", edit(FX_DAMAGE, o -> o.add("effects", JsonParser.parseString(
                        "[{\"id\":\"mineassault:potion\",\"on\":\"block\",\"effect\":\"minecraft:slowness\"}]"))),
                        FX_DAMAGE, "on hit only"),
                new Case("casing kind", edit(R556, o -> o.addProperty("casing", "brass")), R556,
                        "casing: \"brass\" not in [none, pistol, rifle, large, shotshell]"),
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
                        "slots.magnifier.accepts matest:magnifier: mount length 0.0 mm off rail top (200.0 mm)"),
                new Case("mount past rail", edit(MAGNIFIER, o -> o.add("mount", obj("{\"length\":201}"))), CARBINE,
                        "slots.magnifier.accepts matest:magnifier: mount length 201.0 mm off rail top (200.0 mm)"),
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
                new Case("not a pack", write("stray.txt", "x"), "stray.txt", "not a pack"));
    }

    @Test
    void baselineCopyLoads() {
        assertEquals(28, load(copy()).defCount());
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
        assertEquals(28, load(dir).defCount());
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
