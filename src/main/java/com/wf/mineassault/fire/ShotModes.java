package com.wf.mineassault.fire;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.WFRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Launches other than WFLib rounds, by def kind; registered by the owning system. */
public final class ShotModes {
    /** {@code GunDef.guided()} present. */
    public static final ResourceLocation GUIDED = MineAssault.id("guided");
    public static final WFRegistry<Mode> MODES = WFRegistry.create("mineassault:shot_modes");

    private ShotModes() {
    }

    public interface Mode {
        /** Target held at the trigger; null => none. */
        @Nullable
        Entity lock(ServerPlayer p, GunDef def);

        Entity launch(ServerPlayer p, GunDef def, Vec3 origin, Vec3 dir, Vec3 carrier, @Nullable Entity lock);
    }
}
