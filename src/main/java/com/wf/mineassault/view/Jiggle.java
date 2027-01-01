package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.Arrays;
import java.util.Comparator;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

/**
 * {@link GunDef#parts()} {@code jiggle} nodes of one gun model. Sim in the inertial frame of {@link BeltView} (world axes,
 * camera-relative) on the drawn pose => camera turn, deadzone, recoil, walk and clip motion all drive it. Parents before
 * children: a child's rest rides its parent's swing. A hand on a part, or a shut {@code open} lid => rides the pose.
 */
final class Jiggle {
    /** Integration step, s. */
    static final float SUBSTEP = 1 / 240F;
    /** Frame gap, s / pivot jump, m, past which the state snaps to the pose (teleport, unpaused, re-shown). */
    static final float GAP_S = 0.25F, JUMP_M = 1;
    /**
     * Followed pose low-pass, s; swing measured against it (steady motion: no lag). Viewmodel offsets lerp per tick =>
     * pose velocity steps at 20 Hz; unfiltered => tip kicked each tick (jitter). Exact for a pose moving evenly through
     * the frame: a held-pose step ({@code lerp(1 - e^-dt/tau)}) lags by an amount that varies with dt => kicks at walking
     * speed on uneven frames.
     */
    static final float POSE_TAU = 0.04F;
    /**
     * Soft constraint: from {@code SOFT x limit} out, extra spring {@code WALL x k x (excess)^2 / (limit band)} + damping
     * {@code WALL x c x depth} on outward speed => decelerates before the hard stop at {@code limit} (topping out read as
     * abrupt). Display-side saturation (tanh of an uncapped sim) REJECTED: user wants the motion itself to ease.
     */
    static final float SOFT = 0.5F, WALL = 8;
    /** Inertial origin re-based past this distance from the camera, m (float precision). */
    private static final double REBASE_M = 64;
    private static final float G = 9.81F;
    /** {@code open} lid: swing share 0 at this opening -> 1 at {@link #OPEN_FULL}, deg. */
    static final float OPEN_FROM = 15, OPEN_FULL = 45;
    /** Palm within this of the part (pivot -> far end), m => held. */
    static final float HELD_M = 0.07F;
    /** Swing share ramp out / back in, s. */
    private static final float LET_GO_S = 0.15F, TAKE_S = 0.08F;
    /** {@code belt} flap: pushed open by the first link / dropped shut, s. */
    private static final float PUSH_S = 0.06F, SHUT_S = 0.12F;

    final int[] slots;
    /** Per bone: its slot + descendants, rotated with it. */
    final int[][] subtree;
    /** Tip, node-local, model units. */
    final Vector3f[] tip;
    final GunDef.Jiggle[] params;
    /** Bone's parent slot (-1 none) and its reference rotation in it. */
    final int[] parents;
    final Quaternionf[] rest;

    Jiggle(int[] slots, int[][] subtree, Vector3f[] tip, GunDef.Jiggle[] params, int[] parents, Quaternionf[] rest) {
        this.parents = parents;
        this.rest = rest;
        this.slots = slots;
        this.subtree = subtree;
        this.tip = tip;
        this.params = params;
    }

