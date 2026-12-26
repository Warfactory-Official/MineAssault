package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.wflib.backpack.api.WornGear;

import com.google.gson.JsonParser;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.mineassault.pack.def.*;
import com.wf.mineassault.wear.GunClass;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.armor.api.ArmorSounds;
import com.wf.wflib.armor.api.ArmorSpec;
import com.wf.wflib.armor.api.ArmorUnits;
import com.wf.wflib.armor.api.ProtectionType;
import com.wf.wflib.barrel.api.BarrelSpec;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.recoil.api.RecoilProfile;
import com.wf.wflib.recoil.api.RecoilResponse;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class DefParserTest {
    @Test
    void opticChannelsKeepGameplaySettingsInDefinitionData() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        AttachmentDef optic = DefParser.attachment(Ids.parse("test:optic"), JsonParser.parseString("""
                {"slot":"sight","sight":{"zoom":[4],"zeros":[100,300],"channels":[
                  {"id":"main","zoom":[6.5,1.35],"pip":true},
                  {"id":"side","zoom":[1],"pip":false,
                   "reticle":"test:textures/reticle/side.png","misalignment":[0.1,-0.05]}]}}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals("main", optic.sight(0).channelId());
        assertEquals(List.of(6.5F, 1.35F), optic.sight(0).zoom());
        assertTrue(optic.sight(0).pip());
        assertEquals("side", optic.sight(1).channelId());
        assertFalse(optic.sight(1).pip());
        assertEquals(0.1F, optic.sight(1).misalignmentYaw());
        assertEquals(-0.05F, optic.sight(1).misalignmentPitch());
        assertEquals(List.of(100F, 300F), optic.sight(1).zeros());
    }

    @Test
    void attachmentMassPropertiesReadSiCenterAndPrincipalMoments() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        AttachmentDef optic = DefParser.attachment(Ids.parse("test:scope"), JsonParser.parseString("""
                {"slot":"sight","massKg":0.65,"centerOfMass":[0,0.03,-0.04],
                 "inertia":[0.018,0.021,0.006]}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(0.65F, optic.massProperties().massKg());
        assertEquals(0.03F, optic.massProperties().centerOfMass().y());
        assertEquals(0.021F, optic.massProperties().principalInertia().y());
    }

    @Test
    void massPropertiesMustIncludeCenterAndInertiaAndBePhysicallyPossible() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        DefParser.attachment(Ids.parse("test:bad_scope"), JsonParser.parseString("""
                {"slot":"sight","massKg":0.65,"inertia":[0.001,0.001,0.01]}
                """), sink);
        assertTrue(errors.stream().anyMatch(error -> error.contains("centerOfMass and inertia")), errors.toString());

        errors.clear();
        DefParser.attachment(Ids.parse("test:bad_tensor"), JsonParser.parseString("""
                {"slot":"sight","massKg":0.65,"centerOfMass":[0,0,0],"inertia":[0.001,0.001,0.01]}
                """), sink);
        assertTrue(errors.stream().anyMatch(error -> error.contains("triangle inequalities")), errors.toString());
    }

    @Test
    void endlessEnergyFeedNeverRunsDryAndNeedsARound() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        String gun = """
                {"feed":{"energy":{"endless":true%s}},"fireModes":["semi"],"rpm":600,"action":"open",
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":1}
                """;
        GunDef def = DefParser.gun(Ids.parse("test:e"), JsonParser.parseString(gun.formatted(",\"round\":\"test:arc\"")), sink).def();
        assertTrue(errors.isEmpty(), errors.toString());
        assertTrue(((GunDef.Feed.Cell) def.feed()).endless());
        GunState s = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY, def.fireModes().getFirst(), Map.of());
        assertEquals(1, GunLogic.roundsLeft(def, s));
        for (int i = 0; i < 50; i++) {
            GunLogic.Shot shot = GunLogic.fire(def, s, 0, i, false);
            s = shot.after();
        }
        assertEquals(1, GunLogic.roundsLeft(def, s));
        DefParser.gun(Ids.parse("test:e"), JsonParser.parseString(gun.formatted("")), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("endless needs a round")), errors.toString());
    }

    @Test
    void barrelParsesThroughTheWflibCodec() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        String gun = """
                {"feed":{"magazine":{"accepts":["test:mag"]}},"fireModes":["auto"],"rpm":600,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":4%s}
                """;
        var plain = DefParser.gun(Ids.parse("test:b"), JsonParser.parseString(gun.formatted("")), sink);
        assertEquals(BarrelSpec.DEFAULT, plain.def().barrel());
        var qc = DefParser.gun(Ids.parse("test:b"), JsonParser.parseString(
                gun.formatted(",\"barrel\":{\"type\":\"test:mg\",\"perShot\":5,\"swap\":{\"coop\":1}}")), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(5, qc.def().barrel().perShot());
        assertEquals(1, qc.def().barrel().swap().coop());
        assertTrue(qc.def().barrel().quickChange());
        DefParser.gun(Ids.parse("test:b"), JsonParser.parseString(
                gun.formatted(",\"barrel\":{\"max\":5}")), sink);
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("barrel")), errors.toString());
    }

    @Test
    void maintenanceFamilyAndSuppressorDurabilityParse() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        String gun = """
                {"feed":{"magazine":{"accepts":["test:mag"]}},"fireModes":["auto"],"rpm":600,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":4%s}
                """;
        var g = DefParser.gun(Ids.parse("test:m"), JsonParser.parseString(gun.formatted(
                ",\"maintenance\":{\"class\":\"rifle_blowback\",\"wear\":0.5,\"swimRate\":0,\"modularBarrel\":true,"
                        + "\"parts\":{\"spring\":{\"dp\":20,\"curve\":{\"ok\":0.5}}}}")), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        Maintenance.Authored m = g.maintenance();
        assertEquals(GunClass.RIFLE_BLOWBACK, m.gunClass());
        assertEquals(0.5F, m.wear());
        assertEquals(0F, m.swimRate());
        assertNull(m.rainRate());
        assertTrue(m.modularBarrel());
        assertEquals(20F, m.parts().get(PartRole.SPRING).dp());
        assertEquals(0.5F, m.parts().get(PartRole.SPRING).curve().ok());
        Maintenance r = Maintenance.resolve(g.def(), g.def().id(), null, Maintenance.Authored.NONE, m, null);
        assertEquals(GunClass.RIFLE_BLOWBACK.roles, r.parts().keySet());
        assertEquals(20, r.parts().get(PartRole.SPRING).dp());
        assertEquals(Maintenance.RAIN, r.rainRate());
        DefParser.gun(Ids.parse("test:m"), JsonParser.parseString(gun.formatted(
                ",\"maintenance\":{\"parts\":{\"receiver\":{}}}")), sink);
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("maintenance.parts")), errors.toString());
        errors.clear();
        FamilyDef f = DefParser.family(Ids.parse("test:f"), JsonParser.parseString(
                "{\"name\":\"F\",\"members\":[\"test:a\",\"test:b\"],\"maintenance\":{\"wear\":0.1}}"), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(List.of(Ids.parse("test:a"), Ids.parse("test:b")), f.members());
        assertEquals(0.1F, f.maintenance().wear());
        DefParser.family(Ids.parse("test:f"), JsonParser.parseString("{\"name\":\"F\",\"members\":[]}"), sink);
        assertFalse(errors.isEmpty(), "empty members");
        errors.clear();
        AttachmentDef can = DefParser.attachment(Ids.parse("test:can"), JsonParser.parseString(
                "{\"slot\":\"barrel\",\"suppressor\":true,\"durability\":{\"dp\":400}}"), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(new AttachmentDef.Durability(400, AttachmentDef.Durability.SUPPRESSOR.wear()), can.durability());
        AttachmentDef plain = DefParser.attachment(Ids.parse("test:can2"), JsonParser.parseString(
                "{\"slot\":\"barrel\",\"suppressor\":true}"), sink);
        assertEquals(AttachmentDef.Durability.SUPPRESSOR, plain.durability());
        DefParser.attachment(Ids.parse("test:grip"), JsonParser.parseString(
                "{\"slot\":\"grip\",\"durability\":{}}"), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("durability without suppressor")), errors.toString());
    }

    @Test
    void reloadCommitInsideItsClipOnly() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        String gun = """
                {"feed":{"magazine":{"accepts":["test:mag"]}},"fireModes":["auto"],"rpm":600,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":4,
                 "animations":{"reloadTactical":[{"clip":"r","start":0,"end":1},{"clip":"r","start":1,"end":2,"speed":2}]},
                 "commit":%s}
                """;
        var parsed = DefParser.gun(Ids.parse("test:c"), JsonParser.parseString(
                gun.formatted("{\"reloadTactical\":1.4}")), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(1.4F, parsed.def().commits().get(GunAction.RELOAD_TACTICAL));
        DefParser.gun(Ids.parse("test:c"), JsonParser.parseString(
                gun.formatted("{\"reloadTactical\":1.6,\"unload\":0.2}")), sink);
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("commit.reloadTactical: past")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("commit.unload: only")), errors.toString());
    }

    @Test
    void persistentAnimationLayerParsesEnterLoopExitAndActivation() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var parsed = DefParser.gun(Ids.parse("test:rotary"), JsonParser.parseString("""
                {"feed":{"internal":{"capacity":1,"calibres":["test:round"]}},
                 "fireModes":["auto"],"rpm":700,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":4,
                 "layers":{"firing":{"enter":{"clip":"spin_up","start":0,"end":0.2},
                   "loop":{"clip":"spin","start":0,"end":1},
                   "exit":{"clip":"spin_down","start":0,"end":0.3},
                   "activation":"trigger_held","blend":"additive","fadeIn":0.15,"fadeOut":0.4}}}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        GunDef.AnimationLayer firing = parsed.def().layers().get("firing");
        assertEquals("spin_up", firing.enter().clip());
        assertEquals("spin", firing.loop().clip());
        assertEquals("spin_down", firing.exit().clip());
        assertEquals(GunDef.LayerActivation.TRIGGER_HELD, firing.activation());
        assertEquals(GunDef.LayerBlend.ADDITIVE, firing.blend());
        assertEquals(0.15F, firing.fadeIn());
        assertEquals(0.4F, firing.fadeOut());
    }

    @Test
    void mechanicalOperationsAreExplicitUniqueCapabilities() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var parsed = DefParser.gun(Ids.parse("test:pump"), JsonParser.parseString("""
                {"feed":{"internal":{"capacity":4,"calibres":["test:round"],"perRound":false}},
                 "fireModes":["semi"],"rpm":60,
                 "spread":{"stand":0,"kneel":0,"prone":0,"move":0,"ads":0},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":3,"operations":["pump","charging_handle"],
                 "animationFamily":"mwwarzone:ak"}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(List.of(GunOperation.PUMP, GunOperation.CHARGING_HANDLE), parsed.def().operations());
        assertEquals(Ids.parse("mwwarzone:ak"), parsed.def().animationFamily());

        errors.clear();
        DefParser.gun(Ids.parse("test:duplicate"), JsonParser.parseString("""
                {"feed":{"internal":{"capacity":4,"calibres":["test:round"],"perRound":false}},
                 "fireModes":["semi"],"rpm":60,
                 "spread":{"stand":0,"kneel":0,"prone":0,"move":0,"ads":0},
                 "recoil":{"mechanism":"direct_gas"},
                 "ads":{"time":0.2},"massKg":3,"operations":["pump","pump"]}
                """), sink);
        assertTrue(errors.stream().anyMatch(error -> error.contains("operations: duplicates")), errors.toString());
    }

    @Test
    void reusableMotionDescriptorReferencesExternalClipWindow() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var motion = DefParser.motion(Ids.parse("mwwarzone:motions/ak_inspect"),
                JsonParser.parseString("""
                        {"family":"mwwarzone:ak","action":"inspect",
                         "model":"mwwarzone:models/warzone0.1/motions/ak_inspect.glb",
                         "clip":"inspect","start":0,"end":6.416663,"speed":1.2}
                        """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(Ids.parse("mwwarzone:ak"), motion.family());
        assertEquals(GunAction.INSPECT, motion.action());
        assertEquals(6.416663F, motion.end(), 1e-6F);
        assertEquals(5.347219F, motion.duration(), 1e-4F);
        assertEquals("@motion/mwwarzone:motions/ak_inspect", motion.clipKey());
    }

    @Test
    void grenadeFuseTakesSecondsOrTicksAndWeightSetsTheThrow() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        GrenadeDef seconds = DefParser.grenade(Ids.parse("test:frag"), JsonParser.parseString("""
                {"weight":0.4,"warhead":"wflib:frag_grenade","fuse":"4.5s","sticky":true,"bounce":0.4}
                """), sink);
        GrenadeDef ticks = DefParser.grenade(Ids.parse("test:impact"), JsonParser.parseString("""
                {"weight":0.9,"warhead":"wflib:thermite","fuse":"60t","impactDetonation":true}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(90, seconds.fuseTicks());
        assertTrue(seconds.sticky());
        assertEquals(0.4F, seconds.bounce());
        assertEquals(0.9F, seconds.throwSpeed(), 0.01F);
        assertEquals(60, ticks.fuseTicks());
        assertTrue(ticks.impactDetonation());
        assertTrue(ticks.throwSpeed() < seconds.throwSpeed());
        assertEquals(ticks.fuseTicks(), ticks.charge().fuseTicks());
    }

    @Test
    void grenadeFuseNeedsAUnitAndUnknownFieldsFail() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        DefParser.grenade(Ids.parse("test:bad"), JsonParser.parseString("""
                {"weight":0.4,"warhead":"wflib:frag_grenade","fuse":4,"pull":"hard"}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("fuse") && e.contains("duration")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'pull'")), errors.toString());
    }

    @Test
    void armorRowsBecomeTheWflibSpec() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        ArmorDef a = DefParser.armor(Ids.parse("test:helmet"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/helmet.gltf","durability":350,"nvgMount":true,"wornFloor":0.25,
                 "protection":{"kinetic":{"dt":6,"dr":0.25,"hardness":5},"blast":{"dr":0.2}},
                 "inserts":{"slots":1,"accepts":["kinetic"]}}
                """), sink);

        assertTrue(errors.isEmpty(), errors.toString());
        ArmorSpec spec = a.spec();
        assertEquals(350 * ArmorUnits.POINTS_PER_DAMAGE, spec.maxCondition());
        assertEquals(6.0, spec.row(ProtectionType.KINETIC).dt());
        assertEquals(0.2, spec.row(ProtectionType.BLAST).dr(), 1e-6);
        assertEquals(0.0, spec.row(ProtectionType.SHARP).dr());
        assertEquals(1, spec.insertSlots());
        assertEquals(Set.of(ProtectionType.KINETIC), spec.insertFilter());
        assertTrue(a.nvgMount());
        assertTrue(a.selfDress());
    }

    @Test
    void insertParsesWithRatingAndCappedBlunt() {
        var errors = new ArrayList<String>();
        ArmorDef a = DefParser.armor(Ids.parse("test:plate"), JsonParser.parseString("""
                {"slot":"insert","durability":40,"weight":3.9,
                 "protection":{"kinetic":{"dt":25,"dr":0.2,"blunt":0.1,"rating":8.2}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(ArmorDef.ArmorSlot.INSERT, a.slot());
        assertEquals(3.9, a.massKg(), 1e-6);
        assertEquals(8.2, a.spec().row(ProtectionType.KINETIC).rating(), 1e-6);

        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"insert","durability":40,"nvgMount":true,"protection":{"kinetic":{"blunt":0.5}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.contains("blunt")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("insert takes no")), errors.toString());
    }

    @Test
    void coreFactorsParseAndRangeChecked() {
        var errors = new ArrayList<String>();
        ArmorDef a = DefParser.armor(Ids.parse("test:plate"), JsonParser.parseString("""
                {"slot":"insert","durability":40,
                 "protection":{"kinetic":{"dt":25,"rating":8,"cores":{"hard":0.75,"tungsten":0.6}}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.isEmpty(), errors.toString());
        var cores = a.spec().row(ProtectionType.KINETIC).cores();
        assertEquals(1.0, cores.tip(), 1e-6);
        assertEquals(0.75, cores.hard(), 1e-6);
        assertEquals(0.6, cores.tungsten(), 1e-6);

        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"insert","durability":40,"protection":{"kinetic":{"cores":{"hard":2.5}}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.contains("hard")), errors.toString());
    }

    @Test
    void selfDressOptsOut() {
        var errors = new ArrayList<String>();
        ArmorDef a = DefParser.armor(Ids.parse("test:rig"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/rig.gltf","durability":10,"selfDress":false}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.isEmpty(), errors.toString());
        assertFalse(a.selfDress());
    }

    @Test
    void armorSoundsParse() {
        var errors = new ArrayList<String>();
        ArmorDef a = DefParser.armor(Ids.parse("test:rig"), JsonParser.parseString("""
                {"slot":"feet","model":"test:models/rig.gltf","durability":10,
                 "sounds":{"walk":{"event":"test:step","volume":0.5},"hitAbsorbed":{"event":"test:clang"},"bogus":{"event":"test:x"}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(0.5F, a.sounds().get(ArmorSounds.Cue.WALK).volume());
        assertEquals(Ids.parse("test:clang"), a.sounds().get(ArmorSounds.Cue.HIT_ABSORBED).event());
        assertNull(a.sounds().get(ArmorSounds.Cue.JUMP));
    }

    @Test
    void suitOccupiesOtherSlotsOnly() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        ArmorDef suit = DefParser.armor(Ids.parse("test:ghillie"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/ghillie.gltf","durability":10,"occupies":["head","legs"]}
                """), sink);
        assertTrue(errors.isEmpty(), errors.toString());
        assertEquals(Set.of(ArmorDef.ArmorSlot.HEAD, ArmorDef.ArmorSlot.LEGS), suit.occupies());

        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/ghillie.gltf","durability":10,"occupies":["chest","hands"]}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("own slot chest")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("occupies[1]")), errors.toString());
    }

    @Test
    void armorRejectsUnknownTypesOutOfRangeDrAndOffHeadMounts() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        DefParser.armor(Ids.parse("test:vest"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/vest.gltf","durability":10,"nvgMount":true,
                 "protection":{"plasma":{"dr":0.1},"kinetic":{"dr":1.0}}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown protection type plasma")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("protection.kinetic.dr")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("nvgMount on slot chest")), errors.toString());
    }

    @Test
    void armorFrameworkKeysParse() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        ArmorDef a = DefParser.armor(Ids.parse("test:suit_helmet"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":10,"exposureCap":1.0,"unbreakable":true,
                 "nvg":"wflib:nvg_pvs14","protection":{"radiation":{"dr":1.0},"kinetic":{"dr":0.5}},
                 "attributes":[{"attribute":"minecraft:generic.step_height","amount":0.5},
                               {"attribute":"minecraft:generic.movement_speed","amount":0.1,"operation":"add_multiplied_base"}],
                 "effects":[{"effect":"minecraft:night_vision"}],
                 "set":{"id":"test:suit","pieces":4,"effects":[{"effect":"minecraft:resistance","amplifier":1}]},
                 "exo":{"cell":{"capacity":2500000000,"chargeRate":10000,"perDamage":500}}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(1.0, a.spec().exposureCap(), 1e-9);
        assertTrue(a.spec().unbreakable());
        assertEquals(Ids.parse("wflib:nvg_pvs14"), a.nvg());
        assertEquals(2, a.attributes().size());
        assertEquals(net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                a.attributes().get(1).operation());
        assertEquals(4, a.set().pieces());
        assertEquals(1, a.set().effects().get(0).amplifier());
        assertEquals(2_500_000_000L, a.exo().cell().capacity());
        assertFalse(a.exo().battery());
    }

    @Test
    void moduleSlotsParseOnWornPiecesOnly() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        ArmorDef a = DefParser.armor(Ids.parse("test:suit"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/v.gltf","durability":10,
                 "modules":{"slots":[{"kind":"wflib:artifact","count":3},{"kind":"test:servo"}]}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(2, a.modules().size());
        assertEquals(3, a.modules().get(0).count());
        DefParser.armor(Ids.parse("test:plate"), JsonParser.parseString("""
                {"slot":"insert","durability":10,"modules":{"slots":[{"kind":"test:servo","count":19}]}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("insert takes no module slots")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("19 slots above 18")), errors.toString());
    }

    @Test
    void durabilityOverflowingConditionRejected() {
        var errors = new ArrayList<String>();
        DefParser.armor(Ids.parse("test:euph"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/v.gltf","durability":240000000}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("durability")), errors.toString());
    }

    @Test
    void exposureCapAdmitsItsOwnFloatValue() {
        Sink sink = (path, message) -> fail(path + ": " + message);
        DefParser.armor(Ids.parse("test:fau"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/v.gltf","durability":10,"exposureCap":0.99,
                 "protection":{"chemical":{"dr":0.99},"kinetic":{"dr":0.95}}}
                """), sink);
    }

    @Test
    void armorFrameworkKeysRejectMisuse() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/v.gltf","durability":10,"nvg":"wflib:nvg_pvs14",
                 "protection":{"chemical":{"dr":0.99}},
                 "attributes":[{"attribute":"minecraft:generic.armor","amount":1,"operation":"times"}],
                 "set":{"id":"test:s","effects":[{"effect":"minecraft:speed"}]},
                 "exo":{"battery":true,"cell":{"capacity":10}}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("nvg on slot chest")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("protection.chemical.dr")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("operation 'times' invalid")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("set bonus needs pieces >= 2")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("exo.battery") && e.contains("with cell")), errors.toString());
    }

    @Test
    void armorSetNeedsOneDeclaringPiece() {
        Sink sink = (path, message) -> fail(path + ": " + message);
        String member = """
                {"slot":"%s","model":"test:models/p.gltf","durability":10,"set":{"id":"test:suit"%s}}
                """;
        Map<ResourceLocation, ArmorDef> armor = new java.util.LinkedHashMap<>();
        for (String slot : List.of("head", "chest", "legs")) {
            ResourceLocation id = Ids.parse("test:" + slot);
            armor.put(id, DefParser.armor(id, JsonParser.parseString(member.formatted(slot,
                    slot.equals("chest") ? ",\"pieces\":4,\"effects\":[{\"effect\":\"minecraft:speed\"}]" : "")), sink));
        }
        var problems = new ArrayList<String>();
        ArmorFeatures.checkSets(armor, problems);
        assertTrue(problems.stream().anyMatch(p -> p.contains("pieces 4 above its 3 members")), problems.toString());
        ResourceLocation feet = Ids.parse("test:feet");
        armor.put(feet, DefParser.armor(feet, JsonParser.parseString(member.formatted("feet",
                ",\"pieces\":2,\"effects\":[{\"effect\":\"minecraft:speed\"}]")), sink));
        problems.clear();
        ArmorFeatures.checkSets(armor, problems);
        assertTrue(problems.stream().anyMatch(p -> p.contains("2 pieces declare the bonus")), problems.toString());
    }

    @Test
    void backpackReadsLimitsAndRejectsOversizeAndOverweightShares() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var b = DefParser.backpack(Ids.parse("test:pack"), JsonParser.parseString("""
                {"model":"test:models/pack.gltf","slots":20,"massKg":2.2,"maxLoadKg":30,"contentWeight":0.8,
                 "maxWeapons":1}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(20, b.slots());
        assertEquals(1, b.maxWeapons());
        assertEquals(0.8, b.contentWeight(), 1e-6);
        assertEquals(-1, DefParser.backpack(Ids.parse("test:p2"), JsonParser.parseString("""
                {"model":"test:models/pack.gltf","slots":4}
                """), sink).maxWeapons());
        DefParser.backpack(Ids.parse("test:p3"), JsonParser.parseString("""
                {"model":"test:models/pack.gltf","slots":65,"contentWeight":1.5}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("slots 65 > 64")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("contentWeight")), errors.toString());
    }

    @Test
    void carrierReadsPouchesAndRefusesGarmentOnlyFields() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var c = DefParser.armor(Ids.parse("test:vest"), JsonParser.parseString("""
                {"slot":"carrier","model":"test:models/vest.gltf","durability":50,
                 "pouches":[{"count":2,"accepts":["#test:plates"],"armor":true},
                            {"count":3,"accepts":["test:mag","#c:foods"],"name":"test.pouch.mags"}]}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(5, c.slots());
        assertEquals(List.of("#test:plates"), c.pouches().get(0).accepts());
        assertTrue(c.pouches().get(0).armor());
        assertEquals("test.pouch.mags", c.pouches().get(1).name());
        DefParser.armor(Ids.parse("test:v2"), JsonParser.parseString("""
                {"slot":"carrier","model":"test:models/vest.gltf","durability":50,"slots":1,
                 "inserts":{"slots":1},"pouches":[{"count":2,"accepts":["test:mag"]}]}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("carrier takes no inserts")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("slots")), errors.toString());
        errors.clear();
        DefParser.armor(Ids.parse("test:chest"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/vest.gltf","durability":50,
                 "pouches":[{"count":1,"accepts":["test:mag"]}]}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'pouches'")), errors.toString());
        errors.clear();
        var b = DefParser.backpack(Ids.parse("test:pack"), JsonParser.parseString("""
                {"model":"test:models/pack.gltf","slots":6,"pouches":[{"count":2,"accepts":["test:mag"],"armor":true}]}
                """), sink);
        assertEquals(6, b.slots());
        assertTrue(errors.stream().anyMatch(e -> e.contains("armor: carrier only")), errors.toString());
    }

    @Test
    void gearRulesBuiltInOrBlockedPerPieceKind() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var a = DefParser.armor(Ids.parse("test:jacket"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/j.gltf","durability":50,
                 "gear":{"carrier":{"pouches":[{"count":2,"accepts":["#test:plates"],"armor":true}],"slots":3},
                         "backpack":"blocked"}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(3, a.gear().get(WornGear.CARRIER).slots());
        assertTrue(a.gear().get(WornGear.BACKPACK).blocked());
        DefParser.armor(Ids.parse("test:rig"), JsonParser.parseString("""
                {"slot":"carrier","model":"test:models/j.gltf","durability":50,"gear":{"carrier":"blocked"}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'carrier'")), errors.toString());
        errors.clear();
        var b = DefParser.backpack(Ids.parse("test:pack"), JsonParser.parseString("""
                {"model":"test:models/p.gltf","slots":8,"gear":{"carrier":{"slots":2}}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(2, b.gear().get(WornGear.CARRIER).slots());
        DefParser.backpack(Ids.parse("test:p2"), JsonParser.parseString("""
                {"model":"test:models/p.gltf","slots":8,"gear":{"backpack":"blocked","carrier":"maybe"}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'backpack'")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("\"blocked\" or a built-in object")), errors.toString());
    }

    @Test
    void maskSlotFilterPouchesAndBuiltInMask() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var m = DefParser.armor(Ids.parse("test:gp5"), JsonParser.parseString("""
                {"slot":"mask","model":"test:models/m.gltf","durability":40,"weight":0.9,
                 "pouches":[{"count":1,"accepts":["#test:filters"]}],"gear":{"carrier":"blocked"}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(ArmorDef.ArmorSlot.MASK, m.slot());
        assertEquals(1, m.slots());
        assertTrue(m.gear().get(WornGear.CARRIER).blocked());
        var h = DefParser.armor(Ids.parse("test:helm"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":40,"gear":{"mask":{}}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(0, h.gear().get(WornGear.MASK).slots());
        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"mask","model":"test:models/m.gltf","durability":40,"slots":5,"nvgMount":true,
                 "pouches":[{"count":1,"accepts":["test:plate"],"armor":true}],"gear":{"mask":"blocked"}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("slots 5 > 4")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("mask takes no inserts")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("armor: carrier only")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'mask'")), errors.toString());
    }

    @Test
    void overlayStagesByConditionHeadAndMaskOnly() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var m = DefParser.armor(Ids.parse("test:gp5"), JsonParser.parseString("""
                {"slot":"mask","model":"test:models/m.gltf","durability":40,
                 "overlay":[{"texture":"test:textures/ov/cracked.png"},
                            {"texture":"test:textures/ov/clean.png","minCondition":0.5}]}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(Ids.parse("test:textures/ov/clean.png"), m.overlay().at(1.0));
        assertEquals(Ids.parse("test:textures/ov/clean.png"), m.overlay().at(0.5));
        assertEquals(Ids.parse("test:textures/ov/cracked.png"), m.overlay().at(0.49));
        var h = DefParser.armor(Ids.parse("test:helm"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":40,"overlay":"test:textures/ov/visor.png",
                 "gear":{"mask":"blocked"}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(Ids.parse("test:textures/ov/visor.png"), h.overlay().at(0));
        var only = DefParser.armor(Ids.parse("test:helm2"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":40,
                 "overlay":[{"texture":"test:textures/ov/visor.png","minCondition":0.3}]}
                """), sink);
        assertEquals(null, only.overlay().at(0.2));
        DefParser.armor(Ids.parse("test:vest"), JsonParser.parseString("""
                {"slot":"chest","model":"test:models/v.gltf","durability":40,"overlay":"test:textures/ov/v.png"}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("head / mask only")), errors.toString());
        errors.clear();
        DefParser.armor(Ids.parse("test:dup"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":40,
                 "overlay":[{"texture":"test:textures/a.png"},{"texture":"test:textures/b.png"}]}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("minCondition repeated")), errors.toString());
    }

    @Test
    void filterRatingsPerThreatAndMaskFilterSlots() {
        var errors = new ArrayList<String>();
        Sink sink = (path, message) -> errors.add(path + ": " + message);
        var f = DefParser.armor(Ids.parse("test:nbc"), JsonParser.parseString("""
                {"slot":"filter","durability":60,"rating":{"nerve":0.95,"particle":1,"pack:spores":0.5}}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(0.95, f.rating().get(Ids.parse("wflib:nerve")));
        assertEquals(0.5, f.rating().get(Ids.parse("pack:spores")));
        var m = DefParser.armor(Ids.parse("test:m"), JsonParser.parseString("""
                {"slot":"mask","model":"test:models/m.gltf","durability":40,"filters":2,
                 "pouches":[{"count":1,"accepts":["minecraft:charcoal"]}]}
                """), sink);
        assertEquals(List.of(), errors);
        assertEquals(3, m.slots());
        assertEquals(2, m.filters());
        DefParser.armor(Ids.parse("test:bad"), JsonParser.parseString("""
                {"slot":"filter","durability":60,"rating":{"gas":1.5},"protection":{"kinetic":{"dr":0.1}},
                 "gear":{"mask":"blocked"}}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("filter: use rating")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("rating")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'gear'")), errors.toString());
        errors.clear();
        DefParser.armor(Ids.parse("test:m2"), JsonParser.parseString("""
                {"slot":"mask","model":"test:models/m.gltf","durability":40,"filters":3,"slots":2}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("slots: 2 below")), errors.toString());
        errors.clear();
        DefParser.armor(Ids.parse("test:h"), JsonParser.parseString("""
                {"slot":"head","model":"test:models/h.gltf","durability":40,"filters":1}
                """), sink);
        assertTrue(errors.stream().anyMatch(e -> e.contains("unknown field 'filters'")), errors.toString());
    }

    @Test
    void weaponRefusesMagazineFeed() {
        var errors = new ArrayList<String>();
        DefParser.attachment(Ids.parse("test:ub"), JsonParser.parseString("""
                {"slot":"grip","weapon":{"feed":{"magazine":{"accepts":["test:mag"]}},"rpm":60,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"manual"}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.contains("needs feed.internal")), errors.toString());
    }

    @Test
    void weaponReadsPumpZerosAndClips() {
        var errors = new ArrayList<String>();
        var a = DefParser.attachment(Ids.parse("test:ub"), JsonParser.parseString("""
                {"slot":"grip","weapon":{"feed":{"internal":{"capacity":3,"calibres":["test:c"]}},"action":"manual",
                 "rpm":60,"spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"manual"},
                 "ads":{"zeros":[50,100],"ladder":"test:r"},
                 "animations":{"cycle":{"clip":"rack","start":0,"end":0.4}}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertEquals(List.of(), errors);
        var w = a.weapon();
        assertEquals(GunDef.Action.MANUAL, w.action());
        assertEquals(List.of(50F, 100F), w.ads().zeros());
        assertEquals(Ids.parse("test:r"), w.ads().ladder());
        assertEquals(8, ActionTimes.ticks(w, GunAction.CYCLE));
    }

    @Test
    void recoilReadsRestFactorsAndVisual() {
        var errors = new ArrayList<String>();
        var a = DefParser.attachment(Ids.parse("test:ub"), JsonParser.parseString("""
                {"slot":"grip","weapon":{"feed":{"internal":{"capacity":3,"calibres":["test:c"]}},"rpm":60,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"mechanism":"long_stroke","device":"slant_comp","brace":"shoulder","character":"test:ak",
                  "feel":0.8,"rested":0.5,"bipod":0.2,"wander":4,"fatigue":0.3,"firstShot":{"extra":0.5},
                  "visual":{"kick":{"gain":0.03,"decay":0.1},"roll":{"jitter":0.1},"shake":{"zeta":0.2}}}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertEquals(List.of(), errors);
        var r = a.weapon().recoil();
        assertEquals(0.5F, r.rested());
        assertEquals(0.2F, r.bipod());
        assertEquals(0.03F, r.visual().kick().back().gain());
        assertEquals(new RecoilResponse.Pulse(((RecoilResponse.Pulse) GunDef.Visual.DEFAULT.kick().back().kernel())
                .attack(), 0.1F), r.visual().kick().back().kernel());
        assertEquals(new RecoilResponse.Spring(((RecoilResponse.Spring) GunDef.Visual.DEFAULT.shake().kernel())
                .omega(), 0.2F), r.visual().shake().kernel());
        assertEquals(0.1F, r.visual().roll().jitter());
        assertEquals(new GunDef.Physics(GunDef.Mechanism.LONG_STROKE, GunDef.Device.SLANT_COMP, GunDef.Brace.SHOULDER,
                Ids.parse("test:ak"), 0.8F, 4, r.visual(), 0, 0), r.physics());
        assertEquals(GunDef.Recoil.UNLINKED, r.profile(), "built at link");
        assertEquals(new GunDef.Human(0.3F, 0.5F, 0.6F), r.human());
    }

    @Test
    void recoilNeedsMechanismAndDropsCurves() {
        var errors = new ArrayList<String>();
        DefParser.attachment(Ids.parse("test:ub"), JsonParser.parseString("""
                {"slot":"grip","weapon":{"feed":{"internal":{"capacity":3,"calibres":["test:c"]}},"rpm":60,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"pitch":[{"time":0,"value":[1,1]}],"device":"bayonet"}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.contains("mechanism")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("pitch")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("bayonet")), errors.toString());
    }

    @Test
    void recoilDefReadsUnitShapeAndDrift() {
        var errors = new ArrayList<String>();
        var d = DefParser.recoilDef(Ids.parse("test:ak"), JsonParser.parseString("""
                {"shape":[[0,0],[0.05,2],[0.3,0]],"drift":[[0,0],[8,0.7],[4,0.2]]}
                """), (path, message) -> errors.add(path + ": " + message));
        assertEquals(new RecoilProfile.CurveKey(0.05F, 2, 2), d.shape().get(1));
        assertEquals(List.of("drift: x not strictly ascending"), errors);
    }

    @Test
    void recoilVisualRefusesUndampedSpring() {
        var errors = new ArrayList<String>();
        DefParser.attachment(Ids.parse("test:ub"), JsonParser.parseString("""
                {"slot":"grip","weapon":{"feed":{"internal":{"capacity":3,"calibres":["test:c"]}},"rpm":60,
                 "spread":{"stand":1,"kneel":1,"prone":1,"move":1,"ads":1},
                 "recoil":{"pitch":[{"time":0,"value":[1,1]}],"yaw":[{"time":0,"value":[0,0]}],
                  "visual":{"roll":{"zeta":1}}}}}
                """), (path, message) -> errors.add(path + ": " + message));
        assertTrue(errors.stream().anyMatch(e -> e.contains("zeta")), errors.toString());
    }

    @Test
    void muzzleDeviceDefaultsToTheSuppressor() {
        String def = """
                {"slot": "barrel", "model": "test:models/a.glb", "massKg": 0.1%s}
                """;
        Sink sink = (path, message) -> fail(path + ": " + message);
        assertEquals(GunDef.Device.SUPPRESSOR, DefParser.attachment(Ids.parse("test:can"),
                JsonParser.parseString(def.formatted(", \"suppressor\": true")), sink).device());
        assertEquals(GunDef.Device.BRAKE, DefParser.attachment(Ids.parse("test:brake"),
                JsonParser.parseString(def.formatted(", \"device\": \"brake\"")), sink).device());
        assertNull(DefParser.attachment(Ids.parse("test:plain"), JsonParser.parseString(def.formatted("")), sink).device());
    }
}
