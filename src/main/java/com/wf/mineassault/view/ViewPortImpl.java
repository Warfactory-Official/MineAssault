package com.wf.mineassault.view;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.gun.client.ViewPort;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.function.Consumer;

final class ViewPortImpl implements ViewPort {
    @Override
    public float[] vanish() {
        return ViewmodelRenderer.CROSS;
    }

    @Override
    public float worldFov() {
        return ViewmodelRenderer.worldFovNow();
    }

    @Override
    public boolean project(Vec3 world, float[] out) {
        return ViewmodelRenderer.project(world, out);
    }

    @Override
    public void debugOverlays(Consumer<WidgetDef> out) {
        ViewObservers.get().overlays(out);
    }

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

    @Override
    public @Nullable Vec3 drawnMuzzle(LocalPlayer p, GunDef def) {
        return MuzzleFx.localMuzzle(p, def);
    }

    @Override
    public void ownShot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset, Vec3 aim) {
        ViewObservers.get().ownShot(p, seq, origin, dir, speed, preset, aim);
    }
}
