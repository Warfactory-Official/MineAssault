package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.MassProperties;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandlingInertiaTest {
    @Test
    void parallelAxisAddsMassDistanceAroundPivot() {
        HandlingInertia inertia = new HandlingInertia();
        inertia.clear();
        inertia.add(new MassProperties(2, new Vector3f(), new Vector3f(1, 1, 1)),
                new Matrix4f().translation(0, 0, 1), 1, 1, new Vector3f());

        assertEquals(3, inertia.pitchKgM2(), 1e-5F);
        assertEquals(3, inertia.yawKgM2(), 1e-5F);
    }

    @Test
    void componentTensorFollowsItsCantedLocalAxes() {
        HandlingInertia inertia = new HandlingInertia();
        inertia.clear();
        inertia.add(new MassProperties(1, new Vector3f(), new Vector3f(1, 2, 2)),
                new Matrix4f().rotationZ((float) (Math.PI / 2)), 1, 1, new Vector3f());

        assertEquals(2, inertia.pitchKgM2(), 1e-5F);
        assertEquals(1, inertia.yawKgM2(), 1e-5F);
    }

    @Test
    void longBoxHasGreaterPitchAndYawInertiaThanRollInertia() {
        MassProperties properties = MassProperties.box(0.65F, new Vector3f(), 0.05F, 0.06F, 0.32F);
        assertTrue(properties.principalInertia().x() > properties.principalInertia().z());
        assertTrue(properties.principalInertia().y() > properties.principalInertia().z());
    }

    @Test
    void globalScaleChangesTensorWithoutChangingMass() {
        HandlingInertia inertia = new HandlingInertia();
        inertia.clear();
        inertia.add(new MassProperties(2, new Vector3f(), new Vector3f(1, 1, 1)),
                new Matrix4f(), 1, 1, new Vector3f());
        inertia.scale(1.2F);

        assertEquals(2, inertia.massKg(), 1e-6F);
        assertEquals(1.2F, inertia.pitchKgM2(), 1e-6F);
        assertEquals(1.2F, inertia.yawKgM2(), 1e-6F);
    }
}
