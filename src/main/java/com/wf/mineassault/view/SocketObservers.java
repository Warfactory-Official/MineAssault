package com.wf.mineassault.view;

import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Third-person gun draws: muzzle + magazine socket, world; other systems listen. */
public interface SocketObservers {
    OrderedRegistry<SocketObservers> OBSERVERS = OrderedRegistry.create("mineassault:socket_observers");

    void drawn(Entity entity, @Nullable Vec3 muzzle, @Nullable Vec3 feed);
}
