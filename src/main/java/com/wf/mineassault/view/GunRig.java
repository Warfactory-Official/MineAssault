package com.wf.mineassault.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.pack.MotionResolver;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.pack.*;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.view.api.ArmViewPose;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/** {@link GunPoser} + draw state of one gun def's model: hidden parts, sights, morphs, view-space arm goals. */
public final class GunRig extends GunPoser {
    /** Butt corners within this fraction of the gun length of the rearmost one. */
    static final float BUTT_BAND = 0.03F;
    /** Trigger finger travel, m. */
    private static final float TRIGGER_TRAVEL = 0.008F;

    final GemRenderGltfModel model;
    /** {@code belt_guide} slots, path order. */
    final int[] beltGuides;
    /** Posed at {@link GunAnimator#reference}, loaded / empty: sight alignment (animations move the gun off it). */
    final Matrix4f[] reference;
    final Matrix4f[] referenceEmpty;
    @Nullable
    final float[] morphs;
    public final int aim;
    /** Parent of {@link #aim}: its +Y = aperture travel. */
    final int aimTravel;
    /** Ladder irons' aperture along {@link #aimTravel} +Y, its units; set by the last sight solve. */
    float aperture;
    /** SIGHT_LEAF; -1 => ladder slides {@link #aim}. {@code ads.drum}: both. */
    final int leaf;
    /** {@link #leaf} turn about its X, rad; set by the last sight solve. */
    float leafAngle;
    private final Quaternionf leafTurn = new Quaternionf();
    /** CYLINDER slot when indexed ({@link SemanticRig#index}); -1 none. */
    private final int drum;
    /** Drum turn per fed round, rad. */
    private final float drumStep;
    /** ROTOR slot; -1 none. */
    private final int rotor;
    /** Rotor rate at full spin, rad/s: one barrel per shot. */
    private final float rotorRate;
    /** Most it turns per frame, rad: past half a barrel pitch the cluster reads still or backwards. */
    private final float rotorStep;
    /** {@link SemanticRig#unloadTurn}; -1 none. */
    private final float unloadTurn;
    /**
     * One drawn holder's followers and frame flags: the rig is shared by every holder of its def.
     * Drum angle (rad) + rate: critically damped follower ({@link #DRUM_OMEGA}) of {@code drumStep * rounds};
     * > 2 steps off => snap. LOAD_LOOP, rounds > 0: target = last fed round turned off the gate over the first
     * {@link #DRUM_TURN} s (minimum jerk), then the next fed; never backward (count syncs ~60 ms into the next loop).
     * UNLOAD: one step back over {@link #DRUM_TURN} s from {@link #unloadTurn}.
     */
    static final class Drawn {
        float drumShown = Float.NaN, drumRate;
        long drumNanos;
        float rotorTurn;
        long rotorNanos;
        /** UNLOAD: held round shown this action => its drum node (last fed) hidden until the count commits. */
        boolean unloadTaken;
        /** Drawn {@link #gatePush} share: rises with it, falls at most 1 / {@link #GATE_RETURN} per s. */
        float gateShown;
        long gateNanos;
        /** Cylinder unloaded: nothing left on the round nodes. */
        boolean emptied;
        /** A round model is drawn at the held seat => the held node's own meshes hidden. */
        boolean carries;
        /** The extractor has something to push out this action ({@link #extract}). */
        boolean extracts;
        @Nullable
        private GunAction extractAction;
        @Nullable
        private Object gun;
        private int holder;
        private boolean drawing;

        /**
         * Followers belong to one gun in one pair of hands: another {@code gun} or {@code holder}, or a draw starting
         * (an identical gun shares the rig) => dropped, returns true.
         */
        boolean follow(Object gun, int holder, @Nullable GunAction a) {
            boolean draw = a == GunAction.DRAW || a == GunAction.DRAW_EMPTY;
            boolean changed = gun != this.gun || holder != this.holder || draw && !drawing;
            this.gun = gun;
            this.holder = holder;
            drawing = draw;
            if (changed) {
                drumShown = Float.NaN;
                drumRate = gateShown = 0;
                unloadTaken = extracts = false;
            }
            return changed;
        }

        /** {@code ejecting} latched for the rest of {@code a}: the server clears what leaves mid action. */
        void extract(@Nullable GunAction a, boolean ejecting) {
            extracts = ejecting || extracts && a == extractAction;
            extractAction = a;
        }
    }

    /** rad/s: loaded drum's follow stiffness; settles ~6/omega s, no overshoot. */
    private static final float DRUM_OMEGA = 24F;
    private static final float DRUM_TURN = 0.3F;
    private static final float ROTOR_PITCH = 0.4F;
    final int front;
    /** Eye depth is projected onto the iron line from this authored cheek contact. */
    final int cheek;
    /** CHEEK_END; -1 => eye at CHEEK. */
    final int cheekEnd;
    /** HELD_ROUND slot (hidden unless a sampled clip keys {@code round}); -1 none. */
    private final int heldRound;
    /** ELBOW_RIGHT, ELBOW_LEFT slots; -1 none. */
    private final int[] elbowHint;
    /**
     * Where {@link #heldSeat} draws: ALIGNED => held_round rim -> tip extras; SEAT => empty round node's pose carried by
     * HELD_ROUND's offset from rest (rockets); RIM => empty HELD_ROUND, rim on it, nose -Z; NONE => its own meshes.
     */
    private enum Carry {NONE, ALIGNED, SEAT, RIM}

