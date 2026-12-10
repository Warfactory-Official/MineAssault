package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.ui.api.*;
import com.wf.wflib.ui.api.input.RadialPick;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.Item;
import com.wf.wflib.ui.api.widget.Point;
import com.wf.wflib.ui.api.widget.Radial;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

import static com.wf.wflib.ui.api.Ui.*;

/**
 * Hold reload: tube guns => wheel of carried shells ({@link #takeRound}); else wheel of the inventory magazines the held gun accepts, each with its ammo types and fill, + barrel change
 * when admitted ({@link #BARREL}).
 */
public final class MagSelect {
    /** Reload held this long => wheel. */
    public static final float HOLD_S = 0.2F;
    static final int MAX = 10;
    /** {@link #takePick} of the barrel-change entry. */
    static final int BARREL = -2;
    static final ResourceLocation LAYOUT = MineAssault.id("mag_select");

    /** One inventory magazine ({@code kinds} next to fire first), or the spare barrel ({@code slot} {@link #BARREL}). */
    public record Choice(int slot, ItemStack stack, int rounds, int capacity, List<AmmoVariant> kinds, String name,
                         String ammo) {
        boolean barrel() {
            return slot == BARREL;
        }
    }

    public record Menu(List<Choice> choices) {
    }

    public static final Subject<Choice> CHOICE = Subject.register("mag_choice", Choice.class);
    public static final Subject<Menu> MENU = Subject.register("mag_menu", Menu.class);
    private static final RadialPick PICK = new RadialPick();
    private static int pick = -1;
    private static ResourceLocation roundPick;
    private static final java.util.Map<ResourceLocation, ResourceLocation> PREFERRED = new java.util.HashMap<>();

    private MagSelect() {
    }

    /** Hold reload is offered when at least two entries compete. */
    static boolean choosable(LocalPlayer p, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        if (def.disposable() != null || def.cellFeed() || GunLogic.quick(def, armed.state())) {
            return false;
        }
        return GunLogic.internalFeed(def) ? shells(p, def).size() >= 2 : choices(p, armed, 2).size() >= 2;
    }

