package com.wf.mineassault.view;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.client.model.PlayerModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.wflib.core.api.Hook;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Rig probe fed by pack item and player model draws; fallback off. */
public interface DrawProbe {
    Hook<DrawProbe> PROBE = Hook.of("mineassault:draw_probe", new DrawProbe() {
        @Override
        public boolean on() {
            return false;
        }

        @Override
        public void placed(boolean fixed, Matrix4f at, float[] body) {
        }

        @Override
        public void held(Player p, Matrix4f at, float[] body) {
        }

        @Override
        public void grip(Player p, Vec3 grip) {
        }

        @Override
        public void hands(Player p, Matrix4f at) {
        }

        @Override
        public void body(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt, boolean solved) {
        }
    });

    boolean on();

    /** Ground / frame draw; {@code at} = entity pose. */
    void placed(boolean fixed, Matrix4f at, float[] body);

    /** Third-person held draw; {@code at} camera-relative. */
    void held(Player p, Matrix4f at, float[] body);

    /** Solved right hand, world. */
    void grip(Player p, Vec3 grip);

    /** Third-person held draw, every probed player; {@code at} camera-relative gun model frame. */
    void hands(Player p, Matrix4f at);

    /** Player model draw: before ({@code solved} false) and after the third-person arm solve. */
    void body(LivingEntity e, PoseStack pose, PlayerModel<?> model, float pt, boolean solved);
}
