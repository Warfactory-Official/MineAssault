package com.wf.mineassault.gun.client;

import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.client.GunAudio;
import com.wf.mineassault.gun.LoadEnded;
import com.wf.mineassault.gun.LoadMag;
import com.wf.mineassault.gun.MagLoad;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.PackingSound;
import com.wf.mineassault.gun.StopMagLoad;
import com.wf.mineassault.gun.UnloadMag;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.client.AmmoGlyph;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.ColorProp;
import com.wf.wflib.ui.api.NumProp;
import com.wf.wflib.ui.api.Signals;
import com.wf.wflib.ui.api.Subject;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.UiHud;
import com.wf.wflib.ui.api.UiInstance;
import com.wf.wflib.ui.api.UiLayouts;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.wflib.ui.api.widget.Align;
import com.wf.wflib.ui.api.widget.Box;
import com.wf.wflib.ui.api.widget.Point;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.wf.wflib.ui.api.Ui.*;

/**
 * Client of {@link MagLoad}. Use key with a magazine in main hand reaching the off-hand pass (no block / entity took the
 * click): held {@link #HOLD_TICKS} => {@link LoadWheel}; tap => quick load (calibre's last preset, else first carried
 * kind); press while loading => stop. Session predicted until {@link LoadEnded}; walking x{@link #WALK}; any screen but
 * {@link LoadBench} stops it.
 */
public final class MagLoadClient {
    static final int HOLD_TICKS = Math.round(MagSelect.HOLD_S * 20);
    /** Vanilla item-use input factor. */
    private static final float WALK = 0.2F;
    static final ResourceLocation HUD = MineAssault.id("mag_load");
    static final String INK = "#FFF2F2EA";
    static final String DIM = "#FFC8C8C0";
    static final String ACCENT = "#FFA9D46C";
    static final String ALERT = "#FFE0A030";
    static final String SEGMENT = "#98101410";
    static final String HOVER = "#E04A5448";

    /** Predicted session; {@code preset} null = unload; {@code from}: rounds at start. */
    public record Active(int seq, @Nullable LoadPreset preset, int ticks, int slot, Item item, int from) {
    }

    public static final Subject<Active> SUBJECT = Subject.register("mag_load", Active.class, MagLoadClient::shown);

    /** Per calibre: last preset loaded; last one with a mix. */
    private static final Map<ResourceLocation, LoadPreset> LAST = new HashMap<>();
    private static final Map<ResourceLocation, LoadPreset> MIX = new HashMap<>();
    @Nullable
    private static Active active;
    private static int seq;
    private static int clock;
    /** Tick the round in hand began: start, or the last seated round seen. */
    private static int roundFrom;
    private static int seen;
    /** Rounds still to move, the one in hand included; per tick. */
    private static int left;
    private static double serverSeconds = ServerConfig.DEFAULT_MAG_LOAD_SECONDS;
    private static int holdFrom = -1;
    /** Press spent (stop, wheel): ignored until the key is up. */
    private static boolean swallow;
    private static UiInstance hud;
    private static List<AmmoVariant> next = List.of();

    private MagLoadClient() {
    }

    @Nullable
    public static Active active() {
        return active;
    }

    @Nullable
    private static Active shown() {
        LocalPlayer p = Minecraft.getInstance().player;
        return active == null || p == null || p.getMainHandItem().getItem() != active.item ? null : active;
    }

    @Nullable
    static LoadPreset last(ResourceLocation calibre) {
        return LAST.get(calibre);
    }

    @Nullable
    static LoadPreset lastMix(ResourceLocation calibre) {
        return MIX.get(calibre);
    }

    static int roundTicks(ItemStack mag, boolean unload) {
        return MagLoad.roundTicks(mag, serverSeconds, unload);
    }

    /** Distinct kinds {@code m} accepts in the inventory, off hand first; creative: then every other one. */
    static List<ResourceLocation> carried(Player p, Magazine m) {
        Inventory inv = p.getInventory();
        List<ResourceLocation> out = new ArrayList<>();
        for (int i = -1; i < inv.items.size(); i++) {
            AmmoVariant v = AmmoItems.variantOf(i < 0 ? inv.offhand.getFirst() : inv.items.get(i));
            if (v != null && m.accepts(v) && !out.contains(v.id())) {
                out.add(v.id());
            }
        }
        if (MagLoad.instant(p)) {
            for (AmmoVariant v : Ammo.variantsOf(m.calibre())) {
                if (m.accepts(v) && !out.contains(v.id())) {
                    out.add(v.id());
                }
            }
        }
        return out;
    }

    static String name(ResourceLocation round) {
        AmmoVariant v = Ammo.variant(round);
        return v == null ? round.getPath() : v.name();
    }

    static String mixLabel(LoadPreset p) {
        LoadPreset.Mix m = p.mix();
        return Component.translatable(m.pattern() == LoadPreset.Pattern.EVERY_NTH ? "gui.mineassault.load.every_nth"
                : "gui.mineassault.load.last_n", name(m.round()), m.count()).getString();
    }

