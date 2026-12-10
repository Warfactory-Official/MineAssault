package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.*;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class FitTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef CARBINE = C.guns().get(ResourceLocation.parse("matestg:carbine"));
    static final Map<String, Holder<Item>> ITEMS = new HashMap<>();

    static AttachmentDef def(String id) {
        return C.attachments().get(ResourceLocation.parse("matest:" + id));
    }

    /** Items outside the frozen registry: JUnit has no RegisterEvent. */
    static synchronized Holder<Item> item(String id) {
        return ITEMS.computeIfAbsent(id, k -> {
            ((MappedRegistry<Item>) BuiltInRegistries.ITEM).unfreeze();
            return Holder.direct(new AttachmentItem(def(k)));
        });
    }

    public static Mount at(String id, int notch, Map<Slot, Mount> children) {
        return new Mount(item(id), notch, 0, children);
    }

    public static GunState state(Map<Slot, Mount> tree) {
        return new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                GunDef.FireMode.SEMI, tree);
    }

    /** Optic [0, 60) mm; magnifier 50 mm, offset mount 25 mm on the 200 mm rail. */
    @Test
    void railRangeAndOverlap() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of()));
        List<Slot> mag = List.of(Slot.MAGNIFIER);
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Fit.check(CARBINE, t, mag, def("magnifier"), 5, false), "[50, 100)");
        assertNull(Fit.check(CARBINE, t, mag, def("magnifier"), 6, false), "[60, 110) touches, no overlap");
        assertNull(Fit.check(CARBINE, t, mag, def("magnifier"), 15, false), "[150, 200) = rail end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, mag, def("magnifier"), 16, false), "past end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, mag, def("magnifier"), -1, false), "before start");
        assertEquals(6, Fit.firstNotch(CARBINE, t, mag, def("magnifier")));
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t, List.of(Slot.SIGHT), def("rmr"), 10, false));
        assertEquals(Fit.Refusal.NOT_ACCEPTED, Fit.check(CARBINE, Map.of(), List.of(Slot.SIGHT), def("magnifier"), 0,
                false));
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, t, List.of(Slot.GRIP), def("rmr"), 0, false));
    }

    /** {@code accessory}: extra mount point on the top rail, any kind it lists; excludes {@code mount} both ways. */
    /** Riser: own 60 mm top rail; rmr 20 mm, optic 60 mm, magnifier 50 mm footprints. */
    @Test
    void adapterCarriesItsOwnRail() {
        Map<Slot, Mount> t = Map.of(Slot.MOUNT, at("riser", 10, Map.of()));
        List<Slot> sight = List.of(Slot.MOUNT, Slot.SIGHT), mag = List.of(Slot.MOUNT, Slot.MAGNIFIER);
        assertEquals(60, Fit.railLengthMm(CARBINE, t, sight), 1e-3);
        assertNull(Fit.check(CARBINE, t, sight, def("rmr"), 4, false), "[40, 60) = rail end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, sight, def("rmr"), 5, false), "past end");
        assertEquals(0, Fit.firstNotch(CARBINE, t, sight, def("optic")), "rail-long optic");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, sight, def("optic"), 1, false));
        Map<Slot, Mount> rmr = Map.of(Slot.MOUNT, at("riser", 10, Map.of(Slot.SIGHT, at("rmr", 4, Map.of()))));
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Fit.check(CARBINE, rmr, mag, def("magnifier"), 0, false), "[0, 50)");
    }

    @Test
    void extraMountPointAndExcludes() {
        Slot accessory = new Slot("accessory");
        List<Slot> path = List.of(accessory);
        assertNull(Fit.check(CARBINE, Map.of(), path, def("flashlight"), 0, false), "flashlight kind");
        assertNull(Fit.check(CARBINE, Map.of(), path, def("rmr"), 0, false), "sight kind");
        Map<Slot, Mount> mounted = Map.of(Slot.MOUNT, at("offset_mount", 15, Map.of()));
        assertEquals(Fit.Refusal.EXCLUDED, Fit.check(CARBINE, mounted, path, def("rmr"), 0, false));
        Map<Slot, Mount> accessorized = Map.of(accessory, at("rmr", 0, Map.of()));
        assertEquals(Fit.Refusal.EXCLUDED, Fit.check(CARBINE, accessorized, List.of(Slot.MOUNT),
                def("offset_mount"), 15, false), "declared on the other side");
        assertEquals(List.of(Slot.SIGHT, Slot.BARREL, Slot.FLASHLIGHT, Slot.MAGNIFIER, Slot.MOUNT, accessory),
                List.copyOf(CARBINE.slots().keySet()), "kinds first, then extra keys");
        assertEquals(List.of(Slot.SIGHT, accessory), List.copyOf(state(Map.of(accessory, at("rmr", 0, Map.of()),
                Slot.SIGHT, at("optic", 6, Map.of()))).attachments().keySet()), "state iterates in slot order");
    }

    /** Rail 200 mm, eye -50 mm; long optic base [at, at + 60), body 70 mm behind its origin. */
    @Test
    void baseSpanAndFaceLimit() {
        GunDef gun = C.guns().get(ResourceLocation.parse("matestg:railgun"));
        List<Slot> sight = List.of(Slot.SIGHT);
        AttachmentDef optic = def("long_optic");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(gun, Map.of(), sight, optic, -1, false), "base before start");
        assertEquals(Fit.Refusal.RAIL_FACE, Fit.check(gun, Map.of(), sight, optic, 4, false), "body 10 mm behind eye+30");
        assertNull(Fit.check(gun, Map.of(), sight, optic, 5, false), "body rear = eye + 30");
        assertNull(Fit.check(gun, Map.of(), sight, optic, 14, false), "base end = rail end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(gun, Map.of(), sight, optic, 15, false), "past end");
        assertEquals(5, Fit.firstNotch(gun, Map.of(), sight, optic));
        assertEquals(10, Fit.seatNotch(gun, Map.of(), sight, optic), "nearest the 100 mm seat");
    }

    /** Rail 200 mm, no {@code eye}: face limit = frontmost cheek point on the rail axis; notches over the range. */
    @Test
    void faceLimitFromCheek() {
        float mpu = CARBINE.metresPerUnit();
        GunDef cheekOnly = CARBINE.withSemanticRig(cheekRig(50, null, mpu));
        GunDef range = CARBINE.withSemanticRig(cheekRig(50, -20F, mpu));
        assertEquals(-50, cheekOnly.railEyeMm("top"), 1e-3F, "cheek 50 mm behind rail_start");
        assertEquals(20, range.railEyeMm("top"), 1e-3F, "cheek_end 20 mm ahead of rail_start");
        assertEquals(1, cheekOnly.cheekNotches());
        assertEquals(70, range.cheekLengthMm(), 1e-3F);
        assertEquals(8, range.cheekNotches());
        AttachmentDef optic = def("optic").withSemanticRig(mountRig(60, def("optic").metresPerUnit(0)));
        float rear = optic.mountRearMm(mpu);
        int first = (int) Math.ceil((20 + Fit.FACE_CLEARANCE_MM + rear) / GunDef.Rail.PITCH_MM - 1e-4);
        List<Slot> sight = List.of(Slot.SIGHT);
        assertEquals(Fit.Refusal.RAIL_FACE, Fit.check(range, Map.of(), sight, optic, first - 1, false));
        assertNull(Fit.check(range, Map.of(), sight, optic, first, false));
        assertEquals(-50, C.guns().get(ResourceLocation.parse("matestg:railgun")).railEyeMm("top"), 1e-3F,
                "authored eye wins");
    }

    /** Rail "top" 200 mm from the origin along -Z; cheek at {@code +cheekMm} Z, cheek_end at {@code endMm} Z. */
    private static SemanticRig cheekRig(float cheekMm, @Nullable Float endMm, float metresPerUnit) {
        float u = 1 / (metresPerUnit * 1000);
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"rail_start","extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
                  {"name":"rail_end","translation":[0,0,%s],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}},
                  {"name":"stock","children":[3%s]},
                  {"name":"cheek","translation":[0,0,%s],"extras":{"mineassaultRole":"cheek"}}%s]}
                """.formatted(-200 * u, endMm == null ? "" : ",4", cheekMm * u, endMm == null ? ""
                : ",{\"name\":\"cheek_end\",\"translation\":[0,0,%s],\"extras\":{\"mineassaultRole\":\"cheek_end\"}}"
                .formatted(endMm * u))).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    @Test
    void hostUnitFootInParentModelUnits() {
        GunDef gun = C.guns().get(ResourceLocation.parse("matestg:railgun"));
        AttachmentDef optic = def("host_optic");
        float host = gun.metresPerUnit();
        assertEquals(0.2F * host * 1000, optic.mountingFootprintMm(host), 1e-3F);
        assertEquals(0, optic.mountRearMm(host), 1e-6F, "rear defaults to the mount");
        assertEquals(host, optic.metresPerUnit(host));
    }

    @Test
    void canonicalRailFitUsesAuthoredFramesForLengthAndFootprints() {
        GunDef canonicalGun = CARBINE.withSemanticRig(railRig("top", 200, CARBINE.metresPerUnit()));
        AttachmentDef optic = def("optic").withSemanticRig(mountRig(60, def("optic").metresPerUnit(0)));
        AttachmentDef magnifier = def("magnifier").withSemanticRig(
                mountRig(50, def("magnifier").metresPerUnit(0)));
        Map<Slot, Mount> tree = Map.of(Slot.SIGHT,
                Mount.of(Holder.direct(new AttachmentItem(optic)), 0));

        assertEquals(Fit.Refusal.RAIL_OVERLAP,
                Fit.check(canonicalGun, tree, List.of(Slot.MAGNIFIER), magnifier, 5, false));
        assertNull(Fit.check(canonicalGun, tree, List.of(Slot.MAGNIFIER), magnifier, 6, false));
        assertNull(Fit.check(canonicalGun, tree, List.of(Slot.MAGNIFIER), magnifier, 15, false));
        assertEquals(Fit.Refusal.RAIL_RANGE,
                Fit.check(canonicalGun, tree, List.of(Slot.MAGNIFIER), magnifier, 16, false));
        assertEquals(6, Fit.firstNotch(canonicalGun, tree, List.of(Slot.MAGNIFIER), magnifier));
    }

    @Test
    void semanticSuppressorExitReplacesTheGunMuzzleForShotGeometry() {
        GunDef canonicalGun = CARBINE.withSemanticRig(barrelGunRig());
        AttachmentDef base = def("suppressor");
        AttachmentDef suppressor = base.withSemanticRig(muzzleAttachmentRig());
        Map<Slot, Mount> tree = Map.of(Slot.BARREL, Mount.of(
                Holder.direct(new AttachmentItem(suppressor)), 0));
        var muzzle = Muzzles.effectiveMuzzle(canonicalGun, tree, new Matrix4f());
        float attachmentUnitRatio = suppressor.metresPerUnit(0) / canonicalGun.metresPerUnit();
        assertEquals(0.2F, muzzle.m30(), 1e-6F, "the suppressor exit is aligned through MOUNT");
        assertEquals(-attachmentUnitRatio, muzzle.m32(), 1e-6F,
                "muzzle travel retains its physical length when attachment and gun units differ");
    }

    private static SemanticRig railRig(String id, float lengthMm, float metresPerUnit) {
        float lengthModel = lengthMm / (metresPerUnit * 1000);
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"rail_start","extras":{"mineassaultRole":"rail_start","mineassaultInterface":"%s"}},
                  {"name":"rail_end","translation":[0,0,-%s],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"%s"}}]}
                """.formatted(id, lengthModel, id)).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static SemanticRig mountRig(float footprintMm, float metresPerUnit) {
        float footprintModel = footprintMm / (metresPerUnit * 1000);
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"mount_end","translation":[0,0,-%s],"extras":{"mineassaultRole":"mount_end"}}]}
                """.formatted(footprintModel)).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static SemanticRig barrelGunRig() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"gun_muzzle","translation":[0,0,-4],
                   "extras":{"mineassaultRole":"muzzle"}},
                  {"name":"barrel_socket","translation":[0.2,0,0],
                   "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"barrel"}}]}
                """).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static SemanticRig muzzleAttachmentRig() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"mount","translation":[0.1,0,0],"extras":{"mineassaultRole":"mount"}},
                  {"name":"exit","translation":[0.1,0,-1],"extras":{"mineassaultRole":"muzzle"}}]}
                """).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    /** Slide: the mount itself never blocks; its neighbours do. */
    @Test
    void slideIgnoresItself() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of()), Slot.MAGNIFIER, at("magnifier", 10, Map.of()));
        List<Slot> sight = List.of(Slot.SIGHT);
        assertNull(Fit.check(CARBINE, t, sight, def("optic"), 4, true), "[40, 100) vs [100, 150)");
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Fit.check(CARBINE, t, sight, def("optic"), 5, true));
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t, sight, def("optic"), 4, false));
    }

    /** Nested: the optic's own sight slot (piggyback), only while the optic is fitted; never a rail. */
    @Test
    void nestedSlots() {
        List<Slot> piggy = List.of(Slot.SIGHT, Slot.SIGHT);
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, Map.of(), piggy, def("rmr"), 0, false), "no parent");
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 3, Map.of()));
        assertNull(Fit.check(CARBINE, t, piggy, def("rmr"), 99, false), "off-rail: notch ignored");
        Map<Slot, Mount> t2 = Tree.with(t, piggy, Mount.of(item("rmr"), 0));
        assertEquals(item("rmr"), Tree.mount(t2, piggy).item());
        assertEquals(3, Tree.mount(t2, List.of(Slot.SIGHT)).notch(), "parent kept");
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t2, piggy, def("rmr"), 0, false));
        assertEquals(t, Tree.with(t2, piggy, null), "removed");
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, t2, List.of(Slot.SIGHT, Slot.SIGHT, Slot.SIGHT),
                def("rmr"), 0, false), "rmr declares no slots");
    }
}
