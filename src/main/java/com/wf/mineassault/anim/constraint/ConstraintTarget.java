package com.wf.mineassault.anim.constraint;

import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.RigRole;

/** Typed address of a constraint input/output frame. */
public sealed interface ConstraintTarget permits ConstraintTarget.SemanticFrame, ConstraintTarget.MotionFrame {
    String describe();

    /** A singleton semantic role, or a role in a named repeatable interface on a component instance. */
    record SemanticFrame(String component, RigRole role, String interfaceId) implements ConstraintTarget {
        public SemanticFrame {
            if (component == null || component.isBlank()) throw new IllegalArgumentException("component must not be blank");
            if (role == null) throw new IllegalArgumentException("semantic role must not be null");
            if (interfaceId != null && interfaceId.isBlank()) {
                throw new IllegalArgumentException("interface id must not be blank");
            }
        }

        public SemanticFrame(String component, RigRole role) {
            this(component, role, null);
        }

        @Override
        public String describe() {
            return component + "." + role.key() + (interfaceId == null ? "" : "[" + interfaceId + "]");
        }
    }

    /** A sampled channel from a normalized reusable motion target rig. */
    record MotionFrame(String component, MotionChannel channel) implements ConstraintTarget {
        public MotionFrame {
            if (component == null || component.isBlank()) throw new IllegalArgumentException("component must not be blank");
            if (channel == null) throw new IllegalArgumentException("motion channel must not be null");
        }

        @Override
        public String describe() {
            return component + ".motion." + channel.key();
        }
    }
}
