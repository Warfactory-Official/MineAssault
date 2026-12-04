package com.wf.mineassault.view;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.client.ViewPort;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.player.LocalPlayer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

final class ViewPortImpl implements ViewPort {
    @Override
    public boolean scopeShown() {
        return PipScope.shown();
    }

    @Override
    public float scopeMagnification() {
        return PipScope.magnification();
    }

    @Override
    public void cycleScope(int dir) {
        PipScope.cycle(dir);
    }

    @Override
    public boolean offAim(float sprintEased, float adsEased) {
        return ViewmodelRenderer.blocked(sprintEased, adsEased);
    }

    @Override
    public void turnLag(float[] out) {
        ViewmodelRenderer.turnLag(out);
    }

    @Override
    public void turnInput(float yawDeg, float pitchDeg, long timeNanos) {
        ViewmodelRenderer.turnInput(yawDeg, pitchDeg, timeNanos);
    }

    @Override
    public void resetTurnInertia() {
        ViewmodelRenderer.resetTurnInertia();
    }

    @Nullable
    @Override
    public Vector3f shotOrigin(LocalPlayer p, GunDef def, GunState s, float ads, float sprint, float[] off,
                               float[] lead, Vector3f out) {
        return ViewmodelRenderer.shotOrigin(p, def, s, ads, sprint, off, lead, out);
    }
}
