package com.wf.mineassault.view;

import com.wf.mineassault.gun.GunItem;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** First person, no gun in hand: both arms on a gunner's barrel ({@link HelpingHands}); held items hidden meanwhile. */
final class HelpingHandsViewmodel {
    /** Vanilla hand projection, degrees. */
    private static final double HAND_FOV = 70;
    /** Fists either side of the grab point, m. */
    private static final float SPREAD = 0.05F;
    /** Elbows down: out at a near goal => forearms across the screen. */
    private static final Vector3f RIGHT_POLE = new Vector3f(0.15F, -1, 0.2F), LEFT_POLE = new Vector3f(-0.15F, -1, 0.2F);

    private static final Matrix4f VIEW = new Matrix4f(), UPPER = new Matrix4f(), LOWER = new Matrix4f();
    private static final Vector3f GOAL = new Vector3f(), WRIST = new Vector3f(), SHOULDER = new Vector3f(),
            AT = new Vector3f(), ELBOW = new Vector3f();

    private HelpingHandsViewmodel() {
    }

    static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || e.isCanceled() || mc.getCameraEntity() != p || p.getMainHandItem().getItem() instanceof GunItem) {
            return;
        }
        float w = HelpingHands.weight(p, e.getPartialTick());
        PlayerArms arms = PlayerArms.get();
        if (w <= 0 || arms == null || !ViewmodelRenderer.helpGoal(p, e.getPartialTick(), GOAL)) {
            return;
        }
        e.setCanceled(true);
        if (e.getHand() == InteractionHand.OFF_HAND) {
            return;
        }
        float k = (float) (Math.tan(Math.toRadians(HAND_FOV / 2)) / Math.tan(Math.toRadians(mc.options.fov().get() / 2.0)));
        GOAL.mul(k, k, 1);
        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, e.getPartialTick(), VIEW);
        for (int side = 0; side < 2; side++) {
            ArmViewPose.shoulder(side == 1, SHOULDER);
            WRIST.set(side == 0 ? ZoneHandsViewmodel.PARK_RIGHT : ZoneHandsViewmodel.PARK_LEFT)
                    .lerp(ViewmodelRenderer.withinReach(AT.set(GOAL).add(side == 0 ? SPREAD : -SPREAD, 0, 0), SHOULDER, arms.lengths), w);
            float twist = ArmViewPose.solve(WRIST, null, SHOULDER, side == 0 ? RIGHT_POLE : LEFT_POLE,
                    arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(null, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, e.getPackedLight(), 0xFFFFFFFF, p);
    }
}
