package com.wf.mineassault.grenade;

import com.wf.ahf.lagcomp.EntityHistory;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.wflib.grenade.api.Grenades;
import com.wf.wflib.grenade.api.ThrownCharge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import com.wf.wflib.platform.item.Stacks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative grenade in hand: IDLE -> PRIMED (pin out, spoon held) -> COOKING (spoon off, fuse running) ->
 * thrown. PRIMED + item switch => re-pinned; COOKING + switch, death or logout => dropped live; fuse out while held
 * => goes off in the hand.
 * <p>A {@link LiveGrenade#lit} grenade has no pin: IDLE -> LIGHTING (lighter struck; letting go or switching away
 * costs nothing) -> COOKING once the wick catches.
 */
public final class GrenadeHandling {

    public enum State {
        IDLE, PRIMED, COOKING, LIGHTING;

        public static final State[] VALUES = values();
    }

    public enum Command {
        /** {@code PULL_PIN_COCKED}: arm wound back for the throw (held attack). */
        PULL_PIN, PULL_PIN_COCKED, REPIN, RELEASE_SPOON, THROW;

        public static final Command[] VALUES = values();
    }

    static final int THROW_COOLDOWN = 10;
    /** Lighter struck to wick caught. */
    public static final int LIGHT_TICKS = 24;
    /** Hand: below and right of the eye, metres. */
    static final double HAND_DOWN = 0.35;
    static final double HAND_RIGHT = 0.3;
    static final double HAND_FORWARD = 0.35;
    /** A dropped live grenade's toss, blocks/tick. */
    static final double DROP_SPEED = 0.12;

    private static final Map<UUID, Hold> HOLDS = new ConcurrentHashMap<>();

    private static final class Hold {
        final int slot;
        final GrenadeItem item;
        /** The configuration pulled: same item with other components is another grenade. */
        final ItemStack stack;
        final boolean cocked;
        State state = State.PRIMED;
        /** Spoon off / wick caught; while LIGHTING, when the lighter was struck. */
        long spoonAt = -1;

        Hold(int slot, ItemStack stack, boolean cocked) {
            this.slot = slot;
            this.item = (GrenadeItem) stack.getItem();
            this.stack = stack.copyWithCount(1);
            this.cocked = cocked;
        }

        boolean is(ItemStack other) {
            return Stacks.same(other, stack);
        }

        int fuseTicks() {
            LiveGrenade live = LiveGrenade.of(item.def());
            return live == null ? item.def().fuseTicks() : live.fuseTicks(stack);
        }

        int cooked(long now) {
            return state == State.COOKING ? (int) (now - spoonAt) : 0;
        }

        int fuseLeft(long now) {
            return fuseTicks() - cooked(now);
        }
    }

    private GrenadeHandling() {
    }

    public static State state(Player p) {
        Hold h = HOLDS.get(p.getUUID());
        return h == null ? State.IDLE : h.state;
    }

    public static void command(ServerPlayer p, Command c) {
        Hold h = HOLDS.get(p.getUUID());
        long now = p.level().getGameTime();
        if (h != null && !holds(p, h)) {
            lost(p, h);
            sync(p);
            return;
        }
        switch (c) {
            case PULL_PIN, PULL_PIN_COCKED -> {
                if (h == null && !Gates.inactive(p) && p.getMainHandItem().getItem() instanceof GrenadeItem g
                        && !p.getCooldowns().isOnCooldown(g)) {
                    boolean cocked = c == Command.PULL_PIN_COCKED;
                    Hold pulled = new Hold(p.getInventory().selected, p.getMainHandItem(), cocked);
                    HOLDS.put(p.getUUID(), pulled);
                    LiveGrenade live = LiveGrenade.of(g.def());
                    if (live != null && live.lit(pulled.stack)) {
                        pulled.state = State.LIGHTING;
                        pulled.spoonAt = now;
                        // lid flick; the strikes and the snap shut follow in the tick
                        sound(p, SoundEvents.IRON_TRAPDOOR_OPEN, 1.9f);
                    } else {
                        SoundEvent pin = live == null ? null : live.pinSound(pulled.stack);
                        sound(p, pin != null ? pin : Grenades.PIN.get(), 1.0f);
                    }
                    body(p, GrenadePoses.Move.PIN, cocked);
                }
            }
            case REPIN -> {
                if (h != null && (h.state == State.PRIMED || h.state == State.LIGHTING)) {
                    HOLDS.remove(p.getUUID());
                    if (h.state == State.PRIMED) {
                        sound(p, Grenades.PIN.get(), 0.8f);
                    }
                    body(p, GrenadePoses.Move.NONE, false);
                }
            }
            case RELEASE_SPOON -> {
                if (h != null && h.state == State.PRIMED) {
                    h.state = State.COOKING;
                    h.spoonAt = now;
                    lever(p, h);
                }
            }
            case THROW -> {
                if (h != null && h.state != State.LIGHTING) {
                    throwIt(p, h, now);
                }
            }
        }
        sync(p);
    }