    private final Carry carried;
    /** {@link Carry#SEAT}: HELD_ROUND rest -> round node rest; else held node local -> round model. */
    private final Matrix4f heldLocal = new Matrix4f();
    private final int[] heldChildren;
    /** CHAMBER_SEAT geometry; null none. */
    @Nullable
    final ChamberRig chamber;
    /** {@link #presentation} by action. */
    private final Map<GunAction, Optional<PortPresentation.Plan>> presentations = new EnumMap<>(GunAction.class);
    /** EXTRACTOR slot; -1 none. */
    private final int extractor;
    /** Parent-local travel per m of the extractor stroke: extractor, then each round node. */
    private final Vector3f extractorStep = new Vector3f();
    private final Vector3f[] roundStep;
    /** m out of the cylinder; s of the push (ending at {@code ejectDelay}), the hold, the return. */
    static final float EXTRACT = 0.023F, EXTRACT_PUSH = 0.066F, EXTRACT_HOLD = 0.067F, EXTRACT_BACK = 0.067F;
    public final int muzzle;
    final int eject;
    /** BUTT; -1 => {@link #butt} derived. */
    public final int buttNode;
    /** Metres per model unit: {@code display.thirdPerson} scale in the arm frame (converters: real length). */
    public final float metres;
    /** Viewmodel-space wrist goals. */
    private final Vector3f[] playerArmHandView = {new Vector3f(), new Vector3f()};
    /** Elbow pole direction (weapon base axes) sampled from the active clip's pole channel; valid when set. */
    private final Vector3f[] playerArmPole = {new Vector3f(), new Vector3f()};
    private final boolean[] playerArmPoleSet = new boolean[2];
    /** Hand frame rotation in the space of the last {@link #resolveArmTargets} {@code x}; valid when oriented. */
    private final Quaternionf[] playerArmRotationView = {new Quaternionf(), new Quaternionf()};
    private final Quaternionf resolvedX = new Quaternionf();
    private final Quaternionf motionRotation = new Quaternionf();
    private final Vector3f body = new Vector3f();
    private final Matrix4f inv = new Matrix4f();
    private final Vector3f hand = new Vector3f();
    private final Quaternionf touchRotation = new Quaternionf();
    private final Vector3f renderWrist = new Vector3f();
    /** Butt, model space; body length along the line of sight, m; valid once {@link #buttSet}. */
    final Vector3f butt = new Vector3f();
    public float length;
    boolean buttSet;
    /** {@code parts.camera} node; -1 none. */
    final int camera;
    /** Inverse rest rotation (model space) of {@link #camera}. */
    final Quaternionf cameraRestInv = new Quaternionf();
    /** {@code parts.magazineRender} hide / show slots by magazine. */
    final Map<ResourceLocation, MagNodes> magNodes;
    /** {@code parts.roundNodes} / {@code shellNodes}: slots + counts, pack order. */
    final int[] roundSlots;
    final int[] roundCounts;
    /** Children of each round node: hidden while a held round model is drawn there ({@link #pose}). */
    final int[][] roundChildren;
    final int[] shellSlots;
    final int[] shellCounts;
    final int[] hidden;
    /** LOAD_GATE slot ({@link SemanticRig#gate}); -1 none. */
    private final int gate;
    private final float gateLift;
    private final Vector3f gateMouth = new Vector3f();
    /** LOAD_SOCKET, BREECH slots of a gated gun (tube axis). */
    private final int gateSocket, gateBreech;
    @Nullable
    private final SemanticRig.HeldRound gateRound;
    /** m: held round axis midpoint off the tube axis past this => outside the port; none moved at twice. */
    static final float GATE_PORT = 0.02F;
    /** m: round / port overlap along the tube over which the gate turns fully. */
    static final float GATE_ENGAGE = 0.004F;
    /** s: gate spring-back from full lift once the round leaves it (a quick pass still shows). */
    static final float GATE_RETURN = 0.08F;
    /** s: {@link #freeRoll} in from a gated load's start / out from loadEnd's start (hand back to the grip). */
    static final float FREE_ROLL_IN = 0.3F, FREE_ROLL_OUT = 0.35F;
    /** Last {@link #pose}'s {@link #freeRoll(GunAction, float)}; 0 ungated. */
    private float freeRoll;
    private final Vector3f gp = new Vector3f(), gq = new Vector3f(), gr = new Vector3f(), gs = new Vector3f(),
            gt = new Vector3f();
    /** TRIGGER slot; -1 none. */
    private final int trigger;
    /** TRIGGER local translation of a full {@link #TRIGGER_TRAVEL} pull (rearward). */
    private final Vector3f triggerPull = new Vector3f();
    @Nullable
    final Jiggle jiggle;
    /** {@link #palette} already swung by {@link Jiggle#apply} since the last {@link #pose}. */
    boolean jiggled;

