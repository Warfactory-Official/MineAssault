package com.wf.mineassault.anim;

import org.joml.Matrix4f;

/** One explicitly assigned semantic node in the model's reference pose. */
public record RigNode(RigRole role, String gltfNodeName, Matrix4f referenceTransform, boolean mesh) {
    public RigNode {
        referenceTransform = new Matrix4f(referenceTransform);
    }

    @Override
    public Matrix4f referenceTransform() {
        return new Matrix4f(referenceTransform);
    }
}
