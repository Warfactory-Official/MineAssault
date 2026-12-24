package com.wf.mineassault.gun;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Server half of the takedown lock (client: {@code LocalGun}): hotbar left a gun => no use / attack / fire / gun action
 * until its authored takedown ends. Back to that gun mid-takedown => lock lifted.
 */
public final class Switching {
    /** Client counts the takedown from its own switch; its packets lag => server window shorter. */
    static final int SLACK_TICKS = 3;
    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    private static final class State {
        int slot = -1;
        Item item = Items.AIR;
        int awaySlot = -1;
        Item away = Items.AIR;
        long until;
    }

    private Switching() {
    }

    public static boolean busy(ServerPlayer p) {
        return p.level().getGameTime() < update(p).until;
    }

    private static State update(ServerPlayer p) {
        State st = STATES.computeIfAbsent(p, k -> new State());
        int sel = p.getInventory().selected;
        Item now = p.getMainHandItem().getItem();
        if (sel == st.slot && now == st.item) {
            return st;
        }
        long time = p.level().getGameTime();
        ItemStack old = st.slot < 0 ? ItemStack.EMPTY : p.getInventory().getItem(st.slot);
        if (time < st.until && sel == st.awaySlot && now == st.away) {
            st.until = 0;
        } else if (time >= st.until && old.getItem() == st.item && st.item instanceof GunItem g) {
            float s = ActionTimes.takedownSeconds(g.def(), !GunLogic.tactical(g.def(), Guns.state(old)));
            st.until = time + Math.max(0, Math.round(s * 20) - SLACK_TICKS);
            st.awaySlot = st.slot;
            st.away = st.item;
        }
        st.slot = sel;
        st.item = now;
        return st;
    }

    public static void onPlayerTick(PlayerTickEvent.Pre e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            update(p);
            GunActions.topUpInventoryCell(p);
        }
    }

    public static void onRightClickItem(PlayerInteractEvent.RightClickItem e) {
        gate(e.getEntity(), e);
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) {
        gate(e.getEntity(), e);
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock e) {
        gate(e.getEntity(), e);
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract e) {
        gate(e.getEntity(), e);
    }

    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific e) {
        gate(e.getEntity(), e);
    }

    public static void onAttack(AttackEntityEvent e) {
        gate(e.getEntity(), e);
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity());
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        STATES.clear();
    }

    private static void gate(Player p, ICancellableEvent e) {
        if (p instanceof ServerPlayer sp && busy(sp)) {
            e.setCanceled(true);
        }
    }
}