    GunRig(GemRenderGltfModel model, GunDef def, SemanticRig semantic, @Nullable MotionTargetRig motionTargets) {
        super(model.skeleton(), def, semantic, motionTargets, GunModels::skeleton);
        this.model = model;
        morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
        aim = roleSlot(RigRole.SIGHT_REAR);
        aimTravel = aim < 0 ? -1 : table.parentSlots()[aim];
        front = roleSlot(RigRole.SIGHT_FRONT);
        leaf = roleSlot(RigRole.SIGHT_LEAF);
        drum = semantic.index() == 0 ? -1 : roleSlot(RigRole.CYLINDER);
        drumStep = (float) Math.toRadians(semantic.index());
        unloadTurn = semantic.unloadTurn();
        rotor = roleSlot(RigRole.ROTOR);
        float barrel = rotor < 0 ? 0 : (float) (2 * Math.PI / semantic.barrels());
        rotorRate = def.rpm() / 60F * barrel;
        rotorStep = ROTOR_PITCH * barrel;
        cheek = roleSlot(RigRole.CHEEK);
        cheekEnd = roleSlot(RigRole.CHEEK_END);
        elbowHint = new int[]{roleSlot(RigRole.ELBOW_RIGHT), roleSlot(RigRole.ELBOW_LEFT)};
        heldRound = roleSlot(RigRole.HELD_ROUND);
        muzzle = roleSlot(RigRole.MUZZLE);
        eject = roleSlot(RigRole.EJECT);
        buttNode = roleSlot(RigRole.BUTT);
        beltGuides = semantic.beltGuides().stream().mapToInt(n -> require(n.gltfNodeName())).toArray();
        heldParts = ShoulderSwap.parts(semantic, this::require);
        metres = def.metresPerUnit();
        hidden = def.hide().stream().mapToInt(this::require).toArray();
        camera = def.parts().camera() == null ? -1 : require(def.parts().camera().node());
        if (camera >= 0) {
            MountRender.rest(model)[camera].getNormalizedRotation(cameraRestInv).conjugate();
        }
        Map<ResourceLocation, MagNodes> mn = new HashMap<>();
        def.parts().magazineRender().forEach((id, r) -> mn.put(id, new MagNodes(
                r.hide().stream().mapToInt(this::require).toArray(), r.show().stream().mapToInt(this::require).toArray())));
        magNodes = Map.copyOf(mn);
        roundSlots = def.parts().roundNodes().keySet().stream().mapToInt(this::require).toArray();
        roundCounts = def.parts().roundNodes().values().stream().mapToInt(Integer::intValue).toArray();
        int[] parents = table.parentSlots();
        roundChildren = new int[roundSlots.length][];
        for (int i = 0; i < roundSlots.length; i++) {
            int node = roundSlots[i];
            roundChildren[i] = IntStream.range(0, parents.length).filter(c -> parents[c] == node)
                    .toArray();
        }
        shellSlots = def.parts().shellNodes().keySet().stream().mapToInt(this::require).toArray();
        shellCounts = def.parts().shellNodes().values().stream().mapToInt(Integer::intValue).toArray();
        reference = reference(false);
        referenceEmpty = reference(true);
        int held = heldRound;
        heldChildren = held < 0 ? NONE : IntStream.range(0, parents.length).filter(c -> parents[c] == held).toArray();
        carried = carry(semantic);
        int seat = roleSlot(RigRole.CHAMBER_SEAT);
        chamber = seat < 0 ? null : new ChamberRig(reference, seat, roleSlot(RigRole.ROOT), muzzle,
                roleSlot(RigRole.BREECH), eject, roleSlot(RigRole.MAG_SOCKET), metres, roleSlot(RigRole.BOLT),
                roleSlot(RigRole.SLIDE), roleSlot(RigRole.CHARGING_HANDLE));
        extractor = roleSlot(RigRole.CYLINDER) < 0 ? -1 : roleSlot(RigRole.EXTRACTOR);
        roundStep = new Vector3f[roundSlots.length];
        if (extractor >= 0) {
            Vector3f axis = reference[roleSlot(RigRole.CYLINDER)].transformDirection(new Vector3f(0, 0, 1)).normalize();
            step(parents[extractor], axis, extractorStep);
            for (int i = 0; i < roundSlots.length; i++) {
                roundStep[i] = step(parents[roundSlots[i]], axis, new Vector3f());
            }
        }
        jiggle = Jiggle.of(def, model.bounds(), parents, reference, this::require);
        SemanticRig.Gate g = semantic.gate();
        gate = g == null ? -1 : roleSlot(RigRole.LOAD_GATE);
        gateLift = g == null ? 0 : g.lift();
        if (g != null) gateMouth.set(g.mouth());
        gateSocket = gate < 0 ? -1 : roleSlot(RigRole.LOAD_SOCKET);
        gateBreech = gate < 0 ? -1 : roleSlot(RigRole.BREECH);
        gateRound = gate < 0 || heldRound < 0 ? null : semantic.heldRound();
        trigger = roleSlot(RigRole.TRIGGER);
        if (trigger >= 0) {
            int parent = parents[trigger];
            triggerPull.set(0, 0, TRIGGER_TRAVEL / metres);
            if (parent >= 0) {
                new Matrix4f(reference[parent]).invert().transformDirection(triggerPull);
            }
        }
    }

    private Carry carry(SemanticRig semantic) {
        if (heldRound < 0 || semantic.require(RigRole.HELD_ROUND).mesh()) return Carry.NONE;
        SemanticRig.HeldRound h = semantic.heldRound();
        if (h != null) {
            alignRound(h.base(), h.nose(), metres * reference[heldRound].getScale(new Vector3f()).x, heldLocal);
            return Carry.ALIGNED;
        }
        if (heldChildren.length > 0) return Carry.NONE;
        if (!GunLogic.cylinder(def)) {
            for (int i = 0; i < roundSlots.length; i++) {
                if (roundChildren[i].length == 0) {
                    heldLocal.set(reference[heldRound]).invertAffine().mul(reference[roundSlots[i]]);
                    return Carry.SEAT;
                }
            }
        }
        heldLocal.rotationY((float) Math.PI).scale(1 / metres);
        return Carry.RIM;
    }