    private static void throwIt(ServerPlayer p, Hold h, long now) {
        HOLDS.remove(p.getUUID());
        if (h.state == State.PRIMED) {
            lever(p, h);
        }
        GrenadeDef def = h.item.def();
        LiveGrenade live = LiveGrenade.of(def);
        Vec3 velocity = p.getLookAngle().scale(live == null ? def.throwSpeed() : live.throwSpeed(h.stack))
                .add(ThrownCharge.inherited(p));
        if (live == null) {
            ThrownCharge.launch(p, take(p, h), def.charge(), Math.max(1, h.fuseLeft(now)), velocity);
        } else {
            live.launch(p, take(p, h), hand(p), velocity, h.cooked(now));
        }
        body(p, GrenadePoses.Move.THROW, false);
        p.getCooldowns().addCooldown(h.item, THROW_COOLDOWN);
    }

    private static boolean holds(ServerPlayer p, Hold h) {
        return p.getInventory().selected == h.slot && h.is(p.getMainHandItem()) && !Gates.inactive(p);
    }

    /** PRIMED / LIGHTING => back to safe; COOKING => dropped live. */
    private static void lost(ServerPlayer p, Hold h) {
        if (h.state != State.COOKING) {
            HOLDS.remove(p.getUUID());
            body(p, GrenadePoses.Move.NONE, false);
        } else {
            dropLive(p, h, take(p, h));
        }
    }

    /** Server rig now; trackers at {@code stamp} (own client predicts). */
    private static void body(ServerPlayer p, GrenadePoses.Move move, boolean cocked) {
        GrenadePoses.apply(p, move, cocked);
        PacketDistributor.sendToPlayersTrackingEntity(p, new GrenadePayloads.Body(p.getId(), move, cocked,
                EntityHistory.broadcastTick(p.serverLevel())));
    }

    /** New tracker: a wound-back arm (no move replayed). */
    public static void onStartTracking(PlayerEvent.StartTracking e) {
        if (e.getTarget() instanceof ServerPlayer p && e.getEntity() instanceof ServerPlayer to) {
            Hold h = HOLDS.get(p.getUUID());
            if (h != null && h.cocked) {
                PacketDistributor.sendToPlayer(to, new GrenadePayloads.Body(p.getId(), GrenadePoses.Move.NONE, true,
                        EntityHistory.broadcastTick(p.serverLevel())));
            }
        }
    }

    /** Live look: one of {@code held}, pin and spoon gone. */
    private static ItemStack live(ItemStack held) {
        ItemStack look = held.copyWithCount(1);
        look.set(GrenadeContent.GRENADE_LIVE.get(), Unit.INSTANCE);
        return look;
    }

    /** {@link #live} one of {@code from}, taken (creative: copied). */
    private static ItemStack take(ServerPlayer p, ItemStack from) {
        ItemStack look = live(from);
        if (!p.getAbilities().instabuild) {
            from.shrink(1);
        }
        return look;
    }

    /** {@link #take} from the hand slot, else the inventory, the open menu, the cursor; none => empty. */
    private static ItemStack take(ServerPlayer p, Hold h) {
        Inventory inv = p.getInventory();
        if (h.is(inv.getItem(h.slot))) {
            return take(p, inv.getItem(h.slot));
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (h.is(inv.getItem(i))) {
                return take(p, inv.getItem(i));
            }
        }
        // mayPlace: result slots show a preview, not a held item.
        for (Slot s : p.containerMenu.slots) {
            if (s.container != inv && h.is(s.getItem()) && s.mayPlace(s.getItem())) {
                ItemStack look = take(p, s.getItem());
                s.setChanged();
                return look;
            }
        }
        ItemStack carried = p.containerMenu.getCarried();
        return h.is(carried) ? take(p, carried) : ItemStack.EMPTY;
    }

    static Vec3 hand(Player p) {
        Vec3 look = p.getLookAngle();
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1.0E-6 ? new Vec3(1, 0, 0) : right.normalize();
        return p.getEyePosition().add(look.scale(HAND_FORWARD)).add(right.scale(HAND_RIGHT)).add(0, -HAND_DOWN, 0);
    }

