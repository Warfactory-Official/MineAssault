package com.wf.mineassault.view;

import com.wf.mineassault.view.debug.ViewProbe;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.pack.RigNode;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.belt.api.client.BeltRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import com.wf.mineassault.view.debug.BeltDebug;
import com.wf.mineassault.view.debug.ClipCheck;

/**
 * Belt links of one drawn belt-magazine gun: seated box => links from {@code belt_feed} to its {@code belt_spawn};
 * pulled => a stub out of the box's {@code belt_spawn}; no {@code belt_spawn} => hanging from the feed.
 */
final class BeltView {
    /**
     * Free hang cap; stub out of a pulled box's mouth; box socket off its reference pose by more than this, m =>
     * pulled.
     */
    private static final int HANG = 96, STUB = 4;
    private static final float SEATED = 0.003F;
    /** Feed stroke / fire interval; pending advance cap, pitches. */
    private static final float STROKE = 0.5F, LAG = 2;
    /** Belt/stub count ramp-in after a seated/identity change (hand drapes it, not a snap to full length), s. */
    private static final float DRAG_S = 0.3F;
    /**
     * Sim space = gun pose space; inertial frame (world axes, origin {@link #origin}) = T(cam - origin) * R(cam) *
     * modelview; gravity + clip through it.
     */
    private static final Matrix4f FRAME = new Matrix4f(), WORLD = new Matrix4f(), WORLD_INV = new Matrix4f();
    private static final Vector3f FEED_AT = new Vector3f(), OUT = new Vector3f(), AXIS = new Vector3f(),
            END = new Vector3f(), INTO = new Vector3f(), G = new Vector3f(), HAND_AT = new Vector3f();
    private static final List<Vector3f> GUIDES = new ArrayList<>(), GUIDE_POOL = new ArrayList<>();

    private Vec3 origin = Vec3.ZERO;
    @Nullable
    private BeltChain chain;
    @Nullable
    private MagazineDef mag;
    private float at, shift, resetAt;
    private int rounds;
    private boolean seated;

    @Nullable
    BeltChain chain() {
        return chain;
    }

    /**
     * {@code m}: gun pose; {@code magPose}: {@code magRig} seated in gun space; {@code clip}: free hang cut (clip
     * space), null => none; {@code floor}: free hang ends above this world y, NaN => none; {@code debug} =>
     * {@link BeltDebug} fed.
     */
    void draw(@Nullable MagRef mag, GunRig rig, @Nullable MagRig magRig, Matrix4fc magPose, Matrix4fc m, int rounds,
              float rpm, Camera cam, float now, int light, @Nullable Matrix4fc clip, double floor, DirectPass pass,
              boolean debug) {
        MagazineDef.Belt b = mag == null ? null : mag.def().belt();
        int feed = rig.roleSlot(RigRole.BELT_FEED);
        GemRenderGltfModel link = b == null || feed < 0 || rounds == 0 ? null : GunModels.model(b.link());
        if (link == null) {
            if (debug) {
                BeltDebug.hidden(mag == null ? BeltDebug.Hidden.NO_MAG : b == null ? BeltDebug.Hidden.NOT_BELT
                                : feed < 0 ? BeltDebug.Hidden.NO_FEED_NODE : rounds == 0 ? BeltDebug.Hidden.EMPTY
                                : BeltDebug.Hidden.NO_LINK_MODEL, rig.def.id(), mag == null ? null : mag.def().id(),
                        b == null ? null : b.link(), rounds);
            }
            chain = null;
            return;
        }
        RigNode spawn = magRig == null ? null : magRig.semantic.get(RigRole.BELT_SPAWN);
        int socket = rig.roleSlot(RigRole.MAG_SOCKET);
        boolean seated = spawn == null || rig.palette[socket].getTranslation(FEED_AT)
                .distance(rig.reference[socket].getTranslation(END)) * rig.def.metresPerUnit() < SEATED;
        if (chain == null || this.mag != mag.def() || this.seated != seated || now < at
                || debug && ViewProbe.PROBE.beltReset) {
            if (debug) {
                ViewProbe.PROBE.beltReset = false;
            }
            chain = new BeltChain(b.pitch());
            if (debug) {
                BeltDebug.chain(chain);
            }
            origin = cam.getPosition();
            this.mag = mag.def();
            this.seated = seated;
            at = now;
            resetAt = now;
            shift = 0;
            this.rounds = rounds;
        }
        float dt = now - at;
        shift = rounds < this.rounds && seated ? Math.min(shift + this.rounds - rounds, LAG)
                : rounds > this.rounds ? 0 : Math.max(shift - dt * rpm / (60 * STROKE), 0);
        this.rounds = rounds;
        if (spawn != null) {
            FRAME.set(m).mul(magPose).mul(magRig.palette[spawn.nodeSlot()]).getTranslation(END);
            FRAME.getColumn(0, INTO).normalize().negate();
        }
        GUIDES.clear();
        if (seated) {
            // box belt: modelled belt path -> belt_spawn already clears the gun; guides route the free hang
            for (int i = 0; spawn == null && i < rig.beltGuides.length; i++) {
                if (GUIDE_POOL.size() == i) GUIDE_POOL.add(new Vector3f());
                GUIDES.add(FRAME.set(m).mul(rig.palette[rig.beltGuides[i]]).getTranslation(GUIDE_POOL.get(i)));
            }
            FRAME.set(m).mul(rig.palette[feed]);
        }
        FRAME.getTranslation(FEED_AT);
        FRAME.getColumn(0, OUT).normalize();
        FRAME.getColumn(2, AXIS).normalize();
        Vec3 c = cam.getPosition();
        WORLD.translation((float) (c.x - origin.x), (float) (c.y - origin.y), (float) (c.z - origin.z))
                .rotate(cam.rotation()).mul(RenderSystem.getModelViewMatrix());
        double above = WORLD.transformPosition(G.set(FEED_AT)).y + origin.y - floor;
        int hang = Double.isNaN(floor) ? HANG : Math.clamp((long) (above / b.pitch()), 0, HANG);
        // Hand drapes it in: count ramps up over DRAG_S after a reset, not a snap to full length.
        float rampT = Math.min(1F, (now - resetAt) / DRAG_S);
        int count = Math.min(rounds, Math.round((!seated ? STUB : spawn == null ? hang : rounds) * rampT));
        WORLD.invertAffine(WORLD_INV).transformDirection(G.set(0, -9.81F, 0));
        boolean boxed = seated && spawn != null;
        chain.update(FEED_AT, OUT, AXIS, GUIDES, boxed ? END : null, boxed ? INTO : null, count, G, WORLD, dt);
        at = now;
        int drawn = BeltRenderer.submit(link, chain, chain.links(), shift, FRAME.identity(), boxed ? null : clip,
                light, OverlayTexture.NO_OVERLAY, ClipCheck.tint(ClipCheck.BELT), pass);
        if (debug) {
            m.transformPosition(rig.playerArmHandModel(1), HAND_AT);
            BeltDebug.drawn(chain, rig.def.id(), mag.def().id(), b.link(), seated, boxed, spawn != null, rounds,
                    count, shift, drawn, FEED_AT, boxed ? null : clip, HAND_AT, rig.playerArmMotionTargetSlot(1) >= 0);
            if (BeltDebug.gizmo()) {
                BeltDebug.gizmo(chain, FEED_AT, OUT, AXIS, GUIDES, boxed ? END : null, boxed ? INTO : null);
            }
        }
    }
}
