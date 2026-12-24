package com.wf.mineassault.pack;

import java.util.Locale;

public enum RigRole {
    ROOT,

    MUZZLE,
    BREECH,
    EJECT,

    BUTT,
    CHEEK,

    GRIP_RIGHT,
    GRIP_LEFT,

    SIGHT_REAR,
    SIGHT_FRONT,
    /** Tangent leaf moving node: origin on its hinge, X = hinge axis; {@code sight_rear} (notch) its child. */
    SIGHT_LEAF,

    MAG_SOCKET,
    /** Outgoing magazine of a {@code magazine_drop} motion; rest = the MAG_SOCKET frame (same parent). */
    MAG_DROP,
    /** Mag release button / paddle moving node; {@code mag_release_grab} = its pressed face. */
    MAG_RELEASE,
    MAG_RELEASE_GRAB,
    /** Forward assist plunger moving node; {@code forward_assist_grab} = its struck face. */
    FORWARD_ASSIST,
    FORWARD_ASSIST_GRAB,
    LOAD_SOCKET,
    /** Round in hand of a {@code round} motion (hidden unless a playing clip keys it); rest = LOAD_SOCKET (same parent). */
    HELD_ROUND,
    /**
     * Tube loading port's shell carrier / lifter moving node: origin on its hinge, rest = down. Turned about local X by
     * {@code extras.mineassaultLift} rad while the held round passes under it ({@link SemanticRig#gate}).
     */
    LOAD_GATE,

    PUMP,
    /** Break-open barrel / swing-out chamber moving node; origin at its hinge, rest = closed. */
    CHAMBER,
    /** Hand hold on the {@code chamber} part (MGL front frame): rides its swing; rest = {@code grip_left}'s frame, a
     * fitted grip's hold moves both. */
    CHAMBER_GRAB,
    /** Revolver cylinder moving node; origin on its axis. */
    CYLINDER,
    /** Hammer moving node; origin at its pin, rest = down. */
    HAMMER,
    PUMP_GRAB,

    CHARGING_HANDLE,
    CHARGING_GRAB,

    BOLT,
    SLIDE,

    TRIGGER,
    SELECTOR,
    /** Safety apart from the {@code selector} (blade, cross bolt) moving node; rest = fire, {@code mineassaultPress} = safe. */
    SAFETY,

    MOUNT,
    /** Parent-side transform for one fixed attachment slot; the interface ID is the slot key. */
    MOUNT_SOCKET,
    GRAB,
    SIGHT_EYE,
    SIGHT_LENS,
    BELT_FEED,
    /** Where a one-piece belt leaves the receiver empty; origin at the port, X = leaving, Z = cartridge axis. */
    BELT_EXIT,
    BELT_BOX_SOCKET,
    /** TODO strip from the shipped belt boxes + format: ignored. */
    BELT_SPAWN,
    /** Belt box lid opening: origin over it at the rim the belt clears, -Y into the box; absent => mouth derived (BeltView). */
    BELT_MOUTH,
    /**
     * Drawn belt path point after {@code belt_feed}; interface {@code belt_guide_<n>}, path order = n. Links lie on
     * the curve feed -> guides (belt has no collision), then hang from the last; box: guides >= half a pitch before its
     * mouth plane, then curve into the mouth.
     */
    BELT_GUIDE,
    /** Belt feed top cover moving node; origin at its hinge, rest = closed. */
    FEED_COVER,

    /** Indexed frame pairs used to describe authored linear mounting rails. */
    RAIL_START,
    RAIL_END,
    MOUNT_END,
    BOLT_GRAB,
    /** Hand contact on {@link #FEED_COVER}. */
    COVER_GRAB,
    STOCK,
    /** Hand contact on the folding stock, under a {@link SemanticRig.Stow} node. */
    STOCK_GRAB,
    /** Quick-change barrel assembly moving node, rest = seated; muzzle, its sockets and devices under it. */
    BARREL,
    /** Hand contact on {@link #BARREL}. */
    BARREL_GRAB,
    BIPOD,
    BIPOD_LEFT_CONTACT,
    BIPOD_RIGHT_CONTACT,
    /** Bipod attachment leg moving node (subtree swings on deploy); origin at its top, rest = stowed. */
    BIPOD_LEG_LEFT,
    BIPOD_LEG_RIGHT,
    /** Laser emitter, beam along -Z; repeatable, one interface per beam. */
    LASER,
    /** Weapon light, beam along -Z, cookie up +Y; repeatable. Attachment without one => its {@code mount}. */
    FLASHLIGHT,
    /**
     * Integrated flip magnifier: moving node (rest = folded) and its raised local pose (same parent). Add-on magnifier:
     * {@code MAGNIFIER} alone, rest = raised.
     */
    MAGNIFIER,
    MAGNIFIER_UP,
    /** Underbarrel folding sight moving node: origin on its hinge, rest = raised (sight line). */
    SIGHT_FOLD,
    /** {@link #SIGHT_FOLD}'s folded local pose (same parent): underbarrel unarmed and no clip keying it. */
    SIGHT_STOWED,
    /** Grenade safety pin (ring frame): off hand grips here; hidden once pulled. */
    PIN,
    /** Grenade spoon (lever) at rest and its fully released local pose (same parent). */
    SPOON,
    SPOON_RELEASED,
    /** Front of the ADS eye range from CHEEK (same parent); player-picked notch, {@code Rail.PITCH_MM} steps. */
    CHEEK_END,
    /** Elbow hint at the reference pose ({@link com.wf.wflib.view.api.ArmViewPose} hinted solve); clips do not move it. */
    ELBOW_RIGHT,
    ELBOW_LEFT,
    /**
     * Static empty: chambered round's rim centre on the bore, axes = root (-Z to the muzzle); never under {@code bolt} /
     * {@code slide} / {@code charging_handle}. Round / case drawn there while the action is open.
     */
    CHAMBER_SEAT,
    /** Revolver ejector (rod + star) moving node, child of {@code cylinder}: pushed along its +Z by the eject stroke. */
    EXTRACTOR,
    /** Barrel cluster moving node: origin on its axis (local Z), turned by the {@code windup} spin. */
    ROTOR;

    /** Exact glTF {@code extras.mineassaultRole} value; foreign names are normalized by converters. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static RigRole fromKey(String key) {
        for (RigRole role : values()) {
            if (role.key().equals(key)) {
                return role;
            }
        }
        throw new IllegalArgumentException("unknown MineAssault rig role '" + key + "'");
    }
}
