package com.wf.mineassault.gun.client;

import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.MagLoad;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.RoundStore;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.Signals;
import com.wf.wflib.ui.api.Subject;
import com.wf.wflib.ui.api.Ui;
import com.wf.wflib.ui.api.SubjectRef;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.UiLayouts;
import com.wf.wflib.ui.api.UiScreen;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.wflib.ui.api.input.UiAction;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.Box;
import com.wf.wflib.ui.api.widget.Button;
import com.wf.wflib.ui.api.widget.Point;
import com.wf.wflib.ui.api.widget.Transform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Consumer;

import static com.wf.mineassault.gun.client.MagLoadClient.*;
import static com.wf.wflib.ui.api.Ui.*;

/**
 * Mix editor + loader for the main-hand magazine: rounds drawn bottom-up (top fires first), carried kinds (LMB primary,
 * RMB mix), pattern, LOAD / STOP, UNLOAD. Loading runs on with the screen open; closing keeps it going in hand.
 */
public final class LoadBench extends UiScreen {
    static final ResourceLocation LAYOUT = MineAssault.id("load_bench");
    private static final String PANEL = "#F0141814";
    private static final String BAR = "#FF0B0D0B";
    private static final String EDGE = "#FF7F857B";
    private static final String TILE = "#FF1F251E";
    private static final String PRESS = "#FF626B5F";
    private static final String FIELD = "#6B000000";
    private static final int BRASS = 0xFFC79A3E;
    private static final int BRASS_DARK = 0xFF8A6824;
    private static final int COPPER = 0xFFB8703F;
    private static final float GHOST = 0.24F;
    /** Rounds per column of the magazine drawing. */
    private static final int COLUMN_ROUNDS = 30;
    private static final int DEFAULT_MIX_COUNT = 5;

    record Tile(ResourceLocation id, List<AmmoVariant> chip, String name, int count) {
    }

    static final class Model {
        final Item item;
        final int slot;
        final ResourceLocation calibre;
        final String title;
        final List<ResourceLocation> kinds;
        @Nullable
        ResourceLocation primary;
        @Nullable
        ResourceLocation mix;
        LoadPreset.Pattern pattern = LoadPreset.Pattern.EVERY_NTH;
        int count = DEFAULT_MIX_COUNT;
        List<Tile> tiles = List.of();
        MagContents contents = MagContents.EMPTY;
        /** Drawn solid under the plan. */
        MagContents under = MagContents.EMPTY;
        boolean instant;
        int capacity;
        MagLoad.Plan plan = new MagLoad.Plan(List.of(), null);
        String mixDesc = "";

        Model(LocalPlayer p, Magazine m) {
            ItemStack mag = p.getMainHandItem();
            item = mag.getItem();
            slot = p.getInventory().selected;
            calibre = m.calibre();
            Calibre c = Ammo.calibre(calibre);
            title = mag.getHoverName().getString() + " · " + (c == null ? calibre.getPath() : c.name());
            kinds = new ArrayList<>(carried(p, m));
            LoadPreset init = lastMix(calibre) != null ? lastMix(calibre) : last(calibre);
            if (init != null) {
                primary = init.primary();
                if (init.mix() != null) {
                    mix = init.mix().round();
                    pattern = init.mix().pattern();
                    count = init.mix().count();
                }
            } else if (!kinds.isEmpty()) {
                primary = kinds.getFirst();
            }
            for (ResourceLocation k : new ResourceLocation[]{primary, mix}) {
                if (k != null && !kinds.contains(k)) {
                    kinds.add(k);
                }
            }
            refresh(p);
        }

        @Nullable
        LoadPreset preset() {
            return primary == null ? null
                    : new LoadPreset(primary, mix == null ? null : new LoadPreset.Mix(mix, pattern, count));
        }

