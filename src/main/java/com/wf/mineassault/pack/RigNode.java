package com.wf.mineassault.pack;

import org.joml.Matrix4f;

/** One explicitly assigned semantic node in the model's reference pose. */
public record RigNode(RigRole role, String gltfNodeName, int nodeSlot, int parentSlot,
                      Matrix4f localTransform, Matrix4f referenceTransform, boolean mesh) {
    public RigNode {
        if (nodeSlot < 0 || parentSlot < -1) throw new IllegalArgumentException("invalid glTF node slot");
        localTransform = new Matrix4f(localTransform);
        referenceTransform = new Matrix4f(referenceTransform);
    }

    public RigNode(RigRole role, String gltfNodeName, Matrix4f referenceTransform, boolean mesh) {
        this(role, gltfNodeName, 0, -1, referenceTransform, referenceTransform, mesh);
    }

    @Override public Matrix4f localTransform() { return new Matrix4f(localTransform); }

    @Override
    public Matrix4f referenceTransform() {
        return new Matrix4f(referenceTransform);
    }

    /** Allocation-free copy for per-frame callers. */
    public Matrix4f referenceTransform(Matrix4f out) {
        return out.set(referenceTransform);
    }
}
