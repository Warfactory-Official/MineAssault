package com.wf.mineassault.client.hud;

import com.wf.wflib.magazine.MagFill;
import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.magazine.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ui.Binder;
import com.wf.wflib.ui.UiEval;
import com.wf.wflib.ui.Widget;
import com.wf.wflib.ui.WidgetDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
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

    private GunHud() {
    }

    /** Gun held => vanilla crosshair off; {@link Crosshair.Hip} draws the gun's own. */
    public static void onLayer(RenderGuiLayerEvent.Pre e) {
        if (e.getName().equals(VanillaGuiLayers.CROSSHAIR) && LocalGun.held() != null) {
            e.setCanceled(true);
        }
    }

    /** Seated feed bottom-right, spare magazines to its left; fades with {@code LocalGun.hudAlpha}. */
    public record Ammo() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float bx, float by, float bw, float bh) {
                    Minecraft mc = Minecraft.getInstance();
                    LocalPlayer p = mc.player;
                    GunItem held = LocalGun.held();
                    // Stack swapped between ticks (packet, no tick yet): held (tick) != stack (frame) => skip until re-equip.
                    if (p == null || held == null || p.getMainHandItem().getItem() != held) {
                        return;
                    }
                    float alpha = LocalGun.hudAlpha(LocalGun.now(ev.partialTick));
                    if (alpha <= 0) {
                        return;
                    }
                    Canvas c = ev.canvas;
                    Underbarrel.Armed armed = LocalGun.armed(p.getMainHandItem());
                    GunDef def = armed.def();
                    GunState s = armed.state();
                    float x = ev.width - MARGIN - MAIN_W;
                    float y = ev.height - MARGIN - MAIN_H;
                    if (def.feed() instanceof GunDef.Feed.Internal in) {
                        GunHud.draw(c, MagShape.INTERNAL, x, y, MAIN_W, MAIN_H,
                                MagShape.quantize(s.internal().total(), in.capacity()), alpha);
                        return;
                    }
                    if (s.mag().isPresent()) {
                        MagRef m = s.mag().get();
                        GunHud.draw(c, MagShape.of(m.def()), x, y, MAIN_W, MAIN_H,
                                MagShape.quantize(m.live(), m.contents().capacity(m.def().capacity())), alpha);
                    } else {
                        GunHud.draw(c, MagShape.BOX, x, y, MAIN_W, MAIN_H, 0, alpha * 0.6F);
                    }
                    float sx = x - 6;
                    int spares = 0;
                    var items = p.getInventory().items;
                    for (int i = 0; i < items.size() && spares < MAX_SPARES; i++) {
                        ItemStack st = items.get(i);
                        if (st.getItem() instanceof MagazineItem mi && def.magazines().contains(mi.defId())) {
                            MagContents contents = MagFill.contents(st);
                            sx -= SPARE_W + 3;
                            GunHud.draw(c, MagShape.of(mi.def()), sx, y + MAIN_H - SPARE_H, SPARE_W, SPARE_H,
                                    MagShape.quantize(contents.total(), contents.capacity(mi.def().perLink())), alpha);
                            spares++;
                        }
                    }
                }
            };
        }
    }

    /** Dark rim, then fill: below {@code fill} bright, above grey. */
    static void draw(Canvas c, float[] shape, float x, float y, float w, float h, float fill, float alpha) {
        int a = Math.round(alpha * 255) << 24;
        int n = MagShape.toScreen(shape, x, y, w, h, PTS);
        MagShape.dilate(PTS, n, OUTLINE, RIM);
        emit(c, RIM, n, Float.NEGATIVE_INFINITY, a | OUTLINE_RGB, 0);
        emit(c, PTS, n, y + (1 - fill) * h, a | FULL_RGB, a | EMPTY_RGB);
    }

    private static void emit(Canvas c, float[] pts, int n, float cut, int below, int above) {
        int q = MagShape.bands(pts, n, cut, YS, XS, TRAPS);
        for (int i = 0; i < q; i++) {
            float y0 = TRAPS[6 * i];
            float y1 = TRAPS[6 * i + 1];
            int color = y0 >= cut ? below : above;
            c.quad(TRAPS[6 * i + 2], y0, TRAPS[6 * i + 3], y1, TRAPS[6 * i + 5], y1, TRAPS[6 * i + 4], y0, color);
        }
    }
}
