package com.wf.mineassault.attach;

import com.wf.wflib.magazine.api.PlayerRounds;

import com.wf.mineassault.gun.CommandBudget;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Parts;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Server side of {@link GunTune}: every change re-checked here; the client's own check is a preview. */
public final class AttachServer {
    /** LIGHT / UNDER: above OS key repeat (clicks; <= ~2.5 / tick). */
    private static final CommandBudget TOGGLES = new CommandBudget(4, 40);

    private AttachServer() {
    }

    /** Null => applied. */
    @Nullable
    public static Fit.Refusal handle(ServerPlayer p, GunTune t) {
        ItemStack gun = p.getMainHandItem();
        if (!(gun.getItem() instanceof GunItem g) || Gates.inactive(p)) {
            return Fit.Refusal.NO_GUN;
        }
        GunDef def = g.def();
        GunState s = Guns.state(gun);
        boolean editsTree = t.op() == GunTune.Op.FIT || t.op() == GunTune.Op.SPAWN || t.op() == GunTune.Op.REMOVE || t.op() == GunTune.Op.SLIDE;
        boolean under = t.op() == GunTune.Op.UNDER;
        Gates.Refusal no = editsTree || under ? Gates.refusal(p, Gates.Activity.TUNE) : null;
        if (no != null) {
            return switch (no) {
                case INACTIVE -> Fit.Refusal.NO_GUN;
                case BLOCKED -> Fit.Refusal.BLOCKED;
                case OWN_ACTION, SWITCHING, OTHERS -> Fit.Refusal.BUSY;
            };
        }
        if ((under || t.op() == GunTune.Op.LIGHT) && !TOGGLES.take(p)) {
            return Fit.Refusal.BUSY;
        }
        Loadout.Result r = switch (t.op()) {
            case FIT -> fit(p.getInventory(), def, s, t.path(), t.a(), t.b());
            case SPAWN -> p.hasInfiniteMaterials() ? spawn(def, s, t.path(), t.a(), t.b())
                    : Loadout.no(Fit.Refusal.NO_ITEM);
            case REMOVE -> remove(p, def, s, t.path());
            case SLIDE -> Loadout.slide(def, s, t.path(), t.a());
            case SIGHT -> Loadout.sight(def, s, t.a());
            case ZERO -> Loadout.zero(def, s, t.path(), t.a());
            case MAGNIFIER -> Loadout.magnifier(s, t.a() != 0);
            case SENSOR -> Loadout.sensor(s, t.path(), t.a());
            case RANGE -> Loadout.range(s, t.path(), t.a());
            case LIGHT -> Loadout.light(def, s, t.a() != 0, t.b() != 0);
            case UNDER -> Loadout.under(s, t.a() != 0);
            case CHEEK -> Loadout.cheek(def, s, t.a());
        };
        if (r.refusal() == null) {
            Guns.set(gun, r.state());
            if (r.state().under() != s.under()) {
                ServerGunFx.action(p, r.state().under() ? GunAction.SWITCH_IN : GunAction.SWITCH_OUT);
            }
        }
        return r.refusal();
    }

    static Loadout.Result fit(Inventory inv, GunDef def, GunState s, List<Slot> path, int invSlot, int notch) {
        if (invSlot < -1 || invSlot >= inv.items.size()) {
            return Loadout.no(Fit.Refusal.NO_ITEM);
        }
        ItemStack st = invSlot < 0 ? inv.offhand.getFirst() : inv.items.get(invSlot);
        if (!(st.getItem() instanceof AttachmentItem a)) {
            return Loadout.no(Fit.Refusal.NO_ITEM);
        }
        Mount m = Mount.of(st.getItemHolder(), notch);
        AttachmentDef.Durability d = a.def().durability();
        if (d != null) {
            m = m.withUsed(d.dp() - Parts.dp(st, d.dp())).withDirt(Parts.dirt(st));
        }
        Loadout.Result r = Loadout.attach(def, s, path, m);
        if (r.refusal() == null) {
            st.shrink(1);
            inv.setChanged();
        }
        return r;
    }

    static Loadout.Result spawn(GunDef def, GunState s, List<Slot> path, int itemId, int notch) {
        if (!(BuiltInRegistries.ITEM.byId(itemId) instanceof AttachmentItem a)) {
            return Loadout.no(Fit.Refusal.NO_ITEM);
        }
        return Loadout.attach(def, s, path, Mount.of(BuiltInRegistries.ITEM.wrapAsHolder(a), notch));
    }

    /** Mount + everything on it back to the inventory. */
    static Loadout.Result remove(ServerPlayer p, GunDef def, GunState s, List<Slot> path) {
        Loadout.Result r = Loadout.detach(def, s, path);
        if (r.refusal() == null) {
            give(p, Tree.mount(s.attachments(), path));
        }
        return r;
    }

    /** Mount items (dp left on worn ones) + underbarrel rounds (chamber included). */
    private static void give(ServerPlayer p, Mount m) {
        ItemStack st = new ItemStack(m.item());
        AttachmentDef.Durability d = m.def().durability();
        if (d != null && m.used() > 0) {
            st.set(Parts.DP.get(), Math.max(0, d.dp() - m.used()));
        }
        if (d != null && m.dirt() > 0) {
            st.set(Parts.DIRT.get(), m.dirt());
        }
        p.getInventory().placeItemBackInInventory(st);
        new PlayerRounds(p).give(m.rounds().runs());
        m.chamber().ifPresent(r -> new PlayerRounds(p).give(r, 1));
        m.children().values().forEach(c -> give(p, c));
    }
}
