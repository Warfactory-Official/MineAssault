package com.wf.mineassault.gun;

import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.MountChain;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.wf.mineassault.gun.GunLogicTest.C;
import static com.wf.mineassault.gun.GunLogicTest.gun;
import static com.wf.mineassault.gun.GunLogicTest.withMag;
import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Test rifle {@code grip} + {@code matest:underbarrel} (40 mm, capacity 1, open) / {@code _pump} / {@code _sighted}. */
class UnderbarrelTest {
    static final ResourceLocation GRENADE = ResourceLocation.parse("matest:r40mm");

    static GunState fitted(GunDef rifle) {
        return fitted(rifle, "matest:underbarrel", 0);
    }

    static GunState fitted(GunDef rifle, String id, int zero) {
        AttachmentDef ub = C.attachments().get(ResourceLocation.parse(id));
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount m = new Mount(Holder.direct(new AttachmentItem(ub)), 0, zero, Map.of());
        return withMag(rifle, mag(1, BALL, 5)).withAttachments(Map.of(Slot.GRIP, m));
    }

    @Test
    void hostUntilSelected() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = fitted(rifle);
        assertEquals(List.of(Slot.GRIP), Underbarrel.path(s.attachments()));
        Underbarrel.Armed a = Underbarrel.armed(rifle, s);
        assertFalse(a.under());
        assertSame(rifle, a.def());
        assertNull(Underbarrel.armed(rifle, withMag(rifle, mag(1, BALL, 5)).withUnder(true)).path(),
                "selected without an underbarrel => host");
    }

    /** Fitted {@code grip_left} replaces the host's, armed or not: delta carries host grip_left onto it (unit scale). */
    @Test
    void gripOverride() {
        GunDef rifle = gun("matestg:rifle");
        assertNull(GunPoser.grip(rifle, fitted(rifle)), "no grip_left on the plain underbarrel");
        GunState s = fitted(rifle, "matest:underbarrel_sighted", 0);
        GunPoser.Grip g = GunPoser.grip(rifle, s);
        Matrix4f want = MountChain.frame(rifle, s, List.of(Slot.GRIP)).mul(Tree.mount(s.attachments(), List.of(Slot.GRIP))
                .def().semanticRig().require(RigRole.GRIP_LEFT).referenceTransform());
        Matrix4f got = rifle.semanticRig().require(RigRole.GRIP_LEFT).referenceTransform(new Matrix4f()).mul(g.delta());
        assertTrue(got.getTranslation(new Vector3f()).distance(want.getTranslation(new Vector3f())) < 1e-5F);
        assertEquals(1, g.delta().getScale(new Vector3f()).x(), 1e-5F);
        assertEquals(g.key(), GunPoser.grip(rifle, s.withUnder(true)).key(), "armed: same hold");
    }

    /** Load + fire act on the mount's rounds only; the host magazine is untouched. */
    @Test
    void loadAndFireWriteTheMount() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = fitted(rifle).withUnder(true);
        Underbarrel.Armed a = Underbarrel.armed(rifle, s);
        assertTrue(a.under());
        assertEquals(ResourceLocation.parse("matest:underbarrel"), a.def().id());
        assertNull(GunLogic.consume(a.def(), a.state()), "empty tube");
        GunState loaded = a.put(s, GunLogic.loadInternal(a.def(), a.state(), GRENADE, 1));
        assertEquals(1, loaded.attachments().get(Slot.GRIP).rounds().total());
        assertEquals(s.mag(), loaded.mag());
        Underbarrel.Armed b = Underbarrel.armed(rifle, loaded);
        GunLogic.Shot shot = GunLogic.consume(b.def(), b.state());
        assertEquals(GRENADE, shot.round());
        GunState fired = b.put(loaded, shot.after());
        assertTrue(fired.attachments().get(Slot.GRIP).rounds().isEmpty());
        assertEquals(Optional.empty(), fired.attachments().get(Slot.GRIP).chamber());
        assertEquals(s.mag(), fired.mag(), "rifle magazine untouched");
        assertTrue(fired.under());
    }

    /** Pump: SPENT persists in the mount; cycle chambers the next shell. */
    @Test
    void pumpBoltLivesOnTheMount() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = fitted(rifle, "matest:underbarrel_pump", 0).withUnder(true);
        Underbarrel.Armed a = Underbarrel.armed(rifle, s);
        GunState loaded = a.put(s, GunLogic.chamberIfEmpty(a.def(),
                GunLogic.loadInternal(a.def(), a.state(), GRENADE, 2)));
        Underbarrel.Armed b = Underbarrel.armed(rifle, loaded);
        GunState fired = b.put(loaded, GunLogic.consume(b.def(), b.state()).after());
        assertEquals(Bolt.SPENT, fired.attachments().get(Slot.GRIP).bolt());
        Underbarrel.Armed c = Underbarrel.armed(rifle, fired);
        assertNull(GunLogic.consume(c.def(), c.state()), "pump not cycled");
        GunState cycled = c.put(fired, GunLogic.cycle(c.def(), c.state()).after());
        Mount m = cycled.attachments().get(Slot.GRIP);
        assertEquals(Bolt.READY, m.bolt());
        assertEquals(Optional.of(GRENADE), m.chamber());
        assertEquals(Bolt.READY, cycled.bolt(), "host bolt untouched");
    }

    /** Selected => zero range from the weapon's zeros at {@link Mount#zero}; host sight otherwise. */
    @Test
    void underbarrelZeroFromItsOwnSteps() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = fitted(rifle, "matest:underbarrel_pump", 1);
        float host = SightGeometry.active(rifle, s).zeroRange();
        assertEquals(100F, SightGeometry.active(rifle, s.withUnder(true)).zeroRange());
        assertEquals(host, SightGeometry.active(rifle, s.withUnder(false)).zeroRange());
    }

    /** Sighted + selected => its line is the whole list; left-side line => bore right of and below it. */
    @Test
    void weaponSightReplacesTheList() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = fitted(rifle, "matest:underbarrel_sighted", 2);
        assertFalse(Sights.list(rifle, s).stream().anyMatch(Sights.Sight::weapon));
        List<Sights.Sight> l = Sights.list(rifle, s.withUnder(true));
        assertEquals(1, l.size());
        Sights.Sight w = l.getFirst();
        assertTrue(w.weapon());
        assertEquals(List.of(Slot.GRIP), w.path());
        assertEquals(150F, w.zeroRange());
        assertTrue(w.boreX() > 0 && w.boreY() < 0, w.boreX() + ", " + w.boreY());
        assertEquals(GRENADE, SightGeometry.active(rifle, s.withUnder(true)).ladder());
    }
}
