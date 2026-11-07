package com.wf.mineassault.gun.client;

import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.ArrayList;
import java.util.List;

/**
 * Ammo HUD (Reforger): zero + fire mode dial, loaded loads + type chips, chamber + seated feed silhouette filled bottom -> top
 * in 10% steps + spare count (no count of the seated feed). Shown by timed actions and the mag-check key, then fades.
 */
public final class GunHud {
    static final int MAG_W = 11;
    static final int MAG_H = 20;
    static final int MARGIN = 8;
    /** Right column: dial, round icons, spare count. */
    static final int CELL_W = 15;
    static final int DIAL = 11;
    static final int ROUND_ROW = 8;
    static final int ROW_GAP = 2;
    /** Zero + ammo + feed rows. */
    static final int READOUT_H = DIAL + ROUND_ROW + MAG_H + 2 * ROW_GAP;
    private static final int MAX_KINDS = 3;
    private static final int FULL_RGB = 0xF2F2EA;
    private static final int EMPTY_RGB = 0x8C8C86;
    private static final int OUTLINE_RGB = 0x141412;
    /** Outline width, GUI px; readable over grass / sky. */
    private static final float OUTLINE = 0.75F;
    private static final int MAX_VERTS = MagazineDef.MAX_HUD_POINTS;
    private static final float[] PTS = new float[MAX_VERTS * 2];
    private static final float[] RIM = new float[MAX_VERTS * 2];
    private static final float[] YS = new float[MAX_VERTS + 1];
    private static final float[] XS = new float[MAX_VERTS * 3];
    private static final float[] TRAPS = new float[MAX_VERTS * MAX_VERTS * 6];

    /** Loaded round types, next to fire first; rebuilt when the feed or chamber changes. */
    private static MagContents loadedFeed;
    private static ResourceLocation loadedChamber;
    private static final List<AmmoVariant> KINDS = new ArrayList<>(MAX_KINDS);
    private static final StringBuilder NAMES = new StringBuilder();

    private GunHud() {
    }

    /** Gun held => vanilla crosshair off; {@link Crosshair.Hip} draws the gun's own. */
    public static void onLayer(RenderGuiLayerEvent.Pre e) {
        if (e.getName().equals(VanillaGuiLayers.CROSSHAIR) && LocalGun.held() != null) {
            e.setCanceled(true);
        }
    }

    private static void refreshLoaded(GunState s, GunDef def) {
        MagContents feed = def.feed() instanceof GunDef.Feed.Internal ? s.internal()
                : s.mag().isPresent() ? s.mag().get().contents() : MagContents.EMPTY;
        ResourceLocation chamber = s.chamber().orElse(null);
        if (feed == loadedFeed && chamber == loadedChamber) {
            return;
        }
        loadedFeed = feed;
        loadedChamber = chamber;
        KINDS.clear();
        NAMES.setLength(0);
        if (chamber != null) {
            addKind(chamber);
        }
        List<Run> runs = feed.runs();
        for (int i = runs.size() - 1; i >= 0 && KINDS.size() < MAX_KINDS; i--) {
            addKind(runs.get(i).round());
        }
    }

    private static void addKind(ResourceLocation id) {
        Round r = Round.orNull(id);
        if (r == null || KINDS.contains(r.variant())) {
            return;
        }
        if (!KINDS.isEmpty()) {
            NAMES.append(" | ");
        }
        KINDS.add(r.variant());
        NAMES.append(r.variant().name());
    }

    /** Distinct loads, next to fire first. */
    static List<AmmoVariant> kinds(GunState s, GunDef def) {
        refreshLoaded(s, def);
        return KINDS;
    }

    /** Their names, next to fire first. */
    static CharSequence names(GunState s, GunDef def) {
        refreshLoaded(s, def);
        return NAMES;
    }

