package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.MagLoad;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.RoundStore;
import com.wf.wflib.ui.api.RadialScreen;
import com.wf.wflib.ui.api.Signals;
import com.wf.wflib.ui.api.Subject;
import com.wf.wflib.ui.api.UiContext;
import com.wf.wflib.ui.api.UiLayouts;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.wflib.ui.api.input.RadialPick;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.Point;
import com.wf.wflib.ui.api.widget.Radial;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.wf.mineassault.gun.client.MagLoadClient.*;
import static com.wf.wflib.ui.api.Ui.*;

/** Hold use with a magazine: carried kinds (creative: all), last mix, mix editor ({@link LoadBench}), unload. */
final class LoadWheel {
    static final ResourceLocation LAYOUT = MineAssault.id("load_wheel");

    enum Kind { ROUND, MIX, EDIT, UNLOAD }

    /** {@code fill} / {@code ghost}: magazine before / after (fractions of capacity); unload => after below. */
    record Entry(Kind kind, @Nullable LoadPreset preset, List<AmmoVariant> chips, String name, String detail,
                 int delta, float seconds, int after, boolean stopsShort, float fill, float ghost, boolean instant) {
    }

    record Menu(List<Entry> entries, int rounds, int capacity) {
    }

    static final Subject<Entry> ENTRY = Subject.register("load_entry", Entry.class);
    static final Subject<Menu> MENU = Subject.register("load_menu", Menu.class);
    /** More segments => names only in the centre: they no longer fit side by side. */
    private static final int NAMED_MAX = 8;
    private static final RadialPick PICK = new RadialPick();

    private LoadWheel() {
    }

    static void open(LocalPlayer p) {
        ItemStack mag = p.getMainHandItem();
        Magazine m = (Magazine) mag.getItem();
        MagContents c = MagFill.contents(mag);
        int cap = c.capacity(m.perLink());
        float now = (float) c.total() / cap;
        RoundStore store = MagLoad.rounds(p);
        boolean instant = MagLoad.instant(p);
        int ticks = instant ? 0 : roundTicks(mag, false);
        MagContents base = MagLoad.base(p, c);
        List<Entry> out = new ArrayList<>();
        for (ResourceLocation k : carried(p, m)) {
            out.add(load(Kind.ROUND, LoadPreset.of(k), name(k), instant ? "" : "×" + store.count(k), base, m.perLink(), store,
                    ticks, now, instant));
        }
        LoadPreset mix = lastMix(m.calibre());
        if (mix != null) {
            out.add(load(Kind.MIX, mix, tr("gui.mineassault.load.last_mix"), mixLabel(mix), base, m.perLink(), store,
                    ticks, now, instant));
        }
        out.add(new Entry(Kind.EDIT, null, List.of(), tr("gui.mineassault.load.edit"), "", 0, 0, c.total(), false, now,
                now, instant));
        if (!c.isEmpty()) {
            out.add(new Entry(Kind.UNLOAD, null, List.of(), tr("gui.mineassault.load.unload"),
                    Component.translatable("gui.mineassault.load.rounds", c.total()).getString(), -c.total(),
                    c.total() * roundTicks(mag, true) / 20F, 0, false, 0, now, instant));
        }
        Menu menu = new Menu(out, c.total(), cap);
        UiContext ctx = s -> s == MENU ? menu : null;
        RadialScreen.open(UiLayouts.get(LAYOUT), ctx, Component.translatable("gui.mineassault.load"), PICK,
                Minecraft.getInstance().options.keyUse, i -> choose(out.get(i)));
    }