    /**
     * {@code look} ({@link #take}; empty => none left, nothing dropped) live at the feet / hand: PRIMED => full fuse
     * (spoon flies now), COOKING => what is left.
     */
    private static void dropLive(ServerPlayer p, Hold h, ItemStack look) {
        HOLDS.remove(p.getUUID());
        body(p, GrenadePoses.Move.NONE, false);
        if (look.isEmpty()) {
            return;
        }
        long now = p.level().getGameTime();
        GrenadeDef def = h.item.def();
        Vec3 toss = new Vec3(p.getRandom().nextGaussian() * DROP_SPEED, DROP_SPEED, p.getRandom().nextGaussian()
                * DROP_SPEED).add(ThrownCharge.inherited(p));
        LiveGrenade live = LiveGrenade.of(def);
        if (live == null) {
            p.level().addFreshEntity(ThrownCharge.create(p.level(), hand(p), toss, look, def.charge(),
                    Math.max(1, h.fuseLeft(now)), p));
        } else {
            live.launch(p, look, hand(p), toss, h.cooked(now));
        }
        if (h.state == State.PRIMED) {
            lever(p, h);
        }
    }

    /** The lever flying off; grenades without one are silent here. */
    private static void lever(ServerPlayer p, Hold h) {
        SemanticRig rig = MineAssault.content().semanticRigs().get(h.item.def().id());
        if (rig == null || rig.has(RigRole.SPOON)) {
            sound(p, Grenades.SPOON.get(), 1.0f);
        }
    }

    private static void sound(ServerPlayer p, SoundEvent sound, float pitch) {
        p.level().playSound(null, p.getX(), p.getEyeY(), p.getZ(), sound, SoundSource.PLAYERS, 0.8f, pitch);
    }

    private static void sync(ServerPlayer p) {
        Hold h = HOLDS.get(p.getUUID());
        long now = p.level().getGameTime();
        PacketDistributor.sendToPlayer(p, new GrenadePayloads.Sync(h == null ? State.IDLE : h.state,
                h == null ? 0 : h.fuseLeft(now)));
    }

    public static void onPlayerTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) {
            return;
        }
        Hold h = HOLDS.get(p.getUUID());
        if (h == null) {
            return;
        }
        long now = p.level().getGameTime();
        if (!holds(p, h)) {
            lost(p, h);
            sync(p);
        } else if (h.state == State.LIGHTING) {
            if (now - h.spoonAt == LIGHT_TICKS / 3) {
                sound(p, SoundEvents.FLINTANDSTEEL_USE, 0.8f);
            } else if (now - h.spoonAt == LIGHT_TICKS / 2) {
                // the second strike is the one that catches
                sound(p, SoundEvents.FLINTANDSTEEL_USE, 1.1f);
            } else if (now - h.spoonAt >= LIGHT_TICKS) {
                h.state = State.COOKING;
                h.spoonAt = now;
                sound(p, SoundEvents.TNT_PRIMED, 1.4f);
                sound(p, SoundEvents.IRON_TRAPDOOR_CLOSE, 1.9f);
                sync(p);
            }
        } else if (h.state == State.COOKING && h.fuseLeft(now) <= 0) {
            HOLDS.remove(p.getUUID());
            body(p, GrenadePoses.Move.NONE, false);
            LiveGrenade live = LiveGrenade.of(h.item.def());
            if (live == null) {
                ThrownCharge.cookOff(p, take(p, h), h.item.def().charge(), hand(p));
            } else {
                live.launch(p, take(p, h), hand(p), Vec3.ZERO, h.cooked(now));
            }
            sync(p);
        }
    }

    /** COOKING hand emptied by a toss (Q, ctrl+Q, thrown from a screen): the tossed stack pays the drop. */
    public static void onToss(ItemTossEvent e) {
        ItemStack tossed = e.getEntity().getItem();
        if (e.getPlayer() instanceof ServerPlayer p && HOLDS.get(p.getUUID()) instanceof Hold h
                && h.state == State.COOKING && !holds(p, h) && h.is(tossed)) {
            dropLive(p, h, take(p, tossed));
            e.setCanceled(tossed.isEmpty());
            sync(p);
        }
    }

    public static void onDeath(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            if (!p.server.isSameThread()) {
                p.server.execute(() -> onDeath(e));
                return;
            }
            Hold h = HOLDS.get(p.getUUID());
            if (h != null && h.state != State.LIGHTING) {
                dropLive(p, h, take(p, h));
            }
            HOLDS.remove(p.getUUID());
        }
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            Hold h = HOLDS.get(p.getUUID());
            if (h != null && h.state == State.COOKING) {
                dropLive(p, h, take(p, h));
            }
            HOLDS.remove(p.getUUID());
        }
    }
}
