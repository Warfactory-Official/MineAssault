package com.wf.mineassault.view;

import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Muzzle FX of a held pack gun from its idle-pose sockets. Render thread. */
final class PackItemFx {
    /** Socket farther than this from the drawn entity => not a world draw (inventory preview): no FX. */
    private static final double FX_REACH = 4;
    private static final Vector3f TIP = new Vector3f();

    private final GunDef gun;
    private final Matrix4f[] palette;
    /** Idle-pose muzzle / ejection sockets; eject null => none. */
    private final Matrix4f muzzle;
    @Nullable
    private final Matrix4f eject;
    /** MAG_SOCKET slot; -1 => none. */
    private final int magSlot;
    private final Function<RigRole, Matrix4fc> slots;
    /** Underbarrel muzzle / eject, model space. */
    private final Matrix4f underbarrel = new Matrix4f();

    PackItemFx(GunDef gun, Matrix4f[] palette, Matrix4f muzzle, @Nullable Matrix4f eject, int magSlot,
               ToIntFunction<RigRole> slot) {
        this.gun = gun;
        this.palette = palette;
        this.muzzle = muzzle;
        this.eject = eject;
        this.magSlot = magSlot;
        slots = role -> slot.applyAsInt(role) < 0 ? null : palette[slot.applyAsInt(role)];
    }

    /** {@code e}: entity being drawn; {@code at}: camera-relative. */
    void drawn(Entity e, ItemStack stack, Matrix4f at) {
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        GunState s = Guns.state(stack);
        Vec3 mz = socket(at, Underbarrel.selected(s) == null ? muzzle
                : MountRender.muzzle(gun, s, palette, underbarrel), cam);
        Matrix4f ejectNode = Underbarrel.selected(s) == null ? eject
                : MountRender.under(gun, s, palette, underbarrel, RigRole.EJECT) ? underbarrel : null;
        Vec3 ej = socket(at, ejectNode, cam);
        Vec3 body = e.getPosition(pt);
        if (mz != null && mz.distanceToSqr(body) > FX_REACH * FX_REACH
                || ej != null && ej.distanceToSqr(body) > FX_REACH * FX_REACH) {
            return;
        }
        List<SocketObservers> observers = SocketObservers.OBSERVERS.values();
        if (!observers.isEmpty()) {
            Vec3 feed = magSlot >= 0 ? socket(at, palette[magSlot], cam) : null;
            for (SocketObservers o : observers) {
                o.drawn(e, mz, feed);
            }
        }
        for (GunDrawObservers o : GunDrawObservers.OBSERVERS.values()) {
            o.drawn(e, gun, false, at, slots, null, 0);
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
}
