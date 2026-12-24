package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.fx.client.LaserRender;
import com.wf.mineassault.fx.client.WeaponLights;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import com.wf.mineassault.view.debug.ViewObserver;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** Fitted attachments, seated magazine model, lasers and weapon lights of a pack gun at a placed pose. Render thread. */
final class PackItemMounts {
    private final GunDef gun;
    private final SemanticRig semanticGun;
    private final Matrix4f[] idlePalette;
    /** MAG_SOCKET slot; -1 => none. */
    private final int magSlot;
    private final Matrix4f magPose = new Matrix4f();
    private final Matrix4f magMountInverse = new Matrix4f();
    private final Matrix4f scratch = new Matrix4f();

    PackItemMounts(GunDef gun, SemanticRig semanticGun, Matrix4f[] idlePalette, int magSlot) {
        this.gun = gun;
        this.semanticGun = semanticGun;
        this.idlePalette = idlePalette;
        this.magSlot = magSlot;
    }

    static DirectPass pass(ItemDisplayContext ctx) {
        return switch (ctx) {
            case GUI -> DirectPass.GUI;
            case FIRST_PERSON_LEFT_HAND, FIRST_PERSON_RIGHT_HAND -> DirectPass.HAND;
            default -> DirectPass.LEVEL;
        };
    }

    /** Idle gun's attachments + magazine at {@code placed}. */
    void draw(ItemStack stack, ItemDisplayContext ctx, int light, int overlay, Matrix4f placed) {
        DirectPass pass = pass(ctx);
        MountRender.draw(gun, Guns.state(stack), idlePalette, placed, light, overlay,
                pass, null);
        if (ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            lasers(stack, idlePalette, placed);
        }
        MagRig r = seatMag(stack, placed);
        if (r != null) {
            DirectRenderer.submitPalette(r.model, r.palette, r.morphs, magPose, light, overlay, 0xFFFFFFFF, pass,
                    VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        }
    }

    /** {@code box} (min xyz, max xyz) widened to the attachments' and seated magazine's boxes through {@code at}. */
    void grow(ItemStack stack, Matrix4f at, float[] box) {
        MountRender.visit(gun, Guns.state(stack), idlePalette, (a, path, model, rest, frame) ->
                PackItemBody.grow(model.bounds(), rest, new Matrix4f(at).mul(frame), box));
        MagRig r = seatMag(stack, at);
        if (r != null) {
            PackItemBody.grow(r.model.bounds(), r.palette, magPose, box);
        }
    }

    /** Debug node overlay: gun ({@code table}), fitted attachments and seated magazine at {@code placed}. */
    void nodes(ItemStack stack, NodeTable table, Matrix4f placed, ViewObserver view) {
        view.nodes("gun", table, semanticGun, idlePalette, placed);
        MountRender.visit(gun, Guns.state(stack), idlePalette, (a, path, model, rest, frame) ->
                view.nodes(a.id().toString(), model.layout().nodeTable(), a.semanticRig(), rest,
                        new Matrix4f(placed).mul(frame)));
        MagRig r = seatMag(stack, placed);
        if (r != null) {
            view.nodes("mag", r.model.layout().nodeTable(), r.semantic, r.palette, magPose);
        }
    }

    /** Seated modelled magazine posed, {@link #magPose} set; null => none. */
    @Nullable
    private MagRig seatMag(ItemStack stack, Matrix4f placed) {
        MagRef m = Guns.state(stack).mag().orElse(null);
        MagRig r = m != null && modelled(m) ? GunModels.magRig(m.def()) : null;
        if (r != null) {
            r.pose(m.contents().total());
            SemanticMount.seat(idlePalette[magSlot], r.mountFrame(), gun.metresPerUnit(),
                    m.def().metresPerUnit(), scratch, magMountInverse);
            magPose.set(placed).mul(scratch);
        }
        return r;
    }

    /** Gun + fitted lasers and weapon lights from {@code palette} at {@code placed}, owner = the entity being drawn. */
    void lasers(ItemStack stack, Matrix4f[] palette, Matrix4f placed) {
        Entity owner = ThirdPersonAnim.drawing();
        GunState s = Guns.state(stack);
        if (WeaponLight.laserShows(gun.parts().laser() != null, gun.parts().flashlight() != null, s)) {
            LaserRender.emit(semanticGun, palette, placed, gun.parts().laser(), false, owner);
        }
        boolean shining = owner != null && WeaponLight.shining(gun, s);
        if (shining && gun.parts().flashlight() != null) {
            WeaponLights.world(owner.getId(), semanticGun, palette, placed, gun.parts().flashlight());
        }
        MountRender.visit(gun, s, palette,
                (a, path, model, rest, frame) -> {
                    if (WeaponLight.laserShows(a.laser() != null, a.flashlight() != null, s)) {
                        LaserRender.emit(a.semanticRig(), rest, scratch.set(placed).mul(frame), a.laser(), false,
                                owner);
                    }
                    if (shining && a.flashlight() != null) {
                        WeaponLights.world(owner.getId(), a.semanticRig(), rest, scratch.set(placed).mul(frame),
                                a.flashlight());
                    }
                });
    }

    /** Seated magazine drawn from its own model at MAG_SOCKET. */
    private boolean modelled(MagRef m) {
        return m.def().display().model() != null && SemanticMount.canSeat(semanticGun,
                MineAssault.content().semanticRigs().get(m.def().id()));
    }
}
