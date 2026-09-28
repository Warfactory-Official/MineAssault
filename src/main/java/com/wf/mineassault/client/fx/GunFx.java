package com.wf.mineassault.client.fx;

import com.norwood.ahf.config.AhfConfig;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.third.ThirdPersonAnim;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.GunEvent;
import com.wf.mineassault.net.GunSound;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Client gun FX per shooter entity: action sounds on their cue times, third-person body clips, muzzle-flash window.
 * Local player: {@code LocalGun} calls in (prediction); others: {@link GunEvent}. Client thread; time = client ticks.
 */
public final class GunFx {
    private record Cue(int entity, float at, GunDef.Sound sound) {
    }

    private static final List<Cue> CUES = new ArrayList<>();
    /** Others' events + sounds, held until the view tick ({@code lagCompInterpTicks} behind) reaches their stamp. */
    private static final ArrayDeque<Held> HELD = new ArrayDeque<>();
    static final int MAX_PENDING = 64;

    private record Held(long stamp, Runnable play) {
    }
    private static final Int2FloatOpenHashMap LAST_SHOT = new Int2FloatOpenHashMap();
    private static long ticks;

    private GunFx() {
    }

    /** Client seconds (ticks + partial). */
    public static float now(float pt) {
        return (ticks + pt) / 20F;
    }

    /** A shot from {@code shooter} (predicted local or a tracker's {@link GunEvent}); sound only when local. */
    public static void shot(Player shooter, GunDef def, boolean suppressed, boolean last, boolean playSound) {
        LAST_SHOT.put(shooter.getId(), now(0));
        if (playSound) {
            GunDef.Sound s = GunSoundKeys.fire(def, suppressed, last);
            if (s != null) {
                play(shooter, s);
            }
        }
        ThirdPersonAnim.once(shooter, GunAction.FIRE);
    }

    /** Action step started {@code delay} s from now: its sounds, and the third-person reload body clip. */
    public static void action(Entity e, GunDef def, GunAction a, float delay) {
        float t = now(0) + delay;
        int id = e.getId();
        GunSoundKeys.step(def, a, t, (at, s) -> CUES.add(new Cue(id, at, s)));
        if (e instanceof Player p && delay == 0) {
            ThirdPersonAnim.once(p, a);
        }
    }

    /** Local action cancelled (server refusal / slot change): its pending sounds dropped. */
    public static void cancel(Entity e) {
        int id = e.getId();
        CUES.removeIf(c -> c.entity == id);
    }

    /** Harness: every shooter's flash window held open (the 1-tick window is hard to catch in a screenshot). */
    public static volatile boolean forceFlash;

    public static boolean flashing(Entity e, float pt) {
        if (forceFlash) {
            return true;
        }
        float t = LAST_SHOT.getOrDefault(e.getId(), Float.NEGATIVE_INFINITY);
        return now(pt) - t < LocalGun.FLASH_S;
    }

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
            case FIRE, FIRE_LAST -> shot(p, g.def(), false, ev.action() == GunAction.FIRE_LAST, false);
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
    }

    public static void reset() {
        CUES.clear();
        HELD.clear();
        LAST_SHOT.clear();
    }

    public static void play(Entity e, GunDef.Sound s) {
        Minecraft.getInstance().getSoundManager().play(RangedSounds.following(e, s,
                s.pitch() + e.getRandom().nextFloat() * s.pitchRandom()));
    }

    /** Another player's fire sound (server-routed by range), with its shot's visuals. */
    public static void onSound(GunSound g) {
        hold(new Held(g.stamp(), () -> Minecraft.getInstance().getSoundManager().play(RangedSounds.at(g))));
    }
}
