package com.wf.mineassault.grenade.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.grenade.LiveGrenade;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.grenade.*;
import com.wf.wflib.grenade.api.ThrownCharge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Local grenade hand: input state machine (predicted; {@link GrenadeNet.Sync} corrects) + view pose channels.
 * <pre>
 * IDLE    --LMB down--> HOLD    (pin out, arm cocked) --LMB up--> throw; --RMB--> re-pin
 * IDLE    --RMB down--> PRIMED  (pin out)             --RMB--> re-pin;  --LMB--> COOKING (spoon off)
 * COOKING --LMB down--> throw
 * lit wick: IDLE --LMB/RMB down--> LIGHTING (button let go => IDLE) --server: caught--> HOLD (LMB) / COOKING (RMB)
 * </pre>
 * Not IDLE => hotbar locked.
 */
public final class LocalGrenade {

    public enum Mode {
        IDLE, HOLD, PRIMED, COOKING, LIGHTING
    }

    /** Channel ticks 0 -> 1. */
    static final float RAISE_TICKS = 10;
    static final float PIN_TICKS = 12;
    static final float COCK_TICKS = 8;
    static final float SPOON_TICKS = 5;
    static final float THROW_TICKS = 10;
    /** Released spoon: launch speed blocks/tick, ticks on screen. */
    static final double SPOON_KICK = 0.12;
    static final int SPOON_LIFE = 60;

    static Mode mode = Mode.IDLE;
    /** Ticks since the lighter was struck; the button that struck it. */
    static int lighting;
    private static boolean litByAttack;
    private static int slot = -1;
    private static boolean lmbWas;
    private static boolean rmbWas;
    private static boolean holding;

    static float raise;
    static float raiseO;
    static float pin;
    static float pinO;
    static float cock;
    static float cockO;
    static float spoon;
    static float spoonO;
    /** -1 = no throw playing. */
    static float toss = -1;
    static float tossO = -1;

    private LocalGrenade() {
    }

    public static Mode mode() {
        return mode;
    }

    private static void send(GrenadeHandling.Command c) {
        PacketDistributor.sendToServer(new GrenadePayloads.Command(c));
    }

    public static void onTickPre(ClientTickEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        if (mode == Mode.IDLE || mc.player == null) {
            return;
        }
        for (KeyMapping k : mc.options.keyHotbarSlots) {
            while (k.consumeClick()) {
                // swallowed: pin is out
            }
        }
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        raiseO = raise;
        pinO = pin;
        cockO = cock;
        spoonO = spoon;
        tossO = toss;
        boolean held = p != null && p.getMainHandItem().getItem() instanceof GrenadeItem;
        if (!held) {
            if (holding && p != null) {
                GrenadePoses.apply(p, GrenadePoses.Move.NONE, false);
            }
            holding = false;
            mode = Mode.IDLE;
            raise = raiseO = 0;
            pin = cock = spoon = 0;
            toss = tossO = -1;
            return;
        }
        if (!holding) {
            holding = true;
            raise = 0;
        }
        boolean lmb = mc.screen == null && mc.options.keyAttack.isDown();
        boolean rmb = mc.screen == null && mc.options.keyUse.isDown();
        boolean lDown = lmb && !lmbWas;
        boolean lUp = !lmb && lmbWas;
        boolean rDown = rmb && !rmbWas;
        lmbWas = lmb;
        rmbWas = rmb;
        // slot is -1 until this client pulled the pin itself: a server-driven state (sync, op command) must not select it
        if (mode != Mode.IDLE && slot >= 0 && p.getInventory().selected != slot) {
            p.getInventory().selected = slot;
        }
        boolean ready = toss < 0 && raise >= 1 && !p.getCooldowns().isOnCooldown(p.getMainHandItem().getItem());
        switch (mode) {
            case IDLE -> {
                if (ready && (lDown || rDown)) {
                    send(lDown ? GrenadeHandling.Command.PULL_PIN_COCKED : GrenadeHandling.Command.PULL_PIN);
                    GrenadePoses.apply(p, GrenadePoses.Move.PIN, lDown);
                    mode = lit(p) ? Mode.LIGHTING : lDown ? Mode.HOLD : Mode.PRIMED;
                    lighting = 0;
                    litByAttack = lDown;
                    slot = p.getInventory().selected;
                }
            }
            case LIGHTING -> {
                if (litByAttack ? !lmb : !rmb) {
                    repin(p);
                }
            }
            case HOLD -> {
                if (rDown && !lit(p)) {
                    repin(p);
                } else if (lUp) {
                    spoonOff(p);
                    toss(p);
                }
            }
            case PRIMED -> {
                if (rDown) {
                    repin(p);
                } else if (lDown) {
                    send(GrenadeHandling.Command.RELEASE_SPOON);
                    spoonOff(p);
                    mode = Mode.COOKING;
                }
            }
            case COOKING -> {
                if (lDown) {
                    toss(p);
                }
            }
        }
        // runs on past the catch: the lighter shuts and leaves the hand
        if (mode != Mode.IDLE) {
            lighting++;
        }
        raise = step(raise, toss >= 0 ? raise : 1, RAISE_TICKS);
        // hands stay together while the wick is being lit
        pin = step(pin, mode == Mode.LIGHTING ? 0.5F : mode != Mode.IDLE ? 1 : toss >= 0 ? pin : 0, PIN_TICKS);
        cock = step(cock, mode == Mode.HOLD ? 1 : toss >= 0 ? cock : 0, COCK_TICKS);
        spoon = step(spoon, mode == Mode.COOKING ? 1 : 0, SPOON_TICKS);
        if (toss >= 0) {
            toss += 1 / THROW_TICKS;
            if (toss >= 1) {
                toss = tossO = -1;
                raise = raiseO = 0;
                pin = pinO = cock = cockO = spoon = spoonO = 0;
            }
        }
    }

