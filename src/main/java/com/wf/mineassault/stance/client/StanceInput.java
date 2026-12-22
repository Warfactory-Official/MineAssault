package com.wf.mineassault.stance.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.wf.ahf.client.StanceClient;
import com.wf.ahf.stance.*;
import com.wf.mineassault.gun.client.RestKey;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.stance.BipodAnchor;
import com.wf.mineassault.stance.RestLogic;
import com.wf.mineassault.stance.StanceLadder;
import com.wf.mineassault.stance.StanceRules;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import com.wf.wflib.core.api.client.KeyContext;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;

/**
 * Stance keys -> AHF requests (owner-predicted through {@link StanceRules}); rest tracked per tick; posture movement
 * factors, sprint block, slide. Deploy key: bipod if fitted, else brace on the block ahead ({@link RestLogic#brace});
 * stays until the key again or support lost. Seated: body only swings ({@link #swing}); brace A / D slides along the
 * support; lying bipod: movement stows it.
 */
public final class StanceInput {
    private static final String CATEGORY = "key.categories.mineassault";
    static final KeyMapping LEAN_LEFT = key("lean_left", GLFW.GLFW_KEY_Q);
    static final KeyMapping LEAN_RIGHT = key("lean_right", GLFW.GLFW_KEY_E);
    static final KeyMapping KNEEL = key("kneel", GLFW.GLFW_KEY_X);
    static final KeyMapping PRONE = key("prone", GLFW.GLFW_KEY_Y);
    static final KeyMapping BIPOD = new KeyMapping("key.mineassault.bipod", KeyContext.ARMED,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_APOSTROPHE, CATEGORY);
    /** Held: movement keys step the stance (Arma): W / S level, A / D side. Default = vanilla sprint's key. */
    static final KeyMapping ADJUST = key("stance_adjust", GLFW.GLFW_KEY_LEFT_CONTROL);
    private static final KeyMapping[] ALL = {LEAN_LEFT, LEAN_RIGHT, KNEEL, PRONE, BIPOD, ADJUST};
    /** Prone: second lean press within this many ticks => roll that way. */
    static final int ROLL_TAP_TICKS = 7;

    private static float leanToggle;
    private static boolean bipodWanted;
    private static BipodAnchor.@Nullable Anchor brace;
    /** Per tick: deploy key action for the key hint. */
    static RestKey.Action restKey = RestKey.Action.NONE;
    /** Movement keys down last tick (W, S, A, D) while adjusting. */
    private static final boolean[] MOVE_DOWN = new boolean[4];
    /** Last lean press tick per side {left, right}, prone. */
    private static final long[] LEAN_TAP = {Long.MIN_VALUE / 2, Long.MIN_VALUE / 2};
    /** Queued adjust W / S rung ({@link StanceLadder}), -1 none; ticks since the rung last changed. */
    private static int ladderTarget = -1;
    private static int ladderRung = -1;
    private static int ladderAge;
    private static int slideLeft;
    private static Vec3 slideDir = Vec3.ZERO;

    private StanceInput() {
    }

    private static KeyMapping key(String name, int key) {
        return new KeyMapping("key.mineassault." + name, KeyContext.HANDS, InputConstants.Type.KEYSYM, key,
                CATEGORY);
    }

    static void register(RegisterKeyMappingsEvent e) {
        for (KeyMapping k : ALL) {
            e.register(k);
        }
    }

    static void reset() {
        leanToggle = 0;
        bipodWanted = false;
        brace = null;
        restKey = RestKey.Action.NONE;
        slideLeft = 0;
        slideDir = Vec3.ZERO;
        ladderTarget = -1;
    }