    /** Node-local frame drawing a round model (base at origin, nose +Z, m) from {@code base} toward {@code nose}. */
    static Matrix4f alignRound(Vector3fc base, Vector3fc nose, float metresPerUnit, Matrix4f out) {
        Vector3f along = new Vector3f(nose).sub(base).normalize();
        return out.translation(base).rotate(new Quaternionf().rotationTo(0, 0, 1, along.x, along.y, along.z))
                .scale(1 / metresPerUnit);
    }

    /** Where a round model goes in the hand -> {@code out} (model space); false => the held node's own meshes. */
    boolean heldSeat(Matrix4f out) {
        if (carried == Carry.NONE) return false;
        out.set(palette[heldRound]).mul(heldLocal);
        return true;
    }

    /** {@link #heldSeat} takes a WFLib cartridge (metres) rather than a round node's model. */
    boolean heldInMetres() {
        return carried == Carry.ALIGNED || carried == Carry.RIM;
    }

    /** {@link #heldSeat} wanted: the sample moves a round this rig draws itself. */
    boolean carrying(GunAnimator.Sample s) {
        return carried != Carry.NONE && keys(s, MotionChannel.ROUND);
    }

    /** The held round shows in the last pose. */
    boolean heldShown() {
        return heldRound >= 0 && palette[heldRound].getScale(gp).x > 1e-6F;
    }

    private static boolean framed(List<GunDef.Segment> segs) {
        MotionDef motion = MotionResolver.byClipKey(MineAssault.content(), segs.getFirst().clip());
        return motion != null && motion.framed();
    }

    /**
     * {@link PortPresentation.Plan} of {@code a} off its clips, built once; null: no round shown at a chamber seat, the
     * action does not work the breech, or its motions are not loaded yet.
     */
    @Nullable
    PortPresentation.Plan presentation(GunAction a) {
        Optional<PortPresentation.Plan> cached = presentations.get(a);
        if (cached != null) return cached.orElse(null);
        List<GunDef.Segment> segs = def.animations().get(a);
        PortPresentation.Plan plan = null;
        if (chamber != null && ChamberView.eligible(def) && PortPresentation.presents(a) && segs != null && !framed(segs)) {
            for (GunDef.Segment segment : segs) {
                if (clip(segment.clip()) == null) return null;
            }
            GunAnimator.Sample sample = new GunAnimator.Sample();
            List<GunDef.Segment> empty = def.animations().get(GunAction.IDLE_EMPTY);
            if (empty != null && a.key().endsWith("Empty") && clip(empty.getFirst().clip()) != null) {
                sample.underClip = empty.getFirst().clip();
                sample.underTime = empty.getFirst().start();
            }
            plan = PortPresentation.Plan.of(chamber, reference, muzzle, roleSlot(RigRole.BREECH), eject, metres,
                    roleSlot(RigRole.SLIDE) >= 0, boxes(),
                    Math.round(GunDef.Segment.seconds(segs) / PortPresentation.STEP) + 1,
                    PortPresentation.whileOpen(a, GunLogic.internalFeed(def)),
                    i -> {
                        GunAnimator.at(segs, i * PortPresentation.STEP, false, sample);
                        Matrix4f[] posed = pose(sample);
                        return new PortPresentation.Posed(posed, hands(posed, sample));
                    });
        }
        presentations.put(a, Optional.ofNullable(plan));
        return plan;
    }

    /** Mesh boxes at the reference pose, hidden nodes out. */
    private List<PortPresentation.Box> boxes() {
        SkinnedBounds bounds = model.bounds();
        List<PortPresentation.Box> out = new ArrayList<>(bounds.size());
        float[] box = new float[6];
        boxes:
        for (int i = 0; i < bounds.size(); i++) {
            int slot = bounds.slot(i);
            for (int h : hidden) {
                if (h == slot) continue boxes;
            }
            bounds.box(i, box);
            out.add(new PortPresentation.Box(reference[slot], new Vector3f(box[0], box[1], box[2]),
                    new Vector3f(box[3], box[4], box[5])));
        }
        return out;
    }

    /**
     * Arm goals of {@code posed}, gun model space, as the arms are drawn ({@link #resolveArmTargets}); null: a hand not
     * on the gun. Leaves the hand state to the frame's own resolve.
     */
    private PortPresentation.Hand[] hands(Matrix4f[] posed, GunAnimator.Sample sample) {
        Matrix4f[] frame = handPalette;
        handPalette = posed;
        touch(0, new Vector3f(), 0);
        touch(1, new Vector3f(), 0);
        resolveArmTargets(new Matrix4f(), sample);
        PortPresentation.Hand[] out = new PortPresentation.Hand[2];
        for (int side = 0; side < 2; side++) {
            if (!playerArmOriented[side]) continue;
            boolean hinted = !playerArmPoleSet[side] && elbowHint[side] >= 0;
            out[side] = new PortPresentation.Hand(new Vector3f(playerArmHandModel[side]),
                    new Quaternionf(playerArmRotationView[side]), playerArmPoleSet[side]
                    ? new Vector3f(playerArmPole[side])
                    : hinted ? reference[elbowHint[side]].getTranslation(new Vector3f()) : null, hinted);
        }
        handPalette = frame;
        return out;
    }

