package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.Smoothed;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class GunFrameTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef DEF = C.guns().get(ResourceLocation.parse("matestg:rifle"));
    static final GunItem HELD = gunItem(), OTHER = gunItem();
    static final GunState STATE = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
            DEF.fireModes().getFirst(), Map.of());

    static GunItem gunItem() {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return new GunItem(DEF);
    }

    static ItemStack stack(GunItem item) {
        return new ItemStack(Holder.direct(item));
    }

    static final Function<ItemStack, GunState> NPE_ON_FOREIGN = s -> {
        if (s.getItem() != HELD) {
            throw new NullPointerException("gun_state");
        }
        return STATE;
    };

    static GunFrame build(ItemStack holstered, ItemStack equipped, Function<ItemStack, GunState> stateOf, float pt,
                          Smoothed ads, Vector3f kick, float[] offset) {
        return GunFrame.assemble(pt, HELD, holstered, equipped, stateOf, null, null, 0, 1, ads, new Smoothed(),
                new Smoothed(), 0.25F, new Smoothed(), true, null, true, false, 0.5F, kick, 0, new Vector3f(), offset,
                new float[2]);
    }

    @Test
    void swappedOutStackHasNoStateAndDoesNotThrow() {
        ItemStack spent = stack(OTHER);
        GunFrame f = build(null, spent, NPE_ON_FOREIGN, 0, new Smoothed(), new Vector3f(), new float[2]);
        assertNull(f.state());
        assertSame(spent, f.stack());
    }

    @Test
    void emptyStackHasNoState() {
        assertNull(build(null, ItemStack.EMPTY, NPE_ON_FOREIGN, 0, new Smoothed(), new Vector3f(), new float[2]).state());
    }

    @Test
    void heldStackCarriesState() {
        assertSame(STATE, build(null, stack(HELD), NPE_ON_FOREIGN, 0, new Smoothed(), new Vector3f(), new float[2]).state());
    }

    @Test
    void holsteredStackWinsOverEquipped() {
        ItemStack holstered = stack(HELD);
        GunFrame f = build(holstered, stack(OTHER), NPE_ON_FOREIGN, 0, new Smoothed(), new Vector3f(), new float[2]);
        assertSame(holstered, f.stack());
        assertSame(STATE, f.state());
    }

    @Test
    void scalarsLerpedAtPartialTickAndFlagsPassed() {
        Smoothed ads = new Smoothed().set(0);
        ads.put(1);
        GunFrame f = build(null, stack(HELD), NPE_ON_FOREIGN, 0.25F, ads, new Vector3f(), new float[2]);
        assertEquals(0.25F, f.ads());
        assertEquals(0.25F, f.bipod());
        assertEquals(0.5F, f.stanceFactor());
        assertEquals(true, f.triggerHeld());
        assertEquals(true, f.unloadPending());
    }

    @Test
    void vectorsAndArraysAreCopies() {
        Vector3f kick = new Vector3f(1, 2, 3);
        float[] offset = {4, 5};
        GunFrame f = build(null, stack(HELD), NPE_ON_FOREIGN, 0, new Smoothed(), kick, offset);
        kick.set(9);
        offset[0] = 9;
        assertNotSame(kick, f.kick());
        assertEquals(new Vector3f(1, 2, 3), f.kick());
        assertEquals(4, f.offset()[0]);
    }
}
