package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.*;
import org.joml.Vector3f;

import java.util.*;

/** Capability-derived requirements for role-annotated models. */
public final class RigValidator {
    private static final EnumSet<RigRole> FRAME_ROLES = EnumSet.of(RigRole.MUZZLE, RigRole.BREECH, RigRole.EJECT,
            RigRole.BUTT, RigRole.CHEEK, RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT, RigRole.SIGHT_REAR,
            RigRole.SIGHT_FRONT, RigRole.MAG_SOCKET, RigRole.MAG_DROP, RigRole.LOAD_SOCKET, RigRole.PUMP_GRAB,
            RigRole.CHARGING_GRAB, RigRole.MOUNT, RigRole.GRAB, RigRole.SIGHT_EYE, RigRole.BELT_FEED,
            RigRole.BELT_EXIT, RigRole.BELT_BOX_SOCKET, RigRole.BELT_SPAWN, RigRole.BELT_MOUTH, RigRole.RAIL_START, RigRole.RAIL_END, RigRole.MOUNT_END,
            RigRole.MOUNT_SOCKET,
            RigRole.BOLT_GRAB, RigRole.COVER_GRAB, RigRole.CHAMBER_GRAB, RigRole.MAG_RELEASE_GRAB, RigRole.FORWARD_ASSIST_GRAB, RigRole.BIPOD_LEFT_CONTACT, RigRole.BIPOD_RIGHT_CONTACT, RigRole.SPOON_RELEASED,
            RigRole.CHEEK_END, RigRole.SIGHT_LEAF, RigRole.BELT_GUIDE, RigRole.ELBOW_RIGHT, RigRole.ELBOW_LEFT,
            RigRole.CHAMBER_SEAT);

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
            case GunDef.Feed.Internal internal -> {
                if (internal.perRound()) {
                    require(rig, errors, RigRole.LOAD_SOCKET, "feed.type = internal with perRound = true");
                    if (!gun.operations().contains(GunOperation.SINGLE_ROUND_LOAD)) {
                        errors.add("feed.type = internal with perRound = true requires operations entry 'single_round_load'");
                    }
                }
            }
            // TODO: cell drawn at MAG_SOCKET once cells have models; container hidden in the gun until then.
            case GunDef.Feed.Cell ignored -> {
            }
        }
        require(rig, errors, RigRole.SIGHT_REAR, "the iron line of sight needs a rear frame");
        require(rig, errors, RigRole.SIGHT_FRONT, "the iron line of sight needs a front frame");
        if (rig.has(RigRole.SIGHT_LEAF)) {
            if (gun.ads().ladder() == null) {
                errors.add("sight_leaf requires ads.ladder (leaf angle per zero step)");
            }
            boolean riding = rig.has(RigRole.SIGHT_REAR)
                    && rig.require(RigRole.SIGHT_REAR).parentSlot() == rig.require(RigRole.SIGHT_LEAF).nodeSlot();
            if (gun.ads().drum().isEmpty() && rig.has(RigRole.SIGHT_REAR) && !riding) {
                errors.add("sight_rear must be a child of sight_leaf (notch rides the leaf)");
            }
            if (!gun.ads().drum().isEmpty() && riding) {
                errors.add("ads.drum: sight_rear must not ride sight_leaf (fixed aperture, star turns past it)");
            }
        }
        for (var entry : gun.slots().entrySet()) {
            String interfaceId = entry.getValue().rail() == null ? entry.getKey().key() : entry.getValue().rail();
            var mountInterface = rig.interfaceById(interfaceId);
            if (entry.getValue().rail() == null) {
                if (mountInterface == null || !mountInterface.nodes().containsKey(RigRole.MOUNT_SOCKET)) {
                    errors.add("slot '" + entry.getKey().key() + "' needs mount_socket interface '"
                            + interfaceId + "'");
                }
            } else if (mountInterface == null || !mountInterface.nodes().containsKey(RigRole.RAIL_START)
                    || !mountInterface.nodes().containsKey(RigRole.RAIL_END)) {
                errors.add("rail '" + interfaceId + "' needs rail_start and rail_end interface frames");
            }
            if (entry.getValue().rail() != null && gun.rails().containsKey(interfaceId)
                    && gun.rails().get(interfaceId).eye() == null) {
                require(rig, errors, RigRole.CHEEK, "rail '" + interfaceId + "' without eye (ADS eye pinned at the cheek)");
            }
        }
        if (rig.has(RigRole.CHEEK_END)) {
            require(rig, errors, RigRole.CHEEK, "cheek_end ends the ADS eye range starting there");
            if (rig.has(RigRole.CHEEK)) {
                RigNode start = rig.require(RigRole.CHEEK), end = rig.require(RigRole.CHEEK_END);
                if (start.parentSlot() != end.parentSlot()) {
                    errors.add("cheek_end must share cheek's parent");
                } else if (start.referenceTransform().getTranslation(new Vector3f())
                        .distance(end.referenceTransform().getTranslation(new Vector3f()))
                        * gun.metresPerUnit() * 1000 < GunDef.Rail.PITCH_MM) {
                    errors.add("cheek_end under " + GunDef.Rail.PITCH_MM + " mm from cheek (one ADS eye notch)");
                }
            }
        }
        if (rig.has(RigRole.CHAMBER_SEAT)) {
            for (RigRole moving : new RigRole[]{RigRole.BOLT, RigRole.SLIDE, RigRole.CHARGING_HANDLE}) {
                if (rig.has(moving) && rig.require(RigRole.CHAMBER_SEAT).parentSlot() == rig.require(moving).nodeSlot()) {
                    errors.add("chamber_seat must not ride " + moving.key() + " (static: the bolt travel is added)");
                }
            }
            axis(rig, errors, RigRole.CHAMBER_SEAT, RigRole.MUZZLE, "chambered round");
        }
        if (rig.has(RigRole.EXTRACTOR)) {
            require(rig, errors, RigRole.CYLINDER, "extractor travels along the cylinder axis");
        }
        if (rig.has(RigRole.ROTOR) && gun.fireModes().stream()
                .noneMatch(m -> gun.mechanics().trigger(m) instanceof Mechanics.Trigger.Windup)) {
            errors.add("rotor needs a windup trigger");
        }
        if (gun.pose().hold() == GunDef.Hold.SHOULDER) {
            require(rig, errors, RigRole.BUTT, "pose.hold = shoulder");
        }
        if (gun.bipod()) {
            require(rig, errors, RigRole.BIPOD, "bipod = true");
            require(rig, errors, RigRole.BIPOD_LEFT_CONTACT, "bipod = true needs the left support contact");
            require(rig, errors, RigRole.BIPOD_RIGHT_CONTACT, "bipod = true needs the right support contact");
        }
        if (ejectsCases) {
            require(rig, errors, RigRole.EJECT, "accepted ammunition produces a spent case");
        }
        for (GunOperation operation : gun.operations()) {
            for (RigRole role : operation.requiredRoles()) {
                require(rig, errors, role, "operations includes '" + operation.key() + "'");
            }
        }
        requireDeclaredOperation(gun, rig, errors, GunOperation.PUMP, RigRole.PUMP, RigRole.PUMP_GRAB);
        requireDeclaredOperation(gun, rig, errors, GunOperation.CHARGING_HANDLE,
                RigRole.CHARGING_HANDLE, RigRole.CHARGING_GRAB);
        if (rig.has(RigRole.BOLT) && !gun.operations().contains(GunOperation.BOLT)
                && !gun.operations().contains(GunOperation.BOLT_MANIPULATION)) {
            errors.add("semantic role bolt requires operations entry 'bolt' or 'bolt_manipulation'");
        }
        if (rig.has(RigRole.BOLT_GRAB) && !gun.operations().contains(GunOperation.BOLT_MANIPULATION)) {
            errors.add("semantic role bolt_grab requires operations entry 'bolt_manipulation'");
        }
        requireDeclaredOperation(gun, rig, errors, GunOperation.SINGLE_ROUND_LOAD, RigRole.LOAD_SOCKET);
        requireDeclaredOperation(gun, rig, errors, GunOperation.SLIDE, RigRole.SLIDE);
        requireDeclaredOperation(gun, rig, errors, GunOperation.TRIGGER, RigRole.TRIGGER);
        requireDeclaredOperation(gun, rig, errors, GunOperation.SELECTOR, RigRole.SELECTOR);
        if (rig.selector() != null && rig.selector().detents().length != gun.fireModes().size()) {
            errors.add("selector mineassaultDetents " + rig.selector().detents().length + " != fireModes "
                    + gun.fireModes().size());
        }
        emitter(gun.parts().laser() != null, rig, errors, RigRole.LASER);
        emitter(gun.parts().flashlight() != null, rig, errors, RigRole.FLASHLIGHT);
        if (!rig.interfaces(RigRole.BELT_GUIDE).isEmpty() && !(gun.feed() instanceof GunDef.Feed.Belt)) {
            errors.add("belt_guide frames require feed.type = belt");
        }
        frames(rig, errors);
        axis(rig, errors, RigRole.BREECH, RigRole.MUZZLE, "bore");
        axis(rig, errors, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, "iron sight line");
        return List.copyOf(errors);
    }

    public static List<String> grenade(SemanticRig rig) {
        List<String> errors = new ArrayList<>();
        require(rig, errors, RigRole.ROOT, "a grenade needs a root");
        require(rig, errors, RigRole.GRIP_RIGHT, "the throwing hand holds the grenade here");
        require(rig, errors, RigRole.PIN, "the off hand pulls the pin here");
        if (rig.has(RigRole.SPOON) != rig.has(RigRole.SPOON_RELEASED)) {
            errors.add("spoon and spoon_released come as a pair (rest, released pose)");
        }
        if (rig.has(RigRole.SPOON) && rig.has(RigRole.SPOON_RELEASED)
                && rig.require(RigRole.SPOON).parentSlot() != rig.require(RigRole.SPOON_RELEASED).parentSlot()) {
            errors.add("spoon_released must share spoon's parent");
        }
        frames(rig, errors);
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
        if (attachment.weapon() != null) {
            require(rig, errors, RigRole.MUZZLE, "an underbarrel weapon needs an exit frame for shot origins and effects");
        }
        if (attachment.suppressor()) {
            require(rig, errors, RigRole.MUZZLE, "a suppressor needs an exit frame for shot origins and effects");
        }
        if (attachment.slot().equals(Slot.BIPOD)) {
            for (RigRole role : new RigRole[]{RigRole.BIPOD, RigRole.BIPOD_LEG_LEFT, RigRole.BIPOD_LEG_RIGHT,
                    RigRole.BIPOD_LEFT_CONTACT, RigRole.BIPOD_RIGHT_CONTACT}) {
                require(rig, errors, role, "a bipod attachment needs " + role.key());
            }
        }
        if (attachment.sight() != null) {
            Set<String> declared = new HashSet<>();
            for (int channel = 0; channel < attachment.sightCount(); channel++) {
                AttachmentDef.Sight sight = attachment.sight(channel);
                String id = sight.channelId();
                if (id == null) {
                    errors.add("sight.channels[" + channel + "] needs an id matching a semantic optic interface");
                    continue;
                }
                declared.add(id);
                var frames = rig.interfaceById(id);
                if (frames == null) {
                    errors.add("sight.channels[" + channel + "].id '" + id + "' has no matching model interface");
                } else if (!frames.nodes().containsKey(RigRole.SIGHT_EYE)
                        || !frames.nodes().containsKey(RigRole.SIGHT_LENS)) {
                    errors.add("sight.channels[" + channel + "].id '" + id
                            + "' must resolve sight_eye and sight_lens");
                }
            }
            for (var frames : rig.interfaces().values()) {
                if (frames.nodes().containsKey(RigRole.SIGHT_EYE) && !declared.contains(frames.id())) {
                    errors.add("model optic interface '" + frames.id() + "' has no sight.channels entry");
                }
            }
        }
        attachment.slots().forEach((slot, sd) -> {
            String id = sd.rail() == null ? slot.key() : sd.rail();
            var mountInterface = rig.interfaceById(id);
            if (sd.rail() == null && (mountInterface == null || !mountInterface.nodes().containsKey(RigRole.MOUNT_SOCKET))) {
                errors.add("nested slot '" + slot.key() + "' needs mount_socket interface '" + id + "'");
            } else if (sd.rail() != null && (mountInterface == null || !mountInterface.nodes().containsKey(RigRole.RAIL_START)
                    || !mountInterface.nodes().containsKey(RigRole.RAIL_END))) {
                errors.add("nested slot '" + slot.key() + "' needs rail_start + rail_end interface '" + id + "'");
            }
        });
        if (rig.has(RigRole.MOUNT) && rig.has(RigRole.MOUNT_END)) {
            axis(List.of(rig.require(RigRole.MOUNT), rig.require(RigRole.MOUNT_END)), errors,
                    "attachment mount footprint");
        }
        if (rig.has(RigRole.MOUNT) && rig.has(RigRole.MUZZLE)) {
            axis(List.of(rig.require(RigRole.MOUNT), rig.require(RigRole.MUZZLE)), errors, "muzzle exit");
        }
        weapon(attachment, rig, errors);
        emitter(attachment.laser() != null, rig, errors, RigRole.LASER);
        if (attachment.flashlight() == null && !rig.interfaces(RigRole.FLASHLIGHT).isEmpty()) {
            errors.add("flashlight interface frames require a flashlight definition");
        }
        magnifier(attachment, rig, errors);
        frames(rig, errors);
        return List.copyOf(errors);
    }

    /**
     * Underbarrel roles: sight line ({@code sight_rear} slides along its parent's +Y per ladder step) + hand grips;
     * {@code grip_left} alone = host left-hand hold (vertical grip).
     */
    private static void weapon(AttachmentDef attachment, SemanticRig rig, List<String> errors) {
        boolean sight = rig.has(RigRole.SIGHT_REAR) || rig.has(RigRole.SIGHT_FRONT);
        if (attachment.weapon() == null) {
            if (sight || rig.has(RigRole.GRIP_RIGHT)) {
                errors.add("sight_rear / sight_front / grip_right on an attachment require weapon");
            }
            return;
        }
        if (!sight) {
            return;
        }
        require(rig, errors, RigRole.SIGHT_REAR, "a weapon sight line runs sight_rear -> sight_front");
        require(rig, errors, RigRole.SIGHT_FRONT, "a weapon sight line runs sight_rear -> sight_front");
        if (attachment.weapon().ads().ladder() == null) {
            errors.add("weapon sight line requires weapon.ads.ladder (aperture height per zero step)");
        }
        if (rig.has(RigRole.SIGHT_REAR) && rig.require(RigRole.SIGHT_REAR).parentSlot() < 0) {
            errors.add("sight_rear needs a parent (its travel = the parent's +Y)");
        }
        axis(rig, errors, RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, "weapon sight line");
        if (rig.has(RigRole.SIGHT_FOLD) != rig.has(RigRole.SIGHT_STOWED)) {
            errors.add("sight_fold and sight_stowed come together");
        } else if (rig.has(RigRole.SIGHT_FOLD)
                && rig.require(RigRole.SIGHT_STOWED).parentSlot() != rig.require(RigRole.SIGHT_FOLD).parentSlot()) {
            errors.add("sight_stowed must share the parent of sight_fold");
        }
    }

    /** Integrated magnifier: up frame beside the moving node; its channel's eye + lens move with it. */
    private static void magnifier(AttachmentDef attachment, SemanticRig rig, List<String> errors) {
        boolean declared = attachment.magnifier() != null && attachment.magnifier().channel() != null;
        boolean roles = rig.has(RigRole.MAGNIFIER) || rig.has(RigRole.MAGNIFIER_UP);
        if (!declared) {
            if (rig.has(RigRole.MAGNIFIER_UP) || roles && attachment.magnifier() == null) {
                errors.add("magnifier role requires magnifier, magnifier_up magnifier.channel");
            }
            return;
        }
        require(rig, errors, RigRole.MAGNIFIER, "magnifier.channel flips a model part");
        require(rig, errors, RigRole.MAGNIFIER_UP, "magnifier.channel flips a model part");
        if (!rig.has(RigRole.MAGNIFIER) || !rig.has(RigRole.MAGNIFIER_UP)) {
            return;
        }
        RigNode moving = rig.require(RigRole.MAGNIFIER);
        if (rig.require(RigRole.MAGNIFIER_UP).parentSlot() != moving.parentSlot()) {
            errors.add("magnifier_up must share the parent of magnifier");
        }
        var frames = rig.interfaceById(attachment.magnifier().channel());
        if (frames != null) {
            for (RigNode node : frames.nodes().values()) {
                if (node.parentSlot() != moving.nodeSlot()) {
                    errors.add("magnifier channel " + node.role().key() + " must be a child of magnifier");
                }
            }
        }
    }

    private static void emitter(boolean declared, SemanticRig rig, List<String> errors, RigRole role) {
        boolean frames = !rig.interfaces(role).isEmpty();
        if (declared && !frames) {
            errors.add(role.key() + " needs at least one " + role.key() + " interface frame");
        } else if (!declared && frames) {
            errors.add(role.key() + " interface frames require a " + role.key() + " definition");
        }
    }

    private static void require(SemanticRig rig, List<String> errors, RigRole role, String reason) {
        if (!rig.has(role)) {
            errors.add("missing semantic role " + role.key() + " required because " + reason);
        }
    }

    private static void requireDeclaredOperation(GunDef gun, SemanticRig rig, List<String> errors,
                                                 GunOperation operation, RigRole... roles) {
        boolean present = false;
        for (RigRole role : roles) present |= rig.has(role);
        if (present && !gun.operations().contains(operation)) {
            errors.add("semantic role " + roles[0].key() + " requires operations entry '"
                    + operation.key() + "'");
        }
        if (roles.length > 1) {
            for (RigRole role : roles) {
                if (rig.has(role) != present) {
                    errors.add("operation '" + operation.key() + "' requires the complete role pair "
                            + roles[0].key() + "/" + roles[1].key());
                    break;
                }
            }
        }
    }

    private static void frames(SemanticRig rig, List<String> errors) {
        rig.roles().forEach((role, node) -> {
            if (FRAME_ROLES.contains(role) && node.mesh()) {
                errors.add("semantic role " + role.key() + " on " + node.gltfNodeName() + " must be a meshless frame");
            }
            validateFrame(node, errors, true);
        });
        for (var semanticInterface : rig.interfaces().values()) {
            for (RigNode node : semanticInterface.nodes().values()) {
                if (node.mesh() && node.role() != RigRole.SIGHT_LENS) {
                    errors.add("semantic role " + node.role().key() + " on " + node.gltfNodeName()
                            + " must be a meshless frame");
                }
                if (!node.mesh() && node.role() == RigRole.SIGHT_LENS) {
                    errors.add("semantic role sight_lens on " + node.gltfNodeName()
                            + " must identify the lens surface mesh");
                }
                validateFrame(node, errors, node.role() != RigRole.SIGHT_LENS);
            }
            if (semanticInterface.nodes().containsKey(RigRole.SIGHT_EYE)) {
                axis(List.of(semanticInterface.require(RigRole.SIGHT_EYE),
                        semanticInterface.require(RigRole.SIGHT_LENS)), errors,
                        "optic interface '" + semanticInterface.id() + "'");
            }
            if (semanticInterface.nodes().containsKey(RigRole.RAIL_START)) {
                axis(List.of(semanticInterface.require(RigRole.RAIL_START),
                        semanticInterface.require(RigRole.RAIL_END)), errors,
                        "rail interface '" + semanticInterface.id() + "'");
            }
        }
    }

    private static void validateFrame(RigNode node, List<String> errors, boolean uniformScale) {
        var frame = node.referenceTransform();
        float[] matrix = new float[16];
        frame.get(matrix);
        boolean finite = true;
        for (float value : matrix) finite &= Float.isFinite(value);
        float x = (float) Math.sqrt(frame.m00() * frame.m00() + frame.m01() * frame.m01() + frame.m02() * frame.m02());
        float y = (float) Math.sqrt(frame.m10() * frame.m10() + frame.m11() * frame.m11() + frame.m12() * frame.m12());
        float z = (float) Math.sqrt(frame.m20() * frame.m20() + frame.m21() * frame.m21() + frame.m22() * frame.m22());
        float xy = frame.m00() * frame.m10() + frame.m01() * frame.m11() + frame.m02() * frame.m12();
        float xz = frame.m00() * frame.m20() + frame.m01() * frame.m21() + frame.m02() * frame.m22();
        float yz = frame.m10() * frame.m20() + frame.m11() * frame.m21() + frame.m12() * frame.m22();
        float det = frame.determinant3x3();
        if (!finite || !Float.isFinite(det) || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                || Math.abs(det) < 1e-8F || x < 1e-6F || y < 1e-6F || z < 1e-6F) {
            errors.add("semantic role " + node.role().key() + " on " + node.gltfNodeName()
                    + " needs a finite, invertible frame with nonzero scale");
        } else if (det < 0) {
            errors.add("semantic role " + node.role().key() + " on " + node.gltfNodeName()
                    + " is mirrored (negative determinant)");
        } else if (uniformScale && (Math.abs(x - y) > 1e-4F * Math.max(x, y)
                || Math.abs(x - z) > 1e-4F * Math.max(x, z))) {
            errors.add("semantic role " + node.role().key() + " on " + node.gltfNodeName()
                    + " needs nonzero uniform scale");
        } else if (uniformScale && (Math.abs(xy) > 1e-4F * x * y || Math.abs(xz) > 1e-4F * x * z
                || Math.abs(yz) > 1e-4F * y * z)) {
            errors.add("semantic role " + node.role().key() + " on " + node.gltfNodeName()
                    + " axes are not orthogonal");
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

    private static void axis(List<RigNode> frames, List<String> errors, String label) {
        if (frames.size() != 2) return;
        RigNode eye = frames.getFirst(), target = frames.getLast();
        Vector3f toward = target.referenceTransform().getTranslation(new Vector3f())
                .sub(eye.referenceTransform().getTranslation(new Vector3f()));
        if (toward.lengthSquared() < 1e-8F) {
            errors.add(label + " semantic frames coincide");
            return;
        }
        Vector3f forward = eye.referenceTransform().transformDirection(new Vector3f(0, 0, -1)).normalize();
        if (forward.dot(toward.normalize()) < 0.98F) errors.add(label + " -Z does not point along its frame pair");
    }
}
