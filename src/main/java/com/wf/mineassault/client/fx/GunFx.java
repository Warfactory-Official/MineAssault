package com.wf.mineassault.client.fx;

import com.norwood.ahf.config.AhfConfig;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.third.ThirdPersonAnim;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.GunEvent;
import com.wf.mineassault.net.GunSound;
import com.wf.mineassault.net.HitConfirm;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RoundDef;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Client gun FX per shooter entity: action sounds on their cue times, third-person body clips, muzzle FX
 * ({@link MuzzleFx}), fire tails. Local player: {@code LocalGun} calls in (prediction); others: {@link GunEvent}.
 * Client thread; time = client ticks. Others' sounds start after their travel time ({@link GunAudio}).
 */
public final class GunFx {
    private record Cue(int entity, float at, GunDef.Sound sound) {
    }

    private static final List<Cue> CUES = new ArrayList<>();
    /** Others' events + sounds, held until the view tick ({@code lagCompInterpTicks} behind) reaches their stamp. */
    private static final ArrayDeque<Held> HELD = new ArrayDeque<>();
    static final int MAX_PENDING = 64;
    /** Last fire tail per shooter: a new shot's tail stops it, or dequeues it before its travel time. */
    private static final Int2ObjectOpenHashMap<SoundInstance> TAILS = new Int2ObjectOpenHashMap<>();

    private record Held(long stamp, Runnable play) {
    }

    private static long ticks;

    private GunFx() {
    }

    /** Client seconds (ticks + partial). */
    public static float now(float pt) {
        return (ticks + pt) / 20F;
    }

    /**
     * A shot from {@code shooter} (predicted local or a tracker's {@link GunEvent}): muzzle FX, fire sound when
     * local (others' travel as {@link GunSound}), tail.
     */
    public static void shot(Player shooter, GunDef def, GunState state, RoundDef.Casing casing, boolean last,
                            boolean local) {
        boolean suppressed = GunSoundKeys.suppressed(def, state);
        if (local) {
            GunDef.Sound s = GunSoundKeys.fire(def, suppressed, last);
            if (s != null) {
                play(shooter, s, GunAudio.Kind.FIRE);
            }
        }
        GunDef.Sound tail = suppressed ? null : def.sounds().get("fireTail");
        if (tail != null) {
            SoundInstance prev = TAILS.put(shooter.getId(), tail(shooter, tail, local));
            if (prev != null && !GunAudio.cancel(prev)) {
                Minecraft.getInstance().getSoundManager().stop(prev);
            }
        }
        MuzzleFx.shot(shooter, def, state, casing);
        ThirdPersonAnim.once(shooter, GunAction.FIRE);
    }

    private static SoundInstance tail(Player shooter, GunDef.Sound s, boolean local) {
        SoundInstance i = RangedSounds.following(shooter, s, s.pitch() + shooter.getRandom().nextFloat() * s.pitchRandom());
        if (local) {
            GunAudio.started(GunAudio.Kind.TAIL, i);
        } else {
            GunAudio.at(GunAudio.Kind.TAIL, i, s.delay(), "");
        }
        return i;
    }

    /** Action step started {@code delay} s from now: its sounds, the manual cycle's case, the third-person body clip. */
    public static void action(Entity e, GunDef def, GunAction a, float delay) {
        float t = now(0) + delay;
        int id = e.getId();
        GunSoundKeys.step(def, a, t, (at, s) -> CUES.add(new Cue(id, at, s)));
        if (a == GunAction.CYCLE) {
            MuzzleFx.cycle(e, def, t);
        }
        if (e instanceof Player p && delay == 0) {
            ThirdPersonAnim.once(p, a);
        }
    }

    /** Local action cancelled (server refusal / slot change): its pending sounds dropped. */
    public static void cancel(Entity e) {
        int id = e.getId();
        CUES.removeIf(c -> c.entity == id);
    }

    /** Harness: every drawn shooter holding a gun flashes every frame (a 1-tick flash is hard to catch). */
    public static volatile boolean forceFlash;

    public static void onEvent(GunEvent ev) {
        Player self = Minecraft.getInstance().player;
        if (self != null && ev.entity() == self.getId()) {
            LocalGun.ownAction(ev.action());
            return;
        }
        hold(new Held(ev.stamp(), () -> play(ev)));
    }

    private static void hold(Held h) {
        if (HELD.size() >= MAX_PENDING) {
            HELD.poll().play.run();
        }
        HELD.add(h);
    }

    private static void play(GunEvent ev) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity e = level == null ? null : level.getEntity(ev.entity());
        if (!(e instanceof Player p) || !(p.getMainHandItem().getItem() instanceof GunItem g)) {
            return;
        }
        switch (ev.action()) {
            case FIRE, FIRE_LAST -> shot(p, g.def(), Guns.state(p.getMainHandItem()), ev.casing(),
                    ev.action() == GunAction.FIRE_LAST, false);
            default -> action(p, g.def(), ev.action(), 0);
        }
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            reset();
            return;
        }
        if (mc.isPaused()) {
            return;
        }
        ticks++;
        long view = mc.level.getGameTime() - AhfConfig.lagCompInterpTicks();
        while (!HELD.isEmpty() && HELD.peek().stamp <= view) {
            HELD.poll().play.run();
        }
        float now = now(0);
        CUES.removeIf(c -> {
            if (c.at > now) {
                return false;
            }
            Entity en = mc.level.getEntity(c.entity);
            if (en != null) {
                play(en, c.sound);
            }
            return true;
        });
        MuzzleFx.onTick();
    }

    public static void reset() {
        CUES.clear();
        HELD.clear();
        TAILS.clear();
        MuzzleFx.reset();
        GunAudio.reset();
    }

    public static void play(Entity e, GunDef.Sound s) {
        play(e, s, GunAudio.Kind.ACTION);
    }

    /** Local player's sounds at once; others' after their travel time. */
    static void play(Entity e, GunDef.Sound s, GunAudio.Kind kind) {
        SoundInstance i = RangedSounds.following(e, s, s.pitch() + e.getRandom().nextFloat() * s.pitchRandom());
        if (e == Minecraft.getInstance().player) {
            GunAudio.started(kind, i);
        } else {
            GunAudio.at(kind, i, 0, "");
        }
    }

    /** Another player's fire sound (server-routed by range), with its shot's visuals, then its travel time. */
    public static void onSound(GunSound g) {
        hold(new Held(g.stamp(), () -> GunAudio.at(GunAudio.Kind.FIRE, RangedSounds.at(g), 0, "")));
    }

    /** Server-confirmed hit by the local player's round: held gun's {@code kill} > {@code hitHead} > {@code hit}. */
    public static void onHit(HitConfirm h) {
        Player p = Minecraft.getInstance().player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof GunItem g)) {
            return;
        }
        GunDef.Sound s = GunSoundKeys.hit(g.def(), h.kind());
        if (s != null) {
            GunAudio.started(GunAudio.Kind.HIT, RangedSounds.following(p, s,
                    s.pitch() + p.getRandom().nextFloat() * s.pitchRandom()));
        }
    }
}
