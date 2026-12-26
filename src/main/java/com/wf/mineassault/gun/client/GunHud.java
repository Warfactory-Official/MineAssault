package com.wf.mineassault.gun.client;

import com.wf.gemrender.asset.ModelCache;
import com.wf.gemrender.ui.Canvas;
import com.wf.gemrender.vector.SvgImage;
import com.wf.gemrender.vector.SvgImages;
import com.wf.mineassault.MineAssault;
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
import com.wf.wflib.ui.api.widget.Icon;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.ArrayList;
import java.util.List;

/**
 * Ammo HUD (Reforger): zero + fire mode, loaded loads + type glyphs, chamber over spare count + seated feed (model silhouette filled bottom -> top
 * in 10% steps; cylinder = chamber discs; tube = stacked shells) (no count of the seated feed). Shown by timed actions and the mag-check key, then fades.
 */
public final class GunHud {
    static final float MAG_W = 17.6F;
    static final float MAG_H = 32;
    static final int MARGIN = 8;
    static final float MODE_H = 9;
    static final float ROUND_ROW = 8;
    static final float ROW_GAP = 4;
    /** Zero + ammo + feed rows. */
    static final float READOUT_H = MODE_H + ROUND_ROW + MAG_H + 2 * ROW_GAP;
    private static final int MAX_KINDS = 3;
    private static final int FULL_RGB = 0xF4F4F2;
    private static final int EMPTY_RGB = 0xA8A8A4;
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

    /** Spare magazines with rounds in {@code p}'s inventory, loose rounds for an internal feed, cells not empty; disposable => -1. */
    static int spares(LocalPlayer p, GunDef def) {
        if (def.disposable() != null || def.feed() instanceof GunDef.Feed.Cell cell && cell.endless()) {
            return -1;
        }
        if (def.feed() instanceof GunDef.Feed.Internal) {
            return ActionAdmission.acceptedRounds(p.getInventory(), def);
        }
        int n = 0;
        var items = p.getInventory().items;
        for (int i = 0; i < items.size(); i++) {
            ItemStack st = items.get(i);
            if (def.feed() instanceof GunDef.Feed.Cell c) {
                n += Cells.accepts(c, st) && Cells.stored(c, st) > 0 ? st.getCount() : 0;
            } else if (st.getItem() instanceof PackMagazineItem mi && def.magazines().contains(mi.defId())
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

    /** Fire mode: bullets = shots per pull; guided attack modes by arrow. */
    public record ModeIcon() implements WidgetDef {
        private static final ModelCache.Handle<SvgImage> SEMI = icon("mode_semi");
        private static final ModelCache.Handle<SvgImage> BURST = icon("mode_burst");
        private static final ModelCache.Handle<SvgImage> AUTO = icon("mode_auto");
        private static final ModelCache.Handle<SvgImage> TOP = icon("mode_top");
        private static final ModelCache.Handle<SvgImage> DIRECT = icon("mode_direct");

        private static ModelCache.Handle<SvgImage> image() {
            return switch (MaHud.state().mode()) {
                case SEMI -> SEMI;
                case BURST -> BURST;
                case AUTO -> AUTO;
                case TOP -> TOP;
                case DIRECT -> DIRECT;
            };
        }

        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    SvgImage svg = image().get();
                    width = svg == null ? 0 : svg.width() * MODE_H / svg.height();
                    height = MODE_H;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    Icon.draw(ev.canvas, image(), x, y, width, height, argb(alpha(ev), FULL_RGB), true);
                }
            };
        }
    }

