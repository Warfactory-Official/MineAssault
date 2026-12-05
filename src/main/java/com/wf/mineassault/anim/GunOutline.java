package com.wf.mineassault.anim;

import com.wf.ahf.hook.AhfHooks;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.HeldPose;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Held gun outline for AHF's floor contact ({@link AhfHooks#addHeldOutline}): semantic nodes, reference pose, both
 * sides. TODO magazine body below {@code MAG_SOCKET} not counted (no server mesh bounds).
 */
final class GunOutline {
    private static final RigRole[] ROLES = {RigRole.MUZZLE, RigRole.BUTT, RigRole.STOCK, RigRole.BREECH,
            RigRole.MAG_SOCKET, RigRole.BIPOD, RigRole.GRIP_LEFT, RigRole.GRIP_RIGHT, RigRole.SIGHT_FRONT};
    private static final float[] NONE = new float[0];
    private static final Map<ResourceLocation, float[]> POINTS = new ConcurrentHashMap<>();
    @Nullable
    private static volatile Content content;

    private GunOutline() {
    }

    static void register() {
        AhfHooks.addHeldOutline(GunOutline::points);
    }

    private static int points(LivingEntity e, AhfHooks.HandFrame frame, float[] out) {
        ItemStack stack = e.getMainHandItem();
        HumanoidArm arm = e.getMainArm();
        if (!(stack.getItem() instanceof GunItem)) {
            stack = e.getOffhandItem();
            arm = arm.getOpposite();
            if (!(stack.getItem() instanceof GunItem)) {
                return 0;
            }
        }
        GunDef def = ((GunItem) stack.getItem()).def();
        float[] p = of(def);
        if (p.length == 0) {
            return 0;
        }
        Matrix4f m = ServerGunMotion.seat(e, frame, e.level().getGameTime());
        if (m == null) {
            m = HeldPose.thirdPerson(def.display().thirdPerson(), arm == HumanoidArm.LEFT,
                    frame.heldItem(arm, new Matrix4f()));
        }
        Vector3f v = new Vector3f();
        for (int i = 0; i < p.length; i += 3) {
            m.transformPosition(p[i], p[i + 1], p[i + 2], v);
            out[i] = v.x;
            out[i + 1] = v.y;
            out[i + 2] = v.z;
        }
        return p.length / 3;
    }

    /** {@code def}'s outline nodes, model space; empty => no semantic rig. */
    private static float[] of(GunDef def) {
        Content c = MineAssault.content();
        if (c != content) {
            POINTS.clear();
            content = c;
        }
        return POINTS.computeIfAbsent(def.id(), id -> {
            SemanticRig rig = c.semanticRigs().get(id);
            if (rig == null) {
                return NONE;
            }
            float[] p = new float[ROLES.length * 3];
            int n = 0;
            Vector3f t = new Vector3f();
            for (RigRole role : ROLES) {
                if (rig.has(role)) {
                    rig.get(role).referenceTransform().getTranslation(t);
                    p[n++] = t.x;
                    p[n++] = t.y;
                    p[n++] = t.z;
                }
            }
            return Arrays.copyOf(p, n);
        });
    }
}
