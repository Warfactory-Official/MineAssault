package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.ItemAppearance;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeHide;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.fx.client.LaserRender;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.fx.client.WeaponLights;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.HeldPose;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.wflib.skin.api.Skinnable;
import com.wf.wflib.skin.api.Skins;
import com.wf.wflib.skin.api.client.SkinModels;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Every non-first-person context of a pack item with a glTF: gun = idle pose, seated magazine model at MAG_SOCKET.
 * Display transforms in MW enhanced order ({@code RenderGunEnhanced.drawThirdGun}):
 * {@code T(pos) S(0.1 size) Ry(-y) Rx(-x) Rz(-z)}; GUI fits the posed body ({@link #fit}) to the cell. Parts parked
 * off the body in the idle pose hidden here.
 */
public final class PackItemAppearance implements ItemAppearance {
    /** {@link HeldPose} scratch; render thread. */
    private static final Matrix4f HELD = new Matrix4f();

    private final Display display;
    private final List<Skinnable.Skin> skins;
    @Nullable
    private final GunDef gun;
    @Nullable
    private SemanticRig semanticGun;
    @Nullable
    private GemRenderGltfModel cached;
    @Nullable
    private GltfAnimation idle;
    /** Hides of every variant: parked parts. */
    private final List<PoseDriver> fixedHide = new ArrayList<>();
    private int[] defHide = new int[0];
    /** Idle clip per shown round count, current placement. */
    private final Map<Integer, GltfAnimation> variants = new HashMap<>();
    @Nullable
    private Map<Slot, Mount> lastFitted;
    private PlacementNodes lastPlaced = PlacementNodes.NONE;
    private int lastRounds = -1;
    private GltfAnimation lastVariant;
    /** {@code parts.roundNodes}: slots + counts. */
    private int[] roundSlots = new int[0], roundCounts = new int[0];
    private float idleTime;
    /** Idle-pose body box, model space: min xyz, max xyz. */
    private final float[] body = new float[6];
    /** {@link #groundBox} of model {@code groundBoxOf} (a reload swaps the model). */
    @Nullable
    private float[] groundBox;
    @Nullable
    private GemRenderGltfModel groundBoxOf;
    /** Cell fraction the body's longest side spans. */
    static final float GUI_FILL = 0.95F;
    /** Idle palette ({@link #mounts} frames); null => model not loaded. */
    @Nullable
    private Matrix4f[] idlePalette;
    /** Idle-pose muzzle / ejection sockets; null => none. */
    @Nullable
    private Matrix4f muzzle;
    @Nullable
    private Matrix4f eject;
    /** MAG_SOCKET slot; -1 => none. */
    private int semanticMagSlot = -1;
    private final Matrix4f magPose = new Matrix4f();
    private final Matrix4f magMountInverse = new Matrix4f();
    private final Matrix4f scratch = new Matrix4f();
    /** Underbarrel muzzle, model space. */
    private final Matrix4f scratch2 = new Matrix4f();
    /** Pose of the last {@link #transform}: gun model space for {@link #mounts}. */
    private final Matrix4f placed = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector3f SOCKET = new Vector3f();
    /** Socket farther than this from the drawn entity => not a world draw (inventory preview): no FX. */
    static final double FX_REACH = 4;

    /** Grenade pin / spoon node names; null => not a grenade. */
    @Nullable
    private final String[] grenadeNodes;
    /** {@code GRENADE_LIVE}: pin + spoon hidden; {@code GRENADE_SPOON}: spoon subtree alone. */
    @Nullable
    private GltfAnimation liveClip;
    @Nullable
    private GltfAnimation spoonClip;

    public PackItemAppearance(Display display, @Nullable GunDef gun) {
        this(display, gun, null, List.of());
    }

    /**
     * {@code grenadeNodes}: {@code [pin, spoon]} node names (spoon may be null). {@code skins}: the item's opted-in
     * looks (skin i's model per stack {@link Skins#index}); empty => the model as authored.
     */
    public PackItemAppearance(Display display, @Nullable GunDef gun, @Nullable String[] grenadeNodes,
                              List<Skinnable.Skin> skins) {
        this.display = display;
        this.gun = gun;
        this.grenadeNodes = grenadeNodes;
        this.skins = skins;
    }

    @Nullable
    @Override
    public GemRenderGltfModel model(ItemStack stack, ItemDisplayContext ctx) {
        if (skins.isEmpty()) {
            GemRenderGltfModel m = GunModels.model(display.model());
            if (m != null && m != cached) {
                prepare(m);
            }
            return m;
        }
        // Skin models share skin 0's nodes: prepared once on it, not per stack's skin.
        var models = SkinModels.plain(display.model(), skins);
        GemRenderGltfModel first = models.getFirst().get();
        if (first != null && first != cached) {
            prepare(first);
        }
        return first == null ? null : models.get(Skins.index(stack)).get();
    }

    private void prepare(GemRenderGltfModel m) {
        cached = m;
        NodeTable t = m.layout().nodeTable();
        semanticGun = gun == null ? null : gun.semanticRig();
        semanticMagSlot = gun == null ? -1 : role(t, RigRole.MAG_SOCKET);
        idle = null;
        idleTime = 0;
        fixedHide.clear();
        variants.clear();
        lastFitted = null;
        lastRounds = -1;
        List<PoseDriver> hide = new ArrayList<>();
        if (gun != null) {
            List<GunDef.Segment> segs = gun.animations().get(GunAction.IDLE);
            if (segs != null) {
                GunDef.Segment s = segs.getFirst();
                idle = s.clip().equals("*") ? null : m.animation(s.clip());
                idleTime = s.playbackStart();
            }
            defHide = gun.hide().stream().mapToInt(t::slotOfName).toArray();
            for (int n : defHide) {
                hide.add(NodeHide.of(t, n));
            }
            roundSlots = gun.parts().roundNodes().keySet().stream().mapToInt(t::slotOfName).toArray();
            roundCounts = gun.parts().roundNodes().values().stream().mapToInt(Integer::intValue).toArray();
            int held = role(t, RigRole.HELD_ROUND);
            if (held >= 0) {
                fixedHide.add(NodeHide.of(t, held));
            }
        }
        hide.addAll(fixedHide);
        var palette = m.newPalette();
        GltfPose.evaluate(m.layout(), with(idle, hide), idleTime, palette);
        for (int slot : body(m.bounds(), palette, t, body)) {
            if (!t.isPosable(slot)) {
                continue; // skin palette slot or fixed node: no scale channel
            }
            fixedHide.add(NodeHide.of(t, slot));
        }
        GltfPose.evaluate(m.layout(), variant(PlacementNodes.NONE), idleTime, palette);
        idlePalette = palette;
        if (grenadeNodes != null) {
            grenadeClips(t);
        }
        muzzle = null;
        eject = null;
        if (gun != null) {
            muzzle = new Matrix4f(palette[role(t, RigRole.MUZZLE)]);
            int port = role(t, RigRole.EJECT);
            if (port >= 0) {
                eject = new Matrix4f(palette[port]);
            }
        }
    }

    /** Last {@link #transform} pose: gun model -> pose space. */
    public Matrix4fc placed() {
        return placed;
    }

    /** Idle node globals, model space; null => model not loaded. */
    @Nullable
    public Matrix4f[] idlePalette() {
        return idlePalette;
    }

    /**
     * Semantic role frame on the idle palette the held gun is drawn with, model units; null => no such role. Grip roles:
     * armed {@link Underbarrel}'s own when it has them; launcher's left => host magazine hold; else left =>
     * {@link GunPoser#grip} override.
     */
    @Nullable
    public Matrix4f idleFrame(ItemStack stack, ItemDisplayContext ctx, RigRole role, Matrix4f out) {
        GemRenderGltfModel m = model(stack, ctx);
        if (m == null || semanticGun == null || !semanticGun.has(role)) return null;
        out.set(idlePalette[role(m.layout().nodeTable(), role)]);
        GunState s = Guns.state(stack);
        List<Slot> under = (role == RigRole.GRIP_RIGHT || role == RigRole.GRIP_LEFT)
                ? Underbarrel.selected(s) : null;
        if (under != null && Tree.mount(s.attachments(), under).def().semanticRig().has(role)) {
            MountRender.under(gun, s, idlePalette, out, role);
        } else if (role == RigRole.GRIP_LEFT && under != null && MountRender.launcherHold(s)
                && semanticGun.has(RigRole.MAG_SOCKET)) {
            out.setTranslation(MountRender.magHold(idlePalette[role(m.layout().nodeTable(), RigRole.MAG_SOCKET)],
                    gun.metresPerUnit(), SOCKET));
        } else if (role == RigRole.GRIP_LEFT) {
            GunPoser.Grip grip = GunPoser.grip(gun, s);
            if (grip != null) out.mul(grip.delta());
        }
        return out;
    }

    private int role(NodeTable table, RigRole role) {
        if (!semanticGun.has(role)) {
            return -1;
        }
        int slot = table.slotOfName(semanticGun.require(role).gltfNodeName());
        if (slot < 0) {
            throw new IllegalStateException(gun.id() + ": semantic " + role.key() + " absent from loaded model");
        }
        return slot;
    }

    /**
     * Posed boxes connected to the largest one (gaps under a quarter of its diagonal bridged) = the body; {@code out}
     * = its box (min xyz, max xyz). Returns the slots whose every box lies off the body (parked parts).
     */
    public static List<Integer> body(SkinnedBounds b, Matrix4f[] palette, NodeTable t, float[] out) {
        int n = b.size();
        float[][] lo = new float[n][3];
        float[][] hi = new float[n][3];
        float[] box = new float[6];
        Vector3f c = new Vector3f();
        int main = 0;
        float best = -1;
        for (int i = 0; i < n; i++) {
            Arrays.fill(lo[i], Float.POSITIVE_INFINITY);
            Arrays.fill(hi[i], Float.NEGATIVE_INFINITY);
            b.box(i, box);
            for (int k = 0; k < 8; k++) {
                palette[b.slot(i)].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                        box[(k & 4) != 0 ? 5 : 2], c);
                for (int a = 0; a < 3; a++) {
                    lo[i][a] = Math.min(lo[i][a], c.get(a));
                    hi[i][a] = Math.max(hi[i][a], c.get(a));
                }
            }
            float d = diag(lo[i], hi[i]);
            if (d > best) {
                best = d;
                main = i;
            }
        }
        float margin = best / 4;
        float[] ulo = lo[main].clone();
        float[] uhi = hi[main].clone();
        boolean[] in = new boolean[n];
        in[main] = true;
        for (boolean grew = true; grew; ) {
            grew = false;
            for (int i = 0; i < n; i++) {
                if (in[i] || diag(lo[i], hi[i]) < 1e-6F) {
                    continue;
                }
                boolean touches = true;
                for (int a = 0; a < 3; a++) {
                    touches &= lo[i][a] <= uhi[a] + margin && hi[i][a] >= ulo[a] - margin;
                }
                if (touches) {
                    in[i] = grew = true;
                    for (int a = 0; a < 3; a++) {
                        ulo[a] = Math.min(ulo[a], lo[i][a]);
                        uhi[a] = Math.max(uhi[a], hi[i][a]);
                    }
                }
            }
        }
        System.arraycopy(ulo, 0, out, 0, 3);
        System.arraycopy(uhi, 0, out, 3, 3);
        Set<Integer> onBody = new HashSet<>();
        Set<Integer> off = new TreeSet<>();
        for (int i = 0; i < n; i++) {
            if (in[i]) {
                onBody.add(b.slot(i));
            } else if (diag(lo[i], hi[i]) >= 1e-6F) {
                off.add(b.slot(i));
            }
        }
        off.removeAll(onBody);
        return new ArrayList<>(off);
    }

    private static float diag(float[] lo, float[] hi) {
        float x = hi[0] - lo[0];
        float y = hi[1] - lo[1];
        float z = hi[2] - lo[2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    @Nullable
    private static GltfAnimation with(@Nullable GltfAnimation clip, List<PoseDriver> extra) {
        if (extra.isEmpty()) {
            return clip;
        }
        PoseDriver[] d = extra.toArray(PoseDriver[]::new);
        return clip == null ? GltfAnimation.procedural("hide", d) : clip.with(d);
    }

    @Nullable
    @Override
    public GltfAnimation clip(ItemStack stack, ItemDisplayContext ctx) {
        if (gun == null) {
            PackItem.Look look = stack.getItem() instanceof PackItem p ? p.look(stack) : PackItem.Look.ASSEMBLED;
            if (look == PackItem.Look.LIVE && liveClip != null) {
                return liveClip;
            }
            if (look == PackItem.Look.SPOON && spoonClip != null) {
                return spoonClip;
            }
            return variant(PlacementNodes.NONE);
        }
        GunState s = Guns.state(stack);
        if (s.attachments() != lastFitted) {
            lastFitted = s.attachments();
            lastPlaced = PlacementNodes.of(gun, s, cached.layout().nodeTable());
            variants.clear();
            lastRounds = -1;
        }
        int rounds = GunLogic.internalFeed(gun) ? s.internal().total() : s.mag().map(MagRef::live).orElse(0);
        if (rounds != lastRounds) {
            lastRounds = rounds;
            lastVariant = variants.computeIfAbsent(rounds, r -> variant(lastPlaced, r));
        }
        return lastVariant;
    }

    private void grenadeClips(NodeTable t) {
        List<PoseDriver> live = new ArrayList<>(fixedHide);
        int spoon = -1;
        for (String name : grenadeNodes) {
            int slot = name == null ? -1 : t.slotOfName(name);
            if (slot >= 0) {
                live.add(NodeHide.of(t, slot));
            }
            if (name != null && name.equals(grenadeNodes[1])) {
                spoon = slot;
            }
        }
        liveClip = with(idle, live);
        if (spoon < 0) {
            spoonClip = null;
            return;
        }
        int[] parents = t.parentSlots();
        Set<Integer> keep = new HashSet<>();
        for (int s = spoon; s >= 0; s = parents[s]) {
            keep.add(s);
        }
        List<PoseDriver> only = new ArrayList<>();
        for (int s = 0; s < t.nodeCount(); s++) {
            if (keep.contains(s) || !t.isPosable(s)) {
                continue;
            }
            boolean underSpoon = false;
            for (int a = parents[s]; a >= 0; a = parents[a]) {
                underSpoon |= a == spoon;
            }
            if (!underSpoon) {
                only.add(NodeHide.of(t, s));
            }
        }
        spoonClip = with(idle, only);
    }

    /** Idle clip: {@code def.hide} minus placement show, plus placement hide. */
    private GltfAnimation variant(PlacementNodes placed) {
        return variant(placed, Integer.MAX_VALUE);
    }

    /** {@link #variant(PlacementNodes)} + round nodes past {@code rounds} hidden. */
    private GltfAnimation variant(PlacementNodes placed, int rounds) {
        NodeTable t = cached.layout().nodeTable();
        List<PoseDriver> hide = new ArrayList<>(fixedHide);
        for (int n : placed.hidden(defHide)) {
            hide.add(NodeHide.of(t, n));
        }
        for (int i = 0; i < roundSlots.length; i++) {
            if (rounds <= roundCounts[i]) {
                hide.add(NodeHide.of(t, roundSlots[i]));
            }
        }
        return with(idle, hide);
    }

    /** Seated magazine drawn from its own model at MAG_SOCKET. */
    private boolean modelled(MagRef m) {
        return m.def().display().model() != null && SemanticMount.canSeat(semanticGun,
                MineAssault.content().semanticRigs().get(m.def().id()));
    }

    @Override
    public float seconds(ItemStack stack, ItemDisplayContext ctx, float partialTick) {
        return idleTime;
    }

    /** Fitted attachments on the idle gun, at the pose {@link #transform} just placed it. */
    public void mounts(ItemStack stack, ItemDisplayContext ctx, int light, int overlay) {
        if (gun == null || cached == null || idlePalette == null) {
            return;
        }
        DirectPass pass = switch (ctx) {
            case GUI -> DirectPass.GUI;
            case FIRST_PERSON_LEFT_HAND, FIRST_PERSON_RIGHT_HAND -> DirectPass.HAND;
            default -> DirectPass.LEVEL;
        };
        MountRender.draw(gun, Guns.state(stack), idlePalette, placed, light, overlay,
                pass, null);
        if (ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            lasers(stack, idlePalette);
        }
        MagRef m = Guns.state(stack).mag().orElse(null);
        MagRig r = m != null && modelled(m) ? GunModels.magRig(m.def()) : null;
        if (r != null) {
            r.pose(m.contents().total());
            SemanticMount.seat(idlePalette[semanticMagSlot], r.mountFrame(), gun.metresPerUnit(),
                    m.def().metresPerUnit(), scratch, magMountInverse);
            magPose.set(placed).mul(scratch);
            DirectRenderer.submit(r.model, r.palette, r.morphs, magPose, light, overlay, 0xFFFFFFFF, pass,
                    VariantUv.NONE, Paint.NONE, 0, null);
        }
    }

    @Nullable
    public GunDef gun() {
        return gun;
    }

    /** Third-person posed draw ({@code ThirdPersonGuns}): lasers + weapon lights from {@code palette} at the last {@link #transform}. */
    public void held(ItemStack stack, Matrix4f[] palette) {
        lasers(stack, palette);
    }

    /** Gun + fitted lasers and weapon lights at {@link #placed}, owner = the entity being drawn. */
    private void lasers(ItemStack stack, Matrix4f[] palette) {
        Entity owner = ThirdPersonAnim.drawing();
        GunState s = Guns.state(stack);
        if (WeaponLight.laserShows(gun.parts().laser() != null, gun.parts().flashlight() != null, s)) {
            LaserRender.emit(semanticGun, palette, placed, gun.parts().laser(), false, owner);
        }
        boolean shining = owner != null && WeaponLight.shining(gun, s);
        if (shining && gun.parts().flashlight() != null) {
            WeaponLights.world(owner.getId(), semanticGun, palette, placed, gun.parts().flashlight());
        }
        MountRender.visit(gun, s, palette,
                (a, path, model, rest, frame) -> {
                    if (WeaponLight.laserShows(a.laser() != null, a.flashlight() != null, s)) {
                        LaserRender.emit(a.semanticRig(), rest, scratch.set(placed).mul(frame), a.laser(), false,
                                owner);
                    }
                    if (shining && a.flashlight() != null) {
                        WeaponLights.world(owner.getId(), a.semanticRig(), rest, scratch.set(placed).mul(frame),
                                a.flashlight());
                    }
                });
    }

    @Override
    public void transform(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        transformInner(stack, ctx, pose);
        placed.set(pose.last().pose());
        DrawProbe probe = DrawProbe.PROBE.get();
        if (probe.on() && (ctx == ItemDisplayContext.GROUND || ctx == ItemDisplayContext.FIXED)) {
            probe.placed(ctx == ItemDisplayContext.FIXED, placed, body);
        }
    }

    private void transformInner(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        switch (ctx) {
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                transformHeldPose(ctx, pose);
                fx(stack, pose.last().pose());
                grip(pose.last().pose());
            }
            case GROUND -> mw(pose, display.ground());
            case FIXED -> mw(pose, display.frame());
            default -> fit(pose, display.gui());
        }
    }

    /** Apply just the third-person weapon transform, without rendering side effects (FX and rig probes). */
    public void transformHeldPose(ItemDisplayContext ctx, PoseStack pose) {
        if (ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND) return;
        pose.mulPose(HeldPose.thirdPerson(display.thirdPerson(), ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                HELD.identity()));
    }

    /** Rigging test: held body box and the solved right hand. Entity pose stack = camera-relative. */
    private void grip(Matrix4f at) {
        DrawProbe probe = DrawProbe.PROBE.get();
        if (!(ThirdPersonAnim.drawing() instanceof Player p)) {
            return;
        }
        probe.hands(p, at);
        if (!probe.on()) {
            return;
        }
        probe.held(p, at, body);
        Vec3 solvedHand = ThirdPersonArmAdapter.solvedRightHandWorld(p);
        if (solvedHand != null) {
            probe.grip(p, solvedHand);
        }
    }

    /** Muzzle FX of the entity being drawn ({@link ThirdPersonAnim#drawing}); {@code at}: camera-relative. */
    private void fx(ItemStack stack, Matrix4f at) {
        Entity e = ThirdPersonAnim.drawing();
        if (gun == null || cached == null || e == null) {
            return;
        }
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        GunState s = Guns.state(stack);
        Vec3 mz = socket(at, Underbarrel.selected(s) == null ? muzzle
                : MountRender.muzzle(gun, s, idlePalette, scratch2), cam);
        Matrix4f ejectNode = Underbarrel.selected(s) == null ? eject
                : MountRender.under(gun, s, idlePalette, scratch2, RigRole.EJECT) ? scratch2 : null;
        Vec3 ej = socket(at, ejectNode, cam);
        Vec3 body = e.getPosition(pt);
        if (mz != null && mz.distanceToSqr(body) > FX_REACH * FX_REACH
                || ej != null && ej.distanceToSqr(body) > FX_REACH * FX_REACH) {
            return;
        }
        List<SocketObservers> observers = SocketObservers.OBSERVERS.values();
        if (!observers.isEmpty()) {
            Vec3 feed = semanticMagSlot >= 0 && idlePalette != null ? socket(at, idlePalette[semanticMagSlot], cam) : null;
            for (SocketObservers o : observers) {
                o.drawn(e, mz, feed);
            }
        }
        Underbarrel.Armed a = Underbarrel.armed(gun, s);
        Vector3f out = ejectNode == null ? TIP.zero()
                : at.transformDirection(ejectNode.transformDirection(TIP.set(1, 0, 0))).normalize();
        MuzzleFx.drawn(e, a.def(), a.state(), mz, ej, e.getViewVector(pt), new Vec3(out.x, out.y, out.z), pt);
    }

    @Nullable
    private static Vec3 socket(Matrix4f at, @Nullable Matrix4f node, Vec3 cam) {
        if (node == null) {
            return null;
        }
        Vector3f p = at.transformPosition(node.getTranslation(TIP));
        return cam.add(p.x, p.y, p.z);
    }

    /** Idle body box through the {@code GROUND} transform (min xyz, max xyz); null => model not loaded yet. */
    @Nullable
    public float[] groundBox(ItemStack stack) {
        GemRenderGltfModel m = model(stack, ItemDisplayContext.GROUND);
        if (m == null) {
            return null;
        }
        if (groundBoxOf != m) {
            PoseStack p = new PoseStack();
            mw(p, display.ground());
            groundBox = box(p.last().pose(), body);
            groundBoxOf = m;
        }
        return groundBox;
    }

    /** Axis-aligned box of {@code b} (min xyz, max xyz) through {@code m}. */
    public static float[] box(Matrix4f m, float[] b) {
        float[] out = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        Vector3f c = new Vector3f();
        for (int k = 0; k < 8; k++) {
            m.transformPosition(b[(k & 1) != 0 ? 3 : 0], b[(k & 2) != 0 ? 4 : 1], b[(k & 4) != 0 ? 5 : 2], c);
            for (int a = 0; a < 3; a++) {
                out[a] = Math.min(out[a], c.get(a));
                out[a + 3] = Math.max(out[a + 3], c.get(a));
            }
        }
        return out;
    }

    private static void mw(PoseStack pose, @Nullable Transform t) {
        pose.mulPose(HeldPose.display(t, HELD.identity()));
    }

    /** Body box centred, longest side = {@link #GUI_FILL} of the cell, then the gui transform about the centre. */
    private void fit(PoseStack pose, @Nullable Transform t) {
        if (t != null) {
            pose.translate(t.translate().x(), t.translate().y(), t.translate().z());
            pose.mulPose(Axis.XP.rotationDegrees(t.rotate().x()));
            pose.mulPose(Axis.YP.rotationDegrees(t.rotate().y()));
            pose.mulPose(Axis.ZP.rotationDegrees(t.rotate().z()));
            pose.scale(t.scale().x(), t.scale().y(), t.scale().z());
        }
        float longest = Math.max(body[3] - body[0], Math.max(body[4] - body[1], body[5] - body[2]));
        float k = longest > 0 ? GUI_FILL / longest : 1;
        pose.scale(k, k, k);
        pose.translate(-(body[0] + body[3]) / 2, -(body[1] + body[4]) / 2, -(body[2] + body[5]) / 2);
    }
}
