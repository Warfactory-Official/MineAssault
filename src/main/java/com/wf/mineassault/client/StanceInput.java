package com.wf.mineassault.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.norwood.ahf.client.StanceClient;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.stance.RestLogic;
import com.wf.mineassault.stance.StanceRules;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Stance keys -> AHF requests (owner-predicted through {@link StanceRules}); rest tracked per tick; posture movement
 * factors, sprint block, slide.
 */
public final class StanceInput {
    private static final String CATEGORY = "key.categories.mineassault";
    static final KeyMapping LEAN_LEFT = key("lean_left", GLFW.GLFW_KEY_Z);
    static final KeyMapping LEAN_RIGHT = key("lean_right", GLFW.GLFW_KEY_C);
    static final KeyMapping KNEEL = key("kneel", GLFW.GLFW_KEY_X);
    static final KeyMapping PRONE = key("prone", GLFW.GLFW_KEY_Y);
    static final KeyMapping BIPOD = key("bipod", GLFW.GLFW_KEY_N);
    private static final KeyMapping[] ALL = {LEAN_LEFT, LEAN_RIGHT, KNEEL, PRONE, BIPOD};

    private static float leanToggle;
    private static boolean bipodWanted;
    private static int slideLeft;
    private static Vec3 slideDir = Vec3.ZERO;

    private StanceInput() {
    }

    private static KeyMapping key(String name, int key) {
        return new KeyMapping("key.mineassault." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key,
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
        slideLeft = 0;
        slideDir = Vec3.ZERO;
    }

    static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.isPaused()) {
            return;
        }
        StanceState cur = p.getData(AhfStance.TYPE);
        slide(p, cur);
        Posture posture = cur.requested();
        while (KNEEL.consumeClick()) {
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
            posture = posture == Posture.PRONE ? Posture.STAND : Posture.PRONE;
        }
        while (BIPOD.consumeClick()) {
            bipodWanted = !bipodWanted;
        }
        float lean;
        if (ClientConfig.LEAN_MODE.get() == ClientConfig.LeanMode.HOLD) {
            lean = (LEAN_RIGHT.isDown() ? 1 : 0) - (LEAN_LEFT.isDown() ? 1 : 0);
            drain(LEAN_LEFT);
            drain(LEAN_RIGHT);
        } else {
            while (LEAN_LEFT.consumeClick()) {
                leanToggle = leanToggle < 0 ? 0 : -1;
            }
            while (LEAN_RIGHT.consumeClick()) {
                leanToggle = leanToggle > 0 ? 0 : 1;
            }
            lean = leanToggle;
        }
        Rest rest = RestLogic.target(p, bipodWanted, cur.effective().lying() || posture.lying());
        request(cur, posture, lean, rest);
        if (!StanceRules.sprintAllowed(cur.effective()) && p.isSprinting()) {
            p.setSprinting(false);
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

    /** Only on a change; a refusal leaves the targets and the next tick asks again (lean hold, rest). */
    private static boolean request(StanceState cur, Posture posture, float lean, Rest rest) {
        StanceRequest r = StanceRules.request(cur, posture, lean, rest);
        if (r.posture() == cur.requested() && r.lean() == cur.leanTarget() && r.rest() == cur.rest()) {
            return false;
        }
        return StanceClient.request(r);
    }

    private static void drain(KeyMapping k) {
        while (k.consumeClick()) {
            // hold mode reads isDown
        }
    }

    static void onMovementInput(MovementInputUpdateEvent e) {
        if (!(e.getEntity() instanceof LocalPlayer p)) {
            return;
        }
        StanceState s = AhfStance.get(p);
        if (s == null) {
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
