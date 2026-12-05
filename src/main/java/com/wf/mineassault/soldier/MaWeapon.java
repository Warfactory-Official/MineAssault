package com.wf.mineassault.soldier;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.MagazineItems;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.soldier.api.SoldierWeapon;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The soldier AI's hands on MineAssault's guns. */
final class MaWeapon implements SoldierWeapon {

    @Override
    public Ammo ammo(ServerPlayer p) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g)) return null;
        var state = Guns.state(held);
        int slot = GunActions.bestMagazine(p.getInventory(), g.def(), state);
        int spare = slot < 0 ? 0 : MagFill.contents(p.getInventory().items.get(slot)).total();
        return new Ammo(GunLogic.roundsLeft(g.def(), state), spare, capacity(g.def()));
    }

    @Override
    public boolean busy(ServerPlayer p) {
        Gates.Refusal no = Gates.refusal(p, Gates.Activity.FIRE);
        return no == Gates.Refusal.OWN_ACTION || no == Gates.Refusal.SWITCHING || no == Gates.Refusal.OTHERS;
    }

    @Override
    public boolean blocked(ServerPlayer p) {
        return Gates.refusal(p, Gates.Activity.FIRE) == Gates.Refusal.BLOCKED;
    }

    @Override
    public boolean jammed(ServerPlayer p) {
        return p.getMainHandItem().getItem() instanceof GunItem && Guns.state(p.getMainHandItem()).bolt() == Bolt.JAMMED;
    }

    @Override
    public boolean unjam(ServerPlayer p) {
        return GunActions.start(p, GunActions.Kind.UNJAM, -1) == GunActions.Result.STARTED;
    }

    @Override
    public boolean reload(ServerPlayer p) {
        return GunActions.start(p, GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED;
    }

    @Override
    public void cancel(ServerPlayer p) {
        GunActions.cancel(p);
    }

    @Override
    public Result fire(ServerPlayer p) {
        ServerFire.Verdict v = ServerFire.scriptedFire(p);
        return new Result(v == ServerFire.Verdict.FIRED ? Shot.FIRED : v == ServerFire.Verdict.EMPTY ? Shot.EMPTY : Shot.REFUSED,
                v.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public boolean usable(ResourceLocation gun) {
        return BuiltInRegistries.ITEM.containsKey(gun) && BuiltInRegistries.ITEM.get(gun) instanceof GunItem g
                && !GunLogic.internalFeed(g.def()) && !g.def().magazines().isEmpty();
    }

    @Override
    public List<ResourceLocation> guns() {
        return BuiltInRegistries.ITEM.keySet().stream().filter(id -> BuiltInRegistries.ITEM.get(id) instanceof GunItem).sorted().toList();
    }

    @Override
    public String arm(ServerPlayer p, ResourceLocation gunId, int spares, List<ResourceLocation> grenades) {
        Item item = BuiltInRegistries.ITEM.get(gunId);
        if (!(item instanceof GunItem g)) throw new IllegalArgumentException("Not a MineAssault gun: " + gunId);
        GunDef def = g.def();
        if (GunLogic.internalFeed(def) || def.magazines().isEmpty()) {
            throw new IllegalArgumentException("Bots need a detachable-magazine gun: " + gunId);
        }
        ResourceLocation magId = def.magazines().get(0);
        MagazineDef mag = MineAssault.content().magazines().get(magId);
        AmmoVariant round = com.wf.wflib.ammo.api.Ammo.defaultVariant(mag.calibre());
        if (round == null) throw new IllegalStateException("No round variant for calibre " + mag.calibre());
        MagContents full = new MagContents(List.of(new Run(round.id(), mag.capacity())), 1);
        Item magItem = BuiltInRegistries.ITEM.get(magId);
        ItemStack gun = new ItemStack(item);
        Guns.set(gun, Guns.state(gun).withMag(Optional.of(new MagRef(BuiltInRegistries.ITEM.wrapAsHolder(magItem), full)))
                .withChamber(Optional.of(round.id()), Bolt.READY));
        p.getInventory().items.replaceAll(stack -> ItemStack.EMPTY); // main + hotbar; armour stays
        p.getInventory().selected = 0;
        p.setItemInHand(InteractionHand.MAIN_HAND, gun);
        // Reserve grenade hotbar slots before adding magazines so a large kit cannot overwrite its own ammunition.
        for (int i = 0; i < grenades.size() && i < 8; i++) {
            p.getInventory().setItem(8 - i, new ItemStack(BuiltInRegistries.ITEM.get(grenades.get(i))));
        }
        for (int i = 0; i < spares; i++) {
            ItemStack spare = new ItemStack(magItem);
            spare.set(MagazineItems.CONTENTS.get(), full);
            p.getInventory().add(spare);
        }
        return gunId + " + " + spares + "x " + magId + " (" + round.id() + ")";
    }

    private static int capacity(GunDef def) {
        MagazineDef mag = MineAssault.content().magazines().get(def.magazines().get(0));
        return mag == null ? 30 : mag.capacity();
    }
}