    /** Carried kinds the tube takes, first-carried first. */
    private static List<AmmoVariant> shells(LocalPlayer p, GunDef def) {
        List<AmmoVariant> out = new ArrayList<>();
        Inventory inv = p.getInventory();
        for (int i = -1; i < inv.items.size(); i++) {
            AmmoVariant v = AmmoItems.variantOf(i < 0 ? inv.offhand.getFirst() : inv.items.get(i));
            if (v != null && GunLogic.acceptsRound(def, v) && !out.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    /** Last wheel pick for the tube's calibre; null => server's first carried. */
    @org.jetbrains.annotations.Nullable
    public static ResourceLocation preferred(GunDef def) {
        return def.feed() instanceof GunDef.Feed.Internal in && !in.calibres().isEmpty()
                ? PREFERRED.get(in.calibres().getFirst()) : null;
    }

    /** Shell chosen on the wheel since the last call, else null. */
    @org.jetbrains.annotations.Nullable
    static ResourceLocation takeRound() {
        ResourceLocation r = roundPick;
        roundPick = null;
        return r;
    }

    private static boolean openShells(LocalPlayer p, GunDef def) {
        List<AmmoVariant> list = shells(p, def);
        if (list.size() < 2) {
            return false;
        }
        PlayerRounds store = new PlayerRounds(p);
        List<Choice> choices = new ArrayList<>();
        for (AmmoVariant v : list) {
            choices.add(new Choice(choices.size(), AmmoItems.stack(v, 1), store.count(v.id()), 0, List.of(v), v.name(),
                    "×" + store.count(v.id())));
        }
        Menu menu = new Menu(choices);
        UiContext ctx = s -> s == MENU ? menu : null;
        RadialScreen.open(UiLayouts.get(LAYOUT), ctx, Component.translatable("gui.mineassault.round_select"), PICK,
                GunKeys.RELOAD, i -> {
                    ResourceLocation id = list.get(i).id();
                    PREFERRED.put(list.get(i).calibre(), id);
                    roundPick = id;
                });
        return true;
    }

    static boolean open(LocalPlayer p, Underbarrel.Armed armed) {
        if (GunLogic.internalFeed(armed.def())) {
            return openShells(p, armed.def());
        }
        List<Choice> list = choices(p, armed, MAX);
        if (list.size() < 2) {
            return false;
        }
        Menu menu = new Menu(list);
        UiContext ctx = s -> s == MENU ? menu : null;
        RadialScreen.open(UiLayouts.get(LAYOUT), ctx, Component.translatable("gui.mineassault.mag_select"), PICK,
                GunKeys.RELOAD, i -> pick = list.get(i).slot());
        return true;
    }

    /** Slot chosen on the wheel since the last call, else -1. */
    static int takePick() {
        int s = pick;
        pick = -1;
        return s;
    }

    /** Barrel entry first: never pushed off by {@code max}. */
    private static List<Choice> choices(LocalPlayer p, Underbarrel.Armed armed, int max) {
        Inventory inv = p.getInventory();
        GunDef def = armed.def();
        GunState s = armed.state();
        List<Choice> out = new ArrayList<>();
        ItemStack spare = armed.under() || !def.maintenance().modularBarrel() ? null : GunActions.spare(p, def);
        if (spare != null) {
            out.add(new Choice(BARREL, spare, 0, 0, List.of(), spare.getHoverName().getString(),
                    Component.translatable("key.mineassault.barrel").getString()));
        }
        for (int i = 0; i < inv.items.size() && out.size() < max; i++) {
            ItemStack st = inv.items.get(i);
            if (!GunActions.fits(def, s, st) || out.stream().anyMatch(c -> ItemStack.isSameItemSameComponents(c.stack, st))) {
                continue;
            }
            MagRef ref = Guns.magRef(st);
            MagContents contents = MagFill.contents(st);
            List<AmmoVariant> kinds = new ArrayList<>(3);
            StringBuilder names = new StringBuilder();
            List<Run> runs = contents.runs();
            for (int r = runs.size() - 1; r >= 0; r--) {
                Round round = Round.orNull(runs.get(r).round());
                if (round != null && !kinds.contains(round.variant())) {
                    names.append(kinds.isEmpty() ? "" : " | ").append(round.variant().name());
                    kinds.add(round.variant());
                }
            }
            out.add(new Choice(i, st, contents.total(), contents.capacity(ref.def().capacity()), kinds,
                    st.getHoverName().getString(), names.toString()));
        }
        return out;
    }

    public static void register() {
        Signals.num(CHOICE, "rounds", Choice::rounds);
        Signals.num(CHOICE, "capacity", Choice::capacity);
        Signals.num(CHOICE, "fill", c -> c.capacity() == 0 ? 0 : (double) c.rounds() / c.capacity());
        Signals.bool(CHOICE, "barrel", Choice::barrel);
        Signals.text(CHOICE, "name", 48, Choice::name);
        Signals.text(CHOICE, "ammo", 64, Choice::ammo);
        Signals.items(CHOICE, "kinds", Choice::kinds, AmmoGlyph.VARIANT);
        Signals.items(MENU, "choices", Menu::choices, CHOICE);
        String ink = "#F2F2EA";
        var cell = column(1.5F, Align.CENTER,
                new Item(c -> ((Choice) c).stack(), 20, false),
                row(1, Align.CENTER, new AmmoGlyph(8, "1")),
                when("mag_choice.capacity < 1", text("{mag_choice.ammo}", ink, true, "0.85"), column(1.5F, Align.CENTER,
                        bar(30, 3, "mag_choice.fill", "mag_choice.fill < 0.25 ? #FFE0A030 : #FFF2F2EA", "#60000000"),
                        text("{mag_choice.rounds}/{mag_choice.capacity}", ink, true, "0.85"))));
        var radial = new Radial("mag_menu.choices", 42, 95, 2F, 5.5F, "#98101410", "#E04A5448", PICK, cell,
                column(3, Align.CENTER,
                        text("{mag_choice.name}", ink, true, "1.1"),
                        text("{mag_choice.ammo}", "#C8C8C0", true, "0.9"),
                        when("mag_choice.capacity > 0", text("{mag_choice.rounds}/{mag_choice.capacity}", ink, true,
                                "0.9"))),
                text("{tr:gui.mineassault.mag_select}", "#C8C8C0", true, "1"));
        UiLayouts.register(layout(LAYOUT, place("ui.width / 2", "ui.height / 2", Point.CENTER, radial)));
    }
}
