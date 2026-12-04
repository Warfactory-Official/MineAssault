package com.wf.mineassault.view.debug;

import com.wf.mineassault.view.NodePoints;
import com.wf.mineassault.view.debug.ViewObserver.Part;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewObserversTest {
    private final List<ViewObserver> registered = new ArrayList<>();

    @AfterEach
    void clear() {
        registered.forEach(ViewObservers::unregister);
    }

    private <T extends ViewObserver> T add(T o) {
        ViewObservers.register(o);
        registered.add(o);
        return o;
    }

    private static final class Recording implements ViewObserver {
        final List<String> log = new ArrayList<>();
        final String name;
        final List<String> shared;

        Recording(String name, List<String> shared) {
            this.name = name;
            this.shared = shared;
        }

        @Override
        public void frameBegin() {
            log.add("frameBegin");
            shared.add(name);
        }

        @Override
        public void handNear(float metres) {
            log.add("handNear " + metres);
        }

        @Override
        public void handTimings(long partsNanos, long poseNanos, long handNanos) {
            log.add("timings " + partsNanos + "," + poseNanos + "," + handNanos);
        }

        @Override
        public void clearanceRun() {
            log.add("clearanceRun");
        }
    }

    private static final class Fixed implements ViewObserver {
        final int tint;
        final float hz;
        final boolean sampling, reset;

        Fixed(int tint, float hz, boolean sampling, boolean reset) {
            this.tint = tint;
            this.hz = hz;
            this.sampling = sampling;
            this.reset = reset;
        }

        @Override
        public int tint(Part part) {
            return part == Part.GUN ? tint : NO_TINT;
        }

        @Override
        public float stressHz() {
            return hz;
        }

        @Override
        public boolean barrelSampling() {
            return sampling;
        }

        @Override
        public boolean beltResetPending() {
            return reset;
        }
    }

    @Test
    void noAdapterIsInertNoOp() {
        ViewObserver none = ViewObservers.get();
        none.frameBegin();
        none.handNear(0.1F);
        none.clearanceRun();
        assertEquals(ViewObserver.NO_TINT, none.tint(Part.BELT));
        assertEquals(0, none.stressHz());
        assertFalse(none.barrelSampling());
        assertFalse(none.beltResetPending());
        var overlays = new ArrayList<Object>();
        none.overlays(overlays::add);
        assertTrue(overlays.isEmpty());
    }

    @Test
    void singleAdapterIsReturnedDirect() {
        Recording r = add(new Recording("a", new ArrayList<>()));
        assertSame(r, ViewObservers.get());
    }

    @Test
    void eventsReachEveryAdapterInRegistrationOrder() {
        List<String> order = new ArrayList<>();
        Recording a = add(new Recording("a", order)), b = add(new Recording("b", order));
        ViewObserver view = ViewObservers.get();
        view.frameBegin();
        view.handNear(0.25F);
        view.handTimings(1, 2, 3);
        view.clearanceRun();
        assertEquals(List.of("a", "b"), order);
        List<String> expected = List.of("frameBegin", "handNear 0.25", "timings 1,2,3", "clearanceRun");
        assertEquals(expected, a.log);
        assertEquals(expected, b.log);
    }

    @Test
    void unregisterStopsDelivery() {
        Recording a = add(new Recording("a", new ArrayList<>()));
        ViewObservers.unregister(a);
        ViewObservers.get().clearanceRun();
        assertTrue(a.log.isEmpty());
    }

    @Test
    void queriesFold() {
        add(new Fixed(ViewObserver.NO_TINT, 0.2F, false, false));
        add(new Fixed(0xFF2060FF, 0.5F, true, false));
        add(new Fixed(0xFF000000, 0.1F, false, true));
        ViewObserver view = ViewObservers.get();
        assertEquals(0xFF2060FF, view.tint(Part.GUN));
        assertEquals(ViewObserver.NO_TINT, view.tint(Part.REST));
        assertEquals(0.5F, view.stressHz());
        assertTrue(view.barrelSampling());
        assertTrue(view.beltResetPending());
    }

    @Test
    void clipCheckOffReportsNoEffect() {
        assertEquals(ViewObserver.NO_TINT, ClipCheck.INSTANCE.tint(Part.GUN));
        assertEquals(0, ClipCheck.INSTANCE.stressHz());
    }

    @Test
    void probeCountsReportedFrameFacts() {
        ViewProbe p = ViewProbe.PROBE;
        long parts = p.partsNanos, pose = p.poseNanos, hand = p.handNanos;
        int frames = p.handFrames, runs = p.clearRuns;
        p.handTimings(5, 7, 11);
        p.clearanceRun();
        p.handNear(0.03F);
        p.muzzleValid(true);
        p.ladderResidual(1.5F);
        p.reticleImage(42);
        assertEquals(parts + 5, p.partsNanos);
        assertEquals(pose + 7, p.poseNanos);
        assertEquals(hand + 11, p.handNanos);
        assertEquals(frames + 1, p.handFrames);
        assertEquals(runs + 1, p.clearRuns);
        assertEquals(0.03F, p.handNear);
        assertTrue(p.muzzleValid);
        assertEquals(1.5F, p.ladderResidualDeg);
        assertEquals(42, p.imagePx);
        p.frameBegin();
        assertFalse(p.muzzleValid);
    }

    @Test
    void disabledNodePointsIgnoresReports() {
        NodePoints.set(false);
        NodePoints.INSTANCE.frameBegin();
        NodePoints.INSTANCE.pose(false, "", new Vector3f(), new Vector3f(), new Vector3f(), null, null);
        NodePoints.INSTANCE.nodes("gun", null, null, null, null);
        NodePoints.INSTANCE.handTargets(null, null, 0, 1);
        NodePoints.INSTANCE.armBones(null, null, null, null, null, null, null);
    }
}
