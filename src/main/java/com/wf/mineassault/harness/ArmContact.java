package com.wf.mineassault.harness;

import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Arms on the gun, client half (harness): every third-person held-gun draw, per player and arm, drawn wrist vs the
 * same arm's hand goal carried by the DRAWN gun frame (m). Wrist at the goal = fist on / in the gun. Authored arm kept
 * beside a grip (no solve) counted apart. {@link #begin()} then {@link #result()}.
 */
public final class ArmContact {
    private static boolean on;
    private static final Map<String, Stats> STATS = new LinkedHashMap<>();
    private static final Vector3f GOAL = new Vector3f(), WRIST = new Vector3f();

    private ArmContact() {
    }

    public static String begin() {
        STATS.clear();
        on = true;
        return "on";
    }

    static void drawn(Player p, Matrix4f at) {
        if (!on || !(p.getMainHandItem().getItem() instanceof GunItem gun)) return;
        Stats s = STATS.computeIfAbsent(p.getGameProfile().getName(), k -> new Stats());
        s.gun = gun.def().id().toString();
        if (ThirdPersonAnim.leftShoulder()) s.mirrored++;
        s.frames++;
        for (int arm = 0; arm < 2; arm++) {
            int state = ThirdPersonArmAdapter.contact(p, arm, GOAL, WRIST);
            if (state == 0) continue;
            float d = at.transformPosition(GOAL).distance(WRIST);
            if (state == 2) {
                s.authored[arm]++;
                s.authoredMax[arm] = Math.max(s.authoredMax[arm], d);
                continue;
            }
            s.n[arm]++;
            s.sum[arm] += d;
            s.max[arm] = Math.max(s.max[arm], d);
        }
    }

    /**
     * JSON {player: {gun, frames, mirrored, right|left: {n, max, mean, authored, authoredMax}}}, m; stops sampling.
     */
    public static String result() {
        on = false;
        StringBuilder b = new StringBuilder("{");
        STATS.forEach((name, s) -> {
            if (b.length() > 1) b.append(',');
            b.append(String.format(Locale.ROOT, "\"%s\":{\"gun\":\"%s\",\"frames\":%d,\"mirrored\":%d", name, s.gun,
                    s.frames, s.mirrored));
            for (int arm = 0; arm < 2; arm++) {
                b.append(String.format(Locale.ROOT,
                        ",\"%s\":{\"n\":%d,\"max\":%.4f,\"mean\":%.4f,\"authored\":%d,\"authoredMax\":%.4f}",
                        arm == 0 ? "right" : "left", s.n[arm], s.max[arm], s.n[arm] == 0 ? 0 : s.sum[arm] / s.n[arm],
                        s.authored[arm], s.authoredMax[arm]));
            }
            b.append('}');
        });
        return b.append('}').toString();
    }

    private static final class Stats {
        String gun = "";
        int frames, mirrored;
        final int[] n = new int[2], authored = new int[2];
        final double[] sum = new double[2], max = new double[2], authoredMax = new double[2];
    }
}
