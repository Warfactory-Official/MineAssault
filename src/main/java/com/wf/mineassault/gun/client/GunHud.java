package com.wf.mineassault.gun.client;

import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.gun.*;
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
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.ArrayList;
import java.util.List;

/**
 * Ammo HUD (Reforger): zero + fire mode dial, loaded loads + type chips, chamber + seated feed (model silhouette filled bottom -> top
 * in 10% steps; cylinder = chamber discs; tube = stacked shells) + spare count (no count of the seated feed). Shown by timed actions and the mag-check key, then fades.
 */
public final class GunHud {
    static final int MAG_W = 11;
    static final int MAG_H = 20;
    static final int MARGIN = 8;
    /** Right column: dial, round icons, spare count. */
    static final int CELL_W = 15;
    static final int DIAL = 11;
    private static final float TUBE_W = 5F;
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
            return ActionAdmission.acceptedRounds(p.getInventory(), def);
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
                        int rounds = s.internal().total();
                        if (in.cylinder() || !in.perRound() && in.capacity() > 1) {
                            cylinder(c, x + MAG_W * 0.5F, y + MAG_H - MAG_W * 0.5F, rounds, in.capacity(), alpha);
                        } else if (in.perRound()) {
                            tube(c, x, y, rounds, in.capacity(), alpha);
                        } else {
                            GunHud.draw(c, MagShape.INTERNAL, x, y, MAG_W, MAG_H, MagShape.quantize(rounds, 1), alpha);
                        }
                    } else if (armed.def().cellFeed()) {
                        GunHud.draw(c, MagShape.BOX, x, y, MAG_W, MAG_H, Cells.fill(armed.def(), s),
                                alpha * (s.cell().isPresent() ? 1 : 0.6F));
                    } else if (s.mag().isPresent()) {
                        MagRef m = s.mag().get();
                        if (m.def().feed() == MagazineDef.Feed.BELT && m.def().hudShape().isEmpty()
                                && m.def().display().model() == null) {
                            freeBelt(c, x, y, MagShape.quantize(m.live(), m.contents().capacity(m.def().capacity())),
                                    alpha);
                            return;
                        }
                        GunHud.draw(c, MagShape.of(m.def()), x, y, MAG_W, MAG_H,
                                MagShape.quantize(m.live(), m.contents().capacity(m.def().capacity())), alpha);
                    } else {
                        GunHud.draw(c, MagShape.BOX, x, y, MAG_W, MAG_H, 0, alpha * 0.6F);
                    }
                }
            };
        }
    }

    /** Cylinder: one disc per chamber around a ring, clockwise from the top; loaded = bright, empty = hollow. */
    static void cylinder(Canvas c, float cx, float cy, int rounds, int capacity, float alpha) {
        if (capacity == 1) {
            float r = MAG_W * 0.5F - 1.5F;
            c.disc(cx, cy, r + OUTLINE, argb(alpha * 0.55F, OUTLINE_RGB));
            if (rounds > 0) {
                c.disc(cx, cy, r, argb(alpha, FULL_RGB));
            } else {
                c.ring(cx, cy, r - 0.2F, 0.8F, argb(alpha * 0.7F, EMPTY_RGB));
            }
            return;
        }
        float ring = MAG_W * 0.5F - 2.1F;
        float r = Math.min(1.9F, ring * (float) Math.sin(Math.PI / capacity) * 0.9F);
        c.disc(cx, cy, MAG_W * 0.5F, argb(alpha * 0.55F, OUTLINE_RGB));
        for (int i = 0; i < capacity; i++) {
            double a = i * 2 * Math.PI / capacity;
            float px = cx + (float) Math.sin(a) * ring;
            float py = cy - (float) Math.cos(a) * ring;
            if (i < rounds) {
                c.disc(px, py, r, argb(alpha, FULL_RGB));
            } else {
                c.ring(px, py, r - 0.2F, 0.6F, argb(alpha * 0.7F, EMPTY_RGB));
            }
        }
    }

    /** Boxless belt: draped chain of links, bottom -> top by {@code fill}; unfilled links hollow. */
    static void freeBelt(Canvas c, float x, float y, float fill, float alpha) {
        int links = 7;
        float slot = MAG_H / (float) links;
        float w = 6F;
        int lit = Math.round(fill * links);
        for (int i = 0; i < links; i++) {
            float sway = (i % 2 == 0 ? -1F : 1F) * 1.2F;
            float x0 = x + (MAG_W - w) * 0.5F + sway;
            float y1 = y + MAG_H - i * slot;
            float y0 = y1 - slot + 0.9F;
            c.roundRect(x0 - OUTLINE, y0 - OUTLINE, x0 + w + OUTLINE, y1 + OUTLINE - 0.9F, 1F,
                    argb(alpha * 0.55F, OUTLINE_RGB));
            if (i < lit) {
                c.fill(x0, y0, x0 + w, y1 - 0.9F, argb(alpha, FULL_RGB));
            } else {
                c.fill(x0, y0, x0 + w, y1 - 0.9F, argb(alpha * 0.22F, EMPTY_RGB));
            }
        }
    }

    /** Tube: shells stacked bottom -> top, ogive up; empty slots hollow. */
    static void tube(Canvas c, float x, float y, int rounds, int capacity, float alpha) {
        float slot = Math.min(MAG_H / (float) capacity, 5F);
        float w = TUBE_W;
        float x0 = x + (MAG_W - w) * 0.5F;
        float bottom = y + MAG_H;
        c.roundRect(x0 - OUTLINE, bottom - slot * capacity - OUTLINE, x0 + w + OUTLINE, bottom + OUTLINE, 1F,
                argb(alpha * 0.55F, OUTLINE_RGB));
        for (int i = 0; i < capacity; i++) {
            float y1 = bottom - i * slot - 0.4F;
            float y0 = y1 - slot + 0.8F;
            if (i < rounds) {
                float tip = Math.min(1.6F, (y1 - y0) * 0.45F);
                c.fill(x0, y0 + tip, x0 + w, y1, argb(alpha, FULL_RGB));
                c.triangle(x0, y0 + tip, x0 + w, y0 + tip, x0 + w * 0.5F, y0, argb(alpha, FULL_RGB));
                c.fill(x0, y1 - 0.7F, x0 + w, y1, argb(alpha, EMPTY_RGB));
            } else {
                c.fill(x0, y0, x0 + w, y1, argb(alpha * 0.22F, EMPTY_RGB));
            }
        }
    }

    /** Dark rim, then fill: below {@code fill} (of the shape's own height) bright, above grey. */
    static void draw(Canvas c, float[] shape, float x, float y, float w, float h, float fill, float alpha) {
        draw(c, shape, x, y, w, h, fill, fill, FULL_RGB, alpha);
    }

    /** + {@code ghostRgb} band from {@code fill} up to {@code ghost >= fill} (rounds about to move). */
    static void draw(Canvas c, float[] shape, float x, float y, float w, float h, float fill, float ghost, int ghostRgb,
                     float alpha) {
        int a = Math.round(alpha * 255) << 24;
        int n = MagShape.toScreen(shape, x, y, w, h, PTS);
        float top = Float.POSITIVE_INFINITY;
        float bottom = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            top = Math.min(top, PTS[2 * i + 1]);
            bottom = Math.max(bottom, PTS[2 * i + 1]);
        }
        MagShape.dilate(PTS, n, OUTLINE, RIM);
        emit(c, RIM, n, Float.NEGATIVE_INFINITY, a | OUTLINE_RGB, 0);
        emit(c, PTS, n, bottom - ghost * (bottom - top), a | ghostRgb, a | EMPTY_RGB);
        if (ghost > fill) {
            emit(c, PTS, n, bottom - fill * (bottom - top), a | FULL_RGB, 0);
        }
    }

    private static void emit(Canvas c, float[] pts, int n, float cut, int below, int above) {
        int q = MagShape.bands(pts, n, cut, YS, XS, TRAPS);
        for (int i = 0; i < q; i++) {
            float y0 = TRAPS[6 * i];
            float y1 = TRAPS[6 * i + 1];
            int color = y0 >= cut ? below : above;
            if ((color >>> 24) != 0) {
                c.quad(TRAPS[6 * i + 2], y0, TRAPS[6 * i + 3], y1, TRAPS[6 * i + 5], y1, TRAPS[6 * i + 4], y0, color);
            }
        }
    }
}
