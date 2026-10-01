package com.wf.mineassault.pack;

import com.wf.mineassault.anim.RigNode;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Capability-derived requirements for explicitly role-annotated models. Legacy assets are validated elsewhere. */
public final class RigValidator {
    private static final EnumSet<RigRole> FRAME_ROLES = EnumSet.of(RigRole.MUZZLE, RigRole.BREECH, RigRole.EJECT,
            RigRole.BUTT, RigRole.CHEEK, RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT, RigRole.SIGHT_REAR,
            RigRole.SIGHT_FRONT, RigRole.MAG_SOCKET, RigRole.LOAD_SOCKET, RigRole.PUMP_GRAB,
            RigRole.CHARGING_GRAB, RigRole.MOUNT, RigRole.GRAB, RigRole.SIGHT_EYE, RigRole.BELT_FEED,
            RigRole.BELT_BOX_SOCKET);

    private RigValidator() {
    }

    public static List<String> gun(GunDef gun, SemanticRig rig, boolean ejectsCases) {
        List<String> errors = new ArrayList<>();
        require(rig, errors, RigRole.ROOT, "a canonical gun needs a weapon root");
        require(rig, errors, RigRole.MUZZLE, "projectiles and muzzle effects need an exit frame");
        require(rig, errors, RigRole.BREECH, "the physical bore needs a rear frame");
        require(rig, errors, RigRole.GRIP_RIGHT, "a held gun needs a primary hand contact");
        switch (gun.feed()) {
            case GunDef.Feed.Magazine ignored -> require(rig, errors, RigRole.MAG_SOCKET,
                    "feed.type = detachable magazine");
            case GunDef.Feed.Belt ignored -> {
                require(rig, errors, RigRole.BELT_FEED, "feed.type = belt");
                require(rig, errors, RigRole.BELT_BOX_SOCKET, "feed.type = belt with a detachable container");
            }
            case GunDef.Feed.Internal ignored -> {
            }
        }
        if (gun.ads().aimNode() != null || rig.has(RigRole.SIGHT_REAR) || rig.has(RigRole.SIGHT_FRONT)) {
            require(rig, errors, RigRole.SIGHT_REAR, "integral iron sights need a rear frame");
            require(rig, errors, RigRole.SIGHT_FRONT, "integral iron sights need a front frame");
        }
        if (gun.pose().hold() == GunDef.Hold.SHOULDER) {
            require(rig, errors, RigRole.BUTT, "pose.hold = shoulder");
        }
        if (ejectsCases) {
            require(rig, errors, RigRole.EJECT, "accepted ammunition produces a spent case");
        }
        frames(rig, errors);
        axis(rig, errors, RigRole.BREECH, RigRole.MUZZLE, "bore");
        axis(rig, errors, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, "iron sight line");
        return List.copyOf(errors);
    }

    public static List<String> magazine(MagazineDef magazine, SemanticRig rig) {
        List<String> errors = new ArrayList<>();
        require(rig, errors, RigRole.ROOT, "a separate magazine needs a root");
        require(rig, errors, RigRole.MOUNT, "a detachable magazine needs a seating frame");
        frames(rig, errors);
        return List.copyOf(errors);
    }

    public static List<String> attachment(AttachmentDef attachment, SemanticRig rig) {
        List<String> errors = new ArrayList<>();
        require(rig, errors, RigRole.ROOT, "a separate attachment needs a root");
        require(rig, errors, RigRole.MOUNT, "an attachment needs a mounting frame");
        if (attachment.sight() != null) {
            require(rig, errors, RigRole.SIGHT_EYE, "an optic needs an eye/exit-pupil frame");
            require(rig, errors, RigRole.SIGHT_LENS, "an optic needs lens geometry");
        }
        frames(rig, errors);
        return List.copyOf(errors);
    }

    private static void require(SemanticRig rig, List<String> errors, RigRole role, String reason) {
        if (!rig.has(role)) {
            errors.add("missing semantic role " + role.key() + " required because " + reason);
        }
    }

    private static void frames(SemanticRig rig, List<String> errors) {
        for (RigRole role : FRAME_ROLES) {
            RigNode node = rig.get(role);
            if (node != null && node.mesh()) {
                errors.add("semantic role " + role.key() + " on " + node.gltfNodeName()
                        + " must be a meshless frame");
            }
        }
    }

    /** Authored -Z must follow the independently positioned second frame. */
    private static void axis(SemanticRig rig, List<String> errors, RigRole rear, RigRole front, String label) {
        RigNode a = rig.get(rear), b = rig.get(front);
        if (a == null || b == null) {
            return;
        }
        Vector3f toward = b.referenceTransform().getTranslation(new Vector3f())
                .sub(a.referenceTransform().getTranslation(new Vector3f()));
        if (toward.lengthSquared() < 1e-8F) {
            errors.add(label + " semantic frames coincide");
            return;
        }
        Vector3f forward = a.referenceTransform().transformDirection(new Vector3f(0, 0, -1)).normalize();
        if (forward.dot(toward.normalize()) < 0.98F) {
            errors.add("semantic role " + rear.key() + " -Z does not point along the " + label);
        }
    }
}
