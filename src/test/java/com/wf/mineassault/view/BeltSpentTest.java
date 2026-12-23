package com.wf.mineassault.view;

import com.wf.wflib.belt.api.BeltChain;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BeltSpentTest {
    private static final ResourceLocation BOX = ResourceLocation.fromNamespaceAndPath("t", "box"),
            OTHER = ResourceLocation.fromNamespaceAndPath("t", "other");

    @Test
    void exitLengthFollowsRoundsFired() {
        BeltSpent b = new BeltSpent();
        assertEquals(0, b.fired(1, BOX, 100, false));
        assertEquals(1, b.fired(1, BOX, 99, false));
        assertEquals(40, b.fired(1, BOX, 60, false));
        assertEquals(100, b.fired(1, BOX, 0, false));
        // reload clip: the old box keeps its length until the count changes
        assertEquals(100, b.fired(1, BOX, 0, true));
        assertEquals(0, b.fired(1, BOX, 100, true));
    }

    @Test
    void anotherBeltStartsEmpty() {
        BeltSpent b = new BeltSpent();
        b.fired(1, BOX, 100, false);
        b.fired(1, BOX, 70, false);
        assertEquals(0, b.fired(2, BOX, 70, false), "another gun");
        assertEquals(30, b.fired(1, BOX, 70, false), "kept while the other was drawn");
        assertEquals(0, b.fired(1, BOX, 50, true), "part box loaded");
        b.fired(1, BOX, 40, false);
        assertEquals(0, b.fired(1, OTHER, 30, false), "other magazine");
        b.fired(1, OTHER, 20, false);
        b.forget(1);
        assertEquals(0, b.fired(1, OTHER, 20, false), "unloaded");
    }

    @Test
    void hangCapsTheDrawnLinks() {
        assertEquals(0, BeltView.emptyLinks(0, Double.NaN, 0.015F));
        assertEquals(30, BeltView.emptyLinks(30, Double.NaN, 0.015F));
        assertEquals(96, BeltView.emptyLinks(200, Double.NaN, 0.015F));
        assertEquals(10, BeltView.emptyLinks(200, 0.1051, 0.0105F));
        assertEquals(0, BeltView.emptyLinks(200, -0.5, 0.015F), "root under the floor");
    }

    /** Guide far past 12 links: wflib's station array must hold them. */
    @Test
    void longEmptyRouteDoesNotOverrun() {
        List<Vector3f> guides = new ArrayList<>();
        Vector3f from = new Vector3f(), to = new Vector3f(0, -1.5F, 0);
        for (int count : new int[]{1, 12, 13, 40, 96}) {
            BeltView.route(guides, from, to, count);
            BeltChain chain = new BeltChain(0.014F);
            chain.update(from, new Vector3f(0, -1, 0), new Vector3f(0, 0, 1), guides, null, null, count,
                    new Vector3f(0, -9.81F, 0), new Matrix4f(), 1 / 60F);
            assertEquals(count, chain.links());
        }
    }
}
