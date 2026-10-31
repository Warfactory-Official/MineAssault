package com.wf.mineassault.fx.client;

import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.fx.GunSoundClass;
import com.wf.mineassault.fx.GunSoundEvent;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.audio.api.AudioCategory;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.audio.api.client.Emitter;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * {@link GunSoundEvent} dispatch, client thread. State events (sprint, ADS) read every drawn player's state per
 * tick; reload events ride {@link GunFx#action}.
 */
public final class GunSoundEvents {
    /** Grounded sprint ticks before the loop starts: stutter-steps stay silent. */
    private static final int SPRINT_DEBOUNCE = 3;
    private static final int SPRINT_FADE_TICKS = 3;
    /** Blocks walked per gear rustle. */
    private static final double STRIDE = 2.2;
    /** Entity age below which a freshly tracked player is not drawing, just loaded. */
    private static final int LOADED_TICKS = 20;

    private static final class Track {
        GunDef def;
        Emitter loop;
        int sprintTicks;
        boolean ads;
        double walked;
    }

    private static final Int2ObjectOpenHashMap<Track> TRACKS = new Int2ObjectOpenHashMap<>();

    private GunSoundEvents() {
    }

    /** Step {@code a} of {@code def} starting at client second {@code start}: its event cue (magazine seated, fire mode). */
    static void action(GunDef def, GunAction a, boolean chamberEmpty, float start, BiConsumer<Float, SoundSpec> out) {
        if (a == GunAction.MODE_SWITCH) {
            SoundSpec m = def.sounds().containsKey(a.key()) ? null : GunSoundClass.resolve(def, GunSoundEvent.FIRE_MODE);
            if (m != null) {
                out.accept(start + m.delay(), m);
            }
            return;
        }
        GunSoundEvent e = GunSoundKeys.seatedEvent(def, a, chamberEmpty);
        if (e == null) {
            return;
        }
        float at = GunSoundKeys.seatedAt(def, a);
        SoundSpec s = at < 0 ? null : GunSoundClass.resolve(def, e);
        if (s != null) {
            out.accept(start + at + s.delay(), s);
        }
    }

    /** Local player's ADS target changed. */
    public static void localAds(Player p, GunDef def, boolean ads) {
        aim(p, track(p, def), ads);
    }

    static void tick(ClientLevel level) {
        Player self = Minecraft.getInstance().player;
        for (Player p : level.players()) {
            GunDef def = p.getMainHandItem().getItem() instanceof GunItem g ? g.def() : null;
            if (def == null) {
                drop(p.getId());
                continue;
            }
            Track t = track(p, def);
            if (p != self) {
                StanceState st = AhfStance.get(p);
                aim(p, t, st != null && st.ads());
            }
            sprint(p, t, p.isSprinting() && p.onGround() && !t.ads);
            walk(p, t);
        }
        TRACKS.int2ObjectEntrySet().removeIf(e -> {
            if (level.getEntity(e.getIntKey()) == null) {
                end(e.getValue());
                return true;
            }
            return false;
        });
    }

    static void reset() {
        TRACKS.values().forEach(GunSoundEvents::end);
        TRACKS.clear();
    }

    private static Track track(Player p, GunDef def) {
        Track t = TRACKS.computeIfAbsent(p.getId(), k -> new Track());
        if (t.def != def) {
            end(t);
            t.def = def;
            t.sprintTicks = 0;
            t.ads = false;
            t.walked = 0;
            SoundSpec s = p.tickCount > LOADED_TICKS ? GunSoundClass.resolve(def, GunSoundEvent.GEAR_DRAW) : null;
            if (s != null) {
                GunFx.play(p, s);
            }
        }
        return t;
    }

    private static void aim(Player p, Track t, boolean ads) {
        if (ads == t.ads) {
            return;
        }
        t.ads = ads;
        SoundSpec s = GunSoundClass.resolve(t.def, ads ? GunSoundEvent.AIM_IN : GunSoundEvent.AIM_OUT);
        if (s != null) {
            GunFx.play(p, s);
        }
    }

    private static void sprint(Player p, Track t, boolean sprinting) {
        t.sprintTicks = sprinting ? t.sprintTicks + 1 : 0;
        if (t.loop != null && (!sprinting || t.loop.isStopped())) {
            end(t);
        }
        if (t.loop == null && t.sprintTicks >= SPRINT_DEBOUNCE) {
            SoundSpec s = GunSoundClass.resolve(t.def, GunSoundEvent.SPRINT_LOOP);
            if (s != null) {
                t.loop = Emitter.following(s, AudioCategory.WEAPONS, p, Vec3.ZERO, true);
                Minecraft.getInstance().getSoundManager().play(t.loop);
            }
        }
    }

    private static void walk(Player p, Track t) {
        if (!p.onGround() || p.isSprinting() || p.isCrouching()) {
            t.walked = 0;
            return;
        }
        t.walked += Math.hypot(p.getX() - p.xo, p.getZ() - p.zo);
        if (t.walked >= STRIDE) {
            t.walked -= STRIDE;
            SoundSpec s = GunSoundClass.resolve(t.def, GunSoundEvent.GEAR_WALK);
            if (s != null) {
                GunFx.play(p, s);
            }
        }
    }

    private static void end(@Nullable Track t) {
        if (t != null && t.loop != null) {
            t.loop.fadeOut(SPRINT_FADE_TICKS);
            t.loop = null;
        }
    }

    private static void drop(int id) {
        Track t = TRACKS.remove(id);
        end(t);
    }
}