    /** The held grenade has a lit wick, not a pin. */
    static boolean lit(LocalPlayer p) {
        if (!(p.getMainHandItem().getItem() instanceof GrenadeItem item)) {
            return false;
        }
        LiveGrenade live = LiveGrenade.of(item.def());
        return live != null && live.lit(p.getMainHandItem());
    }

    /** Spoon spring-off: the spoon alone as client debris, kicked right and up from the hand. */
    private static void spoonOff(LocalPlayer p) {
        // without a lever node the spoon-only look would be the whole grenade flying off
        if (!(p.getMainHandItem().getItem() instanceof GrenadeItem item)) {
            return;
        }
        SemanticRig rig = MineAssault.content().semanticRigs().get(item.def().id());
        if (rig == null || !rig.has(RigRole.SPOON)) {
            return;
        }
        ItemStack look = p.getMainHandItem().copyWithCount(1);
        look.set(GrenadeContent.GRENADE_SPOON.get(), Unit.INSTANCE);
        Vec3 fwd = p.getLookAngle();
        Vec3 right = fwd.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1.0E-6 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 at = p.getEyePosition().add(fwd.scale(0.4)).add(right.scale(0.2)).add(0, -0.2, 0);
        Vec3 kick = right.scale(SPOON_KICK).add(0, SPOON_KICK * 1.2, 0).add(p.getDeltaMovement());
        ((ClientLevel) p.level()).addEntity(ThrownCharge.debris(p.level(), at, kick, look, SPOON_LIFE));
    }

    private static void repin(LocalPlayer p) {
        send(GrenadeHandling.Command.REPIN);
        GrenadePoses.apply(p, GrenadePoses.Move.NONE, false);
        mode = Mode.IDLE;
    }

    private static void toss(LocalPlayer p) {
        send(GrenadeHandling.Command.THROW);
        GrenadePoses.apply(p, GrenadePoses.Move.THROW, false);
        mode = Mode.IDLE;
        toss = 0;
    }

    private static float step(float v, float target, float ticks) {
        return v < target ? Math.min(target, v + 1 / ticks) : Math.max(target, v - 1 / ticks);
    }

    /** Server correction: a refused pull, a re-pin on switch, a cook-off. */
    public static void onSync(GrenadePayloads.Sync s) {
        switch (s.state()) {
            case IDLE -> {
                if (mode != Mode.IDLE) {
                    mode = Mode.IDLE;
                    LocalPlayer p = Minecraft.getInstance().player;
                    if (p != null) {
                        GrenadePoses.apply(p, GrenadePoses.Move.NONE, false);
                    }
                }
            }
            case PRIMED -> {
                if (mode == Mode.IDLE && toss < 0) {
                    mode = Mode.PRIMED;
                }
            }
            case COOKING -> {
                if (mode == Mode.LIGHTING) {
                    mode = litByAttack ? Mode.HOLD : Mode.COOKING;
                } else if (mode != Mode.HOLD) {
                    mode = Mode.COOKING;
                }
            }
            case LIGHTING -> {
                // predicted locally
            }
        }
    }

    /** Use / attack never reach vanilla with a grenade in hand. */
    public static void onInteract(InputEvent.InteractionKeyMappingTriggered e) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null && (e.isUseItem() || e.isAttack()) && p.getMainHandItem().getItem() instanceof GrenadeItem) {
            e.setCanceled(true);
            e.setSwingHand(false);
        }
    }

    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (mode != Mode.IDLE) {
            e.setCanceled(true);
        }
    }

    static float lerp(float pt, float o, float v) {
        return Mth.lerp(pt, o, v);
    }
}
