package com.wf.mineassault.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagazineItems;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Squad AI for Carpet scripted players in a filming world (server thread). Each soldier sees enemies by line of sight
 * only (with a reaction delay), remembers where it last saw them, takes cover against those threats (kneeling hidden,
 * standing or side-stepping to shoot), takes danger-weighted routes, bounds forward while teammates cover, gets
 * suppressed by near misses and hits (stays down, aims worse), suppresses last-seen positions, reloads behind cover,
 * fires real shots through {@link ServerFire#scriptedFire}, and respawns (Carpet disconnects dead fakes) re-armed.
 * Orders set a mode and an anchor: POST (fixed firing post), HOLD (cover near the anchor) or ADVANCE (cover to cover
 * toward the anchor, then hold). An explicit {@code path} is walked first, as scripted movement. Movement goes through
 * Carpet's action pack because Carpet rewrites a fake's movement input every tick.
 */
final class HarnessBots {
    enum Fire {OFF, BURST, AUTO}

    enum Mode {POST, HOLD, ADVANCE}

    static final class Threat {
        Vec3 eye;
        long seen;
        int visible;
        int reaction;
    }

    static final class Bot {
        final String name;
        String team = "";
        String role = "rifle";
        Mode mode = Mode.HOLD;
        Vec3 anchor;
        int holdRadius = 6;
        final Deque<Vec3> path = new ArrayDeque<>();
        boolean sprint = true, crouch = true;
        float lean;
        Fire fire = Fire.BURST;
        int burst = 5, pause = 16;
        float spreadDeg = 2f, range = 80f;
        Vec3 spawn;
        float spawnYaw;
        int respawnTicks = 100;
        ResourceLocation gun;
        int mags = 4;
        // perception and state
        final Map<String, Threat> threats = new HashMap<>();
        final Deque<Vec3> route = new ArrayDeque<>();
        BlockPos routeGoal;
        BotTactics.Cover cover;
        long coverChecked = -1000, arrived = -1000, searched = -1000;
        float suppression;
        int firing, resting, dead, down, giveUpAt, still, jitterAge, onTarget, shots, reloads, deaths, thrown;
        List<Vec3> posts = List.of();
        List<ResourceLocation> grenades = List.of();
        Vec3 lastSeenAt;
        // grenade: the item to throw, where, and the throw's progress (ticks); frags left for autonomous use
        ResourceLocation throwItem;
        Vec3 throwAt;
        int throwPhase = -1, frags;
        long lastFrag = -1000;
        boolean arm, stanceDirty = true, lastAds, lastLow, moving;
        float jitterYaw, jitterPitch, climb;
        Vec3 lastPos = Vec3.ZERO;
        String target = "", verdict = "", state = "";

        Bot(String name) {
            this.name = name;
        }
    }

    private static final Map<String, Bot> BOTS = new LinkedHashMap<>();
    private static final RandomSource RNG = RandomSource.create(7L);
    private static final float MAX_TURN = 24f, FIRE_CONE = 6f;
    private static final int GIVE_UP_TICKS = 90, FORGET_TICKS = 300, SUPPRESS_TICKS = 80;

    private HarnessBots() {}

    private static Bot bot(String name) {
        return BOTS.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Bot(name));
    }

    /** Merge {@code a} into the named bot's order; only the given keys change. */
    static JsonObject order(JsonObject a) {
        Bot b = bot(a.get("name").getAsString());
        if (a.has("team")) b.team = a.get("team").getAsString();
        if (a.has("role")) b.role = a.get("role").getAsString();
        if (a.has("mode")) {
            b.mode = Mode.valueOf(a.get("mode").getAsString().toUpperCase(Locale.ROOT));
            b.cover = null;
            b.route.clear();
        }
        if (a.has("anchor")) {
            b.anchor = point(a.getAsJsonArray("anchor"));
            b.cover = null;
            b.route.clear();
        }
        if (a.has("radius")) b.holdRadius = a.get("radius").getAsInt();
        if (a.has("path")) {
            b.path.clear();
            b.path.addAll(points(a.get("path")));
        }
        if (a.has("sprint")) b.sprint = a.get("sprint").getAsBoolean();
        if (a.has("crouch")) {
            b.crouch = a.get("crouch").getAsBoolean();
            b.stanceDirty = true;
        }
        if (a.has("lean")) {
            b.lean = Mth.clamp(a.get("lean").getAsFloat(), -1, 1);
            b.stanceDirty = true;
        }
        if (a.has("fire")) b.fire = Fire.valueOf(a.get("fire").getAsString().toUpperCase(Locale.ROOT));
        if (a.has("burst")) b.burst = Math.max(1, a.get("burst").getAsInt());
        if (a.has("pause")) b.pause = Math.max(0, a.get("pause").getAsInt());
        if (a.has("spread")) b.spreadDeg = Math.max(0, a.get("spread").getAsFloat());
        if (a.has("range")) b.range = a.get("range").getAsFloat();
        if (a.has("spawn")) {
            JsonArray s = a.getAsJsonArray("spawn");
            b.spawn = point(s);
            b.spawnYaw = s.size() > 3 ? s.get(3).getAsFloat() : 0;
        }
        if (a.has("respawn_ticks")) b.respawnTicks = a.get("respawn_ticks").getAsInt();
        if (a.has("gun")) b.gun = ResourceLocation.parse(a.get("gun").getAsString());
        if (a.has("mags")) b.mags = a.get("mags").getAsInt();
        if (a.has("arm") && a.get("arm").getAsBoolean()) b.arm = true;
        if (a.has("posts")) b.posts = points(a.get("posts"));
        if (a.has("grenades")) {
            List<ResourceLocation> g = new ArrayList<>();
            a.getAsJsonArray("grenades").forEach(e -> g.add(ResourceLocation.parse(e.getAsString())));
            b.grenades = g;
            b.frags = (int) g.stream().filter(FRAG::equals).count();
        }
        if (a.has("throw")) {
            b.throwItem = ResourceLocation.parse(a.get("throw").getAsString());
            b.throwAt = point(a.getAsJsonArray("at"));
            b.throwPhase = 0;
        }
        return describe(b);
    }

    static JsonArray status() {
        JsonArray out = new JsonArray();
        BOTS.values().forEach(b -> out.add(describe(b)));
        return out;
    }

    static String clear() {
        int n = BOTS.size();
        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        for (Bot b : BOTS.values()) {
            ServerPlayer p = server == null ? null : server.getPlayerList().getPlayerByName(b.name);
            if (p != null) move(p, 0, 0, false, false);
        }
        BOTS.clear();
        return "cleared " + n + " bots";
    }

    private static JsonObject describe(Bot b) {
        JsonObject o = new JsonObject();
        o.addProperty("name", b.name);
        o.addProperty("team", b.team);
        o.addProperty("mode", b.mode.name().toLowerCase(Locale.ROOT));
        o.addProperty("state", b.state);
        o.addProperty("target", b.target);
        o.addProperty("threats", b.threats.size());
        o.addProperty("suppression", Math.round(b.suppression * 100) / 100f);
        o.addProperty("verdict", b.verdict);
        o.addProperty("shots", b.shots);
        o.addProperty("reloads", b.reloads);
        o.addProperty("deaths", b.deaths);
        o.addProperty("throws", b.thrown);
        o.addProperty("offline_ticks", b.dead);
        o.addProperty("downed_ticks", b.down);
        return o;
    }

    static void onServerTick(ServerTickEvent.Post e) {
        if (BOTS.isEmpty()) return;
        MinecraftServer server = e.getServer();
        for (Bot b : BOTS.values()) {
            ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
            if (p == null || !p.isAlive()) {
                if (p == null) respawn(server, b);
                continue;
            }
            if (!p.getClass().getName().equals("carpet.patches.EntityPlayerMPFake")) continue; // never a real player
            if (b.dead > 0) {
                b.dead = 0;
                b.arm = b.gun != null;
                b.stanceDirty = true;
                b.cover = null;
                b.route.clear();
                b.threats.clear();
                b.suppression = 0;
            }
            if (b.arm) {
                b.arm = false;
                arm(p, b.gun, b.mags, b.grenades);
                b.frags = (int) b.grenades.stream().filter(FRAG::equals).count();
            }
            if (Gates.blocked(p)) {
                // Downed (WFMedical): lie still, then give up through the real give-up path (credits the shooter).
                move(p, 0, 0, false, false);
                b.moving = false;
                b.state = "downed";
                // retried: hands can go out (arms) before WFMedical latches the downed state
                if (b.down == 0) b.giveUpAt = GIVE_UP_TICKS + RNG.nextInt(60);   // the body lies there 4.5-7.5 s
                if (++b.down >= b.giveUpAt && b.down % 20 == 0) giveUp(p);
                continue;
            }
            b.down = 0;
            b.lastSeenAt = p.position();
            drive(server, p, b);
        }
    }

    private static void respawn(MinecraftServer server, Bot b) {
        if (b.dead++ == 0) {
            b.deaths++;
            if (b.lastSeenAt != null) {    // Carpet removes the dead fake at once: mark where the body went
                server.overworld().sendParticles(net.minecraft.core.particles.ParticleTypes.POOF, b.lastSeenAt.x,
                        b.lastSeenAt.y + 0.4, b.lastSeenAt.z, 12, 0.3, 0.3, 0.3, 0.02);
            }
        }
        b.moving = false;
        if (b.dead == b.respawnTicks && !b.posts.isEmpty()) {
            // a posted soldier who died falls back to the next post instead of walking into the same sights
            Vec3 post = b.posts.get(b.deaths % b.posts.size());
            b.spawn = post;
            b.anchor = post;
        }
        if (b.spawn == null || b.dead != b.respawnTicks) return;
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                String.format(Locale.ROOT, "player %s spawn at %.2f %.2f %.2f facing %.1f 0 in minecraft:overworld in survival",
                        b.name, b.spawn.x, b.spawn.y, b.spawn.z, b.spawnYaw));
    }

    // --- perception -------------------------------------------------------------------------------------------

    private static void perceive(MinecraftServer server, ServerPlayer p, Bot b, long now) {
        if (p.hurtTime == 9) b.suppression = Math.min(1, b.suppression + 0.45f);      // hit this tick
        b.suppression = Math.max(0, b.suppression - 0.012f);
        for (Bot other : BOTS.values()) {
            if (other.team.equals(b.team)) continue;
            ServerPlayer t = server.getPlayerList().getPlayerByName(other.name);
            if (t == null || !t.isAlive() || t.level() != p.level() || t.distanceTo(p) > b.range) {
                continue;
            }
            Vec3 seen = seen(p, t);
            Threat th = b.threats.get(other.name);
            if (seen == null) {
                if (th != null) th.visible = 0;
                continue;
            }
            if (th == null) {
                th = new Threat();
                b.threats.put(other.name, th);
            }
            if (th.visible == 0) {
                // acquisition: farther, crouched, or while suppressed takes longer
                th.reaction = 2 + (int) (t.distanceTo(p) / 10) + (t.isCrouching() ? 3 : 0)
                        + (int) (b.suppression * 8) + RNG.nextInt(4);
            }
            th.visible++;
            th.eye = t.getEyePosition();
            th.seen = now;
        }
        b.threats.values().removeIf(th -> now - th.seen > FORGET_TICKS);
    }

    private static List<Vec3> threatEyes(Bot b, Vec3 from) {
        return b.threats.values().stream().sorted(Comparator.comparingDouble((Threat t) -> -t.seen)
                .thenComparingDouble(t -> t.eye.distanceToSqr(from))).limit(4).map(t -> t.eye).toList();
    }

    /** Engage: the visible, acquired enemy (nearest), else null. */
    private static ServerPlayer target(MinecraftServer server, ServerPlayer p, Bot b) {
        ServerPlayer best = null;
        double bestD = Double.MAX_VALUE;
        for (Map.Entry<String, Threat> e : b.threats.entrySet()) {
            Threat th = e.getValue();
            if (th.visible < th.reaction) continue;
            ServerPlayer t = server.getPlayerList().getPlayerByName(e.getKey());
            if (t == null || !t.isAlive()) continue;
            double d = t.distanceToSqr(p) * (e.getKey().equals(b.target) ? 0.6 : 1);  // stick with a target
            if (d < bestD) {
                best = t;
                bestD = d;
            }
        }
        return best;
    }

    // --- decision ---------------------------------------------------------------------------------------------

    private static void drive(MinecraftServer server, ServerPlayer p, Bot b) {
        long now = p.serverLevel().getGameTime();
        perceive(server, p, b, now);
        if (b.throwPhase < 0) considerFrag(server, p, b, now);
        if (b.throwPhase >= 0) {
            throwGrenade(p, b);
            return;
        }
        ServerPlayer target = target(server, p, b);
        String was = b.target;
        b.target = target == null ? "" : target.getGameProfile().getName();
        b.onTarget = b.target.equals(was) && target != null ? b.onTarget + 1 : 0;

        // where to stand: scripted path, else the mode's choice
        Vec3 goal = b.path.isEmpty() ? goal(server, p, b, now) : b.path.peek();
        while (!b.path.isEmpty() && at(p, b.path.peek(), 0.45)) b.path.poll();
        Vec3 step = steer(p, b, goal);
        boolean arrivedNow = b.moving && step == null;
        b.moving = step != null;
        if (arrivedNow) b.arrived = now;
        boolean pinned = b.suppression > 0.75f;
        boolean sprinting = b.moving && b.sprint && !pinned && (target == null || b.mode == Mode.ADVANCE && !inCover(p, b));

        // aim: target chest/head, else suppress a fresh last-seen position, else face the route
        Vec3 aim = null;
        if (target != null && !sprinting) aim = seen(p, target);
        if (aim == null && !sprinting && !b.moving) aim = suppressionPoint(b, now);
        aimAt(p, b, aim, step, target);

        // stance: in cover kneel while resting/reloading/pinned; stand (or side-step) to shoot
        boolean busy = GunActions.busy(p);
        boolean peek = aim != null && b.fire != Fire.OFF && b.resting == 0 && !busy && !pinned;
        boolean low = !b.moving && !peek && (b.crouch || inCover(p, b));
        float forward = 0, strafe = 0;
        Vec3 dir = step;
        if (!b.moving && peek && b.cover != null && !b.cover.peek().equals(b.cover.cell())) {
            dir = flat(Vec3.atBottomCenterOf(b.cover.peek()).subtract(p.position()));       // side-step out
            if (BotTactics.horizontal(p.position(), Vec3.atBottomCenterOf(b.cover.peek())) < 0.3) dir = null;
        } else if (!b.moving && !peek && b.cover != null
                && BotTactics.horizontal(p.position(), Vec3.atBottomCenterOf(b.cover.cell())) > 0.3) {
            dir = flat(Vec3.atBottomCenterOf(b.cover.cell()).subtract(p.position()));       // back behind cover
        }
        if (dir != null) {
            double s = Math.sin(Math.toRadians(p.getYRot())), c = Math.cos(Math.toRadians(p.getYRot()));
            strafe = (float) (dir.x * c + dir.z * s);
            forward = (float) (dir.z * c - dir.x * s);
        }
        boolean crawl = b.moving && b.suppression > 0.45f;   // low-crawl through fire
        move(p, forward, strafe, sprinting, low || crawl);
        unstick(p, b, dir != null);

        boolean ads = aim != null && !b.moving;
        if (b.stanceDirty || ads != b.lastAds || low != b.lastLow) {
            b.stanceDirty = false;
            b.lastAds = ads;
            b.lastLow = low;
            AhfStance.request(p, StanceRequest.STAND.withPosture(low ? Posture.KNEEL : Posture.STAND)
                    .withLean(low ? 0 : b.lean).withAds(ads, 0, 0));
        }
        boolean clear = aim == null || !friendlyInLine(server, p, b, aim);
        if (!clear) b.verdict = "friendly";
        boolean onAim = aim != null && Math.abs(Mth.wrapDegrees(yawTo(p, aim) + b.jitterYaw - p.getYRot())) < FIRE_CONE;
        trigger(server, p, b, aim, clear && !sprinting && !low && onAim, inCover(p, b) || low);
        b.state = (b.moving ? (sprinting ? "rush" : crawl ? "crawl" : "move") : low ? "cover" : peek ? "peek" : "stand")
                + (pinned ? "/pinned" : "");
    }

    /** Where this soldier wants to be now (null = stay). */
    private static Vec3 goal(MinecraftServer server, ServerPlayer p, Bot b, long now) {
        if (b.anchor == null) return null;
        if (b.mode == Mode.POST) return at(p, b.anchor, 0.6) ? null : b.anchor;
        List<Vec3> eyes = threatEyes(b, p.getEyePosition());
        BlockPos feet = feet(p);
        if (eyes.isEmpty()) {
            // quiet: ADVANCE walks on, HOLD returns to its anchor
            return at(p, b.anchor, b.mode == Mode.ADVANCE ? 2 : b.holdRadius) ? null : b.anchor;
        }
        boolean nearObjective = at(p, b.anchor, 4);
        boolean coverValid = b.cover != null && now - b.coverChecked < 30;
        if (b.cover != null && now - b.coverChecked >= 30) {
            // re-check: flanked (a threat now sees the kneeling body) => look again
            b.coverChecked = now;
            if (BotTactics.exposed(p.serverLevel(), b.cover.cell(), eyes, BotTactics.KNEEL_HIGH, p)) b.cover = null;
            coverValid = b.cover != null;
        }
        if (b.mode == Mode.ADVANCE && !nearObjective && coverValid && !b.moving && now - b.searched >= 20
                && mayBound(server, b, now)) {
            b.searched = now;
            BotTactics.Cover next = BotTactics.findCover(p.serverLevel(), p, feet, feet, 12, eyes, b.anchor, 3,
                    taken(b), true);
            if (next != null) {
                b.cover = next;
                b.coverChecked = now;
            } else if (b.suppression < 0.5f) {
                return toward(p.position(), b.anchor, 7);                  // no cover ahead: dash forward
            }
        }
        if (!coverValid && b.cover == null && now - b.searched >= 20) {   // searches cost thousands of rays
            b.searched = now;
            BlockPos center = b.mode == Mode.HOLD || nearObjective ? BlockPos.containing(b.anchor) : feet;
            int r = b.mode == Mode.HOLD || nearObjective ? b.holdRadius : 8;
            b.cover = BotTactics.findCover(p.serverLevel(), p, feet, new BlockPos(center.getX(), feet.getY(), center.getZ()),
                    r, eyes, null, 0, taken(b), true);
            if (b.cover == null) b.cover = BotTactics.findCover(p.serverLevel(), p, feet, feet, 6, eyes, null, 0, taken(b), false);
            b.coverChecked = now;
        }
        if (b.cover != null) {
            Vec3 c = Vec3.atBottomCenterOf(b.cover.cell());
            return BotTactics.horizontal(p.position(), c) > 0.5 ? c : null;
        }
        return null;
    }

    /** Bounding overwatch: at most half the team (rounded up, at least one) is on the move. */
    private static boolean mayBound(MinecraftServer server, Bot b, long now) {
        if (now - b.arrived < 25 + RNG.nextInt(30) || b.suppression > 0.5f) return false;
        int team = 0, moving = 0;
        for (Bot o : BOTS.values()) {
            if (!o.team.equals(b.team) || o.dead > 0) continue;
            team++;
            if (o.moving) moving++;
        }
        return moving < Math.max(1, team / 2);
    }

    private static List<BlockPos> taken(Bot b) {
        List<BlockPos> out = new ArrayList<>();
        for (Bot o : BOTS.values()) if (o != b && o.cover != null) out.add(o.cover.cell());
        return out;
    }

    private static boolean inCover(ServerPlayer p, Bot b) {
        return b.cover != null && BotTactics.horizontal(p.position(), Vec3.atBottomCenterOf(b.cover.cell())) < 0.8;
    }

    /** Fresh last-seen enemy position to put rounds on (machine guns always, riflemen sometimes). */
    private static Vec3 suppressionPoint(Bot b, long now) {
        if (b.fire == Fire.OFF) return null;
        boolean mg = b.role.equals("mg");
        if (!mg && (now / 40 + b.name.hashCode()) % 3 != 0) return null;
        Threat best = null;
        for (Threat t : b.threats.values()) {
            if (now - t.seen < SUPPRESS_TICKS && (best == null || t.seen > best.seen)) best = t;
        }
        return best == null ? null : best.eye.subtract(0, 0.5, 0);
    }

    // --- grenades ---------------------------------------------------------------------------------------------

    static final ResourceLocation FRAG = ResourceLocation.parse("ma_grenades:m67");

    /** A frag at an enemy who went behind cover a moment ago (not one in plain sight), clear of teammates. */
    private static void considerFrag(MinecraftServer server, ServerPlayer p, Bot b, long now) {
        if (b.frags <= 0 || now - b.lastFrag < 200 || !b.target.isEmpty() || RNG.nextInt(40) != 0) return;
        for (Threat t : b.threats.values()) {
            long since = now - t.seen;
            double d = BotTactics.horizontal(p.position(), t.eye);
            if (t.visible > 0 || since < 30 || since > 140 || d < 8 || d > 26) continue;
            Vec3 at = t.eye.subtract(0, 1.5, 0);
            for (Bot o : BOTS.values()) {
                ServerPlayer m = o.team.equals(b.team) ? server.getPlayerList().getPlayerByName(o.name) : null;
                if (m != null && m.position().distanceToSqr(at) < 36) return;   // never near our own
            }
            b.throwItem = FRAG;
            b.throwAt = at;
            b.throwPhase = 0;
            b.frags--;
            b.lastFrag = now;
            return;
        }
    }

    /** Through the player grenade path: hotbar to the grenade, pin (arm cocked), aim the arc, throw, back to the gun. */
    private static void throwGrenade(ServerPlayer p, Bot b) {
        move(p, 0, 0, false, false);
        int phase = b.throwPhase++;
        if (phase == 0) {
            int slot = -1;
            for (int i = 0; i < 9; i++) {
                if (BuiltInRegistries.ITEM.getKey(p.getInventory().getItem(i).getItem()).equals(b.throwItem)) slot = i;
            }
            if (slot < 0) {
                b.throwPhase = -1;
                return;
            }
            p.getInventory().selected = slot;
            b.stanceDirty = true;
            AhfStance.request(p, StanceRequest.STAND.withPosture(Posture.STAND).withLean(0).withAds(false, 0, 0));
        }
        if (p.getMainHandItem().getItem() instanceof GrenadeItem g) {
            Vec3 eye = p.getEyePosition();
            Vec3 d = b.throwAt.subtract(eye);
            float yaw = yawOf(d);
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
            p.setXRot(throwPitch(d.horizontalDistance(), d.y, g.def().throwSpeed()));
            if (phase == 4) GrenadeHandling.command(p, GrenadeHandling.Command.PULL_PIN_COCKED);
            if (phase == 20) {
                GrenadeHandling.command(p, GrenadeHandling.Command.THROW);
                b.thrown++;
            }
        }
        if (phase >= 28) {
            p.getInventory().selected = 0;
            b.throwPhase = -1;
        }
    }

    /** Minecraft pitch whose arc (WFLib ThrownCharge: gravity 0.024525, drag 0.995 per tick) lands at {@code dist},
     *  {@code dy}; a lob (20-75 degrees) when one reaches, else the flattest throw that does. */
    static float throwPitch(double dist, double dy, double speed) {
        float best = -30, flat = Float.NaN;
        double bestErr = Double.MAX_VALUE;
        for (int deg = -10; deg <= 75; deg++) {
            double r = Math.toRadians(deg), vx = Math.cos(r) * speed, vy = Math.sin(r) * speed, x = 0, y = 0;
            for (int t = 0; t < 200 && !(vy < 0 && y < dy); t++) {
                x += vx;
                y += vy;
                vx *= 0.995;
                vy = vy * 0.995 - 0.024525;
            }
            double err = Math.abs(x - dist);
            if (err < 0.8 && Float.isNaN(flat)) flat = -deg;
            if (deg >= 20 && err < bestErr) {
                bestErr = err;
                best = -deg;
            }
        }
        return bestErr < 0.8 || Float.isNaN(flat) ? best : flat;
    }

    // --- movement ---------------------------------------------------------------------------------------------

    /** Next horizontal direction toward {@code goal} along a danger-weighted route, or null when there. */
    private static Vec3 steer(ServerPlayer p, Bot b, Vec3 goal) {
        if (goal == null || at(p, goal, 0.45)) {
            b.route.clear();
            b.routeGoal = null;
            return null;
        }
        BlockPos g = BlockPos.containing(goal);
        if (!g.equals(b.routeGoal) || b.route.isEmpty() || p.tickCount % 60 == 0) {
            b.routeGoal = g;
            b.route.clear();
            if (b.path.isEmpty()) {
                b.route.addAll(BotTactics.route(p.serverLevel(), p, feet(p), g,
                        threatEyes(b, p.getEyePosition()).stream().limit(2).toList()));
            }
            if (b.route.isEmpty()) b.route.add(goal);
        }
        while (b.route.size() > 1 && at(p, b.route.peek(), 0.5)) b.route.poll();
        Vec3 next = b.route.peek();
        // a step up on the route (stairs take it themselves, a full block needs a hop)
        if (next.y > p.getY() + 0.6 && BotTactics.horizontal(p.position(), next) < 1.6 && p.onGround()) p.setJumping(true);
        return flat(next.subtract(p.position()));
    }

    /** The cell the feet stand in (on a stair's upper half, the cell above the stair). */
    private static BlockPos feet(ServerPlayer p) {
        return BlockPos.containing(p.getX(), p.getY() + 0.5, p.getZ());
    }

    /** Within {@code r} horizontally and on the same floor. */
    private static boolean at(ServerPlayer p, Vec3 v, double r) {
        return BotTactics.horizontal(p.position(), v) < r && Math.abs(p.getY() - v.y) < 1.2;
    }

    private static void unstick(ServerPlayer p, Bot b, boolean wantsMove) {
        if (wantsMove && p.position().distanceToSqr(b.lastPos) < 0.0004 && ++b.still > 8) {
            p.setJumping(true);
            b.still = 0;
            b.route.clear();
        } else {
            p.setJumping(false);
            if (!wantsMove) b.still = 0;
        }
        b.lastPos = p.position();
    }

    // --- aiming and firing ------------------------------------------------------------------------------------

    private static void aimAt(ServerPlayer p, Bot b, Vec3 aim, Vec3 step, ServerPlayer target) {
        float yaw = p.getYRot(), pitch = p.getXRot();
        if (aim != null) {
            if (--b.jitterAge <= 0) {
                // aim quality: settles on a held target, worse when suppressed or the target moves
                boolean moving = target != null && target.getDeltaMovement().horizontalDistanceSqr() > 0.003;
                float err = b.spreadDeg * (1 + 1.5f * b.suppression) * (moving ? 1.5f : 1)
                        * Math.max(0.5f, 2f - 0.05f * b.onTarget) * (target == null ? 1.6f : 1);
                b.jitterAge = 5 + RNG.nextInt(6);
                b.jitterYaw = (float) RNG.nextGaussian() * err;
                b.jitterPitch = (float) RNG.nextGaussian() * err * 0.6f;
            }
            Vec3 d = aim.subtract(p.getEyePosition());
            yaw = yawOf(d) + b.jitterYaw;
            pitch = (float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance())) + b.jitterPitch - b.climb;
        } else if (step != null) {
            yaw = yawOf(step);
            pitch = 0;
        }
        float newYaw = p.getYRot() + Mth.clamp(Mth.wrapDegrees(yaw - p.getYRot()), -MAX_TURN, MAX_TURN);
        p.setYRot(newYaw);
        p.setXRot(Mth.clamp(p.getXRot() + Mth.clamp(pitch - p.getXRot(), -MAX_TURN, MAX_TURN), -89, 89));
        p.setYHeadRot(newYaw);
    }

    private static void trigger(MinecraftServer server, ServerPlayer p, Bot b, Vec3 aim, boolean canShoot, boolean safe) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g) || GunActions.busy(p)) return;
        if (Guns.state(held).bolt() == Bolt.JAMMED) {
            GunActions.start(p, GunActions.Kind.UNJAM, -1);
            b.verdict = "unjam";
            return;
        }
        if (b.fire == Fire.OFF || !canShoot) {
            if (b.resting > 0) b.resting--;
            b.firing = 0;
            b.climb = 0;
            // reload behind cover (or when nothing is in the way of doing it)
            int left = GunLogic.roundsLeft(g.def(), Guns.state(held));
            if (left * 10 < capacity(g.def()) * 3 && (safe || left == 0)
                    && GunActions.start(p, GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED) b.reloads++;
            return;
        }
        if (b.fire == Fire.BURST) {
            if (b.resting > 0) {
                b.resting--;
                return;
            }
            if (++b.firing > b.burst) {
                b.firing = 0;
                b.climb = 0;
                b.resting = b.pause / 2 + RNG.nextInt(b.pause + 1);
                return;
            }
        }
        ServerFire.Verdict v = ServerFire.scriptedFire(p);
        b.verdict = v.name().toLowerCase(Locale.ROOT);
        if (v == ServerFire.Verdict.FIRED) {
            b.shots++;
            b.climb += b.role.equals("mg") ? 0.15f : 0.3f;           // muzzle climb within a burst
            suppress(server, p, b, aim);
        }
        if (v == ServerFire.Verdict.EMPTY && GunActions.start(p, GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED) {
            b.reloads++;
        }
    }

    /** Enemies within 3 blocks of the shot line feel it (near misses keep heads down). */
    private static void suppress(MinecraftServer server, ServerPlayer p, Bot b, Vec3 aim) {
        if (aim == null) return;
        Vec3 eye = p.getEyePosition(), dir = aim.subtract(eye).normalize();
        for (Bot o : BOTS.values()) {
            if (o.team.equals(b.team)) continue;
            ServerPlayer t = server.getPlayerList().getPlayerByName(o.name);
            if (t == null || !t.isAlive()) continue;
            Vec3 c = t.getEyePosition().subtract(eye);
            double along = c.dot(dir);
            if (along > 0 && c.subtract(dir.scale(along)).lengthSqr() < 9) {
                o.suppression = Math.min(1, o.suppression + (b.role.equals("mg") ? 0.09f : 0.06f));
                Threat th = o.threats.computeIfAbsent(b.name, k -> new Threat());   // they know where it came from
                if (th.eye == null || th.visible == 0) {
                    th.eye = eye;
                    th.seen = p.serverLevel().getGameTime();
                }
            }
        }
    }

    /** A living teammate within 1.2 blocks of the line from the eye to {@code aim}, in front: hold fire. */
    private static boolean friendlyInLine(MinecraftServer server, ServerPlayer p, Bot b, Vec3 aim) {
        Vec3 eye = p.getEyePosition();
        Vec3 line = aim.subtract(eye);
        double len = line.length();
        if (len < 1e-3) return false;
        Vec3 dir = line.scale(1 / len);
        for (Bot other : BOTS.values()) {
            if (other == b || !other.team.equals(b.team)) continue;
            ServerPlayer t = server.getPlayerList().getPlayerByName(other.name);
            if (t == null || !t.isAlive() || t.level() != p.level()) continue;
            Vec3 c = t.position().add(0, t.getBbHeight() * 0.5, 0).subtract(eye);
            double along = c.dot(dir);
            if (along > 0 && along < len + 1 && c.subtract(dir.scale(along)).lengthSqr() < 1.44) return true;
        }
        return false;
    }

    /** Chest, else head, of {@code t} as seen from {@code p} standing (a kneeling bot peeks to shoot); null = hidden. */
    private static Vec3 seen(ServerPlayer p, ServerPlayer t) {
        Vec3 eye = p.position().add(0, BotTactics.STAND_EYE, 0);
        for (double f : new double[]{0.7, 0.9}) {
            Vec3 to = t.position().add(0, t.getBbHeight() * f, 0);
            if (BotTactics.sees(p.serverLevel(), eye, to, p)) return to;
        }
        return null;
    }

    // --- equipment ----------------------------------------------------------------------------------------------

    /** Main hand = the gun with its first listed magazine full and a round chambered; {@code spares} more full mags. */
    static String arm(ServerPlayer p, ResourceLocation gunId, int spares) {
        return arm(p, gunId, spares, List.of());
    }

    static String arm(ServerPlayer p, ResourceLocation gunId, int spares, List<ResourceLocation> grenades) {
        Item item = BuiltInRegistries.ITEM.get(gunId);
        if (!(item instanceof GunItem g)) throw new IllegalArgumentException("Not a MineAssault gun: " + gunId);
        GunDef def = g.def();
        if (GunLogic.internalFeed(def) || def.magazines().isEmpty()) {
            throw new IllegalArgumentException("Bots need a detachable-magazine gun: " + gunId);
        }
        ResourceLocation magId = def.magazines().get(0);
        MagazineDef mag = MineAssault.content().magazines().get(magId);
        AmmoVariant round = Ammo.defaultVariant(mag.calibre());
        if (round == null) throw new IllegalStateException("No round variant for calibre " + mag.calibre());
        MagContents full = new MagContents(List.of(new Run(round.id(), mag.capacity())), 1);
        Item magItem = BuiltInRegistries.ITEM.get(magId);
        ItemStack gun = new ItemStack(item);
        Guns.set(gun, Guns.state(gun).withMag(Optional.of(new MagRef(BuiltInRegistries.ITEM.wrapAsHolder(magItem), full)))
                .withChamber(Optional.of(round.id()), Bolt.READY));
        p.getInventory().items.replaceAll(stack -> ItemStack.EMPTY); // main + hotbar; armour stays
        p.getInventory().selected = 0;
        p.setItemInHand(InteractionHand.MAIN_HAND, gun);
        for (int i = 0; i < spares; i++) {
            ItemStack spare = new ItemStack(magItem);
            spare.set(MagazineItems.CONTENTS.get(), full);
            p.getInventory().add(spare);
        }
        for (int i = 0; i < grenades.size() && i < 8; i++) {
            p.getInventory().setItem(8 - i, new ItemStack(BuiltInRegistries.ITEM.get(grenades.get(i))));
        }
        return gunId + " + " + spares + "x " + magId + " (" + round.id() + ")";
    }

    private static int capacity(GunDef def) {
        MagazineDef mag = MineAssault.content().magazines().get(def.magazines().get(0));
        return mag == null ? 30 : mag.capacity();
    }

    private static Method forward, strafing, sprinting, sneaking;

    /** WFMedical's give-up (what a downed player's held key sends); no-op when not downed or WFMedical is absent. */
    private static void giveUp(ServerPlayer p) {
        try {
            Class.forName("com.warfactory.medical.body.MedicalEngine").getMethod("giveUp", ServerPlayer.class).invoke(null, p);
        } catch (ClassNotFoundException e) {
            // no WFMedical: nothing downs a player
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("WFMedical give-up unavailable", e);
        }
    }

    /** Carpet action pack input (reflection: no compile dependency on Carpet). */
    private static void move(ServerPlayer p, float fwd, float side, boolean sprint, boolean sneak) {
        try {
            Object pack = p.getClass().getMethod("getActionPack").invoke(p);
            if (forward == null) {
                Class<?> k = pack.getClass();
                forward = k.getMethod("setForward", float.class);
                strafing = k.getMethod("setStrafing", float.class);
                sprinting = k.getMethod("setSprinting", boolean.class);
                sneaking = k.getMethod("setSneaking", boolean.class);
            }
            forward.invoke(pack, fwd);
            strafing.invoke(pack, side);
            sneaking.invoke(pack, sneak && !sprint);
            sprinting.invoke(pack, sprint);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Carpet action pack unavailable", e);
        }
    }

    // --- geometry -----------------------------------------------------------------------------------------------

    private static Vec3 toward(Vec3 from, Vec3 to, double max) {
        Vec3 d = new Vec3(to.x - from.x, 0, to.z - from.z);
        double len = d.length();
        return len <= max ? to : from.add(d.scale(max / len));
    }

    private static List<Vec3> points(JsonElement e) {
        List<Vec3> out = new ArrayList<>();
        for (JsonElement p : e.getAsJsonArray()) out.add(point(p.getAsJsonArray()));
        return out;
    }

    private static Vec3 point(JsonArray a) {
        return new Vec3(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    private static Vec3 flat(Vec3 v) {
        return new Vec3(v.x, 0, v.z).normalize();
    }

    private static float yawTo(ServerPlayer p, Vec3 aim) {
        return yawOf(aim.subtract(p.getEyePosition()));
    }

    static float yawOf(Vec3 d) {
        return (float) Math.toDegrees(Math.atan2(-d.x, d.z));
    }
}
