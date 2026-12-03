package com.wf.mineassault.gun;

import com.wf.mineassault.fire.FireMath;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.WeakHashMap;

/** Per-player {@link FireMath.Budget} on serverbound commands. Server thread only. */
public final class CommandBudget {
    private final Map<ServerPlayer, FireMath.Budget> budgets = new WeakHashMap<>();
    private final double perTick;
    private final double cap;

    public CommandBudget(double perTick, double cap) {
        this.perTick = perTick;
        this.cap = cap;
    }

    public boolean take(ServerPlayer p) {
        return budgets.computeIfAbsent(p, k -> new FireMath.Budget()).take(System.nanoTime(), perTick, cap);
    }
}
