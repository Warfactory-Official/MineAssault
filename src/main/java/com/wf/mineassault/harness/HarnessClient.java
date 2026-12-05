package com.wf.mineassault.harness;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.view.DrawProbe;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

/** Client wiring of {@code harness}. */
final class HarnessClient {
    private HarnessClient() {
    }

    static void register() {
        DrawProbe.PROBE.set(MineAssault.MOD_ID, new DrawProbe() {
            @Override
            public boolean on() {
                return RigCheck.on();
            }

            @Override
            public void placed(boolean fixed, Matrix4f at, float[] body) {
                RigCheck.placed(fixed, at, body);
            }

            @Override
            public void held(Player p, Matrix4f at, float[] body) {
                RigCheck.held(p, at, body);
            }

            @Override
            public void grip(Player p, Vec3 grip) {
                RigCheck.grip(p, grip);
            }

            @Override
            public void hands(Player p, Matrix4f at) {
                ArmContact.drawn(p, at);
                SkeletonDump.gun(p, at);
            }

            @Override
            public void body(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt, boolean solved) {
                if (!solved && PoseTrace.on()) {
                    PoseTrace.drawn(e, pose, model, pt);
                } else if (solved) {
                    if (RigCheck.on()) {
                        RigCheck.drawn(e, pose, model, pt);
                    }
                    SkeletonDump.drawn(e, pose, model, pt);
                }
            }
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, RigCheck::onRenderLevel);
        HarnessMcp.start();
        NeoForge.EVENT_BUS.addListener(PoseTrace::onCommands);
        if (PoseAutoRun.enabled()) {
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, PoseAutoRun::onTick);
        }
    }
}
