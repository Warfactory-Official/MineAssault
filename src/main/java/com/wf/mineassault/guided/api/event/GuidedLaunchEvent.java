package com.wf.mineassault.guided.api.event;

import com.wf.wflib.missile.api.MissileEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.Event;
import org.jetbrains.annotations.Nullable;

/** Game bus, server, after the missile joined the level. {@code target} null = unguided launch. */
public final class GuidedLaunchEvent extends Event {
    private final ServerPlayer shooter;
    private final ResourceLocation gun;
    private final MissileEntity missile;
    @Nullable
    private final Entity target;

    public GuidedLaunchEvent(ServerPlayer shooter, ResourceLocation gun, MissileEntity missile, @Nullable Entity target) {
        this.shooter = shooter;
        this.gun = gun;
        this.missile = missile;
        this.target = target;
    }

    public ServerPlayer shooter() {
        return shooter;
    }

    public ResourceLocation gun() {
        return gun;
    }

    public MissileEntity missile() {
        return missile;
    }

    @Nullable
    public Entity target() {
        return target;
    }
}