    /** {@code parent}-local move of 1 m along model-space unit {@code axis}. */
    private Vector3f step(int parent, Vector3f axis, Vector3f out) {
        out.set(axis).div(metres);
        return parent < 0 ? out : new Matrix4f(reference[parent]).invertAffine().transformDirection(out);
    }

    /** Extractor travel, m, {@code elapsed} s into a load / unload: full as the cases leave at {@code ejectDelay}. */
    static float extraction(float elapsed, float ejectDelay) {
        float back = ejectDelay + EXTRACT_HOLD;
        return EXTRACT * (MotionBinding.smoothstep(ejectDelay - EXTRACT_PUSH, ejectDelay, elapsed)
                - MotionBinding.smoothstep(back, back + EXTRACT_BACK, elapsed));
    }

    private void shift(int slot, Vector3f step, float m) {
        int q = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
        a[q] += step.x * m;
        a[q + 1] += step.y * m;
        a[q + 2] += step.z * m;
    }

    /** {@link #resolveHands} in the space {@code x} (model -> view) + view-space hand frames and poles. */
    void resolveArmTargets(Matrix4fc x, GunAnimator.Sample sample) {
        x.invertAffine(inv);
        x.getUnnormalizedRotation(resolvedX).normalize();
        resolveHands(inv, sample);
        for (int side = 0; side < 2; side++) {
            x.transformPosition(playerArmHandModel[side], playerArmHandView[side]);
            if (!playerArmOriented[side]) continue;
            Matrix4f grip = gripFrame(side);
            float explicitWeight = playerArmExplicitWeight[side];
            boolean explicitOverride = playerArmExplicitTarget[side];
            boolean touching = touchWeight[side] > 0;
            Quaternionf rotation = playerArmRotationView[side];
            if (grip != null) {
                grip.getUnnormalizedRotation(rotation).normalize().premul(resolvedX);
            } else {
                ArmViewPose.towardWrist(playerArmHandView[side], ArmViewPose.shoulder(side == 1, body), rotation);
            }
            if (explicitOverride) {
                handPalette[animatedHandTarget[side]].getUnnormalizedRotation(motionRotation).normalize()
                        .premul(resolvedX);
                rotation.slerp(motionRotation, explicitWeight);
            }
            if (touching) {
                ArmViewPose.towardWrist(playerArmHandView[side], ArmViewPose.shoulder(side == 1, body),
                        touchRotation);
                rotation.slerp(touchRotation, touchWeight[side]);
            }
            playerArmPoleSet[side] = resolvePole(sample, side, playerArmPole[side]);
        }
    }

    /** {@code sample.clip}'s pole channel at {@code sample.time}; ignores fades (brief, static pole already an
     * approximation). False, {@code out} untouched => keep the caller's static pole. */
    private boolean resolvePole(GunAnimator.Sample sample, int side, Vector3f out) {
        MotionBinding.PoleTrack track = poleTrack(sample.clip, side);
        if (track == null) return false;
        track.sample(sample.time, out);
        return true;
    }

