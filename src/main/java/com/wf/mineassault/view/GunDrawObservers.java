package com.wf.mineassault.view;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;

import java.util.function.Function;

/** Drawn guns and their shots, for effects on the gun itself (coil glow, arcs). Render thread. */
public interface GunDrawObservers {
    OrderedRegistry<GunDrawObservers> OBSERVERS = OrderedRegistry.create("mineassault:gun_draw_observers");

    /**
     * Gun submitted, its depth not in yet. {@code at}: model -> camera-relative world, {@code hand} too;
     * {@code node}: a role's posed frame in model space, null => none; {@code action} + {@code actionS} since its start,
     * null => none or not known (third person). Matrices live: copy them.
     */
    default void drawn(Entity holder, GunDef def, boolean hand, Matrix4fc at, Function<RigRole, Matrix4fc> node,
                       @Nullable GunAction action, float actionS) {
    }

    /** {@code def}'s muzzle as drawn this frame, first or third person: world, {@code dir} = shot axis, unit. */
    default void muzzle(Entity shooter, GunDef def, Vec3 muzzle, Vec3 dir) {
    }

    /** Hand pass flushed (gun depth in, hand projection set): draw over a {@code hand} gun drawn this frame. */
    default void overlay() {
    }

    /** {@code shooter} fired one shot. */
    default void shot(Entity shooter, GunDef def) {
    }
}
