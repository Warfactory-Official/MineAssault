package com.wf.mineassault.pack.def;

import org.joml.Vector3f;
import org.joml.Vector3fc;

/** {@code rotate}: degrees, XYZ. */
public record Transform(Vector3fc translate, Vector3fc rotate, Vector3fc scale) {
    public static final Transform IDENTITY = new Transform(new Vector3f(), new Vector3f(), new Vector3f(1, 1, 1));
}
