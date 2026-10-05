package com.wf.mineassault.client.view;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/** Player arm cuboid split for the viewmodel arm rig. */
final class ArmSkin {
    private ArmSkin() {
    }

    /**
     * UV-preserving upper/lower pieces of a vanilla player arm cuboid, model pixels. {@code upper} carries the shoulder
     * top and runs {@link #ELBOW_OVERLAP} into the forearm (fills the outer elbow wedge when bent); {@code hand}: the
     * fist face, drawn on the lower joint at {@code wristY - elbowY}.
     */
    record Segments(ModelPart upper, ModelPart lower, ModelPart hand, float centerX, float centerZ,
                    float shoulderY, float elbowY, float wristY, int textureU, int upperTextureV,
                    int lowerTextureV) { }

    private static final Map<ModelPart, Segments> SEGMENTS = new java.util.WeakHashMap<>();

    /** Cached {@link #split} per player-model part (slim / classic, arm / sleeve). */
    static Segments segments(ModelPart part, boolean left, boolean sleeve) {
        synchronized (SEGMENTS) {
            return SEGMENTS.computeIfAbsent(part, value -> split(value, left, sleeve));
        }
    }

    /** Model px the upper segment extends past the elbow; skin side rows continue, so straight arms look unchanged. */
    static final int ELBOW_OVERLAP = 2;

    /** Split at the arm midpoint, keeping the original slim/classic cube width and the vanilla skin UV strips. */
    static Segments split(ModelPart source, boolean left, boolean sleeve) {
        if (source.isEmpty()) throw new IllegalArgumentException("cannot split an empty player arm part");
        ModelPart.Cube cube = source.getRandomCube(net.minecraft.util.RandomSource.create(0));
        float width = cube.maxX - cube.minX;
        float depth = cube.maxZ - cube.minZ;
        float height = cube.maxY - cube.minY;
        if (!(width > 0) || !(depth > 0) || height < 2) {
            throw new IllegalArgumentException("invalid player arm cuboid dimensions");
        }
        int half = Math.round(height * 0.5F);
        int overlap = Math.min(ELBOW_OVERLAP, Math.round(height) - half);
        float centerX = (cube.minX + cube.maxX) * 0.5F;
        float centerZ = (cube.minZ + cube.maxZ) * 0.5F;
        float growth = sleeve ? 0.25F : 0;
        int u = sleeve ? (left ? 48 : 40) : (left ? 32 : 40);
        int v = sleeve ? (left ? 48 : 32) : (left ? 48 : 16);
        ModelPart.Cube upperCube = new ModelPart.Cube(u, v,
                cube.minX - centerX, 0, cube.minZ - centerZ, width, half + overlap, depth,
                growth, growth, growth, false, 64, 64,
                EnumSet.of(Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST));
        ModelPart.Cube lowerCube = new ModelPart.Cube(u, v + half,
                cube.minX - centerX, 0, cube.minZ - centerZ, width, height - half, depth,
                growth, growth, growth, false, 64, 64,
                EnumSet.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST));
        // Model +Y points down the arm: DOWN = shoulder top (skin (u + d, v)), UP = fist (skin (u + d + w, v)).
        // Zero-height box drawn at the wrist: only its UP face.
        ModelPart.Cube handCube = new ModelPart.Cube(u, v,
                cube.minX - centerX, 0, cube.minZ - centerZ, width, 0, depth,
                growth, growth, growth, false, 64, 64, EnumSet.of(Direction.UP));
        return new Segments(new ModelPart(List.of(upperCube), Map.of()),
                new ModelPart(List.of(lowerCube), Map.of()), new ModelPart(List.of(handCube), Map.of()),
                centerX, centerZ, cube.minY, cube.minY + half, cube.maxY, u, v, v + half);
    }
}
