package com.wf.mineassault.pack;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** A named, repeatable semantic interface such as one optic channel or one rail segment. */
public record SemanticInterface(String id, Map<RigRole, RigNode> nodes) {
    public SemanticInterface {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("interface id must not be blank");
        EnumMap<RigRole, RigNode> copy = new EnumMap<>(RigRole.class);
        copy.putAll(nodes);
        nodes = Collections.unmodifiableMap(copy);
    }

    @Nullable public RigNode get(RigRole role) { return nodes.get(role); }

    public RigNode require(RigRole role) {
        RigNode node = get(role);
        if (node == null) throw new IllegalArgumentException("interface '" + id + "' missing " + role.key());
        return node;
    }
}