        /** False => the magazine left the hand. */
        boolean refresh(LocalPlayer p) {
            ItemStack mag = p.getMainHandItem();
            if (p.getInventory().selected != slot || mag.getItem() != item) {
                return false;
            }
            Magazine m = (Magazine) item;
            contents = MagFill.contents(mag);
            capacity = contents.capacity(m.perLink());
            carried(p, m).stream().filter(k -> !kinds.contains(k)).forEach(kinds::add);
            instant = MagLoad.instant(p);
            RoundStore store = MagLoad.rounds(p);
            List<Tile> t = new ArrayList<>(kinds.size());
            for (ResourceLocation k : kinds) {
                AmmoVariant v = Ammo.variant(k);
                t.add(new Tile(k, v == null ? List.of() : List.of(v), name(k), store.count(k)));
            }
            tiles = t;
            Active a = active();
            LoadPreset shown = a != null ? a.preset() : preset();
            MagContents base = MagLoad.base(p, contents);
            boolean idle = shown == null || a != null && a.preset() == null
                    || instant && contents.equals(base.load(shown, capacity, m.perLink()));
            under = idle ? contents : base;
            plan = idle ? new MagLoad.Plan(List.of(), null) : MagLoad.plan(base, shown, m.perLink(), store);
            mixDesc = mix == null ? "" : describe();
            return true;
        }

        private String describe() {
            if (pattern == LoadPreset.Pattern.LAST_N) {
                return Component.translatable("gui.mineassault.load.desc.last_n", name(mix), count).getString();
            }
            StringJoiner at = new StringJoiner(", ");
            int shown = 0;
            for (int p = 1; p <= capacity && shown < 5; p += count, shown++) {
                at.add(Integer.toString(p));
            }
            return Component.translatable("gui.mineassault.load.desc.every_nth", name(mix),
                    at + (1 + 5L * count <= capacity ? " …" : "")).getString();
        }

        int carriedOf(ResourceLocation k) {
            for (Tile t : tiles) {
                if (t.id.equals(k)) {
                    return t.count;
                }
            }
            return 0;
        }

        void primary(ResourceLocation k) {
            if (k.equals(mix)) {
                mix = null;
            }
            primary = k;
        }

        void toggleMix(ResourceLocation k) {
            if (k.equals(primary) || carriedOf(k) == 0) {
                return;
            }
            mix = k.equals(mix) ? null : k;
        }

        void step(int d) {
            count = Math.clamp(count + d, 1, Math.max(1, capacity));
        }
    }

    static final Subject<Model> BENCH = Subject.register("load_bench", Model.class);
    static final Subject<Tile> TILE_SUBJECT = Subject.register("load_tile", Tile.class);
    @Nullable
    private static Model current;

    private LoadBench(Model m) {
        super(UiLayouts.get(LAYOUT), s -> s == BENCH ? m : null, Component.translatable("gui.mineassault.load.bench"),
                new Options(false, false, LoadBench::tickModel, () -> {
                    if (current == m) {
                        current = null;
                    }
                }));
    }

    static void open(LocalPlayer p) {
        if (p.getMainHandItem().getItem() instanceof Magazine m) {
            Model model = new Model(p, m);
            current = model;
            Minecraft.getInstance().setScreen(new LoadBench(model));
        }
    }