    /** Round in hand, 0 -> 1. */
    public static float progress(float pt) {
        return active == null ? 0 : Math.min(1, (clock - roundFrom + pt) / active.ticks());
    }

    static float leftSeconds(float pt) {
        return active == null ? 0 : Math.max(0, left * active.ticks() - (clock - roundFrom + pt)) / 20;
    }

    /** Whole session, round in hand included. */
    static float runFraction(float pt) {
        if (active == null) {
            return 0;
        }
        int moved = Math.abs(seen - active.from);
        return (moved + progress(pt)) / Math.max(1, moved + left);
    }

    static void load(LocalPlayer p, LoadPreset preset) {
        if (refused(p, preset)) {
            return;
        }
        ResourceLocation calibre = ((Magazine) p.getMainHandItem().getItem()).calibre();
        LAST.put(calibre, preset);
        if (preset.mix() != null) {
            MIX.put(calibre, preset);
        }
        begin(p, preset);
        PacketDistributor.sendToServer(LoadMag.of(seq, preset));
    }

    static void unload(LocalPlayer p) {
        if (!refused(p, null)) {
            begin(p, null);
            PacketDistributor.sendToServer(new UnloadMag(seq));
        }
    }

    static void stop() {
        if (active != null) {
            active = null;
            PacketDistributor.sendToServer(new StopMagLoad());
        }
    }

    private static boolean refused(LocalPlayer p, @Nullable LoadPreset preset) {
        String no = MagLoad.refusal(p, preset);
        if (no != null) {
            p.displayClientMessage(Component.translatable("mineassault.load.refused." + no), true);
        }
        return no != null;
    }

    private static void begin(LocalPlayer p, @Nullable LoadPreset preset) {
        ItemStack mag = p.getMainHandItem();
        if (MagLoad.instant(p)) {
            seq++;
            seatedSound(p, mag, preset == null, 0);
            return;
        }
        seen = MagFill.contents(mag).total();
        active = new Active(++seq, preset, roundTicks(mag, preset == null), p.getInventory().selected, mag.getItem(),
                seen);
        roundFrom = clock;
        track(p, mag);
    }

    private static void quick(LocalPlayer p) {
        if (!(p.getMainHandItem().getItem() instanceof Magazine m)) {
            return;
        }
        LoadPreset preset = LAST.get(m.calibre());
        if (preset == null || MagLoad.refusal(p, preset) != null) {
            List<ResourceLocation> kinds = carried(p, m);
            preset = kinds.isEmpty() ? preset : LoadPreset.of(kinds.getFirst());
        }
        if (preset == null) {
            p.displayClientMessage(Component.translatable("mineassault.load.refused.no_rounds"), true);
            return;
        }
        load(p, preset);
    }

    public static void onEnded(LoadEnded e) {
        if (active != null && active.seq == e.seq()) {
            active = null;
        }
    }

    static void onRules(ServerRulesEvent r) {
        serverSeconds = r.magLoadSeconds();
    }

    static void reset() {
        active = null;
        holdFrom = -1;
        swallow = false;
    }

