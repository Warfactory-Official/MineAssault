package com.wf.mineassault.soldier;

import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.wflib.grenade.api.ThrownCharge;
import com.wf.wflib.soldier.api.SoldierThrowables;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** The soldier AI's hands on MineAssault's grenades. */
final class MaThrowables implements SoldierThrowables {

    @Override
    public Kind kind(ResourceLocation item) {
        if (!BuiltInRegistries.ITEM.containsKey(item) || !(BuiltInRegistries.ITEM.get(item) instanceof GrenadeItem g)) return Kind.OTHER;
        String warhead = g.def().warhead().getPath();
        return warhead.contains("smoke") ? Kind.SMOKE : warhead.contains("frag") || item.getPath().equals("m67") ? Kind.FRAG : Kind.OTHER;
    }

    @Override
    public boolean smoke(ThrownCharge charge) {
        return charge.look().getItem() instanceof GrenadeItem item && item.def().warhead().getPath().contains("smoke");
    }

    @Override
    public double heldSpeed(ServerPlayer p) {
        return p.getMainHandItem().getItem() instanceof GrenadeItem g ? g.def().throwSpeed() : Double.NaN;
    }

    @Override
    public void repin(ServerPlayer p) {
        GrenadeHandling.command(p, GrenadeHandling.Command.REPIN);
    }

    @Override
    public void pull(ServerPlayer p) {
        GrenadeHandling.command(p, GrenadeHandling.Command.PULL_PIN_COCKED);
    }

    @Override
    public void release(ServerPlayer p) {
        GrenadeHandling.command(p, GrenadeHandling.Command.THROW);
    }
}
