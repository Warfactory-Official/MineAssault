package com.wf.mineassault.view;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.world.entity.Entity;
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
    void drawn(Entity holder, GunDef def, boolean hand, Matrix4fc at, Function<RigRole, Matrix4fc> node,
               @Nullable GunAction action, float actionS);

    /** Hand pass flushed (gun depth in, hand projection set): draw over a {@code hand} gun drawn this frame. */
    default void overlay() {
    }

    /** {@code shooter} fired one shot. */
    default void shot(Entity shooter, GunDef def) {
    }
}
