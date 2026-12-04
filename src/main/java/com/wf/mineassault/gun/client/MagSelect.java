package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.ui.api.Signals;
import com.wf.wflib.ui.api.Subject;
import com.wf.wflib.ui.api.UiContext;
import com.wf.wflib.ui.api.UiLayout;
import com.wf.wflib.ui.api.UiLayouts;
import com.wf.wflib.ui.api.RadialScreen;
import com.wf.wflib.ui.api.input.RadialPick;
import com.wf.wflib.ui.api.widget.Item;
import com.wf.wflib.ui.api.widget.Point;
import com.wf.wflib.ui.api.widget.Radial;
import com.wf.wflib.ui.api.widget.Align;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;

import static com.wf.wflib.ui.api.Ui.*;

/** Hold reload: wheel of the inventory magazines the held gun accepts, each with its ammo types and fill. */
public final class MagSelect {
    /** Reload held this long => wheel. */
    public static final float HOLD_S = 0.2F;
    static final int MAX = 10;
    static final ResourceLocation LAYOUT = MineAssault.id("mag_select");

    /** One inventory magazine; {@code kinds} next to fire first. */
    public record Choice(int slot, ItemStack stack, int rounds, int capacity, List<AmmoVariant> kinds, String name,
                         String ammo) {
    }

    public record Menu(List<Choice> choices) {
    }

    public static final Subject<Choice> CHOICE = Subject.register("mag_choice", Choice.class);
    public static final Subject<Menu> MENU = Subject.register("mag_menu", Menu.class);
    private static final RadialPick PICK = new RadialPick();
    private static int pick = -1;

    private MagSelect() {
    }

    /** Hold reload is offered when at least two magazines compete. */
    static boolean choosable(LocalPlayer p, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        return def.disposable() == null && !GunLogic.internalFeed(def) && !GunLogic.quick(def, armed.state())
                && choices(p.getInventory(), def, armed.state(), 2).size() >= 2;
    }

    static boolean open(LocalPlayer p, Underbarrel.Armed armed) {
        List<Choice> list = choices(p.getInventory(), armed.def(), armed.state(), MAX);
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

    private static List<Choice> choices(Inventory inv, GunDef def, com.wf.mineassault.gun.GunState s, int max) {
        List<Choice> out = new ArrayList<>();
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
        Signals.text(CHOICE, "name", 48, Choice::name);
        Signals.text(CHOICE, "ammo", 64, Choice::ammo);
        Signals.items(CHOICE, "kinds", Choice::kinds, AmmoGlyph.VARIANT);
        Signals.items(MENU, "choices", Menu::choices, CHOICE);
        String ink = "#F2F2EA";
        var cell = column(1.5F, Align.CENTER,
                new Item(c -> ((Choice) c).stack(), 20, false),
                row(1, Align.CENTER, new AmmoGlyph(8, "1")),
                bar(30, 3, "mag_choice.fill", "mag_choice.fill < 0.25 ? #FFE0A030 : #FFF2F2EA", "#60000000"),
                text("{mag_choice.rounds}/{mag_choice.capacity}", ink, true, "0.85"));
        var radial = new Radial("mag_menu.choices", 42, 95, 2F, 5.5F, "#98101410", "#E04A5448", PICK, cell,
                column(3, Align.CENTER,
                        text("{mag_choice.name}", ink, true, "1.1"),
                        text("{mag_choice.ammo}", "#C8C8C0", true, "0.9"),
                        text("{mag_choice.rounds}/{mag_choice.capacity}", ink, true, "0.9")),
                text("{tr:gui.mineassault.mag_select}", "#C8C8C0", true, "1"));
        UiLayouts.register(layout(LAYOUT, place("ui.width / 2", "ui.height / 2", Point.CENTER, radial)));
    }
}