    /** Spare magazines with rounds in {@code p}'s inventory, loose rounds for an internal feed; disposable => -1. */
    static int spares(LocalPlayer p, GunDef def) {
        if (def.disposable() != null) {
            return -1;
        }
        if (def.feed() instanceof GunDef.Feed.Internal) {
            return LocalGun.acceptedRounds(p.getInventory(), def);
        }
        int n = 0;
        var items = p.getInventory().items;
        for (int i = 0; i < items.size(); i++) {
            ItemStack st = items.get(i);
            if (st.getItem() instanceof PackMagazineItem mi && def.magazines().contains(mi.defId())
                    && MagFill.contents(st).total() > 0) {
                n++;
            }
        }
        return n;
    }

    private static float alpha(UiEval ev) {
        return LocalGun.hudAlpha(LocalGun.now(ev.partialTick));
    }

    private static int argb(float alpha, int rgb) {
        return Math.round(alpha * 255) << 24 | rgb;
    }

    /** Round dial: bars = shots per pull; guided attack modes by letter. */
    public record ModeDial() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = DIAL;
                    height = DIAL;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    float alpha = alpha(ev);
                    Canvas c = ev.canvas;
                    float cx = x + DIAL * 0.5F;
                    float cy = y + DIAL * 0.5F;
                    int fg = argb(alpha, FULL_RGB);
                    c.disc(cx, cy, DIAL * 0.5F, argb(alpha * 0.55F, OUTLINE_RGB));
                    c.ring(cx, cy, DIAL * 0.5F - 0.5F, 0.75F, fg);
                    switch (MaHud.state().mode()) {
                        case SEMI -> bars(c, cx, cy, 1, fg);
                        case BURST -> bars(c, cx, cy, 3, fg);
                        case AUTO -> bars(c, cx, cy, 5, fg);
                        case TOP -> letter(c, "T", cx, cy, fg);
                        case DIRECT -> letter(c, "D", cx, cy, fg);
                    }
                }
            };
        }

        private static void bars(Canvas c, float cx, float cy, int n, int argb) {
            float pitch = 1.4F;
            float left = cx - pitch * (n - 1) * 0.5F;
            for (int i = 0; i < n; i++) {
                float bx = left + i * pitch;
                c.fill(bx - 0.4F, cy - 2.25F, bx + 0.4F, cy + 2.25F, argb);
            }
        }

        private static void letter(Canvas c, String s, float cx, float cy, int argb) {
            c.push().translate(cx, cy).scale(0.6F);
            c.textCentred(s, 0, -3.5F, argb, false);
            c.pop();
        }
    }

    /** Round lying left of the feed: lit = chambered. */
    public record ChamberIcon() implements WidgetDef {
        private static final float W = 7;
        private static final float H = 2.4F;

        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = W;
                    height = H;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    float alpha = alpha(ev);
                    int argb = MaHud.armed().state().chamber().isPresent() ? argb(alpha, FULL_RGB)
                            : argb(alpha * 0.5F, EMPTY_RGB);
                    Canvas c = ev.canvas;
                    c.fill(x + 2.5F, y, x + W, y + H, argb);
                    c.triangle(x + 2.5F, y, x + 2.5F, y + H, x, y + H * 0.5F, argb);
                }
            };
        }
    }

    /** Seated feed silhouette. */
    public record Feed() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = MAG_W;
                    height = MAG_H;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    float alpha = alpha(ev);
                    Canvas c = ev.canvas;
                    Underbarrel.Armed armed = MaHud.armed();
                    GunState s = armed.state();
                    if (armed.def().feed() instanceof GunDef.Feed.Internal in) {
                        GunHud.draw(c, MagShape.INTERNAL, x, y, MAG_W, MAG_H,
                                MagShape.quantize(s.internal().total(), in.capacity()), alpha);
                    } else if (s.mag().isPresent()) {
                        MagRef m = s.mag().get();
                        GunHud.draw(c, MagShape.of(m.def()), x, y, MAG_W, MAG_H,
                                MagShape.quantize(m.live(), m.contents().capacity(m.def().capacity())), alpha);
                    } else {
                        GunHud.draw(c, MagShape.BOX, x, y, MAG_W, MAG_H, 0, alpha * 0.6F);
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