    private static void tickModel() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (current != null && (p == null || !current.refresh(p))) {
            Minecraft.getInstance().setScreen(null);
        }
    }

    private static void loadOrStop() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (active() != null) {
            stop();
        } else if (p != null && current != null && current.preset() != null) {
            MagLoadClient.load(p, current.preset());
        }
    }

    private static void unloadOrStop() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (active() != null) {
            stop();
        } else if (p != null) {
            unload(p);
        }
    }

    private static UiAction onModel(Consumer<Model> f) {
        return item -> {
            if (current != null) {
                f.accept(current);
            }
        };
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_SPACE) {
            loadOrStop();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private static boolean running() {
        return active() != null;
    }

    static void register() {
        Signals.text(BENCH, "title", 48, m -> m.title);
        Signals.num(BENCH, "rounds", m -> m.contents.total());
        Signals.num(BENCH, "capacity", m -> m.capacity);
        Signals.bool(BENCH, "primed", m -> m.primary != null);
        Signals.bool(BENCH, "mixed", m -> m.mix != null);
        Signals.bool(BENCH, "every", m -> m.pattern == LoadPreset.Pattern.EVERY_NTH);
        Signals.num(BENCH, "count", m -> m.count);
        Signals.text(BENCH, "mix_desc", 64, m -> m.mixDesc);
        Signals.num(BENCH, "add", m -> m.plan.kinds().size());
        Signals.num(BENCH, "after", m -> m.under.total() + m.plan.kinds().size());
        Signals.num(BENCH, "seconds", m -> {
            LocalPlayer p = Minecraft.getInstance().player;
            return p == null ? 0 : m.plan.kinds().size() * roundTicks(p.getMainHandItem(), false) / 20.0;
        });
        Signals.bool(BENCH, "short", m -> m.plan.shortOf() != null);
        Signals.text(BENCH, "short_name", 32, m -> m.plan.shortOf() == null ? "" : name(m.plan.shortOf()));
        Signals.bool(BENCH, "instant", m -> m.instant);
        Signals.bool(BENCH, "running", m -> running());
        Signals.num(BENCH, "progress", m -> runFraction(partial()));
        Signals.num(BENCH, "left_s", m -> leftSeconds(partial()));
        Signals.items(BENCH, "tiles", m -> m.tiles, TILE_SUBJECT);
        Signals.text(TILE_SUBJECT, "name", 32, Tile::name);
        Signals.num(TILE_SUBJECT, "count", Tile::count);
        Signals.bool(TILE_SUBJECT, "none", t -> t.count == 0);
        Signals.bool(TILE_SUBJECT, "primary", t -> current != null && t.id.equals(current.primary));
        Signals.bool(TILE_SUBJECT, "mix", t -> current != null && t.id.equals(current.mix));
        Signals.items(TILE_SUBJECT, "chip", Tile::chip, AmmoGlyph.VARIANT);
        UiLayouts.register(Ui.layout(LAYOUT, place("ui.width / 2", "ui.height / 2", Point.CENTER,
                new Transform("0", "0", "0", "1.3", Point.CENTER,
                        new Box(PANEL, EDGE, 0.75F, 0, 0, 0, 256, 0, Point.TOP_LEFT, column(0, Align.START,
                                titleBar(), new Box("0", "0", 0, 0, 10, 8, 256, 0, Point.TOP_LEFT,
                                        row(10, Align.START, magazine(), controls())),
                                footer()))))));
    }

    private static float partial() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    private static WidgetDef titleBar() {
        WidgetDef close = new Button(item -> Minecraft.getInstance().setScreen(null), "true", "0", HOVER, PRESS, "0", 0,
                0, 0, 0, 11, 10, Point.CENTER, text("×", INK, false, "0.9"));
        return new Box(BAR, "0", 0, 0, 0, 0, 256, 15, Point.TOP_LEFT, sized(256, 15, stack(
                anchor(Point.LEFT, 8, text("{tr:gui.mineassault.load.bench}", INK, false, "0.75")),
                anchor(Point.RIGHT, 18, text("{load_bench.title}", DIM, false, "0.7")),
                anchor(Point.RIGHT, 2, close))));
    }

    private static WidgetDef magazine() {
        return column(3, Align.CENTER,
                text("{tr:gui.mineassault.load.fires_first}", DIM, false, "0.55"),
                new Column(78, 150),
                text("{load_bench.rounds}/{load_bench.capacity}", INK, false, "0.9"));
    }

    private static String tileBorder() {
        return "load_tile.primary ? " + ACCENT + " : load_tile.mix ? " + ALERT + " : " + EDGE;
    }

    private static WidgetDef controls() {
        WidgetDef tile = new Button(item -> {
            if (current != null) {
                current.primary(((Tile) item).id);
            }
        }, "!load_tile.none", TILE, HOVER, PRESS, tileBorder(), 0.75F, 0, 4, 3, 148, 19, Point.LEFT,
                sized(140, 13, stack(
                        anchor(Point.LEFT, 0, row(4, Align.CENTER,
                                repeat("load_tile.chip", false, 0, new AmmoGlyph(12, "load_tile.none ? 0.45 : 1")),
                                column(1, Align.START, text("{load_tile.name}", INK, false, "0.75"),
                                        when("!load_bench.instant", text("×{load_tile.count}", DIM, false, "0.6"))))),
                        anchor(Point.RIGHT, 2, when("load_tile.primary",
                                text("{tr:gui.mineassault.load.primary}", ACCENT, false, "0.6"),
                                when("load_tile.mix", text("{tr:gui.mineassault.load.mix}", ALERT, false, "0.6")))))),
                tileBorder(), 0.75F, item -> {
            if (current != null) {
                current.toggleMix(((Tile) item).id);
            }
        });
        WidgetDef pattern = column(3, Align.START,
                row(2, Align.CENTER,
                        segment(onModel(m -> m.pattern = LoadPreset.Pattern.EVERY_NTH), "load_bench.every", 46,
                                "{tr:gui.mineassault.load.every}"),
                        segment(onModel(m -> m.pattern = LoadPreset.Pattern.LAST_N), "!load_bench.every", 54,
                                "{tr:gui.mineassault.load.last}"),
                        spacer(2, 0),
                        small(onModel(m -> m.step(-1)), "−"),
                        new Box(FIELD, EDGE, 0.5F, 0, 0, 0, 17, 12, Point.CENTER,
                                text("{load_bench.count}", INK, false, "0.7")),
                        small(onModel(m -> m.step(1)), "+")),
                text("{load_bench.mix_desc}", INK, false, "0.6"));
        WidgetDef summary = sized(148, 9, stack(
                anchor(Point.LEFT, 0, when("load_bench.running",
                        text("{load_bench.left_s|.1} s {tr:gui.mineassault.load.left}", INK, false, "0.8"),
                        when("load_bench.instant", text("→ {load_bench.after}/{load_bench.capacity}", INK, false, "0.8"),
                                text("+{load_bench.add} → {load_bench.after}/{load_bench.capacity}", INK, false, "0.8")))),
                anchor(Point.RIGHT, 0, when("!load_bench.running && !load_bench.instant",
                        text("{load_bench.seconds|.1} s", ACCENT, false, "0.8")))));
        WidgetDef go = new Button(item -> loadOrStop(), "load_bench.primed || load_bench.running",
                "load_bench.running ? " + PRESS + " : " + ACCENT, HOVER, PRESS, "0", 0, 0, 0, 0, 96, 17, Point.CENTER,
                stack(when("load_bench.running", bar(96, 17, "load_bench.progress", "#66A9D46C", "#00000000")),
                        anchor(Point.CENTER, 0, when("load_bench.running",
                                text("{tr:gui.mineassault.load.stop}", INK, false, "0.8"),
                                text("{tr:gui.mineassault.load.go}", "#FF101410", false, "0.8")))));
        WidgetDef unload = new Button(item -> unloadOrStop(), "true", TILE, HOVER, PRESS, EDGE, 0.5F, 0, 0, 0, 48, 17,
                Point.CENTER, text("{tr:gui.mineassault.load.unload}", INK, false, "0.65"));
        return column(3, Align.START,
                when("load_bench.instant", text("{tr:gui.mineassault.load.all}", DIM, false, "0.55"),
                        text("{tr:gui.mineassault.load.carried}", DIM, false, "0.55")),
                list("load_bench.tiles", 19, 3, "148", "63", EDGE, tile),
                spacer(0, 2),
                text("{tr:gui.mineassault.load.pattern}", DIM, false, "0.55"),
                when("load_bench.mixed", pattern, text("{tr:gui.mineassault.load.mix_hint}", DIM, false, "0.65")),
                spacer(0, 3),
                summary,
                when("load_bench.short && !load_bench.running",
                        text("{tr:gui.mineassault.load.short} {load_bench.short_name}", ALERT, false, "0.6")),
                row(4, Align.CENTER, go, unload),
                when("!load_bench.instant", text("{tr:gui.mineassault.load.handoff}", DIM, false, "0.55")));
    }

    private static WidgetDef segment(UiAction action, String on, float w, String label) {
        return new Button(action, "true", on + " ? " + PRESS + " : " + TILE, HOVER, PRESS, on + " ? " + ACCENT + " : " + EDGE,
                0.75F, 0, 0, 0, w, 12, Point.CENTER, text(label, on + " ? " + INK + " : " + DIM, false, "0.55"));
    }

    private static WidgetDef small(UiAction action, String label) {
        return new Button(action, "true", TILE, HOVER, PRESS, EDGE, 0.5F, 0, 0, 0, 12, 12, Point.CENTER,
                text(label, INK, false, "0.8"));
    }

    private static WidgetDef footer() {
        return new Box(BAR, "0", 0, 0, 8, 3, 256, 12, Point.LEFT,
                text("{tr:gui.mineassault.load.bench_keys}", DIM, false, "0.55"));
    }

    /**
     * Magazine drawn round by round, bottom-up, {@link #COLUMN_ROUNDS} per column: seated; plan ghosted; the round in
     * hand sliding in (load) / out (unload).
     */
    record Column(float w, float h) implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            SubjectRef<Model> ref = binder.subject(BENCH);
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = w;
                    height = h;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float bw, float bh) {
                    Model m = ref.get(ev);
                    if (m == null || m.capacity == 0) {
                        return;
                    }
                    int cap = m.capacity;
                    int cols = (cap + COLUMN_ROUNDS - 1) / COLUMN_ROUNDS;
                    int rows = (cap + cols - 1) / cols;
                    float cellH = (h - 8) / rows;
                    float cartW = Math.min((w - 8 - (cols - 1) * 3F) / cols, cellH * 0.86F * 5.6F);
                    float cartH = Math.min(cellH * 0.86F, cartW / 2.2F);
                    float frameW = cols * cartW + (cols - 1) * 3F + 8;
                    float fx = x + (w - frameW) / 2;
                    Canvas c = ev.canvas;
                    c.fill(fx, y, fx + frameW, y + h, 0x6B000000);
                    c.frame(fx, y, fx + frameW, y + h, 0.6F, 0xFF7F857B);
                    c.pushClip(fx, y, fx + frameW, y + h);
                    Active a = active();
                    float prog = a == null ? 0 : progress(ev.partialTick);
                    int total = m.under.total();
                    int i = 0;
                    for (Run r : m.under.runs()) {
                        int tip = tip(r.round());
                        for (int n = 0; n < r.count(); n++, i++) {
                            float slide = a != null && a.preset() == null && i == total - 1 ? prog : 0;
                            cart(c, cellX(fx, i, rows, cartW) + slide * cartW * 0.9F, cellY(y, i, rows, cellH, cartH),
                                    cartW, cartH, tip, 1 - 0.5F * slide);
                        }
                    }
                    List<ResourceLocation> plan = m.plan.kinds();
                    for (int k = 0; k < plan.size(); k++, i++) {
                        int tip = tip(plan.get(k));
                        float cx = cellX(fx, i, rows, cartW);
                        float cy = cellY(y, i, rows, cellH, cartH);
                        cart(c, cx, cy, cartW, cartH, tip, GHOST);
                        if (k == 0 && a != null && a.preset() != null) {
                            cart(c, cx + (1 - prog) * cartW * 0.9F, cy, cartW, cartH, tip, 0.5F + 0.5F * prog);
                        }
                    }
                    for (; i < cap; i++) {
                        float cy = cellY(y, i, rows, cellH, cartH);
                        c.fill(cellX(fx, i, rows, cartW), cy + cartH * 0.35F, cellX(fx, i, rows, cartW) + cartW,
                                cy + cartH * 0.35F + Math.max(0.4F, cartH * 0.3F), 0x12FFFFFF);
                    }
                    c.popClip();
                }

                private float cellX(float fx, int i, int rows, float cartW) {
                    return fx + 4 + (i / rows) * (cartW + 3);
                }

                private float cellY(float y, int i, int rows, float cellH, float cartH) {
                    return y + h - 4 - (i % rows + 1) * cellH + (cellH - cartH) / 2;
                }
            };
        }

        private static int tip(ResourceLocation round) {
            AmmoVariant v = Ammo.variant(round);
            return v == null ? AmmoVariant.NONE : v.tip();
        }

        /** Side view, bullet right: brass case, copper ogive, tip colour. */
        private static void cart(Canvas c, float x, float y, float w, float h, int tip, float alpha) {
            int a = Math.round(alpha * 255) << 24;
            float cw = w * 0.6F;
            float bx = x + cw;
            float bw = w - cw;
            c.fill(x, y + h * 0.06F, x + cw, y + h * 0.94F, a | BRASS & 0xFFFFFF);
            c.fill(x, y + h * 0.06F, x + Math.max(0.4F, w * 0.045F), y + h * 0.94F, a | BRASS_DARK & 0xFFFFFF);
            c.fill(bx, y + h * 0.2F, bx + bw * 0.55F, y + h * 0.8F, a | COPPER & 0xFFFFFF);
            c.triangle(bx + bw * 0.55F, y + h * 0.2F, x + w, y + h * 0.5F, bx + bw * 0.55F, y + h * 0.8F,
                    a | COPPER & 0xFFFFFF);
            if (tip != AmmoVariant.NONE) {
                c.triangle(bx + bw * 0.62F, y + h * 0.24F, x + w, y + h * 0.5F, bx + bw * 0.62F, y + h * 0.76F,
                        a | tip & 0xFFFFFF);
            }
        }
    }
}
