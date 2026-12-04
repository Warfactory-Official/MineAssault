package com.wf.mineassault.view.debug;

import com.wf.mineassault.view.debug.ViewObserver.BeltHidden;
import com.wf.mineassault.view.debug.ViewObserver.Part;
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
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Render-thread registry; {@link #get()} = the one observer renderers report to (no adapters => no-op defaults). */
public final class ViewObservers {
    private static final ViewObserver NONE = new ViewObserver() {
    };
    private static final List<ViewObserver> ADAPTERS = new ArrayList<>();
    private static ViewObserver current = NONE;

    private ViewObservers() {
    }

    public static ViewObserver get() {
        return current;
    }

    public static void register(ViewObserver adapter) {
        ADAPTERS.add(adapter);
        current = compose(ADAPTERS);
    }

    public static void unregister(ViewObserver adapter) {
        ADAPTERS.remove(adapter);
        current = compose(ADAPTERS);
    }

    /** Events to all in order; tint first non-{@link ViewObserver#NO_TINT}; stress max; flags any. */
    static ViewObserver compose(List<ViewObserver> adapters) {
        return switch (adapters.size()) {
            case 0 -> NONE;
            case 1 -> adapters.getFirst();
            default -> new Fanout(adapters.toArray(ViewObserver[]::new));
        };
    }

    private record Fanout(ViewObserver[] all) implements ViewObserver {
        @Override
        public void frameBegin() {
            for (ViewObserver o : all) o.frameBegin();
        }

        @Override
        public void pose(boolean pistol, String contact, Vector3fc pocket, Vector3fc pivot, Vector3fc butt,
                         Matrix4fc viewToPose, Matrix4fc drawnViewToPose) {
            for (ViewObserver o : all) o.pose(pistol, contact, pocket, pivot, butt, viewToPose, drawnViewToPose);
        }

        @Override
        public void nodes(String prefix, NodeTable table, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
            for (ViewObserver o : all) o.nodes(prefix, table, rig, palette, modelToPose);
        }

        @Override
        public void handTargets(Matrix4f[] palette, Matrix4fc modelToPose, int right, int left) {
            for (ViewObserver o : all) o.handTargets(palette, modelToPose, right, left);
        }

        @Override
        public void armBones(Matrix4fc modelToPose, Vector3fc rightShoulder, Vector3fc rightElbow, Vector3fc rightPalm,
                             Vector3fc leftShoulder, Vector3fc leftElbow, Vector3fc leftPalm) {
            for (ViewObserver o : all) {
                o.armBones(modelToPose, rightShoulder, rightElbow, rightPalm, leftShoulder, leftElbow, leftPalm);
            }
        }

        @Override
        public void gunFrame(GunDef def, GunState state, GunRig rig, GunAnimator.Sample animation, ItemStack stack,
                             ClientLevel level, float ads, float sprint, float pull, float tilt, float fov,
                             float cameraYaw, float cameraPitch, float cameraRoll, int windowWidth, int windowHeight,
                             Matrix4fc adsPlacement, Matrix4fc weaponPose, Matrix4fc cameraPose, Matrix4fc renderMatrix,
                             Vector3fc pocket, Vector3fc hipGrip, String gripSource, boolean pistolHold,
                             float[] clearance, boolean unloadPending) {
            for (ViewObserver o : all) {
                o.gunFrame(def, state, rig, animation, stack, level, ads, sprint, pull, tilt, fov, cameraYaw,
                        cameraPitch, cameraRoll, windowWidth, windowHeight, adsPlacement, weaponPose, cameraPose,
                        renderMatrix, pocket, hipGrip, gripSource, pistolHold, clearance, unloadPending);
            }
        }

        @Override
        public void handNear(float metres) {
            for (ViewObserver o : all) o.handNear(metres);
        }

        @Override
        public void muzzleValid(boolean valid) {
            for (ViewObserver o : all) o.muzzleValid(valid);
        }

        @Override
        public void muzzleDrawn(Vec3 muzzle, Vector3fc dir) {
            for (ViewObserver o : all) o.muzzleDrawn(muzzle, dir);
        }

        @Override
        public void ownShot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset,
                            Vec3 aim) {
            for (ViewObserver o : all) o.ownShot(p, seq, origin, dir, speed, preset, aim);
        }

        @Override
        public void handTimings(long partsNanos, long poseNanos, long handNanos) {
            for (ViewObserver o : all) o.handTimings(partsNanos, poseNanos, handNanos);
        }

        @Override
        public void clearanceRun() {
            for (ViewObserver o : all) o.clearanceRun();
        }

        @Override
        public void ladderResidual(float degrees) {
            for (ViewObserver o : all) o.ladderResidual(degrees);
        }

        @Override
        public void reticleImage(float px) {
            for (ViewObserver o : all) o.reticleImage(px);
        }

        @Override
        public void beltHidden(BeltHidden why, @Nullable ResourceLocation gunId, @Nullable ResourceLocation magId,
                               @Nullable ResourceLocation linkId, int rounds) {
            for (ViewObserver o : all) o.beltHidden(why, gunId, magId, linkId, rounds);
        }

        @Override
        public void beltChain(BeltChain chain) {
            for (ViewObserver o : all) o.beltChain(chain);
        }

        @Override
        public void beltDrawn(BeltChain chain, ResourceLocation gunId, ResourceLocation magId, ResourceLocation linkId,
                              boolean seated, boolean boxed, boolean spawn, int rounds, int count, float shift,
                              int drawn, Vector3fc feed, @Nullable Matrix4fc clip, Vector3fc hand,
                              boolean handAuthored, Vector3fc feedOut, Vector3fc feedAxis,
                              List<? extends Vector3fc> guides, @Nullable Vector3fc end, @Nullable Vector3fc into) {
            for (ViewObserver o : all) {
                o.beltDrawn(chain, gunId, magId, linkId, seated, boxed, spawn, rounds, count, shift, drawn, feed, clip,
                        hand, handAuthored, feedOut, feedAxis, guides, end, into);
            }
        }

        @Override
        public void overlays(Consumer<WidgetDef> out) {
            for (ViewObserver o : all) o.overlays(out);
        }

        @Override
        public boolean barrelSampling() {
            for (ViewObserver o : all) if (o.barrelSampling()) return true;
            return false;
        }

        @Override
        public float stressHz() {
            float hz = 0;
            for (ViewObserver o : all) hz = Math.max(hz, o.stressHz());
            return hz;
        }

        @Override
        public int tint(Part part) {
            for (ViewObserver o : all) {
                int tint = o.tint(part);
                if (tint != NO_TINT) return tint;
            }
            return NO_TINT;
        }

        @Override
        public boolean beltResetPending() {
            for (ViewObserver o : all) if (o.beltResetPending()) return true;
            return false;
        }
    }
}
