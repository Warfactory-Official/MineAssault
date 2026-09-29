package com.wf.mineassault.client.hud;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.ServerConfig;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.view.ViewmodelRenderer;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * Ammo HUD (Insurgency / Reforger): seated feed as a silhouette filled bottom -> top in 10% steps, spare magazines as
 * small silhouettes; no counts. Shown by timed actions and the mag-check key, then fades.
 */
public final class GunHud {
    static final int MAIN_W = 26;
    static final int MAIN_H = 44;
    static final int SPARE_W = 12;
    static final int SPARE_H = 20;
    static final int MAX_SPARES = 8;
    static final int MARGIN = 12;
    private static final int FULL_RGB = 0xF2F2EA;
    private static final int EMPTY_RGB = 0x8C8C86;
    private static final int OUTLINE_RGB = 0x141412;
    /** Outline width, GUI px; readable over grass / sky. */
    private static final float OUTLINE = 1;
    private static final int MAX_VERTS = MagazineDef.MAX_HUD_POINTS;
    private static final float[] PTS = new float[MAX_VERTS * 2];
    private static final float[] RIM = new float[MAX_VERTS * 2];
    private static final float[] YS = new float[MAX_VERTS + 1];
    private static final float[] XS = new float[MAX_VERTS * 3];
    private static final float[] TRAPS = new float[MAX_VERTS * MAX_VERTS * 6];

    /** Crosshair pose pushed in {@link #onLayer}. */
    private static boolean shifted;

    private GunHud() {
    }

    public static void register(RegisterGuiLayersEvent e) {
        e.registerAbove(VanillaGuiLayers.HOTBAR, MineAssault.id("ammo"), GunHud::render);
    }

    /**
     * Crosshair while holding a gun: never while aiming, hip only when the server allows it, at the barrel ray's
     * vanishing point ({@code ViewmodelRenderer.CROSS}; none this frame => centre; shots blocked => none).
     */
    public static void onLayer(RenderGuiLayerEvent.Pre e) {
        shifted = false;
        if (!e.getName().equals(VanillaGuiLayers.CROSSHAIR) || LocalGun.held() == null) {
            return;
        }
        if (LocalGun.ads(e.getPartialTick().getGameTimeDeltaPartialTick(false)) > 0 || !ServerConfig.HIP_CROSSHAIR.get()) {
            e.setCanceled(true);
            return;
        }
        float[] c = ViewmodelRenderer.CROSS;
        if (c[2] < 0) {
            e.setCanceled(true);
            return;
        }
        if (c[2] == 0) {
            return;
        }
        var win = Minecraft.getInstance().getWindow();
        double k = win.getGuiScale();
        GuiGraphics g = e.getGuiGraphics();
        g.pose().pushPose();
        g.pose().translate(c[0] / k - (g.guiWidth() - 15) / 2 - 7.5, c[1] / k - (g.guiHeight() - 15) / 2 - 7.5, 0);
        shifted = true;
    }

    public static void onLayerPost(RenderGuiLayerEvent.Post e) {
        if (shifted && e.getName().equals(VanillaGuiLayers.CROSSHAIR)) {
            e.getGuiGraphics().pose().popPose();
            shifted = false;
        }
    }

    static void render(GuiGraphics g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        GunItem held = LocalGun.held();
        // Stack swapped between ticks (packet, no tick yet): held (tick) != stack (frame) => skip until re-equip.
        if (p == null || held == null || mc.options.hideGui || p.getMainHandItem().getItem() != held) {
            return;
        }
        float alpha = LocalGun.hudAlpha(LocalGun.now(dt.getGameTimeDeltaPartialTick(false)));
        if (alpha <= 0) {
            return;
        }
        GunDef def = held.def();
        GunState s = LocalGun.state(p.getMainHandItem());
        int x = g.guiWidth() - MARGIN - MAIN_W;
        int y = g.guiHeight() - MARGIN - MAIN_H;
        if (def.feed() instanceof GunDef.Feed.Internal in) {
            draw(g, MagShape.INTERNAL, x, y, MAIN_W, MAIN_H, MagShape.quantize(s.internal().total(), in.capacity()),
                    alpha);
            g.flush();
            return;
        }
        if (s.mag().isPresent()) {
            MagRef m = s.mag().get();
            draw(g, MagShape.of(m.def()), x, y, MAIN_W, MAIN_H,
                    MagShape.quantize(m.live(), m.contents().capacity(m.def().capacity())), alpha);
        } else {
            draw(g, MagShape.BOX, x, y, MAIN_W, MAIN_H, 0, alpha * 0.6F);
        }
        int sx = x - 6;
        int spares = 0;
        var items = p.getInventory().items;
        for (int i = 0; i < items.size(); i++) {
            ItemStack st = items.get(i);
            if (spares < MAX_SPARES && st.getItem() instanceof MagazineItem mi && def.magazines().contains(mi.defId())) {
                MagContents c = Guns.contents(st);
                sx -= SPARE_W + 3;
                draw(g, MagShape.of(mi.def()), sx, y + MAIN_H - SPARE_H, SPARE_W, SPARE_H,
                        MagShape.quantize(c.total(), c.capacity(mi.def().perLink())), alpha);
                spares++;
            }
        }
        g.flush();
    }

    /** Dark rim, then fill: below {@code fill} bright, above grey. Raw quads: {@code GuiGraphics.fill} flushes per call. */
    static void draw(GuiGraphics g, float[] shape, int x, int y, int w, int h, float fill, float alpha) {
        VertexConsumer vc = g.bufferSource().getBuffer(RenderType.gui());
        Matrix4f m = g.pose().last().pose();
        int a = Math.round(alpha * 255) << 24;
        int n = MagShape.toScreen(shape, x, y, w, h, PTS);
        MagShape.dilate(PTS, n, OUTLINE, RIM);
        emit(vc, m, RIM, n, Float.NEGATIVE_INFINITY, a | OUTLINE_RGB, 0);
        emit(vc, m, PTS, n, y + (1 - fill) * h, a | FULL_RGB, a | EMPTY_RGB);
    }

    private static void emit(VertexConsumer vc, Matrix4f m, float[] pts, int n, float cut, int below, int above) {
        int q = MagShape.bands(pts, n, cut, YS, XS, TRAPS);
        for (int i = 0; i < q; i++) {
            float y0 = TRAPS[6 * i];
            float y1 = TRAPS[6 * i + 1];
            int color = y0 >= cut ? below : above;
            vc.addVertex(m, TRAPS[6 * i + 2], y0, 0).setColor(color);
            vc.addVertex(m, TRAPS[6 * i + 3], y1, 0).setColor(color);
            vc.addVertex(m, TRAPS[6 * i + 5], y1, 0).setColor(color);
            vc.addVertex(m, TRAPS[6 * i + 4], y0, 0).setColor(color);
        }
    }
}
