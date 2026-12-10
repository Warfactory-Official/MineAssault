package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.Flashlight;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.GunOperation;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RigValidatorTest {
    private static final Content CONTENT = PackTestHost.load(List.of(), PackLoaderTest.PACKS, PackLoaderTest.MODS);

    private static SemanticRig rig(RigRole... roles) {
        JsonObject gltf = new JsonObject();
        JsonArray nodes = new JsonArray();
        for (int i = 0; i < roles.length; i++) {
            RigRole role = roles[i];
            JsonObject node = new JsonObject(), extras = new JsonObject();
            node.addProperty("name", "unrelated_name_" + i);
            extras.addProperty("mineassaultRole", role.key());
            node.add("extras", extras);
            JsonArray position = new JsonArray();
            position.add(0);
            position.add(role == RigRole.SIGHT_REAR || role == RigRole.SIGHT_FRONT ? 1 : 0);
            position.add(role == RigRole.MUZZLE || role == RigRole.SIGHT_FRONT ? -1 : 0);
            node.add("translation", position);
            nodes.add(node);
        }
        gltf.add("nodes", nodes);
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static SemanticRig gunRig(GunDef gun, RigRole... roles) {
        return gunRig(gun, false, roles);
    }

    private static SemanticRig gunRig(GunDef gun, boolean light, RigRole... roles) {
        JsonObject gltf = new JsonObject();
        JsonArray nodes = new JsonArray();
        int index = 0;
        for (RigRole role : roles) {
            JsonObject node = new JsonObject(), extras = new JsonObject();
            node.addProperty("name", "role_node_" + index++);
            extras.addProperty("mineassaultRole", role.key());
            node.add("extras", extras);
            JsonArray translation = new JsonArray();
            translation.add(0);
            translation.add(role == RigRole.SIGHT_REAR || role == RigRole.SIGHT_FRONT ? 1 : 0);
            translation.add(role == RigRole.MUZZLE || role == RigRole.SIGHT_FRONT ? -1 : 0);
            node.add("translation", translation);
            nodes.add(node);
        }
        Set<String> addedRails = new HashSet<>();
        for (var entry : gun.slots().entrySet()) {
            String interfaceId = entry.getValue().rail() == null ? entry.getKey().key() : entry.getValue().rail();
            if (entry.getValue().rail() == null) {
                JsonObject node = new JsonObject(), extras = new JsonObject();
                node.addProperty("name", "socket_" + interfaceId);
                extras.addProperty("mineassaultRole", RigRole.MOUNT_SOCKET.key());
                extras.addProperty("mineassaultInterface", interfaceId);
                node.add("extras", extras);
                nodes.add(node);
            } else if (addedRails.add(interfaceId)) {
                addInterfaceNode(nodes, "rail_start_" + interfaceId, RigRole.RAIL_START, interfaceId, 0);
                addInterfaceNode(nodes, "rail_end_" + interfaceId, RigRole.RAIL_END, interfaceId, -1);
            }
        }
        if (light) {
            addInterfaceNode(nodes, "light", RigRole.FLASHLIGHT, "light", 0);
        }
        gltf.add("nodes", nodes);
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static GunDef withOperations(GunDef gun, GunOperation... operations) {
        return new GunDef(gun.id(), gun.display(), gun.feed(), gun.action(), gun.fireModes(), gun.burst(), gun.rpm(),
                gun.velocityFactor(), gun.damageFactor(), gun.barrelMm(), gun.spread(), gun.recoil(), gun.ads(),
                gun.hide(), gun.rails(), gun.slots(), gun.animations(), gun.sounds(), gun.massKg(), gun.coopReload(),
                gun.bipod(), gun.poseSet(), gun.flash(), gun.parts(), gun.effects(), gun.crosshair(), gun.magazines(),
                gun.mechanics(), gun.disposable(), gun.sprint(), gun.pose(), gun.semanticRig(),
                gun.layers(), gun.massProperties(), List.of(operations), gun.animationFamily(), gun.commits(), gun.tails(), gun.barrel(), gun.cycle());
    }

    private static GunDef withFlashlight(GunDef gun) {
        GunDef.Parts p = gun.parts();
        return new GunDef(gun.id(), gun.display(), gun.feed(), gun.action(), gun.fireModes(), gun.burst(), gun.rpm(),
                gun.velocityFactor(), gun.damageFactor(), gun.barrelMm(), gun.spread(), gun.recoil(), gun.ads(),
                gun.hide(), gun.rails(), gun.slots(), gun.animations(), gun.sounds(), gun.massKg(), gun.coopReload(),
                gun.bipod(), gun.poseSet(), gun.flash(), new GunDef.Parts(p.camera(), p.roundNodes(), p.shellNodes(),
                p.magazineRender(), p.laser(), Flashlight.DEFAULT, p.jiggle()), gun.effects(), gun.crosshair(), gun.magazines(),
                gun.mechanics(), gun.disposable(), gun.sprint(), gun.pose(), gun.semanticRig(),
                gun.layers(), gun.massProperties(), gun.operations(), gun.animationFamily(), gun.commits(), gun.tails(), gun.barrel(), gun.cycle());
    }

    private static void addInterfaceNode(JsonArray nodes, String name, RigRole role, String id, float z) {
        JsonObject node = new JsonObject(), extras = new JsonObject();
        node.addProperty("name", name);
        JsonArray translation = new JsonArray();
        translation.add(0); translation.add(0); translation.add(z);
        node.add("translation", translation);
        extras.addProperty("mineassaultRole", role.key());
        extras.addProperty("mineassaultInterface", id);
        node.add("extras", extras);
        nodes.add(node);
    }

    private static boolean mentions(List<String> errors, String part) {
        return errors.stream().anyMatch(s -> s.contains(part));
    }

    @Test
    void railWithoutEyeNeedsCheek() {
        var carbine = CONTENT.guns().get(PackLoaderTest.rl("matestg:carbine"));
        RigRole[] base = {RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT, RigRole.SIGHT_REAR,
                RigRole.SIGHT_FRONT, RigRole.MAG_SOCKET};
        assertTrue(mentions(RigValidator.gun(carbine, gunRig(carbine, base), false), "cheek required because rail"));
        RigRole[] cheek = Arrays.copyOf(base, base.length + 1);
        cheek[base.length] = RigRole.CHEEK;
        assertFalse(mentions(RigValidator.gun(carbine, gunRig(carbine, cheek), false), "cheek"));
        var railgun = CONTENT.guns().get(PackLoaderTest.rl("matestg:railgun"));
        assertFalse(mentions(RigValidator.gun(railgun, gunRig(railgun, base), false), "cheek"), "rail eye set");
    }

    /** CHEEK_END: needs CHEEK, its parent, >= one 10 mm notch away. */
    @Test
    void cheekEndRange() {
        var carbine = CONTENT.guns().get(PackLoaderTest.rl("matestg:carbine"));
        float unitsPerMm = 1 / (carbine.metresPerUnit() * 1000);
        assertTrue(cheekErrors(carbine, true, -50 * unitsPerMm, false).isEmpty());
        assertTrue(mentions(cheekErrors(carbine, true, -5 * unitsPerMm, false), "cheek_end under 10.0 mm"));
        assertTrue(mentions(cheekErrors(carbine, true, -50 * unitsPerMm, true), "cheek_end must share cheek's parent"));
        assertTrue(mentions(cheekErrors(carbine, false, -50 * unitsPerMm, false), "cheek required because cheek_end"));
    }

    /** Cheek errors: {@code cheek} (if any) at the origin under node 0, {@code cheek_end} at z under node 0 or 1. */
    private static List<String> cheekErrors(GunDef gun, boolean cheek, float z, boolean split) {
        JsonArray nodes = new JsonArray();
        JsonObject stock = new JsonObject(), other = new JsonObject();
        stock.addProperty("name", "stock");
        other.addProperty("name", "other");
        nodes.add(stock);
        nodes.add(other);
        JsonObject end = new JsonObject(), endExtras = new JsonObject();
        end.addProperty("name", "cheek_end");
        endExtras.addProperty("mineassaultRole", RigRole.CHEEK_END.key());
        end.add("extras", endExtras);
        JsonArray at = new JsonArray();
        at.add(0);
        at.add(0);
        at.add(z);
        end.add("translation", at);
        nodes.add(end);
        JsonArray stockChildren = new JsonArray(), otherChildren = new JsonArray();
        (split ? otherChildren : stockChildren).add(2);
        if (cheek) {
            JsonObject c = new JsonObject(), extras = new JsonObject();
            c.addProperty("name", "cheek");
            extras.addProperty("mineassaultRole", RigRole.CHEEK.key());
            c.add("extras", extras);
            nodes.add(c);
            stockChildren.add(3);
        }
        stock.add("children", stockChildren);
        other.add("children", otherChildren);
        JsonObject gltf = new JsonObject();
        gltf.add("nodes", nodes);
        return RigValidator.gun(gun, SemanticRig.read(gltf, ModelFrames.read(gltf)), false).stream()
                .filter(e -> e.contains("cheek")).toList();
    }

    @Test
    void chamberSeatStaysOffMovingPartsAndExtractorNeedsACylinder() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        assertFalse(mentions(RigValidator.gun(rifle, gunRig(rifle, RigRole.ROOT, RigRole.MUZZLE,
                RigRole.CHAMBER_SEAT, RigRole.BOLT), false), "chamber_seat"));
        JsonObject gltf = com.google.gson.JsonParser.parseString("""
                {"nodes":[{"name":"b","children":[1],"extras":{"mineassaultRole":"bolt"}},
                  {"name":"s","extras":{"mineassaultRole":"chamber_seat"}},
                  {"name":"m","translation":[0,0,-1],"extras":{"mineassaultRole":"muzzle"}}]}
                """).getAsJsonObject();
        assertTrue(mentions(RigValidator.gun(rifle, SemanticRig.read(gltf, ModelFrames.read(gltf)), false),
                "chamber_seat must not ride bolt"));
        assertTrue(mentions(RigValidator.gun(rifle, gunRig(rifle, RigRole.ROOT, RigRole.EXTRACTOR), false),
                "cylinder required because extractor"));
    }

    @Test
    void gunRequirementsFollowFeedAndAuthoredIronSights() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        List<String> errors = RigValidator.gun(rifle, gunRig(rifle, RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE,
                RigRole.GRIP_RIGHT, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT), false);
        assertTrue(mentions(errors, "mag_socket required because feed.type = detachable magazine"));
        assertFalse(mentions(errors, "grip_left"), "the support hand is optional");
        assertFalse(mentions(errors, "butt"), "hold is not declared shoulder");
        SemanticRig complete = gunRig(rifle, RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, RigRole.MAG_SOCKET);
        assertTrue(RigValidator.gun(rifle, complete, false).isEmpty(),
                () -> String.join("; ", RigValidator.gun(rifle, complete, false)));
        assertTrue(mentions(RigValidator.gun(rifle, complete, true), "eject required because accepted ammunition"));

        var launcher = CONTENT.guns().get(PackLoaderTest.rl("matestg:launcher"));
        assertFalse(mentions(RigValidator.gun(launcher, gunRig(launcher, RigRole.ROOT, RigRole.BREECH,
                RigRole.MUZZLE, RigRole.GRIP_RIGHT), false), "mag_socket"),
                "an internal feed needs no detachable magazine socket");
    }

    @Test
    void independentObjectsRequireOnlyTheirInterfaces() {
        var mag = CONTENT.magazines().get(PackLoaderTest.rl("matest:stanag"));
        assertTrue(mentions(RigValidator.magazine(mag, rig(RigRole.ROOT)), "mount"));
        assertTrue(RigValidator.magazine(mag, rig(RigRole.ROOT, RigRole.MOUNT)).isEmpty(),
                "grab becomes required when procedural manipulation is enabled later");
        var optic = CONTENT.attachments().get(PackLoaderTest.rl("matest:optic"));
        assertTrue(mentions(RigValidator.attachment(optic, rig(RigRole.ROOT, RigRole.MOUNT)),
                "has no matching model interface"));
    }

    @Test
    void opticDefinitionChannelsMustMatchSemanticFrames() {
        var optic = DefParser.attachment(PackLoaderTest.rl("test:optic"), JsonParser.parseString("""
                {"slot":"sight","sight":{"zoom":[4],"channels":[
                  {"id":"main","zoom":[4]},{"id":"side","zoom":[1]}]}}
                """), (path, message) -> { });
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"}},
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"eye_main","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"lens_main","translation":[0,0,-1],"mesh":0,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}},
                  {"name":"eye_side","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"side"}},
                  {"name":"lens_side","translation":[0,0,-1],"mesh":1,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"side"}}]}
                """).getAsJsonObject();
        SemanticRig rig = SemanticRig.read(gltf, ModelFrames.read(gltf));
        assertTrue(RigValidator.attachment(optic, rig).isEmpty());
        var mismatched = DefParser.attachment(PackLoaderTest.rl("test:optic"), JsonParser.parseString("""
                {"slot":"sight","sight":{"zoom":[4],"channels":[{"id":"missing","zoom":[4]}]}}
                """), (path, message) -> { });
        assertTrue(RigValidator.attachment(mismatched, rig).stream()
                .anyMatch(error -> error.contains("has no matching model interface")));
    }

    @Test
    void underbarrelSightAndGripsNeedWeaponParentAndLadder() {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"},"children":[1,2,3,5,6]},
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"muzzle","translation":[0,-0.04,-0.3],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"leaf","translation":[-0.05,0.03,0.1],"children":[4]},
                  {"name":"aperture","translation":[0,0.01,0],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"post","translation":[-0.05,0.04,-0.1],"extras":{"mineassaultRole":"sight_front"}},
                  {"name":"grip","extras":{"mineassaultRole":"grip_left"}}]}
                """).getAsJsonObject();
        SemanticRig rig = SemanticRig.read(gltf, ModelFrames.read(gltf));
        var sighted = CONTENT.attachments().get(PackLoaderTest.rl("matest:underbarrel_sighted"));
        assertTrue(RigValidator.attachment(sighted, rig).isEmpty(),
                () -> String.join("; ", RigValidator.attachment(sighted, rig)));
        assertTrue(mentions(RigValidator.attachment(CONTENT.attachments().get(PackLoaderTest.rl("matest:underbarrel")),
                rig), "requires weapon.ads.ladder"));
        assertTrue(mentions(RigValidator.attachment(CONTENT.attachments().get(PackLoaderTest.rl("matest:optic")),
                rig(RigRole.ROOT, RigRole.MOUNT, RigRole.GRIP_RIGHT)), "require weapon"));
        assertFalse(mentions(RigValidator.attachment(CONTENT.attachments().get(PackLoaderTest.rl("matest:optic")),
                rig(RigRole.ROOT, RigRole.MOUNT, RigRole.GRIP_LEFT)), "require weapon"), "grip_left = host hold");
        assertTrue(mentions(RigValidator.attachment(sighted, rig(RigRole.ROOT, RigRole.MOUNT, RigRole.MUZZLE,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT)), "needs a parent"));
    }

    /** SIGHT_LEAF: needs ads.ladder; SIGHT_REAR its direct child (no ads.drum). */
    @Test
    void sightLeafNeedsLadderAndNotchChild() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        GunDef.Ads a = rifle.ads();
        GunDef laddered = withAds(rifle, new GunDef.Ads(a.time(), a.zoom(), a.zeros(),
                PackLoaderTest.rl("wflib:7.62x39/ball")));
        assertTrue(leafErrors(laddered, true).isEmpty(), () -> String.join("; ", leafErrors(laddered, true)));
        assertTrue(mentions(leafErrors(rifle, true), "sight_leaf requires ads.ladder"));
        assertTrue(mentions(leafErrors(laddered, false), "sight_rear must be a child of sight_leaf"));
    }

    /** ads.drum: SIGHT_REAR fixed beside the turning star, never its child. */
    @Test
    void sightDrumKeepsTheApertureOffTheStar() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        GunDef.Ads a = rifle.ads();
        List<Float> turns = a.zeros().stream().map(z -> 0F).toList();
        GunDef drum = withAds(rifle, new GunDef.Ads(a.time(), a.zoom(), a.zeros(),
                PackLoaderTest.rl("wflib:7.62x39/ball"), turns));
        assertTrue(leafErrors(drum, false).isEmpty(), () -> String.join("; ", leafErrors(drum, false)));
        assertTrue(mentions(leafErrors(drum, true), "must not ride sight_leaf"));
    }

    private static List<String> leafErrors(GunDef gun, boolean child) {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"leaf","translation":[0,0.9,-0.8],"extras":{"mineassaultRole":"sight_leaf"}%s},
                  {"name":"notch","translation":[0,0.05,0.55],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"post","translation":[0,0.95,-4],"extras":{"mineassaultRole":"sight_front"}}]}
                """.formatted(child ? ",\"children\":[1]" : "")).getAsJsonObject();
        return RigValidator.gun(gun, SemanticRig.read(gltf, ModelFrames.read(gltf)), false).stream()
                .filter(e -> e.contains("sight_")).toList();
    }

    private static GunDef withAds(GunDef gun, GunDef.Ads ads) {
        return new GunDef(gun.id(), gun.display(), gun.feed(), gun.action(), gun.fireModes(), gun.burst(), gun.rpm(),
                gun.velocityFactor(), gun.damageFactor(), gun.barrelMm(), gun.spread(), gun.recoil(), ads,
                gun.hide(), gun.rails(), gun.slots(), gun.animations(), gun.sounds(), gun.massKg(), gun.coopReload(),
                gun.bipod(), gun.poseSet(), gun.flash(), gun.parts(), gun.effects(), gun.crosshair(), gun.magazines(),
                gun.mechanics(), gun.disposable(), gun.sprint(), gun.pose(), gun.semanticRig(),
                gun.layers(), gun.massProperties(), gun.operations(), gun.animationFamily(), gun.commits(), gun.tails(),
                gun.barrel(), gun.cycle());
    }

    @Test
    void rigidInterfacesRejectNonuniformScaleAndShear() {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"}},
                  {"name":"mount","scale":[1,2,1],"extras":{"mineassaultRole":"mount"}}]}
                """).getAsJsonObject();
        var mag = CONTENT.magazines().get(PackLoaderTest.rl("matest:stanag"));
        var nonuniform = RigValidator.magazine(mag, SemanticRig.read(gltf, ModelFrames.read(gltf)));
        assertTrue(nonuniform.stream().anyMatch(error -> error.contains("nonzero uniform scale")));

        JsonObject sheared = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"}},
                  {"name":"mount","matrix":[1,0,0,0,0.5,0.8660254,0,0,0,0,1,0,0,0,0,1],
                   "extras":{"mineassaultRole":"mount"}}]}
                """).getAsJsonObject();
        var shearErrors = RigValidator.magazine(mag, SemanticRig.read(sheared, ModelFrames.read(sheared)));
        assertTrue(shearErrors.stream().anyMatch(error -> error.contains("axes are not orthogonal")), shearErrors.toString());
    }

    @Test
    void bipodCapabilityRequiresBothSupportContacts() {
        var base = CONTENT.guns().get(PackLoaderTest.rl("matestg:launcher"));
        var bipod = new GunDef(base.id(), base.display(), base.feed(), base.action(),
                base.fireModes(), base.burst(), base.rpm(), base.velocityFactor(), base.damageFactor(), base.barrelMm(), base.spread(),
                base.recoil(), base.ads(), base.hide(), base.rails(), base.slots(), base.animations(),
                base.sounds(), base.massKg(), base.coopReload(), true, base.poseSet(), base.flash(), base.parts(),
                base.effects(), base.crosshair(), base.magazines(), base.mechanics(), base.disposable(), base.sprint(),
                base.pose(), base.semanticRig(), base.layers(), base.massProperties(),
                List.of(GunOperation.SINGLE_ROUND_LOAD), base.animationFamily(), base.commits(), base.tails(), base.barrel(), base.cycle());
        var incomplete = RigValidator.gun(bipod,
                rig(RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT, RigRole.BIPOD,
                        RigRole.LOAD_SOCKET, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT), false);
        assertTrue(mentions(incomplete, "bipod_left_contact required because bipod = true"));
        assertTrue(mentions(incomplete, "bipod_right_contact required because bipod = true"));
        assertTrue(RigValidator.gun(bipod, rig(RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.BIPOD, RigRole.BIPOD_LEFT_CONTACT, RigRole.BIPOD_RIGHT_CONTACT, RigRole.LOAD_SOCKET,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT), false).isEmpty());
    }

    @Test
    void explicitOperationsRequireTheirFramesAndFramesRequireOperationDeclarations() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        var pumpOperation = withOperations(rifle, GunOperation.PUMP);
        var missingContact = RigValidator.gun(pumpOperation, gunRig(rifle, RigRole.ROOT, RigRole.BREECH,
                RigRole.MUZZLE, RigRole.GRIP_RIGHT, RigRole.MAG_SOCKET, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT,
                RigRole.PUMP), false);
        assertTrue(mentions(missingContact, "pump_grab required because operations includes 'pump'"));
        assertTrue(mentions(missingContact, "complete role pair pump/pump_grab"));

        var completePumpRig = gunRig(rifle, RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.MAG_SOCKET, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, RigRole.PUMP, RigRole.PUMP_GRAB);
        assertTrue(RigValidator.gun(pumpOperation, completePumpRig, false).isEmpty(),
                () -> String.join("; ", RigValidator.gun(pumpOperation, completePumpRig, false)));
        assertTrue(mentions(RigValidator.gun(rifle, completePumpRig, false),
                "requires operations entry 'pump'"));

        var launcher = CONTENT.guns().get(PackLoaderTest.rl("matestg:launcher"));
        var singleLoad = withOperations(launcher, GunOperation.SINGLE_ROUND_LOAD);
        var loadRig = gunRig(launcher, RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.LOAD_SOCKET, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT);
        var undeclared = withOperations(launcher);
        assertTrue(mentions(RigValidator.gun(undeclared, loadRig, false),
                "feed.type = internal with perRound = true requires operations entry 'single_round_load'"),
                () -> String.join("; ", RigValidator.gun(undeclared, loadRig, false)));
        assertTrue(RigValidator.gun(singleLoad, loadRig, false).isEmpty(),
                () -> String.join("; ", RigValidator.gun(singleLoad, loadRig, false)));
    }

    @Test
    void gunFlashlightAndItsFramesRequireEachOther() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        var lit = withFlashlight(rifle);
        RigRole[] roles = {RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT, RigRole.MAG_SOCKET,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT};
        assertTrue(mentions(RigValidator.gun(lit, gunRig(lit, roles), false),
                "flashlight needs at least one flashlight interface frame"));
        var framed = gunRig(lit, true, roles);
        assertTrue(RigValidator.gun(lit, framed, false).isEmpty(),
                () -> String.join("; ", RigValidator.gun(lit, framed, false)));
        assertTrue(mentions(RigValidator.gun(rifle, framed, false),
                "flashlight interface frames require a flashlight definition"));
    }

    @Test
    void grenadeNeedsGripAndPinAndAPairedSpoon() {
        assertTrue(RigValidator.grenade(rig(RigRole.ROOT, RigRole.GRIP_RIGHT, RigRole.PIN)).isEmpty());
        assertTrue(RigValidator.grenade(rig(RigRole.ROOT, RigRole.GRIP_RIGHT, RigRole.PIN, RigRole.SPOON,
                RigRole.SPOON_RELEASED)).isEmpty());
        assertFalse(RigValidator.grenade(rig(RigRole.ROOT, RigRole.GRIP_RIGHT)).isEmpty());
        assertTrue(RigValidator.grenade(rig(RigRole.ROOT, RigRole.GRIP_RIGHT, RigRole.PIN, RigRole.SPOON)).stream()
                .anyMatch(e -> e.contains("pair")));
    }
}
