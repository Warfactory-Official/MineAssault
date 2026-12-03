package com.wf.mineassault.attach;

import com.wf.wflib.magazine.api.PlayerRounds;

import com.wf.mineassault.gun.CommandBudget;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Parts;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.Underbarrel;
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
        if ((editsTree || under) && GunActions.busy(p)
                || (under || t.op() == GunTune.Op.LIGHT) && !TOGGLES.take(p)) {
            return Fit.Refusal.BUSY;
        }
        if ((editsTree || under) && Gates.blocked(p)) {
            return Fit.Refusal.BLOCKED;
        }
        Result r = switch (t.op()) {
            case FIT -> fit(p.getInventory(), def, s, t.path(), t.a(), t.b());
            case SPAWN -> p.hasInfiniteMaterials() ? spawn(def, s, t.path(), t.a(), t.b()) : no(Fit.Refusal.NO_ITEM);
            case REMOVE -> remove(p, def, s, t.path());
            case SLIDE -> slide(def, s, t.path(), t.a());
            case SIGHT -> t.a() >= 0 && t.a() < Sights.list(def, s).size() ? ok(s.withSight(t.a()))
                    : no(Fit.Refusal.NO_SIGHT);
            case ZERO -> zero(def, s, t.path(), t.a());
            case MAGNIFIER -> magnifier(s, t.a() != 0);
            case SENSOR -> sensor(s, t.path(), t.a());
            case RANGE -> range(s, t.path(), t.a());
            case LIGHT -> WeaponLight.fitted(def, s) ? ok(s.withLight(t.a() != 0).withLaserOff(t.b() != 0))
                    : no(Fit.Refusal.NO_LIGHT);
            case UNDER -> t.a() == 0 || Underbarrel.path(s.attachments()) != null ? ok(s.withUnder(t.a() != 0))
                    : no(Fit.Refusal.NO_WEAPON);
            case CHEEK -> t.a() >= 0 && t.a() < def.cheekNotches() ? ok(s.withCheek(t.a())) : no(Fit.Refusal.RAIL_RANGE);
        };
        if (r.refusal == null) {
            Guns.set(gun, r.state);
            if (r.state.under() != s.under()) {
                ServerGunFx.action(p, r.state.under() ? GunAction.SWITCH_IN : GunAction.SWITCH_OUT);
            }
        }
        return r.refusal;
    }

    private record Result(@Nullable GunState state, @Nullable Fit.Refusal refusal) {
    }

    private static Result ok(GunState s) {
        return new Result(s, null);
    }

    private static Result no(Fit.Refusal r) {
        return new Result(null, r);
    }

    static Result fit(Inventory inv, GunDef def, GunState s, List<Slot> path, int invSlot, int notch) {
        if (path.isEmpty() || invSlot < -1 || invSlot >= inv.items.size()) {
            return no(Fit.Refusal.NO_ITEM);
        }
        ItemStack st = invSlot < 0 ? inv.offhand.getFirst() : inv.items.get(invSlot);
        if (!(st.getItem() instanceof AttachmentItem a)) {
            return no(Fit.Refusal.NO_ITEM);
        }
        Fit.Refusal why = Fit.check(def, s.attachments(), path, a.def(), notch, false);
        if (why != null) {
            return no(why);
        }
        Mount m = Mount.of(st.getItemHolder(), Tree.slot(def, s.attachments(), path).rail() == null ? 0 : notch);
        AttachmentDef.Durability d = a.def().durability();
        if (d != null) {
            m = m.withUsed(d.dp() - Parts.dp(st, d.dp())).withDirt(Parts.dirt(st));
        }
        st.shrink(1);
        inv.setChanged();
        return ok(s.withAttachments(Tree.with(s.attachments(), path, m)));
    }

    static Result spawn(GunDef def, GunState s, List<Slot> path, int itemId, int notch) {
        if (path.isEmpty() || !(BuiltInRegistries.ITEM.byId(itemId) instanceof AttachmentItem a)) {
            return no(Fit.Refusal.NO_ITEM);
        }
        Fit.Refusal why = Fit.check(def, s.attachments(), path, a.def(), notch, false);
        if (why != null) {
            return no(why);
        }
        Mount m = Mount.of(BuiltInRegistries.ITEM.wrapAsHolder(a), Tree.slot(def, s.attachments(), path).rail() == null ? 0 : notch);
        return ok(s.withAttachments(Tree.with(s.attachments(), path, m)));
    }

    /** Mount + everything on it back to the inventory. */
    static Result remove(ServerPlayer p, GunDef def, GunState s, List<Slot> path) {
        Mount m = path.isEmpty() ? null : Tree.mount(s.attachments(), path);
        if (m == null) {
            return no(Fit.Refusal.EMPTY);
        }
        give(p, m);
        GunState out = s.withAttachments(Tree.with(s.attachments(), path, null));
        out = Sights.magnifiable(out) ? out : out.withMagnifier(false);
        out = Underbarrel.path(out.attachments()) != null ? out : out.withUnder(false);
        return ok(WeaponLight.fitted(def, out) ? out : out.withLight(false).withLaserOff(false));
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

    static Result slide(GunDef def, GunState s, List<Slot> path, int notch) {
        Mount m = path.isEmpty() ? null : Tree.mount(s.attachments(), path);
        if (m == null) {
            return no(Fit.Refusal.EMPTY);
        }
        if (Tree.slot(def, s.attachments(), path).rail() == null) {
            return no(Fit.Refusal.NOT_RAIL);
        }
        Fit.Refusal why = Fit.check(def, s.attachments(), path, m.def(), notch, true);
        if (why != null) {
            return no(why);
        }
        Map<Slot, Mount> tree = Tree.with(s.attachments(), path, m.withNotch(notch));
        return ok(s.withTree(tree));
    }

    static Result zero(GunDef def, GunState s, List<Slot> path, int zero) {
        if (path.isEmpty()) {
            return zero >= 0 && zero < def.ads().zeros().size() ? ok(s.withIronZero(zero)) : no(Fit.Refusal.NO_ZERO);
        }
        Mount m = Tree.mount(s.attachments(), path);
        AttachmentDef.Sight sight = m == null ? null : m.def().sight();
        List<Float> zeros = m != null && m.def().weapon() != null ? m.def().weapon().ads().zeros()
                : sight == null ? null : sight.zeros();
        if (zeros == null) {
            return no(Fit.Refusal.NO_SIGHT);
        }
        if (zero < 0 || zero >= zeros.size()) {
            return no(Fit.Refusal.NO_ZERO);
        }
        Map<Slot, Mount> tree = Tree.with(s.attachments(), path, m.withZero(zero));
        return ok(s.withTree(tree));
    }

    /** Active rangefinder of the mount at {@code path}; {@code metres} in {@code [1, maxRange]}. */
    static Result range(GunState s, List<Slot> path, int metres) {
        Mount m = path.isEmpty() ? null : Tree.mount(s.attachments(), path);
        AttachmentDef.Rangefinder r = m == null ? null : m.def().rangefinder();
        if (r == null || !r.active() || metres < 1 || metres > r.maxRange()) {
            return no(Fit.Refusal.NO_RANGEFINDER);
        }
        return ok(s.withTree(Tree.with(s.attachments(), path, m.withRange(metres))));
    }

    static Result sensor(GunState s, List<Slot> path, int sensor) {
        Mount m = path.isEmpty() ? null : Tree.mount(s.attachments(), path);
        if (m == null || sensor < 0 || sensor > m.def().sensors().size() || m.def().sensors().isEmpty()) {
            return no(Fit.Refusal.NO_SENSOR);
        }
        return ok(s.withTree(Tree.with(s.attachments(), path, m.withSensor(sensor))));
    }

    static Result magnifier(GunState s, boolean up) {
        return Sights.magnifiable(s) ? ok(s.withMagnifier(up)) : no(Fit.Refusal.NO_MAGNIFIER);
    }
}