    static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.isPaused()) {
            return;
        }
        StanceState cur = p.getData(AhfStance.TYPE);
        slide(p, cur);
        float floor = lookFloor(cur);
        if (p.getXRot() < floor) {
            p.setXRot(Math.min(floor, p.getXRot() + StanceRules.PRONE_LOOK_EASE));
        }
        Posture posture = cur.requested();
        while (KNEEL.consumeClick()) {
            ladderTarget = -1;
            if (posture == Posture.KNEEL) {
                posture = Posture.STAND;
            } else {
                boolean slide = p.isSprinting() && p.onGround();
                if (request(cur, Posture.KNEEL, cur.leanTarget(), cur.rest()) && slide) {
                    slideDir = Vec3.directionFromRotation(0, p.getYRot());
                    slideLeft = StanceRules.SLIDE_TICKS;
                    slide(p, cur);
                }
                posture = cur.requested();
            }
        }
        while (PRONE.consumeClick()) {
            ladderTarget = -1;
            posture = posture == Posture.PRONE ? Posture.STAND : Posture.PRONE;
        }
        boolean toggle = false;
        while (BIPOD.consumeClick()) {
            toggle = !toggle;
        }
        boolean deploying = toggle && !bipodWanted && brace == null;
        if (toggle && !deploying) {
            bipodWanted = false;
            brace = null;
        }
        boolean prone = posture == Posture.PRONE && cur.effective() == Posture.PRONE;
        long now = p.level().getGameTime();
        float lean;
        if (ClientConfig.LEAN_MODE.get() == ClientConfig.LeanMode.HOLD) {
            lean = (LEAN_RIGHT.isDown() ? 1 : 0) - (LEAN_LEFT.isDown() ? 1 : 0);
            taps(LEAN_LEFT, 0, prone, now);
            taps(LEAN_RIGHT, 1, prone, now);
        } else {
            while (LEAN_LEFT.consumeClick()) {
                if (!tap(0, prone, now)) {
                    leanToggle = leanToggle < 0 ? 0 : -1;
                }
            }
            while (LEAN_RIGHT.consumeClick()) {
                if (!tap(1, prone, now)) {
                    leanToggle = leanToggle > 0 ? 0 : 1;
                }
            }
            lean = leanToggle;
        }
        int level = posture == cur.requested() ? cur.level() : 0;
        int side = posture == cur.requested() ? cur.side() : 0;
        if (adjusting(mc)) {
            Options o = mc.options;
            KeyMapping[] keys = {o.keyUp, o.keyDown, o.keyLeft, o.keyRight};
            for (int i = 0; i < keys.length; i++) {
                boolean down = keys[i].isDown();
                if (down && !MOVE_DOWN[i]) {
                    switch (i) {
                        case 0, 1 -> {
                            int from = ladderTarget >= 0 ? ladderTarget : StanceLadder.rung(posture, level);
                            if (from >= 0) {
                                ladderTarget = StanceLadder.target(from, i == 0 ? -1 : 1);
                            }
                        }
                        case 2 -> side = Math.max(side - 1, -1);
                        default -> side = Math.min(side + 1, 1);
                    }
                }
                MOVE_DOWN[i] = down;
            }
        } else {
            Arrays.fill(MOVE_DOWN, false);
        }
        if (p.isSprinting()) {
            level = side = 0;
            ladderTarget = -1;
        }
        int rung = StanceLadder.rung(posture, level);
        if (ladderTarget >= 0) {
            if (rung != ladderRung) {
                ladderRung = rung;
                ladderAge = 0;
            }
            if (rung < 0 || rung == ladderTarget || ++ladderAge > StanceLadder.GIVE_UP_TICKS) {
                ladderTarget = -1;
            } else {
                int next = StanceLadder.next(rung, ladderTarget);
                if (StanceLadder.posture(next) != posture) {
                    side = 0;
                }
                posture = StanceLadder.posture(next);
                level = StanceLadder.level(next);
            }
        }
        if (deploying) {
            level = RestLogic.seatLevel(p, posture, level);
            if (RestLogic.hasBipod(p)) {
                bipodWanted = true;
            } else {
                brace = RestLogic.brace(p, posture, level);
            }
        }
        boolean moved = posture != cur.requested() || level != cur.level();
        if (brace != null && !RestLogic.braceHolds(p, brace, posture, level)) {
            brace = moved ? RestLogic.brace(p, posture, level) : null;
        }
        Rest rest = brace != null ? Rest.RESTED : RestLogic.target(p, bipodWanted, posture, level);
        // Upright: no seat (not on a posture change: re-seats next tick) => disarmed, never seats on its own later.
        if (bipodWanted && rest != Rest.BIPOD && !posture.lying() && !moved) {
            bipodWanted = false;
        }
        request(cur, StanceRules.request(cur, posture, lean, rest).withLevel(level).withSide(side));
        BipodAnchor.Anchor a = anchor(p);
        if (a != null) {
            swing(p, a, p.getYRot(), p.getXRot());
        }
        restKey = restKey(p, posture, level);
        if (!StanceRules.sprintAllowed(cur.effective()) && p.isSprinting()) {
            p.setSprinting(false);
        }
    }

    /** {@link #onTick}'s deploy path, probed. */
    private static RestKey.Action restKey(LocalPlayer p, Posture posture, int level) {
        if (brace != null) {
            return RestKey.Action.UNBRACE;
        }
        if (bipodWanted) {
            return RestKey.Action.STOW_BIPOD;
        }
        int l = RestLogic.seatLevel(p, posture, level);
        if (RestLogic.hasBipod(p)) {
            return BipodAnchor.seat(p, posture, l) != null ? RestKey.Action.BIPOD : RestKey.Action.NONE;
        }
        return RestLogic.brace(p, posture, l) != null ? RestKey.Action.BRACE : RestKey.Action.NONE;
    }

    /** Seated bipod, else the brace. */
    static BipodAnchor.@Nullable Anchor anchor(LocalPlayer p) {
        BipodAnchor.Anchor a = BipodAnchor.get(p);
        return a != null ? a : brace;
    }

    /** Lying: {@link StanceRules#PRONE_LOOK_UP}; mouse clamp {@code LookFloor}, {@link #onTick} eases in. */
    static float lookFloor(StanceState s) {
        return s.effective().lying() || s.crawl() ? -StanceRules.PRONE_LOOK_UP : -90;
    }

    /**
     * Seated: body to its arc point for {@code yaw} (clamped, stopped at contact), pitch clamped; rotation and position
     * moved with their previous values (no tick lerp: pivot fixed every frame).
     */
    public static void swing(LocalPlayer p, BipodAnchor.Anchor a, float yaw, float pitch) {
        BipodAnchor.Turn t = BipodAnchor.turn(p, a, p.getYRot(), yaw);
        float dy = t.yaw() - p.getYRot();
        float dp = BipodAnchor.clampPitch(a, pitch) - p.getXRot();
        p.setYRot(p.getYRot() + dy);
        p.yRotO += dy;
        p.setXRot(p.getXRot() + dp);
        p.xRotO += dp;
        Vec3 d = t.pos().subtract(p.position());
        if (d.lengthSqr() > 0) {
            p.setPos(t.pos());
            p.xo += d.x;
            p.yo += d.y;
            p.zo += d.z;
            p.xOld += d.x;
            p.yOld += d.y;
            p.zOld += d.z;
        }
    }

    /** Velocity for the next tick: slide speed falling linearly to 0; stops on a wall, off the ground, out of KNEEL. */
    private static void slide(LocalPlayer p, StanceState cur) {
        if (slideLeft <= 0) {
            return;
        }
        if (p.horizontalCollision || !p.onGround() || cur.requested() != Posture.KNEEL) {
            slideLeft = 0;
            return;
        }
        double v = StanceRules.SLIDE_BOOST * slideLeft / StanceRules.SLIDE_TICKS;
        p.setDeltaMovement(slideDir.x * v, p.getDeltaMovement().y, slideDir.z * v);
        slideLeft--;
    }

    private static boolean request(StanceState cur, Posture posture, float lean, Rest rest) {
        return request(cur, StanceRules.request(cur, posture, lean, rest));
    }

    /** Only on a change; a refusal leaves the targets and the next tick asks again (lean hold, rest). */
    private static boolean request(StanceState cur, StanceRequest r) {
        return !r.equals(StanceRequest.of(cur)) && StanceClient.request(r);
    }

    /** Stance-adjust key held: mapping state, else GLFW (a modifier-key bind never reports {@code isDown}). */
    static boolean adjusting(Minecraft mc) {
        // glfwGetKey only takes keyboard codes; a mouse bind would raise a GLFW error every frame
        return !ADJUST.isUnbound() && KeyContext.HANDS.isActive() && (ADJUST.isDown()
                || ADJUST.getKey().getType() == InputConstants.Type.KEYSYM && InputConstants.isKeyDown(mc.getWindow().getWindow(), ADJUST.getKey().getValue()));
    }

    /** Hold mode: presses only count as prone roll taps. */
    private static void taps(KeyMapping k, int i, boolean prone, long now) {
        while (k.consumeClick()) {
            tap(i, prone, now);
        }
    }

    /** Lean press {@code i} (0 left, 1 right): prone => roll on the second tap; true => used by prone. */
    private static boolean tap(int i, boolean prone, long now) {
        if (!prone) {
            return false;
        }
        if (now - LEAN_TAP[i] <= ROLL_TAP_TICKS) {
            LEAN_TAP[i] = Long.MIN_VALUE / 2;
            StanceClient.roll(i == 0 ? -1 : 1);
        } else {
            LEAN_TAP[i] = now;
        }
        return true;
    }

    static void onMovementInput(MovementInputUpdateEvent e) {
        if (!(e.getEntity() instanceof LocalPlayer p)) {
            return;
        }
        StanceState s = AhfStance.get(p);
        if (s == null) {
            return;
        }
        if (adjusting(Minecraft.getInstance())) {
            var in = e.getInput();
            in.forwardImpulse = in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            return;
        }
        BipodAnchor.Anchor a = anchor(p);
        if (a != null) {
            var in = e.getInput();
            if (s.effective().lying() || s.crawl()) {
                if (in.forwardImpulse != 0 || in.leftImpulse != 0 || in.jumping) {
                    bipodWanted = false;
                }
            } else if (a == brace && in.leftImpulse != 0) {
                BipodAnchor.Slide sl = BipodAnchor.slide(p, a, p.getYRot(),
                        Math.signum(in.leftImpulse) * BipodAnchor.BRACE_SLIDE);
                if (sl != null) {
                    brace = sl.anchor();
                    p.setPos(sl.pos());
                }
            }
            in.forwardImpulse = in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = in.jumping = false;
            p.setDeltaMovement(0, p.getDeltaMovement().y, 0);
            return;
        }
        float f = StanceRules.inputFactor(s.effective(), p.isMovingSlowly(),
                (float) p.getAttributeValue(Attributes.SNEAKING_SPEED), slideLeft > 0);
        if (f != 1) {
            e.getInput().forwardImpulse *= f;
            e.getInput().leftImpulse *= f;
        }
    }
}