    /** Round lying over the spare count: lit = chambered; none on cylinders. */
    public record ChamberIcon() implements WidgetDef {
        private static final ModelCache.Handle<SvgImage> ROUND = icon("chambered");

        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = 11;
                    height = 3.52F;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    if (MaHud.armed().def().feed() instanceof GunDef.Feed.Internal in && in.cylinder()) {
                        return;
                    }
                    float alpha = alpha(ev);
                    boolean lit = MaHud.armed().state().chamber().isPresent();
                    Icon.draw(ev.canvas, ROUND, x, y, width, height, argb(lit ? alpha : alpha * 0.35F, FULL_RGB), true);
                }
            };
        }
    }

    static ResourceLocation svg(String name) {
        return MineAssault.id("vector/hud/" + name + ".svg");
    }

    private static ModelCache.Handle<SvgImage> icon(String name) {
        return SvgImages.handle(svg(name));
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
                            cylinder(c, x + MAG_W * 0.5F, y + MAG_H * 0.5F, rounds, in.capacity(), alpha);
                        } else if (in.perRound()) {
                            tube(c, x, y, rounds, in.capacity(), alpha);
                        } else {
                            GunHud.draw(c, MagShape.INTERNAL, x, y, MAG_W, MAG_H, MagShape.quantize(rounds, 1), alpha);
                        }
                    } else if (armed.def().feed() instanceof GunDef.Feed.Cell cell) {
                        if (cell.endless()) {
                            return;
                        }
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
        float rim = MAG_W * 0.5F;
        int full = argb(alpha, FULL_RGB);
        int empty = argb(alpha * 0.6F, FULL_RGB);
        c.disc(cx, cy, rim + OUTLINE, argb(alpha * 0.3F, OUTLINE_RGB));
        c.ring(cx, cy, rim - 0.6F, 1.2F, full);
        if (capacity == 1) {
            if (rounds > 0) {
                c.disc(cx, cy, rim - 3, full);
            } else {
                c.ring(cx, cy, rim - 3.4F, 0.8F, empty);
            }
            return;
        }
        float ring = rim * 0.6F;
        float r = Math.min(rim * 0.23F, ring * (float) Math.sin(Math.PI / capacity) * 0.85F);
        for (int i = 0; i < capacity; i++) {
            double a = i * 2 * Math.PI / capacity;
            float px = cx + (float) Math.sin(a) * ring;
            float py = cy - (float) Math.cos(a) * ring;
            if (i < rounds) {
                c.disc(px, py, r, full);
            } else {
                c.ring(px, py, r - 0.3F, 0.6F, empty);
            }
        }
    }

    /** Boxless belt: draped chain of links, bottom -> top by {@code fill}; unfilled links dim. */
    static void freeBelt(Canvas c, float x, float y, float fill, float alpha) {
        int links = 7;
        float slot = MAG_H / (float) links;
        float w = 9.5F;
        int lit = Math.round(fill * links);
        for (int i = 0; i < links; i++) {
            float x0 = x + MAG_W - w - 1.8F + (i % 2 == 0 ? -1.8F : 1.8F);
            float y1 = y + MAG_H - i * slot;
            shell(c, x0, y1 - slot + 1.2F, w, slot - 1.2F, i < lit, alpha);
        }
    }

    /** Tube: shells lying stacked bottom -> top; empty slots dim. */
    static void tube(Canvas c, float x, float y, int rounds, int capacity, float alpha) {
        float slot = Math.min(MAG_H / (float) capacity, 5);
        float w = 13;
        for (int i = 0; i < capacity; i++) {
            shell(c, x + MAG_W - w, y + MAG_H - (i + 1) * slot + slot * 0.3F, w, slot * 0.7F, i < rounds, alpha);
        }
    }

    /** Base, gap, body with a rounded nose to the right. */
    private static void shell(Canvas c, float x, float y, float w, float h, boolean lit, float alpha) {
        if (lit) {
            shell(c, x + Icon.SHADOW_OFFSET, y + Icon.SHADOW_OFFSET, w, h, Icon.shadow(argb(alpha, 0)));
        }
        shell(c, x, y, w, h, argb(lit ? alpha : alpha * 0.3F, FULL_RGB));
    }

    private static void shell(Canvas c, float x, float y, float w, float h, int argb) {
        c.fill(x, y, x + w * 0.2F, y + h, argb);
        float body = x + w * 0.27F;
        float nose = Math.min(h * 0.5F, w * 0.2F);
        c.fill(body, y, x + w - nose, y + h, argb);
        c.quad(x + w - nose, y, x + w - nose, y + h, x + w, y + h * 0.72F, x + w, y + h * 0.28F, argb);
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
        emit(c, RIM, n, Float.NEGATIVE_INFINITY, argb(alpha * 0.45F, OUTLINE_RGB), 0);
        emit(c, PTS, n, bottom - ghost * (bottom - top), a | ghostRgb, argb(alpha * 0.55F, EMPTY_RGB));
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