    /** Wrist goal through the drawn gun ({@code renderMatrix}); viewmodel rest stays in view space. */
    public Vector3f playerArmWristView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (!playerArmExplicitTarget[side] && gripFrame(side) == null) {
            return out.set(playerArmHandView[side]);
        }
        renderMatrix.transformPosition(playerArmHandModel[side], renderWrist);
        return viewToWorld.transformPosition(renderWrist, out);
    }

    boolean playerArmOriented(int side) { return playerArmOriented[side]; }

    @Nullable
    private Matrix4f[] unmirrored;
    boolean mirrored;
    /** {@link ShoulderSwap#parts}. */
    private final int[] heldParts;

    /** Mirrored wrist goal of {@code side} carried onto the drawn part it holds ({@link ShoulderSwap#onParts}). */
    void mirroredWristOnParts(int side, Vector3f wrist, Vector3fc rightWrist, Matrix4fc right, Matrix4fc drawn,
                              float dt) {
        ShoulderSwap.onParts(wrist, rightWrist, playerArmExplicitWeight[side], right, drawn, unmirrored, palette,
                heldParts, underParts, carry[side], dt);
    }

    final ShoulderSwap.UnderParts underParts = new ShoulderSwap.UnderParts();
    private final Matrix4f moveBefore = new Matrix4f(), moveAfter = new Matrix4f(), underAt = new Matrix4f();

    /** {@link #mirrorMotion} mirrored this frame: {@code rig}'s round + {@link #underParts}; {@code drawn} = its frame. */
    void mirrorUnder(UnderbarrelRig rig, Matrix4fc drawn, float unit) {
        weaponMove(palette, moveAfter).invertAffine(underAt).mul(drawn);
        weaponMove(unmirrored, moveBefore).mul(underAt);
        moveAfter.mul(underAt);
        rig.mirror(underAt, bore().x(), moveBefore, moveAfter, underParts, unit);
    }

    private final ShoulderSwap.Carry[] carry = {new ShoulderSwap.Carry(), new ShoulderSwap.Carry()};

    /**
     * Left shoulder: {@link #mirrorBody}; hand goals keep the unmirrored pose (first person: {@link ShoulderSwap#arm}
     * mirrors them) unless {@code handsOnDrawn} (third person: no arm mirror).
     */
    void mirrorMotion(boolean on, boolean handsOnDrawn, GunAnimator.Sample sample) {
        handPalette = palette;
        underParts.count = 0;
        mirrored = on;
        if (!on) {
            if (!handsOnDrawn) {
                carry[0].reset();
                carry[1].reset();
            }
            return;
        }
        if (unmirrored == null) {
            unmirrored = new Matrix4f[palette.length];
            Arrays.setAll(unmirrored, i -> new Matrix4f());
        }
        for (int i = 0; i < palette.length; i++) unmirrored[i].set(palette[i]);
        mirrorBody(sample);
        if (!handsOnDrawn) handPalette = unmirrored;
    }

    /** {@link #playerArmPole} rotated into view space through the drawn gun ({@code renderMatrix}); null => no
     * authored pole this frame, caller keeps its static constant. */
    @Nullable
    Vector3f playerArmPoleView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (!playerArmPoleSet[side]) return null;
        renderMatrix.transformDirection(playerArmPole[side], out);
        viewToWorld.transformDirection(out);
        return out;
    }

    /** Hand frame rotation re-expressed through {@code drawnRotation} (the drawn gun's model -> base rotation). */
    Quaternionf playerArmRotation(int side, Quaternionfc drawnRotation, Quaternionf out) {
        return out.set(resolvedX).conjugate().premul(drawnRotation).mul(playerArmRotationView[side]);
    }

    public String playerArmTargetSource(int side) { return playerArmTargetSource[side]; }
    public boolean playerArmExplicitTarget(int side) { return playerArmExplicitTarget[side]; }
    public int playerArmGripSlot(int side) { return grip[side]; }

    /** ELBOW_RIGHT / ELBOW_LEFT at the reference pose through the drawn gun, view space; false none. */
    boolean playerArmHintView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (elbowHint[side] < 0) return false;
        renderMatrix.transformPosition(reference[elbowHint[side]].getTranslation(out));
        viewToWorld.transformPosition(out);
        return true;
    }

    /** {@link #gripFrame} in the reference pose, model units; false none. */
    boolean referenceGrip(int side, Matrix4f out) {
        if (grip[side] < 0) return false;
        out.set(reference[grip[side]]);
        return true;
    }

    public int playerArmMotionTargetSlot(int side) { return animatedHandTarget[side]; }
    Vector3f playerArmHandModel(int side) { return playerArmHandModel[side]; }
    public Vector3f playerArmHandView(int side) { return playerArmHandView[side]; }

    private Matrix4f[] reference(boolean empty) {
        GunAnimator.Sample ref = new GunAnimator.Sample();
        GunAnimator.reference(def, empty, ref);
        return pose(ref);
    }

    /**
     * {@link #butt}, {@link #length} ({@link #deriveButt(SkinnedBounds, NodeTable, Matrix4fc[], int[], int, Matrix4fc,
     * float, Vector3f, String)}); {@code hide} + parked parts ({@link PackItemBody#measure}: spare MW magazines
     * stowed metres away read as a stocked body) left out. Throws => rederived next frame.
     */
    void deriveButt(Matrix4fc aligned) {
        int[] skip = IntStream.concat(Arrays.stream(hidden),
                PackItemBody.measure(model.bounds(), reference, new float[6]).stream()
                        .mapToInt(Integer::intValue)).toArray();
        length = deriveButt(model.bounds(), reference, skip, buttNode, aligned, metres, butt,
                def.id() + " in " + model.atlas());
        buttSet = true;
    }

    /**
     * Butt -> {@code butt}: {@code buttNode} (BUTT, -1 none) on {@code reference}, else rear of the gun body along +Z of
     * {@code aligned} (model -> view, line of sight -Z): mean of the body box corners within {@link #BUTT_BAND} of the
     * gun length of the rearmost ({@code hidden} nodes left out). Returns body length along that axis, m. No body
     * bounds => throws, BUTT too (length needs them).
     */
    static float deriveButt(SkinnedBounds b, Matrix4fc[] reference, int[] hidden, int buttNode, Matrix4fc aligned,
                            float metres, Vector3f butt, String what) {
        float[] box = new float[6];
        int n = 0;
        float[] pts = new float[b.size() * 24];
        Vector3f c = new Vector3f();
        float zMin = Float.POSITIVE_INFINITY, zMax = Float.NEGATIVE_INFINITY;
        boxes:
        for (int i = 0; i < b.size(); i++) {
            int slot = b.slot(i);
            for (int h : hidden) {
                if (h == slot) {
                    continue boxes;
                }
            }
            b.box(i, box);
            for (int k = 0; k < 8; k++) {
                reference[slot].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                        box[(k & 4) != 0 ? 5 : 2], c);
                aligned.transformPosition(c);
                pts[n++] = c.x;
                pts[n++] = c.y;
                pts[n++] = c.z;
                zMin = Math.min(zMin, c.z);
                zMax = Math.max(zMax, c.z);
            }
        }
        if (n == 0) {
            throw new IllegalStateException(what + ": no body bounds for the butt");
        }
        float length = (zMax - zMin) / (float) Math.cbrt(Math.abs(aligned.determinant3x3())) * metres;
        if (buttNode >= 0) {
            reference[buttNode].getTranslation(butt);
            return length;
        }
        float band = zMax - BUTT_BAND * (zMax - zMin);
        float x = 0, y = 0;
        int k = 0;
        for (int i = 0; i < n; i += 3) {
            if (pts[i + 2] >= band) {
                x += pts[i];
                y += pts[i + 1];
                k++;
            }
        }
        aligned.invert(new Matrix4f()).transformPosition(butt.set(x / k, y / k, zMax));
        return length;
    }

    /** Average of available held contact points in model units; rifles add the authored/derived shoulder contact. */
    boolean handlingPivot(boolean oneHanded, Vector3f out) {
        out.zero();
        int contacts = 0;
        int right = grip[0], left = grip[1];
        reference[right].getTranslation(out);
        contacts++;
        if (!oneHanded && left >= 0) {
            reference[left].getTranslation(hand);
            out.add(hand);
            contacts++;
        }
        if (!oneHanded && buttSet) {
            if (buttNode >= 0) reference[buttNode].getTranslation(hand);
            else hand.set(butt);
            out.add(hand);
            contacts++;
        }
        out.div(contacts);
        return true;
    }

    /** Cluster angle after {@code dt} s at {@code spin} of {@code rate}, at most {@code step} on. */
    static float rotorTurn(float turn, float spin, float dt, float rate, float step) {
        return (float) ((turn + Math.min(spin * rate * dt, step)) % (2 * Math.PI));
    }

    record MagNodes(int[] hide, int[] show) {
    }

    /**
     * Pose -> {@link #palette}. {@code magNodes}: seated magazine's {@code show} beats {@code def.hide}. {@code rounds} /
     * {@code spent}: feed counts for round / shell nodes. {@code cases}: spent cases on the round nodes past
     * {@code rounds} (baked round mesh: only its head shows; empty node: WFLib's case). {@code held}: per round node, a
     * round model drawn there => its children hidden; null => none. {@code d}: this holder's followers.
     */
    void pose(GunAnimator.Sample s, PlacementNodes placed, @Nullable MagNodes magNodes, int rounds, int spent,
              int cases, @Nullable boolean[] held, Drawn d) {
        blendState(s);
        if (trigger >= 0 && s.triggerPull > 0) {
            int q = trigger * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
            a[q] += triggerPull.x * s.triggerPull;
            a[q + 1] += triggerPull.y * s.triggerPull;
            a[q + 2] += triggerPull.z * s.triggerPull;
        }
        int[] show = magNodes == null ? NONE : magNodes.show;
        hidden:
        for (int h : hidden) {
            if (placed.shows(h)) {
                continue;
            }
            for (int v : show) {
                if (v == h) {
                    continue hidden;
                }
            }
            table.setScale(a, h, 0, 0, 0);
        }
        if (magNodes != null) {
            for (int h : magNodes.hide) {
                table.setScale(a, h, 0, 0, 0);
            }
        }
        boolean unload = s.action == GunAction.UNLOAD;
        d.unloadTaken = unload && (d.unloadTaken || heldRound >= 0 && keys(s, MotionChannel.ROUND)
                && a[heldRound * NodeTable.TRS_STRIDE + NodeTable.SCALE] > 0);
        int shown = d.unloadTaken ? rounds - 1 : rounds;
        for (int i = 0; i < roundSlots.length; i++) {
            if (d.emptied || shown + cases <= roundCounts[i]) {
                table.setScale(a, roundSlots[i], 0, 0, 0);
            } else if (held != null && held[i]) {
                for (int c : roundChildren[i]) {
                    table.setScale(a, c, 0, 0, 0);
                }
            }
        }
        for (int i = 0; i < shellSlots.length; i++) {
            if (spent <= shellCounts[i]) {
                table.setScale(a, shellSlots[i], 0, 0, 0);
            }
        }
        for (int h : placed.hide()) {
            table.setScale(a, h, 0, 0, 0);
        }
        if (heldRound >= 0 && !keys(s, MotionChannel.ROUND)) {
            table.setScale(a, heldRound, 0, 0, 0);
        }
        if (d.carries) {
            for (int c : heldChildren) {
                table.setScale(a, c, 0, 0, 0);
            }
        }
        if (extractor >= 0 && d.extracts) {
            float out = extraction(s.actionElapsed, def.effects().ejectDelay());
            shift(extractor, extractorStep, out);
            // the star lifts every rim: cases leave, live cartridges drop back with it
            for (int i = 0; i < roundSlots.length; i++) {
                shift(roundSlots[i], roundStep[i], out);
            }
        }
        if (drum >= 0) {
            int q = drum * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            long t = System.nanoTime();
            boolean loop = s.action == GunAction.LOAD_LOOP;
            float u = loop ? Math.min(1F, s.actionElapsed / DRUM_TURN)
                    : unload && unloadTurn >= 0 ? Math.clamp((s.actionElapsed - unloadTurn) / DRUM_TURN, 0F, 1F) : 0;
            float eased = u * u * u * (10 - 15 * u + 6 * u * u);
            float turns = rounds > 0 && loop ? rounds - 1 + eased : rounds > 0 && unload ? rounds - eased : rounds;
            if (loop && Float.isFinite(d.drumShown)) turns = Math.max(turns, d.drumShown / drumStep);
            float target = drumStep * turns, gap = d.drumShown - target;
            if (!(Math.abs(gap) <= 2 * Math.abs(drumStep))) {
                d.drumShown = target;
                d.drumRate = 0;
            } else {
                float dt = Math.min(0.1F, (t - d.drumNanos) * 1e-9F), c = d.drumRate + DRUM_OMEGA * gap;
                float decay = (float) Math.exp(-DRUM_OMEGA * dt);
                d.drumShown = target + (gap + c * dt) * decay;
                d.drumRate = (d.drumRate - DRUM_OMEGA * c * dt) * decay;
            }
            d.drumNanos = t;
            leafTurn.set(a[q], a[q + 1], a[q + 2], a[q + 3]).rotateZ(d.drumShown);
            a[q] = leafTurn.x;
            a[q + 1] = leafTurn.y;
            a[q + 2] = leafTurn.z;
            a[q + 3] = leafTurn.w;
        }
        if (rotor >= 0) {
            int q = rotor * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            long t = System.nanoTime();
            d.rotorTurn = rotorTurn(d.rotorTurn, s.spin, (t - d.rotorNanos) * 1e-9F, rotorRate, rotorStep);
            d.rotorNanos = t;
            leafTurn.set(a[q], a[q + 1], a[q + 2], a[q + 3]).rotateZ(d.rotorTurn);
            a[q] = leafTurn.x;
            a[q + 1] = leafTurn.y;
            a[q + 2] = leafTurn.z;
            a[q + 3] = leafTurn.w;
        }
        if (leaf >= 0) {
            int q = leaf * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            leafTurn.set(a[q], a[q + 1], a[q + 2], a[q + 3]).rotateX(leafAngle);
            a[q] = leafTurn.x;
            a[q + 1] = leafTurn.y;
            a[q + 2] = leafTurn.z;
            a[q + 3] = leafTurn.w;
        }
        if (aim >= 0 && aperture != 0) {
            a[aim * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION + 1] += aperture;
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        freeRoll = gate < 0 ? 0 : freeRoll(s.action, s.actionElapsed);
        long now = System.nanoTime();
        float push = s.action == GunAction.LOAD_START_EMPTY ? 0 : gatePush(), dt = Math.min(0.1F, (now - d.gateNanos) * 1e-9F);
        d.gateNanos = now;
        push = d.gateShown = Math.max(push, d.gateShown - dt / GATE_RETURN);
        if (push > 0) {
            int q = gate * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            leafTurn.set(a[q], a[q + 1], a[q + 2], a[q + 3]).rotateX(push * gateLift);
            a[q] = leafTurn.x;
            a[q + 1] = leafTurn.y;
            a[q + 2] = leafTurn.z;
            a[q + 3] = leafTurn.w;
            GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        }
        jiggled = false;
    }

    /** Arm twist scale {@code 1 - this}: fists rolled free of the source wrist (no wrist: forearm corkscrew). */
    public float freeRoll() {
        return freeRoll;
    }

    /**
     * Gated tube load's fist roll release: {@code action} {@code elapsed} s in. Fingerless fist roll does not move the
     * elbow; source wrist rolls (~100 deg loading hand) crossed the half turn => ForearmTwist wound a whole arm turn.
     */
    public static float freeRoll(@Nullable GunAction action, float elapsed) {
        return action == null ? 0 : switch (action) {
            case LOAD_START, LOAD_START_EMPTY -> MotionBinding.smoothstep(0, FREE_ROLL_IN, elapsed);
            case LOAD_LOOP -> 1;
            case LOAD_END -> 1 - MotionBinding.smoothstep(0, FREE_ROLL_OUT, elapsed);
            default -> 0;
        };
    }

    /** {@link #gatePush} of {@link #palette}. */
    private float gatePush() {
        if (gateRound == null || gateSocket < 0 || gateBreech < 0 || palette[heldRound].getScale(gp).x <= 0) return 0;
        Vector3f back = palette[gateBreech].getTranslation(gq).sub(palette[muzzle].getTranslation(gr)).normalize();
        return gatePush(palette[heldRound], gateRound, palette[gate].transformPosition(gs.set(gateMouth)),
                palette[gateSocket].getTranslation(gp), back, metres, gr, gt);
    }

    /**
     * LOAD_GATE turn share: held round ({@code round} frame) overlapping the port (one round length behind {@code mouth}
     * along the tube: {@code socket} line, unit {@code back} toward the breech) near the tube axis ({@link #GATE_PORT});
     * 0 once the rim passes the mouth. Model units, {@code metres} per unit; {@code base}, {@code nose} scratch.
     */
    static float gatePush(Matrix4fc round, SemanticRig.HeldRound held, Vector3fc mouth, Vector3fc socket, Vector3fc back,
                          float metres, Vector3f base, Vector3f nose) {
        round.transformPosition(base.set(held.base())).sub(socket);
        round.transformPosition(nose.set(held.nose())).sub(socket);
        float length = base.distance(nose);
        float ub = base.dot(back), un = nose.dot(back);
        float um = mouth.dot(back) - socket.dot(back);
        float overlap = (Math.min(Math.max(ub, un), um + length) - Math.max(Math.min(ub, un), um)) * metres;
        if (overlap <= 0) return 0;
        Vector3f mid = base.add(nose).mul(0.5F);
        float lateral = mid.fma(-mid.dot(back), back).length() * metres;
        return MotionBinding.smoothstep(0, GATE_ENGAGE, overlap)
                * (1 - MotionBinding.smoothstep(GATE_PORT, 2 * GATE_PORT, lateral));
    }


    private static final int[] NONE = {};
}
