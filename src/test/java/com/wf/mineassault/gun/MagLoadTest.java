package com.wf.mineassault.gun;

import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.RoundStore;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static com.wf.mineassault.gun.Feeds.AP;
import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static org.junit.jupiter.api.Assertions.*;

class MagLoadTest {
    private static final LoadPreset AP_EVERY_3RD = new LoadPreset(BALL,
            new LoadPreset.Mix(AP, LoadPreset.Pattern.EVERY_NTH, 3));

    private static final class Store implements RoundStore {
        final Map<ResourceLocation, Integer> n = new HashMap<>();

        Store(int ball, int ap) {
            n.put(BALL, ball);
            n.put(AP, ap);
        }

        @Override
        public ResourceLocation first(Predicate<AmmoVariant> ok) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int count(ResourceLocation round) {
            return n.getOrDefault(round, 0);
        }

        @Override
        public int take(ResourceLocation round, int k) {
            int t = Math.min(k, count(round));
            n.put(round, count(round) - t);
            return t;
        }

        @Override
        public void give(ResourceLocation round, int k) {
            n.put(round, count(round) + k);
        }
    }

    @Test
    void ticksRoundHalfUpWithAFloorOfOne() {
        assertEquals(7, MagLoad.ticks(0.35));
        assertEquals(4, MagLoad.ticks(0.175), "unload of the default");
        assertEquals(1, MagLoad.ticks(0.01));
    }

    @Test
    void stepSeatsOneRoundOnTopByPositionUntilAKindRunsOut() {
        Store store = new Store(10, 1);
        MagContents c = mag(1);
        c = MagLoad.step(c, AP_EVERY_3RD, 30, store);
        assertEquals(mag(1, AP, 1), c, "position 1 = mix");
        assertTrue(MagLoad.more(c, AP_EVERY_3RD, 30, store), "position 2 = ball");
        c = MagLoad.step(c, AP_EVERY_3RD, 30, store);
        c = MagLoad.step(c, AP_EVERY_3RD, 30, store);
        assertEquals(mag(1, AP, 1, BALL, 2), c);
        assertFalse(MagLoad.more(c, AP_EVERY_3RD, 30, store), "position 4 = AP, none left");
        assertNull(MagLoad.step(c, AP_EVERY_3RD, 30, store));
        assertEquals(8, store.count(BALL));
    }

    @Test
    void stepStopsAtCapacity() {
        Store store = new Store(10, 0);
        MagContents c = mag(1, BALL, 2);
        c = MagLoad.step(c, LoadPreset.of(BALL), 3, store);
        assertEquals(3, c.total());
        assertFalse(MagLoad.more(c, LoadPreset.of(BALL), 3, store));
        assertNull(MagLoad.next(c, LoadPreset.of(BALL), 3));
    }

    @Test
    void unloadStepsTopFirstBackToTheStore() {
        Store store = new Store(0, 0);
        MagContents c = mag(1, BALL, 1, AP, 2);
        c = MagLoad.step(c, null, 30, store);
        assertEquals(mag(1, BALL, 1, AP, 1), c);
        assertEquals(1, store.count(AP));
        c = MagLoad.step(MagLoad.step(c, null, 30, store), null, 30, store);
        assertTrue(c.isEmpty());
        assertFalse(MagLoad.more(c, null, 30, store));
        assertEquals(1, store.count(BALL));
    }

    @Test
    void planListsKindsInOrderAndTheKindThatEndsItShort() {
        MagLoad.Plan plan = MagLoad.plan(mag(1), AP_EVERY_3RD, 30, new Store(10, 2));
        assertEquals(List.of(AP, BALL, BALL, AP, BALL, BALL), plan.kinds());
        assertEquals(AP, plan.shortOf());
        MagLoad.Plan full = MagLoad.plan(mag(1, BALL, 28), LoadPreset.of(BALL), 30, new Store(10, 0));
        assertEquals(List.of(BALL, BALL), full.kinds());
        assertNull(full.shortOf());
        LoadPreset last2 = new LoadPreset(BALL, new LoadPreset.Mix(AP, LoadPreset.Pattern.LAST_N, 2));
        assertEquals(List.of(AP, AP, BALL), MagLoad.plan(mag(1), last2, 3, new Store(5, 5)).kinds(),
                "last fired = bottom");
    }
}
