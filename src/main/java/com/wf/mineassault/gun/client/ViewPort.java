package com.wf.mineassault.gun.client;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.player.LocalPlayer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/** Renderer state {@link LocalGun} reads/drives; view registers the implementation once at client setup. */
public interface ViewPort {
    boolean scopeShown();

    float scopeMagnification();

    void cycleScope(int dir);

    boolean offAim(float sprintEased, float adsEased);

    void turnLag(float[] out);

    void turnInput(float yawDeg, float pitchDeg, long timeNanos);

    void resetTurnInertia();

    /** Null => model not loaded. */
    @Nullable
    Vector3f shotOrigin(LocalPlayer p, GunDef def, GunState s, float ads, float sprint, float[] off, float[] lead,
                        Vector3f out);
}
