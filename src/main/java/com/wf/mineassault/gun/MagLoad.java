package com.wf.mineassault.gun;

import com.wf.mineassault.pack.ServerConfig;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.MagazineItems;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.magazine.api.RoundStore;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Timed load / unload of the main-hand magazine, one round per {@link #roundTicks} seated as it elapses: stopped =>
 * seated rounds stay. Preset null = unload. Creative: at once, any kind, old contents replaced.
 */
public final class MagLoad {
    public enum End {
        /** Full (load), empty (unload). */
        DONE,
        /** Next round's kind gone from the inventory. */
        OUT,
        REQUESTED,
        /** Main-hand magazine left: hotbar, drop, swap. */
        MOVED,
        SPRINT,
        HURT,
        INACTIVE
    }

    private static final class Session {
        final ServerPlayer player;
        final int seq;
        final int slot;
        final ItemStack mag;
        @Nullable
        final LoadPreset preset;
        final int ticks;
        final int from;
        int elapsed;

        Session(ServerPlayer player, int seq, ItemStack mag, @Nullable LoadPreset preset) {
            this.player = player;
            this.seq = seq;
            this.slot = player.getInventory().selected;
            this.mag = mag;
            this.preset = preset;
            this.ticks = roundTicks(mag, ServerConfig.MAG_LOAD_SECONDS.get(), preset == null);
            this.from = MagFill.contents(mag).total();
        }
    }

    private static final RoundStore ENDLESS = new RoundStore() {
        @Override
        @Nullable
        public ResourceLocation first(Predicate<AmmoVariant> ok) {
            return null;
        }

        @Override
        public int count(ResourceLocation round) {
            return Integer.MAX_VALUE;
        }

        @Override
        public int take(ResourceLocation round, int n) {
            return n;
        }

        @Override
        public void give(ResourceLocation round, int n) {
        }
    };

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    private MagLoad() {
    }

    public static boolean instant(Player p) {
        return p.getAbilities().instabuild;
    }

    /** What {@code p} loads from and unloads to. */
    public static RoundStore rounds(Player p) {
        return instant(p) ? ENDLESS : new PlayerRounds(p);
    }

    /** Contents a load by {@code p} starts on. */
    public static MagContents base(Player p, MagContents c) {
        return instant(p) ? new MagContents(List.of(), c.links()) : c;
    }

    public static int ticks(double seconds) {
        return Math.max(1, (int) Math.round(seconds * 20));
    }

    /** Pack magazine's {@code loadSecondsPerRound}, else {@code serverSeconds}; unload half. */
    public static int roundTicks(ItemStack mag, double serverSeconds, boolean unload) {
        float own = mag.getItem() instanceof PackMagazineItem m ? m.def().loadSecondsPerRound() : 0;
        return ticks((own > 0 ? own : serverSeconds) * (unload ? 0.5 : 1));
    }

    /** Next round on top by {@code preset}; null => full. */
    @Nullable
    public static ResourceLocation next(MagContents c, LoadPreset preset, int perLink) {
        return c.free(perLink) == 0 ? null : preset.roundAt(c.total() + 1);
    }

    /** One round in ({@code preset}) or out (null) through {@code store}; null => none moved. */
    @Nullable
    public static MagContents step(MagContents c, @Nullable LoadPreset preset, int perLink, RoundStore store) {
        if (preset == null) {
            ResourceLocation top = c.top();
            if (top == null) {
                return null;
            }
            store.give(top, 1);
            return c.pop();
        }
        ResourceLocation k = next(c, preset, perLink);
        return k == null || store.take(k, 1) == 0 ? null : c.loadTop(k, 1, perLink);
    }

    /** A further {@link #step} moves a round. */
    public static boolean more(MagContents c, @Nullable LoadPreset preset, int perLink, RoundStore store) {
        if (preset == null) {
            return !c.isEmpty();
        }
        ResourceLocation k = next(c, preset, perLink);
        return k != null && store.count(k) > 0;
    }

    /** Rounds {@code preset} would seat from the store, bottom-up; {@code shortOf}: kind that ends it before full. */
    public record Plan(List<ResourceLocation> kinds, @Nullable ResourceLocation shortOf) {
    }

    public static Plan plan(MagContents c, LoadPreset preset, int perLink, RoundStore store) {
        Map<ResourceLocation, Integer> avail = new HashMap<>();
        List<ResourceLocation> kinds = new ArrayList<>();
        for (int p = c.total() + 1; p <= c.capacity(perLink); p++) {
            ResourceLocation k = preset.roundAt(p);
            int a = avail.computeIfAbsent(k, store::count);
            if (a == 0) {
                return new Plan(kinds, k);
            }
            avail.put(k, a - 1);
            kinds.add(k);
        }
        return new Plan(kinds, null);
    }

    /** {@code mineassault.load.refused.<key>}; null => may start. */
    @Nullable
    public static String refusal(Player p, @Nullable LoadPreset preset) {
        ItemStack mag = p.getMainHandItem();
        if (Gates.inactive(p)) {
            return "inactive";
        }
        if (!(mag.getItem() instanceof Magazine m)) {
            return "no_magazine";
        }
        if (p.isSprinting() && !instant(p)) {
            return "sprinting";
        }
        MagContents c = MagFill.contents(mag);
        if (preset == null) {
            return c.isEmpty() ? "empty" : null;
        }
        if (!MagFill.fits(m, preset.primary()) || preset.mix() != null && !MagFill.fits(m, preset.mix().round())) {
            return "calibre";
        }
        c = base(p, c);
        if (c.free(m.perLink()) == 0) {
            return "full";
        }
        return more(c, preset, m.perLink(), rounds(p)) ? null : "no_rounds";
    }

    /** Use with a magazine never reaches the item: hold / tap are {@code MagLoadClient}'s. */
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem e) {
        if (e.getItemStack().getItem() instanceof Magazine) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.PASS);
        }
    }

    public static void start(ServerPlayer p, int seq, @Nullable LoadPreset preset) {
        SESSIONS.remove(p.getUUID());
        String no = refusal(p, preset);
        if (no != null) {
            PacketDistributor.sendToPlayer(p, new LoadEnded(seq));
            p.displayClientMessage(Component.translatable("mineassault.load.refused." + no), true);
            return;
        }
        if (instant(p)) {
            loadNow(p, preset);
            return;
        }
        SESSIONS.put(p.getUUID(), new Session(p, seq, p.getMainHandItem(), preset));
    }

    private static void loadNow(ServerPlayer p, @Nullable LoadPreset preset) {
        ItemStack mag = p.getMainHandItem();
        int perLink = ((Magazine) mag.getItem()).perLink();
        MagContents old = MagFill.contents(mag);
        MagContents c = base(p, old);
        if (preset != null) {
            c = c.load(preset, c.free(perLink), perLink);
        }
        mag.set(MagazineItems.CONTENTS.get(), c);
        playSeated(p, mag, preset == null);
        p.displayClientMessage(preset == null
                ? Component.translatable("mineassault.load.end.unloaded", 0, 0, "−" + old.total())
                : Component.translatable("mineassault.load.end.done", c.total(), c.capacity(perLink), kinds(preset)), true);
    }

    private static Component kinds(LoadPreset preset) {
        Component primary = AmmoItems.stack(preset.primary(), 1).getHoverName();
        return preset.mix() == null ? primary : Component.empty().append(primary).append(" + ")
                .append(AmmoItems.stack(preset.mix().round(), 1).getHoverName());
    }

    private static void playSeated(ServerPlayer p, ItemStack mag, boolean unload) {
        SoundSpec sound = PackingSound.of(mag, unload);
        p.playSound(SoundEvent.createFixedRangeEvent(sound.event(), sound.range()), sound.volume(), 1);
    }

    public static void stop(ServerPlayer p, End why) {
        Session s = SESSIONS.remove(p.getUUID());
        if (s != null) {
            end(s, why);
        }
    }

    private static void end(Session s, End why) {
        PacketDistributor.sendToPlayer(s.player, new LoadEnded(s.seq));
        if (why == End.INACTIVE || s.mag.isEmpty()) {
            return;
        }
        Magazine m = (Magazine) s.mag.getItem();
        MagContents c = MagFill.contents(s.mag);
        int delta = c.total() - s.from;
        ResourceLocation gone = why == End.OUT && s.preset != null ? next(c, s.preset, m.perLink()) : null;
        Component kind = gone == null ? Component.empty() : AmmoItems.stack(gone, 1).getHoverName();
        String key = s.preset == null && why == End.DONE ? "unloaded" : why.name().toLowerCase(Locale.ROOT);
        s.player.displayClientMessage(Component.translatable("mineassault.load.end." + key, c.total(),
                c.capacity(m.perLink()), (delta < 0 ? "−" : "+") + Math.abs(delta), kind), true);
    }

    public static void onServerTick(ServerTickEvent.Post e) {
        for (Iterator<Session> it = SESSIONS.values().iterator(); it.hasNext(); ) {
            Session s = it.next();
            End why = tick(s);
            if (why != null) {
                it.remove();
                end(s, why);
            }
        }
    }

    @Nullable
    private static End tick(Session s) {
        ServerPlayer p = s.player;
        if (p.isRemoved() || Gates.inactive(p)) {
            return End.INACTIVE;
        }
        if (p.getInventory().selected != s.slot || p.getMainHandItem() != s.mag || s.mag.isEmpty()) {
            return End.MOVED;
        }
        if (p.isSprinting()) {
            return End.SPRINT;
        }
        if (++s.elapsed < s.ticks) {
            return null;
        }
        s.elapsed = 0;
        int perLink = ((Magazine) s.mag.getItem()).perLink();
        RoundStore store = new PlayerRounds(p);
        MagContents c = step(MagFill.contents(s.mag), s.preset, perLink, store);
        if (c != null) {
            s.mag.set(MagazineItems.CONTENTS.get(), c);
            playSeated(p, s.mag, s.preset == null);
        } else {
            c = MagFill.contents(s.mag);
        }
        if (more(c, s.preset, perLink, store)) {
            return null;
        }
        return s.preset == null || c.free(perLink) == 0 ? End.DONE : End.OUT;
    }

    public static void onDamage(LivingDamageEvent.Post e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            stop(p, End.HURT);
        }
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        SESSIONS.remove(e.getEntity().getUUID());
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        SESSIONS.clear();
    }

    public static boolean running(Player p) {
        return SESSIONS.containsKey(p.getUUID());
    }
}
