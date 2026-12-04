package com.wf.mineassault.view.debug;

import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.GunRig;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.wflib.round.api.KineticPreset;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.List;
import java.util.function.Consumer;

/**
 * Observation seam of first-person rendering: renderers report frame facts, debug tools adapt via
 * {@link ViewObservers}. Events are read-only views of scratch state: no retention past the call. Queries:
 * defaults = no observer effect on rendering.
 */
public interface ViewObserver {
    enum Part {GUN, BELT, REST}

    enum BeltHidden {DRAWN, NO_MAG, NOT_BELT, NO_FEED_NODE, EMPTY, NO_LINK_MODEL, NO_LINKS, CUT_OFF_SCREEN, NOT_HELD, STOWED}

    int NO_TINT = 0xFFFFFFFF;

    /** Hand frame start (also frames without a drawn hand). */
    default void frameBegin() {
    }

    /** {@code pocket}: view target via {@code viewToPose}; gun points via {@code drawnViewToPose} (as drawn). */
    default void pose(boolean pistol, String contact, Vector3fc pocket, Vector3fc pivot, Vector3fc butt,
                      Matrix4fc viewToPose, Matrix4fc drawnViewToPose) {
    }

    /** Drawn model's node palette; {@code modelToPose} = the matrix it was submitted with. */
    default void nodes(String prefix, NodeTable table, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
    }

    /** Motion target hand palette slots; -1 none. */
    default void handTargets(Matrix4f[] palette, Matrix4fc modelToPose, int right, int left) {
    }

    default void armBones(Matrix4fc modelToPose, Vector3fc rightShoulder, Vector3fc rightElbow, Vector3fc rightPalm,
                          Vector3fc leftShoulder, Vector3fc leftElbow, Vector3fc leftPalm) {
    }

    /** Per drawn first-person gun frame, before submit. */
    default void gunFrame(GunDef def, GunState state, GunRig rig, GunAnimator.Sample animation, ItemStack stack,
                          ClientLevel level, float ads, float sprint, float pull, float tilt, float fov,
                          float cameraYaw, float cameraPitch, float cameraRoll, int windowWidth, int windowHeight,
                          Matrix4fc adsPlacement, Matrix4fc weaponPose, Matrix4fc cameraPose, Matrix4fc renderMatrix,
                          Vector3fc pocket, Vector3fc hipGrip, String gripSource, boolean pistolHold, float[] clearance,
                          boolean unloadPending) {
    }

    /** This frame's hand near plane, m. */
    default void handNear(float metres) {
    }

    /** Muzzle matrices valid this frame (false at {@link #frameBegin}). */
    default void muzzleValid(boolean valid) {
    }

    /** Drawn muzzle + barrel direction, world; hand pass end. */
    default void muzzleDrawn(Vec3 muzzle, Vector3fc dir) {
    }

    /** Own predicted shot: launch {@code dir} (unit) from {@code origin} at {@code speed} blocks/tick; sight line {@code aim}. */
    default void ownShot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset, Vec3 aim) {
    }

    /** Hand pass CPU: drawn parts submits; pose + arm IK + crosshair; whole pass. */
    default void handTimings(long partsNanos, long poseNanos, long handNanos) {
    }

    /** Sight clearance row computed (cache miss). */
    default void clearanceRun() {
    }

    /** Last ladder turn, deg (marks vs solver). */
    default void ladderResidual(float degrees) {
    }

    /** Drawn reticle image width, window px. */
    default void reticleImage(float px) {
    }

    default void beltHidden(BeltHidden why, @Nullable ResourceLocation gunId, @Nullable ResourceLocation magId,
                            @Nullable ResourceLocation linkId, int rounds) {
    }

    /** New chain built (see {@link #beltResetPending}). */
    default void beltChain(BeltChain chain) {
    }

    /** After update + submit. */
    default void beltDrawn(BeltChain chain, ResourceLocation gunId, ResourceLocation magId, ResourceLocation linkId,
                           boolean seated, boolean boxed, boolean spawn, int rounds, int count, float shift, int drawn,
                           Vector3fc feed, @Nullable Matrix4fc clip, Vector3fc hand, boolean handAuthored,
                           Vector3fc feedOut, Vector3fc feedAxis, List<? extends Vector3fc> guides,
                           @Nullable Vector3fc end, @Nullable Vector3fc into) {
    }

    /** HUD overlays to compose. */
    default void overlays(Consumer<WidgetDef> out) {
    }

    /** Debug-only geometry cuts (sight clearance, FOV-keyed cache) active. */
    default boolean barrelSampling() {
        return false;
    }

    /** Forced motion-stress rate, Hz; 0 none. */
    default float stressHz() {
        return 0;
    }

    /** Material tint of {@code part}; {@link #NO_TINT} none. */
    default int tint(Part part) {
        return NO_TINT;
    }

    /** Belt rebuild requested; cleared by {@link #beltChain}. */
    default boolean beltResetPending() {
        return false;
    }
}
