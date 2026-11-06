package com.wf.mineassault.fire;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** Server-thread notification after a real round has been consumed and launched, including scripted fire. */
public final class ShotFired extends Event {
    public final ServerPlayer player;
    public final Vec3 origin;

    public ShotFired(ServerPlayer player, Vec3 origin) {
        this.player = player;
        this.origin = origin;
    }
}