    private static Entry load(Kind kind, LoadPreset preset, String name, String detail, MagContents c, int perLink,
                              RoundStore store, int ticks, float now, boolean instant) {
        MagLoad.Plan plan = MagLoad.plan(c, preset, perLink, store);
        int n = plan.kinds().size();
        int cap = c.capacity(perLink);
        List<AmmoVariant> chips = new ArrayList<>(2);
        chips.add(Ammo.variant(preset.primary()));
        if (preset.mix() != null) {
            chips.add(Ammo.variant(preset.mix().round()));
        }
        chips.removeIf(Objects::isNull);
        return new Entry(kind, preset, chips, name, detail, n, n * ticks / 20F, c.total() + n,
                plan.shortOf() != null, now, (float) (c.total() + n) / cap, instant);
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    private static void choose(Entry e) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof Magazine)) {
            return;
        }
        switch (e.kind) {
            case ROUND, MIX -> MagLoadClient.load(p, e.preset);
            case EDIT -> LoadBench.open(p);
            case UNLOAD -> MagLoadClient.unload(p);
        }
    }

    static void register() {
        Signals.text(ENTRY, "name", 32, Entry::name);
        Signals.text(ENTRY, "detail", 32, Entry::detail);
        Signals.items(ENTRY, "chips", Entry::chips, AmmoGlyph.VARIANT);
        Signals.num(ENTRY, "delta", Entry::delta);
        Signals.num(ENTRY, "seconds", Entry::seconds);
        Signals.num(ENTRY, "after", Entry::after);
        Signals.bool(ENTRY, "short", Entry::stopsShort);
        Signals.num(ENTRY, "fill", Entry::fill);
        Signals.num(ENTRY, "ghost", Entry::ghost);
        Signals.bool(ENTRY, "instant", Entry::instant);
        Signals.bool(ENTRY, "edit", e -> e.kind == Kind.EDIT);
        Signals.bool(ENTRY, "unload", e -> e.kind == Kind.UNLOAD);
        Signals.items(MENU, "entries", Menu::entries, ENTRY);
        Signals.bool(MENU, "named", m -> m.entries.size() <= NAMED_MAX);
        Signals.num(MENU, "rounds", Menu::rounds);
        Signals.num(MENU, "capacity", Menu::capacity);
        Signals.num(MENU, "fill", m -> (double) m.rounds / m.capacity);
        WidgetDef icon = stack(
                when("load_entry.unload", sized(14, 9, poly(INK, 4, 0, 10, 0, 10, 4, 13, 4, 7, 9, 1, 4, 4, 4))),
                when("load_entry.edit", column(1.5F, Align.START, rect(12, 1.5F, INK), rect(12, 1.5F, ACCENT),
                        rect(12, 1.5F, INK))));
        WidgetDef cell = column(1.5F, Align.CENTER,
                row(1, Align.CENTER, repeat("load_entry.chips", false, 1, new AmmoGlyph(9, "1")), icon),
                when("load_menu.named", text("{load_entry.name}", INK, true, "0.8")),
                text("{load_entry.detail}", DIM, true, "0.7"));
        WidgetDef centre = column(2, Align.CENTER,
                text("{load_entry.name}", INK, true, "0.9"),
                new Ghost(26, "load_entry.fill", "load_entry.ghost", "load_entry.unload ? " + ALERT + " : " + ACCENT),
                when("load_entry.edit", text("{tr:gui.mineassault.load.edit_hint}", DIM, true, "0.7"),
                        column(1, Align.CENTER,
                                when("!load_entry.instant",
                                        text("{load_entry.delta|+} · {load_entry.seconds|.1} s", ACCENT, true, "0.85")),
                                text("→ {load_entry.after}/{load_menu.capacity}",
                                        "load_entry.short ? " + ALERT + " : " + DIM, true, "0.7"))));
        WidgetDef idle = column(2, Align.CENTER,
                text("{tr:gui.mineassault.load}", DIM, true, "0.8"),
                new Ghost(26, "load_menu.fill", "load_menu.fill", ACCENT),
                text("{load_menu.rounds}/{load_menu.capacity}", INK, true, "0.85"));
        UiLayouts.register(layout(LAYOUT, place("ui.width / 2", "ui.height / 2", Point.CENTER,
                new Radial("load_menu.entries", 42, 95, 2F, 5.5F, SEGMENT, HOVER, PICK, cell, centre, idle))));
    }
}
