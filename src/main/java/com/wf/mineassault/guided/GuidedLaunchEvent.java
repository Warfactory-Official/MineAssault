package com.wf.mineassault.guided;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.MissileEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.Event;
import org.jetbrains.annotations.Nullable;

/** Game bus, server, after the missile joined the level. {@code target} null = unguided launch. */
public final class GuidedLaunchEvent extends Event {
    private final ServerPlayer shooter;
    private final GunDef gun;
    private final MissileEntity missile;
    @Nullable
    private final Entity target;

    public GuidedLaunchEvent(ServerPlayer shooter, GunDef gun, MissileEntity missile, @Nullable Entity target) {
        this.shooter = shooter;
        this.gun = gun;
        this.missile = missile;
        this.target = target;
    }

    public ServerPlayer shooter() {
        return shooter;
    }

    public GunDef gun() {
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