    /** Null => none. Tip = mean box centre of the subtree's meshes at {@code reference}; none / on the hinge => throws. */
    @Nullable
    static Jiggle of(GunDef def, SkinnedBounds bounds, int[] parents, Matrix4f[] reference, ToIntFunction<String> require) {
        var spec = def.parts().jiggle();
        if (spec.isEmpty()) return null;
        String[] names = spec.keySet().toArray(String[]::new);
        int[] depth = new int[names.length];
        int[] slotOf = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            slotOf[i] = require.applyAsInt(names[i]);
            for (int s = parents[slotOf[i]]; s >= 0; s = parents[s]) depth[i]++;
        }
        Integer[] order = IntStream.range(0, names.length).boxed().sorted(Comparator.comparingInt(i -> depth[i]))
                .toArray(Integer[]::new);
        int n = names.length;
        int[] slots = new int[n];
        int[][] subtree = new int[n][];
        Vector3f[] tip = new Vector3f[n];
        GunDef.Jiggle[] params = new GunDef.Jiggle[n];
        float[] box = new float[6];
        Vector3f c = new Vector3f();
        int[] up = new int[n];
        Quaternionf[] rest = new Quaternionf[n];
        for (int k = 0; k < n; k++) {
            String name = names[order[k]];
            int slot = slotOf[order[k]];
            slots[k] = slot;
            params[k] = spec.get(name);
            up[k] = parents[slot];
            rest[k] = relative(reference, up[k], slot, new Quaternionf());
            subtree[k] = IntStream.range(0, parents.length).filter(d -> under(parents, d, slot)).toArray();
            Vector3f sum = new Vector3f();
            int boxes = 0;
            for (int i = 0; i < bounds.size(); i++) {
                if (!under(parents, bounds.slot(i), slot)) continue;
                bounds.box(i, box);
                reference[bounds.slot(i)].transformPosition((box[0] + box[3]) / 2, (box[1] + box[4]) / 2,
                        (box[2] + box[5]) / 2, c);
                sum.add(c);
                boxes++;
            }
            if (boxes == 0) {
                throw new IllegalStateException(def.id() + ": jiggle node '" + name + "' has no mesh under it");
            }
            tip[k] = new Matrix4f(reference[slot]).invertAffine().transformPosition(sum.div(boxes));
            Vector3fc axis = params[k].axis();
            Vector3f arm = new Vector3f(tip[k]);
            if (axis != null) arm.sub(new Vector3f(axis).mul(arm.dot(axis)));
            if (arm.length() < 1e-4F * Math.max(1, tip[k].length())) {
                throw new IllegalStateException(def.id() + ": jiggle node '" + name + "' mesh centre on its "
                        + (axis == null ? "origin" : "hinge axis"));
            }
        }
        return new Jiggle(slots, subtree, tip, params, up, rest);
    }

    private static Quaternionf relative(Matrix4f[] pose, int parent, int slot, Quaternionf out) {
        if (parent < 0) return pose[slot].getNormalizedRotation(out);
        Quaternionf p = pose[parent].getNormalizedRotation(new Quaternionf());
        return pose[slot].getNormalizedRotation(out).premul(p.conjugate());
    }

    /** Swing share bone {@code opened} deg off its reference pose, {@code gap} m from the nearer palm, may show. */
    static float share(boolean lid, float opened, float gap) {
        if (gap < HELD_M) return 0;
        return lid ? Math.clamp((opened - OPEN_FROM) / (OPEN_FULL - OPEN_FROM), 0, 1) : 1;
    }

    /** Share {@code w} moved toward {@code target} over {@code dt}. */
    static float ramp(float w, float target, float dt) {
        return target > w ? Math.min(target, w + dt / LET_GO_S) : Math.max(target, w - dt / TAKE_S);
    }

    /** Palm {@code h} to the segment {@code a -> b}. */
    static float gap(Vector3fc h, Vector3fc a, Vector3fc b) {
        Vector3f ab = new Vector3f(b).sub(a), ah = new Vector3f(h).sub(a);
        float u = ab.lengthSquared() > 0 ? Math.clamp(ah.dot(ab) / ab.lengthSquared(), 0, 1) : 0;
        return ah.fma(-u, ab).length();
    }

    private static boolean under(int[] parents, int d, int root) {
        for (int s = d; s >= 0; s = parents[s]) {
            if (s == root) return true;
        }
        return false;
    }

    private static final Matrix4f WORLD = new Matrix4f(), WORLD_INV = new Matrix4f(), NODE = new Matrix4f(),
            DELTA = new Matrix4f();
    private static final Vector3f P = new Vector3f(), T = new Vector3f(), AXIS = new Vector3f(), FROM = new Vector3f(),
            TO = new Vector3f();
    private static final Quaternionf Q = new Quaternionf();
    private static final Vector3f PM = new Vector3f(), END_M = new Vector3f();
    private static final Quaternionf REL = new Quaternionf(), IDENTITY = new Quaternionf();

    /**
     * Steps {@code st} on {@code rig}'s posed palette drawn at {@code m} (pose space) and rotates each jiggle subtree
     * there; once per {@link GunRig#pose}. {@code belt}: its last draw. {@code now}, s: the clock the pose was drawn at;
     * wall time at the call is 1-2 ms off it per frame => pose velocity noise.
     */
    static void apply(GunRig rig, State st, Matrix4fc m, Camera cam, BeltView belt, double now) {
        Jiggle j = rig.jiggle;
        if (j == null || rig.jiggled) return;
        rig.jiggled = true;
        Vec3 c = cam.getPosition();
        boolean snap = st.bones != j || st.origin == null || c.distanceToSqr(st.origin) > REBASE_M * REBASE_M;
        if (snap) st.reset(j, c);
        float dt = (float) (now - st.now);
        st.now = now;
        snap |= !(dt >= 0 && dt <= GAP_S);
        WORLD.translation((float) (c.x - st.origin.x), (float) (c.y - st.origin.y), (float) (c.z - st.origin.z))
                .rotate(cam.rotation()).mul(RenderSystem.getModelViewMatrix()).mul(m);
        WORLD.invertAffine(WORLD_INV);
        for (int k = 0; k < j.slots.length; k++) {
            NODE.set(WORLD).mul(rig.palette[j.slots[k]]);
            float held = 0;
            if (j.params[k].belt() > 0) {
                float to = (j.params[k].feed() ? belt.entered(entry(rig, j.slots[k])) : belt.leaving()) ? 1 : 0;
                st.push[k] = snap ? to : to > st.push[k] ? Math.min(to, st.push[k] + dt / PUSH_S) : Math.max(to, st.push[k] - dt / SHUT_S);
                held = st.push[k] * (float) Math.toRadians(j.params[k].belt());
                NODE.rotate(held, j.params[k].axis());
            }
            NODE.getTranslation(P);
            NODE.transformPosition(j.tip[k], T);
            Vector3fc axis = j.params[k].axis();
            if (axis != null) NODE.transformDirection(axis, AXIS).normalize();
            float share = share(rig, j, k);
            st.w[k] = snap ? share : ramp(st.w[k], share, dt);
            if (snap || st.w[k] == 0 || st.p0[k].distanceSquared(P) > JUMP_M * JUMP_M) {
                st.place(k, P, T);
            } else if (dt > 0) {
                st.step(k, P, T, axis == null ? null : AXIS, dt);
            }
            st.t0[k].sub(st.p0[k], FROM);
            st.x[k].sub(st.p0[k], TO);
            // hinge: sim tip lies in the plane through P; rest tip off it along the axis => compare in-plane
            if (axis != null) {
                State.planar(FROM, AXIS);
                State.planar(TO, AXIS);
            }
            if (!(FROM.lengthSquared() > 0 && TO.lengthSquared() > 0)) continue;
            Q.rotationTo(WORLD_INV.transformDirection(FROM), WORLD_INV.transformDirection(TO));
            if (st.w[k] < 1) Q.slerp(IDENTITY, 1 - st.w[k]);
            if (j.params[k].belt() > 0) {
                rig.palette[j.slots[k]].transformDirection(axis, AXIS).normalize();
                float swing = 2 * (float) Math.atan2(AXIS.dot(Q.x, Q.y, Q.z), Q.w);
                Q.rotationAxis(held + Math.max(0, swing), AXIS);
            }
            rig.palette[j.slots[k]].getTranslation(PM);
            DELTA.translation(PM).rotate(Q).translate(-PM.x, -PM.y, -PM.z);
            for (int d : j.subtree[k]) {
                rig.palette[d].mulLocal(DELTA);
            }
        }
    }

    /** Belt feed -> hinge {@code slot}, m. */
    private static float entry(GunRig rig, int slot) {
        rig.palette[rig.roleSlot(RigRole.BELT_FEED)].getTranslation(PM);
        return rig.palette[slot].getTranslation(END_M).distance(PM) * rig.def.metresPerUnit();
    }

    private static float share(GunRig rig, Jiggle j, int k) {
        int slot = j.slots[k];
        float opened = 0;
        if (j.params[k].open()) {
            Quaternionf now = relative(rig.palette, j.parents[k], slot, REL);
            float dot = Math.abs(now.dot(j.rest[k]));
            opened = (float) Math.toDegrees(2 * Math.acos(Math.min(1, dot)));
        }
        rig.palette[slot].getTranslation(PM);
        // part's far end: its mesh centre mirrored past the pivot
        rig.palette[slot].transformPosition(j.tip[k], END_M).mul(2).sub(PM);
        float gap = Math.min(gap(rig.playerArmHandModel(0), PM, END_M), gap(rig.playerArmHandModel(1), PM, END_M));
        return share(j.params[k].open(), opened, gap * rig.def.metresPerUnit());
    }

    /** Spring state of one holder's gun: world tip + velocity per bone, relative to {@link #origin}. */
    static final class State {
        @Nullable
        private Jiggle bones;
        @Nullable
        private Vec3 origin;
        private double now;
        /** Tip, velocity; pivot + rest tip, {@link #POSE_TAU} low-passed; the same as posed last frame. */
        Vector3f[] x = {}, v = {}, p0 = {}, t0 = {}, pp = {}, tp = {};
        /** Swing share shown. */
        float[] w = {};
        /** {@code belt} flap: share pushed open. */
        float[] push = {};
        private final Vector3f vp = new Vector3f(), vt = new Vector3f(), pivot = new Vector3f(),
                rest = new Vector3f(), r = new Vector3f(), u = new Vector3f(), a = new Vector3f(), pf = new Vector3f(),
                tf = new Vector3f(), arm = new Vector3f();

        void reset(Jiggle j, Vec3 at) {
            bones = j;
            origin = at;
            int n = j.slots.length;
            x = fresh(n);
            v = fresh(n);
            p0 = fresh(n);
            t0 = fresh(n);
            pp = fresh(n);
            tp = fresh(n);
            w = new float[n];
            push = new float[n];
        }

        private static Vector3f[] fresh(int n) {
            Vector3f[] out = new Vector3f[n];
            Arrays.setAll(out, i -> new Vector3f());
            return out;
        }

        void place(int k, Vector3fc p, Vector3fc t) {
            x[k].set(t);
            v[k].zero();
            p0[k].set(p);
            t0[k].set(t);
            pp[k].set(p);
            tp[k].set(t);
        }

        /** {@code f} following {@code from -> to} over {@code dt} with lag {@link #POSE_TAU}; {@code from} = {@code to} after. */
        private static Vector3f follow(Vector3fc f, Vector3f from, Vector3fc to, float dt, Vector3f out) {
            float keep = (float) Math.exp(-dt / POSE_TAU), lag = POSE_TAU / dt * (1 - keep);
            // lag behind the pose: d -> d keep + (to - from) lag
            float x = (from.x - f.x()) * keep + (to.x() - from.x) * lag;
            float y = (from.y - f.y()) * keep + (to.y() - from.y) * lag;
            float z = (from.z - f.z()) * keep + (to.z() - from.z) * lag;
            from.set(to);
            return out.set(to).sub(x, y, z);
        }

        /**
         * Pivot {@code p0 -> p}, rest tip {@code t0 -> t} ({@link #POSE_TAU} low-passed) over {@code dt}, linear per substep. Tip: spring to rest +
         * damping on velocity relative to the rest's (steady motion leaves no lag) + gravity + {@link #WALL}; then
         * held at rest length from the pivot, in the hinge plane ({@code axis}, unit, world), within {@code limit} of
         * rest (outward velocity dropped: a bounce off the stop reads as jitter). High-pass of the swing (sustained
         * acceleration recentred) FORBIDDEN: every transient then swings back by its low-pass (~9 deg after a landing).
         */
        void step(int k, Vector3fc p, Vector3fc t, @Nullable Vector3fc axis, float dt) {
            GunDef.Jiggle j = bones.params[k];
            float w = (float) (2 * Math.PI) * j.hz(), stiff = w * w, damp = 2 * j.damping() * w;
            float limit = (float) Math.toRadians(j.limit()), soft = SOFT * limit;
            float cosLimit = (float) Math.cos(limit), sinLimit = (float) Math.sin(limit);
            p = follow(p0[k], pp[k], p, dt, pf);
            t = follow(t0[k], tp[k], t, dt, tf);
            p.sub(p0[k], vp).div(dt);
            t.sub(t0[k], vt).div(dt);
            int n = Math.max(1, (int) Math.ceil(dt / SUBSTEP));
            float h = dt / n;
            Vector3f x = this.x[k], v = this.v[k];
            for (int i = 1; i <= n; i++) {
                // force against the substep-start rest: the end one biases by k vt h (tip pinned at limit)
                float s = (float) (i - 1) / n;
                t0[k].lerp(t, s, rest);
                a.set(-stiff * (x.x - rest.x) - damp * (v.x - vt.x),
                        -stiff * (x.y - rest.y) - damp * (v.y - vt.y) - G * j.gravity(),
                        -stiff * (x.z - rest.z) - damp * (v.z - vt.z));
                p0[k].lerp(p, s, pivot);
                rest.sub(pivot, arm);
                x.sub(pivot, r);
                if (axis != null) {
                    planar(arm, axis);
                    planar(r, axis);
                }
                float reach = arm.length();
                if (reach > 0 && r.lengthSquared() > 0) {
                    arm.div(reach);
                    float c = Math.clamp(r.normalize().dot(arm), -1, 1), angle = (float) Math.acos(c);
                    r.fma(-c, arm, u);
                    if (angle > soft && u.lengthSquared() > 1e-12F) {
                        u.normalize();
                        float excess = angle - soft, depth = excess / (limit - soft);
                        a.fma(-stiff * WALL * reach * excess * depth, u);
                        float outward = (v.x - vt.x) * u.x + (v.y - vt.y) * u.y + (v.z - vt.z) * u.z;
                        if (outward > 0) a.fma(-damp * WALL * depth * outward, u);
                    }
                }
                v.fma(h, a);
                x.fma(h, v);
                float f = (float) i / n;
                p0[k].lerp(p, f, pivot);
                t0[k].lerp(t, f, rest).sub(pivot);
                if (axis != null) planar(rest, axis);
                float length = rest.length();
                rest.div(length);
                x.sub(pivot, r);
                if (axis != null) planar(r, axis);
                float cos = r.lengthSquared() > 0 ? r.normalize().dot(rest) : 1;
                if (!(r.lengthSquared() > 0)) r.set(rest);
                // u: unit, perpendicular to rest toward r (angle grows along it)
                r.fma(-cos, rest, u);
                boolean out = cos < cosLimit && u.lengthSquared() > 1e-12F;
                if (out) {
                    u.normalize();
                    r.set(rest).mul(cosLimit).fma(sinLimit, u);
                }
                x.set(pivot).fma(length, r);
                v.sub(vp);
                v.fma(-v.dot(r), r);
                if (axis != null) v.fma(-v.dot(axis), axis);
                if (out) {
                    float outward = v.dot(u);
                    if (outward > 0) v.fma(-outward, u);
                }
                v.add(vp);
            }
            p0[k].set(p);
            t0[k].set(t);
        }

        static void planar(Vector3f r, Vector3fc axis) {
            r.fma(-r.dot(axis), axis);
        }
    }
}
