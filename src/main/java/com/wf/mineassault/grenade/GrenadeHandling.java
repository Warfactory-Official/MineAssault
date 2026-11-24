package com.wf.mineassault.grenade;

import com.norwood.ahf.lagcomp.EntityHistory;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.wflib.grenade.api.Grenades;
import com.wf.wflib.grenade.api.ThrownCharge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative grenade in hand: IDLE -> PRIMED (pin out, spoon held) -> COOKING (spoon off, fuse running) ->
 * thrown. PRIMED + item switch => re-pinned; COOKING + switch, death or logout => dropped live; fuse out while held
 * => goes off in the hand.
 */
public final class GrenadeHandling {

    public enum State {
        IDLE, PRIMED, COOKING;

        public static final State[] VALUES = values();
    }

    public enum Command {
        /** {@code PULL_PIN_COCKED}: arm wound back for the throw (held attack). */
        PULL_PIN, PULL_PIN_COCKED, REPIN, RELEASE_SPOON, THROW;

        public static final Command[] VALUES = values();
    }

    static final int THROW_COOLDOWN = 10;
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
        final boolean cocked;
        State state = State.PRIMED;
        long spoonAt = -1;

        Hold(int slot, GrenadeItem item, boolean cocked) {
            this.slot = slot;
            this.item = item;
            this.cocked = cocked;
        }

        int fuseLeft(long now) {
            GrenadeDef def = item.def();
            return state == State.COOKING ? (int) (def.fuseTicks() - (now - spoonAt)) : def.fuseTicks();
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
        switch (c) {
            case PULL_PIN, PULL_PIN_COCKED -> {
                if (h == null && p.isAlive() && p.getMainHandItem().getItem() instanceof GrenadeItem g
                        && !p.getCooldowns().isOnCooldown(g)) {
                    boolean cocked = c == Command.PULL_PIN_COCKED;
                    HOLDS.put(p.getUUID(), new Hold(p.getInventory().selected, g, cocked));
                    sound(p, Grenades.PIN.get(), 1.0f);
                    body(p, GrenadePoses.Move.PIN, cocked);
                }
            }
            case REPIN -> {
                if (h != null && h.state == State.PRIMED) {
                    HOLDS.remove(p.getUUID());
                    sound(p, Grenades.PIN.get(), 0.8f);
                    body(p, GrenadePoses.Move.NONE, false);
                }
            }
            case RELEASE_SPOON -> {
                if (h != null && h.state == State.PRIMED) {
                    h.state = State.COOKING;
                    h.spoonAt = now;
                    sound(p, Grenades.SPOON.get(), 1.0f);
                }
            }
            case THROW -> {
                if (h != null) {
                    throwIt(p, h, now);
                }
            }
        }
        sync(p);
    }

    private static void throwIt(ServerPlayer p, Hold h, long now) {
        HOLDS.remove(p.getUUID());
        if (h.state == State.PRIMED) {
            sound(p, Grenades.SPOON.get(), 1.0f);
        }
        GrenadeDef def = h.item.def();
        Vec3 velocity = p.getLookAngle().scale(def.throwSpeed()).add(ThrownCharge.inherited(p));
        ThrownCharge.launch(p, live(p.getInventory().getItem(h.slot)), def.charge(), Math.max(1, h.fuseLeft(now)),
                velocity);
        body(p, GrenadePoses.Move.THROW, false);
        consume(p, h);
        p.getCooldowns().addCooldown(h.item, THROW_COOLDOWN);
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

    private static void consume(ServerPlayer p, Hold h) {
        if (!p.getAbilities().instabuild) {
            ItemStack stack = p.getInventory().getItem(h.slot);
            if (stack.getItem() == h.item) {
                stack.shrink(1);
            }
        }
    }

    static Vec3 hand(Player p) {
        Vec3 look = p.getLookAngle();
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1.0E-6 ? new Vec3(1, 0, 0) : right.normalize();
        return p.getEyePosition().add(look.scale(HAND_FORWARD)).add(right.scale(HAND_RIGHT)).add(0, -HAND_DOWN, 0);
    }

    /** Live at the feet / hand: PRIMED => full fuse (spoon flies now), COOKING => what is left. */
    private static void dropLive(ServerPlayer p, Hold h) {
        HOLDS.remove(p.getUUID());
        body(p, GrenadePoses.Move.NONE, false);
        long now = p.level().getGameTime();
        GrenadeDef def = h.item.def();
        ItemStack look = live(p.getInventory().getItem(h.slot));
        Vec3 toss = new Vec3(p.getRandom().nextGaussian() * DROP_SPEED, DROP_SPEED, p.getRandom().nextGaussian()
                * DROP_SPEED).add(ThrownCharge.inherited(p));
        p.level().addFreshEntity(ThrownCharge.create(p.level(), hand(p), toss, look, def.charge(),
                Math.max(1, h.fuseLeft(now)), p));
        if (h.state == State.PRIMED) {
            sound(p, Grenades.SPOON.get(), 1.0f);
        }
        consume(p, h);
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
        boolean switched = p.getInventory().selected != h.slot || p.getMainHandItem().getItem() != h.item;
        if (switched && h.state == State.PRIMED) {
            HOLDS.remove(p.getUUID());
            body(p, GrenadePoses.Move.NONE, false);
            sync(p);
        } else if (switched) {
            dropLive(p, h);
            sync(p);
        } else if (h.state == State.COOKING && h.fuseLeft(now) <= 0) {
            HOLDS.remove(p.getUUID());
            body(p, GrenadePoses.Move.NONE, false);
            ItemStack look = live(p.getMainHandItem());
            consume(p, h);
            ThrownCharge.cookOff(p, look, h.item.def().charge(), hand(p));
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
            if (h != null) {
                dropLive(p, h);
            }
        }
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            Hold h = HOLDS.get(p.getUUID());
            if (h != null && h.state == State.COOKING) {
                dropLive(p, h);
            }
            HOLDS.remove(p.getUUID());
        }
    }
}
