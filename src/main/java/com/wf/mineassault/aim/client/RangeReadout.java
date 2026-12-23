package com.wf.mineassault.aim.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.wf.mineassault.aim.debug.AimProbe;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.List;
import java.util.Locale;

/**
 * Sight rangefinder ({@code sight.rangefinder}), key {@code rangefind}: ray from the camera along the aim (sway +
 * lead) to the first block / pickable entity within {@code maxRange}. Reading shown {@link #SHOW_NANOS}; active =>
 * mount zero := reading (whole m), shown while it holds. Render thread.
 */
public final class RangeReadout {
    static final long SHOW_NANOS = 5_000_000_000L;
    /** No return within {@code maxRange}. */
    public static final String NO_RETURN = "----";

    private static final MultiBufferSource.BufferSource BUFFER = MultiBufferSource.immediate(new ByteBufferBuilder(1536));
    private static final float[] OFF = new float[2];

    /** m; 0 = no return. */
    private static float reading;
    private static long readAt;
    @Nullable
    private static List<Slot> readPath;
    /** This frame's {@link AttachmentDef.Screen}, view space; text null => none. */
    private static final Matrix4f SCREEN = new Matrix4f();
    @Nullable
    private static String screenText;
    private static float screenHeight;
    private static int screenColor;

    private RangeReadout() {
    }

    public static void measure(GunDef def, GunState s) {
        List<Sights.Sight> l = SightControl.list(def, s);
        Sights.Sight sight = l.get(Sights.index(l, s));
        Mount m = sight.path() == null ? null : Tree.mount(s.attachments(), sight.path());
        AttachmentDef.Rangefinder rf = m == null ? null : m.def().rangefinder();
        if (rf == null) {
            return;
        }
        reading = AimProbe.PROBE.range = cast(rf.maxRange());
        readAt = System.nanoTime();
        readPath = sight.path();
        if (rf.active() && Math.round(reading) >= 1) {
            SightControl.range(sight.path(), Math.round(reading));
        }
    }

    /** Distance from the camera to the first hit along the aim, m; 0 => none within {@code max}. */
    private static float cast(float max) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        LocalGun.offset(mc, 0, OFF);
        Vec3 from = mc.gameRenderer.getMainCamera().getPosition();
        Vec3 dir = Vec3.directionFromRotation(p.getXRot() + OFF[1], p.getYRot() + OFF[0]).normalize();
        Vec3 to = from.add(dir.scale(max));
        HitResult block = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                p));
        if (block.getType() != HitResult.Type.MISS) {
            to = block.getLocation();
        }
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(p.level(), p, from, to,
                new AABB(from, to).inflate(1),
                e -> !e.isSpectator() && e.isPickable() && e.getRootVehicle() != p.getRootVehicle());
        if (entity != null) {
            return (float) from.distanceTo(entity.getLocation());
        }
        return block.getType() == HitResult.Type.MISS ? 0 : (float) from.distanceTo(to);
    }

    /** Hand pass: {@code a}'s screen, mounted at {@code path}; {@code pose}: its model -> view. Keeps the last reading. */
    public static void screen(AttachmentDef a, List<Slot> path, Matrix4fc pose) {
        AttachmentDef.Screen screen = a.rangefinder() == null ? null : a.rangefinder().screen();
        if (screen == null || !path.equals(readPath)) {
            return;
        }
        screenText = reading > 0 ? metres(reading) : NO_RETURN;
        screenHeight = screen.height();
        screenColor = 0xFF000000 | screen.color();
        SCREEN.set(pose).translate(screen.at());
    }

    public static boolean hasScreen() {
        return screenText != null;
    }

    /** After the hand models: hand projection, identity model view. */
    public static void drawScreen() {
        String text = screenText;
        screenText = null;
        draw(text, SCREEN, 0, 0, screenHeight, screenColor, false);
    }

    /** Readout for the active {@code sight} of {@code s}; null => none. */
    @Nullable
    public static String label(GunState s, Sights.Sight sight) {
        Mount m = sight.path() == null ? null : Tree.mount(s.attachments(), sight.path());
        AttachmentDef.Rangefinder rf = m == null ? null : m.def().rangefinder();
        if (rf == null || rf.screen() != null) {
            return null;
        }
        if (sight.path().equals(readPath) && System.nanoTime() - readAt < SHOW_NANOS) {
            return reading > 0 ? metres(reading) : NO_RETURN;
        }
        return rf.active() && sight.ranged() > 0 ? metres(sight.ranged()) : null;
    }

    private static String metres(float m) {
        return String.format(Locale.ROOT, "%d m", Math.round(m));
    }

    /**
     * {@code text} centred on {@code (x, y)} of the plane {@code pose} maps (x right, y up), glyph line height
     * {@code h} plane units; {@code seeThrough} => no depth test.
     */
    public static void draw(String text, Matrix4f pose, float x, float y, float h, int argb, boolean seeThrough) {
        Font font = Minecraft.getInstance().font;
        float k = h / font.lineHeight;
        Matrix4f m = new Matrix4f(pose).translate(x, y, 0).scale(k, -k, 1);
        font.drawInBatch(text, -font.width(text) / 2F, -font.lineHeight / 2F, argb, false, m, BUFFER,
                seeThrough ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        BUFFER.endBatch();
    }
}
