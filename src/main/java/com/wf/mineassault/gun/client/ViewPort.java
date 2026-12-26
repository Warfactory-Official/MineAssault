package com.wf.mineassault.gun.client;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.function.Consumer;

/** Renderer state {@link LocalGun} reads/drives; view registers the implementation once at client setup. */
public interface ViewPort {
    static void bind(ViewPort port) {
        Holder.port = port;
    }

    static ViewPort get() {
        return Holder.port;
    }

    /** Live {@code {x, y, state}} window px; state -1 hidden, 0 none this frame, 1 at x/y. */
    float[] vanish();

    float worldFov();

    /** World point -> window px {@code out[0..1]} through this frame's level camera; false before its pass or behind. */
    boolean project(Vec3 world, float[] out);

    void debugOverlays(Consumer<WidgetDef> out);

    boolean scopeShown();

    float scopeMagnification();

    void cycleScope(int dir);

    void turnLag(float[] out);

    void turnInput(float yawDeg, float pitchDeg, long timeNanos);

    void resetTurnInertia();

    /** Null => model not loaded. */
    @Nullable
    Vector3f shotOrigin(LocalPlayer p, GunDef def, GunState s, float ads, float sprint, float[] off, float[] lead,
                        Vector3f out);

    /** Barrel off the aim (view + offset) at the last {@link #shotOrigin}, deg {@code {right, up}}. */
    float[] shotTurn();

    @Nullable Vec3 drawnMuzzle(LocalPlayer p, GunDef def);

    /** Own predicted shot, for observers: launch {@code dir} (unit) from {@code origin}; sight line {@code aim}. */
    void ownShot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset, Vec3 aim);

    final class Holder {
        private static ViewPort port;

        private Holder() {
        }
    }
}