    static void onInteract(InputEvent.InteractionKeyMappingTriggered e) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !e.isUseItem() || e.getHand() != InteractionHand.OFF_HAND
                || !(p.getMainHandItem().getItem() instanceof Magazine)) {
            return;
        }
        e.setCanceled(true);
        e.setSwingHand(false);
        if (swallow || holdFrom >= 0) {
            return;
        }
        if (active != null) {
            stop();
            swallow = true;
        } else {
            holdFrom = clock;
        }
    }

    static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) {
            reset();
            return;
        }
        clock++;
        if (!mc.options.keyUse.isDown()) {
            if (holdFrom >= 0 && mc.screen == null) {
                quick(p);
            }
            holdFrom = -1;
            swallow = false;
        } else if (holdFrom >= 0 && clock - holdFrom >= HOLD_TICKS) {
            holdFrom = -1;
            swallow = true;
            if (mc.screen == null && p.getMainHandItem().getItem() instanceof Magazine) {
                LoadWheel.open(p);
            }
        }
        if (active == null) {
            return;
        }
        ItemStack mag = p.getMainHandItem();
        if (p.getInventory().selected != active.slot || mag.getItem() != active.item) {
            active = null;
            return;
        }
        track(p, mag);
        sound(p, mag);
    }

    /** At the contact inside this tick; the others hear the server's. */
    private static void sound(LocalPlayer p, ItemStack mag) {
        boolean unload = active.preset == null;
        float at = (unload ? PackingSound.OUT : PackingSound.SEATED) * active.ticks - (clock - roundFrom);
        if (at >= 0 && at < 1 && left > 0) {
            seatedSound(p, mag, unload, at / 20);
        }
    }

    private static void seatedSound(LocalPlayer p, ItemStack mag, boolean unload, float delay) {
        GunAudio.at(GunAudio.Kind.ACTION, GunAudio.point(PackingSound.of(mag, unload), p.getX(), p.getEyeY() - 0.2,
                p.getZ()), delay, "packing");
    }

    private static void track(LocalPlayer p, ItemStack mag) {
        Magazine m = (Magazine) mag.getItem();
        MagContents c = MagFill.contents(mag);
        if (c.total() != seen) {
            seen = c.total();
            roundFrom = clock;
        }
        LoadPreset preset = active.preset;
        ResourceLocation k = preset == null ? c.top() : MagLoad.next(c, preset, m.perLink());
        AmmoVariant v = k == null ? null : Ammo.variant(k);
        next = v == null ? List.of() : List.of(v);
        left = preset == null ? c.total() : MagLoad.plan(c, preset, m.perLink(), new PlayerRounds(p)).kinds().size();
    }

    static void onMovementInput(MovementInputUpdateEvent e) {
        if (active != null && !e.getEntity().isPassenger()) {
            Input in = e.getInput();
            in.leftImpulse *= WALK;
            in.forwardImpulse *= WALK;
        }
    }

    static void onScreenOpening(ScreenEvent.Opening e) {
        if (!(e.getNewScreen() instanceof LoadBench)) {
            stop();
        }
    }

    private static float pt() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    private static MagContents contents() {
        return MagFill.contents(Minecraft.getInstance().player.getMainHandItem());
    }

    private static int capacity() {
        ItemStack mag = Minecraft.getInstance().player.getMainHandItem();
        return MagFill.contents(mag).capacity(((Magazine) mag.getItem()).perLink());
    }

    public static void register() {
        Signals.num(SUBJECT, "rounds", a -> contents().total());
        Signals.num(SUBJECT, "capacity", a -> capacity());
        Signals.bool(SUBJECT, "unload", a -> a.preset == null);
        Signals.num(SUBJECT, "progress", a -> progress(pt()));
        Signals.num(SUBJECT, "left_s", a -> leftSeconds(pt()));
        Signals.num(SUBJECT, "fill", a -> (contents().total() - (a.preset == null ? progress(pt()) : 0)) / capacity());
        Signals.num(SUBJECT, "ghost", a -> (contents().total() + (a.preset == null ? 0 : progress(pt()))) / capacity());
        Signals.text(SUBJECT, "kind", 32, a -> next.isEmpty() ? "" : next.getFirst().name());
        Signals.items(SUBJECT, "next", a -> next, AmmoGlyph.VARIANT);
        UiLayouts.register(layout(HUD, when("mag_load.present", place("ui.width / 2 + 16", "ui.height / 2 - 15",
                Point.TOP_LEFT, new Box(SEGMENT, "0", 0, 0, 4, 4, 0, 0, Point.TOP_LEFT, row(5, Align.START,
                        new Ghost(30, "mag_load.fill", "mag_load.ghost", "mag_load.unload ? " + ALERT + " : " + ACCENT),
                        column(2, Align.START,
                                row(4, Align.END, text("{mag_load.rounds}/{mag_load.capacity}", INK, true, "1"),
                                        text("{mag_load.left_s|.1} s", DIM, true, "0.7")),
                                row(2, Align.CENTER, repeat("mag_load.next", false, 1, new AmmoGlyph(7, "1")),
                                        when("mag_load.unload",
                                                text("{tr:hud.mineassault.load.unloading}", DIM, true, "0.7"),
                                                text("{mag_load.kind}", DIM, true, "0.7"))),
                                bar(50, 2, "mag_load.progress", ACCENT, "#80000000"),
                                keyHint("true", "{tr:hud.mineassault.hint.load_stop}", false, "key.use"))))))));
        UiHud.addSource(UiHud.Layer.MAIN, HUD, 0, out -> {
            if (shown() == null || Minecraft.getInstance().screen instanceof LoadBench) {
                return;
            }
            if (hud == null || !hud.current()) {
                hud = UiLayouts.get(HUD).instantiate();
            }
            out.add(hud);
        });
        LoadWheel.register();
        LoadBench.register();
    }

    /**
     * Main-hand magazine silhouette ({@link MagShape}), {@code h} tall: bright to {@code fill}, {@code ghostColor} on to
     * {@code ghost} (fractions of capacity).
     */
    public record Ghost(float h, String fill, String ghost, String ghostColor) implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            NumProp lo = binder.num(fill);
            NumProp hi = binder.num(ghost);
            ColorProp tint = binder.color(ghostColor);
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                    width = h * GunHud.MAG_W / GunHud.MAG_H;
                    height = h;
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float hh) {
                    LocalPlayer p = Minecraft.getInstance().player;
                    if (p == null) {
                        return;
                    }
                    Item item = p.getMainHandItem().getItem();
                    float[] shape = item instanceof PackMagazineItem m ? MagShape.of(m.def()) : MagShape.BOX;
                    float f = Math.clamp(lo.getFloat(ev), 0, 1);
                    Canvas c = ev.canvas;
                    GunHud.draw(c, shape, x, y, width, height, f, Math.clamp(hi.getFloat(ev), f, 1),
                            tint.get(ev) & 0xFFFFFF, 1);
                }
            };
        }
    }
}
