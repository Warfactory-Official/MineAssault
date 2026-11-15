package com.wf.mineassault.soldier.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.MagazineItems;
import com.wf.wflib.magazine.api.Run;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.mineassault.soldier.SoldierSides;
import com.wf.wflib.soldier.api.SoldierConnection;
import com.wf.wflib.soldier.api.SoldierControl;
import com.wf.wflib.soldier.api.SoldierPlayer;
import com.wf.wflib.soldier.api.Soldiers;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.item.ItemStack;

/** Soldiers are real server players with a working AI: they join, arm, fight on opposite sides and leave. */
@PrefixGameTestTemplate(false)
public final class SoldierGameTest {
    /** Damage the person was dealt (their health bar is WFMedical's business, so count the hits instead). */
    private static final Map<UUID, Integer> HITS = new ConcurrentHashMap<>();

    static {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, true, LivingIncomingDamageEvent.class,
                e -> HITS.merge(e.getEntity().getUUID(), 1, Integer::sum));
    }

    private SoldierGameTest() {
    }

    /** Floor level of the arena: the test world is flat, with its floor one block under where players stand. */
    private static final int FLOOR = -61;

    /**
     * A stone floor with open air over it. It is built near the world origin rather than at the test's position: the
     * test grid sits millions of blocks out, where float rig maths cannot tell a hit from a miss.
     */
    private static void arena(GameTestHelper h) {
        PackGameTest.testContent(h);
        h.getLevel().getServer().setPvpAllowed(true);      // the test server's default; soldiers' rounds are players' rounds
        for (int x = -2; x <= 24; x++) {
            for (int z = -6; z <= 10; z++) {
                h.getLevel().setBlock(new BlockPos(x, FLOOR, z), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 1; y <= 6; y++) {
                    h.getLevel().setBlock(new BlockPos(x, FLOOR + y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static Vec3 at(GameTestHelper h, double x, double z) {
        return new Vec3(x + 0.5, FLOOR + 1, z + 0.5);
    }

    private static int shots(String name) {
        for (JsonElement e : SoldierControl.status()) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("name").getAsString().equals(name)) return o.get("shots").getAsInt();
        }
        return -1;
    }

    /** A stand-in for a person: a plain server player on the same dead wire, which the AI must treat as a real player. */
    private static ServerPlayer person(GameTestHelper h, double x, double z) {
        MinecraftServer server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "Decoy");
        // a person's connection ticks them in full (doTick); this one has none, so it does the same by hand
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, ClientInformation.createDefault()) {
            @Override
            public void tick() {
                super.tick();
                doTick();
            }
        };
        server.getPlayerList().placeNewPlayer(SoldierConnection.INSTANCE, p,
                new CommonListenerCookie(profile, 0, p.clientInformation(), false));
        p.setGameMode(GameType.SURVIVAL);
        Vec3 where = at(h, x, z);
        p.teleportTo(h.getLevel(), where.x, where.y, where.z, -90, 0);
        return p;
    }

    private static void clear(GameTestHelper h, ServerPlayer... players) {
        for (ServerPlayer p : players) {
            if (p instanceof SoldierPlayer) Soldiers.remove(p);
            else h.getLevel().getServer().getPlayerList().remove(p);
        }
    }

    // Each test has its own batch: batches run one after another, so one test's soldiers never see another's.

    /** Each side joins the player list as a SoldierPlayer, armed, in survival; removing them takes them out again. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_join", timeoutTicks = 100)
    public static void soldiersJoinTheServerArmedAndLeaveClean(GameTestHelper h) {
        arena(h);
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer friend = Soldiers.spawn(h.getLevel(), at(h, 1, 0), -90, SoldierSides.Side.FRIENDLY.spec(), null);
        ServerPlayer foe = Soldiers.spawn(h.getLevel(), at(h, 9, 0), 90, SoldierSides.Side.ENEMY.spec(), null);
        h.assertTrue(friend != null && foe != null, "spawned " + friend + " / " + foe);
        h.assertTrue(friend instanceof SoldierPlayer && foe instanceof SoldierPlayer, "soldier players");
        h.assertTrue(server.getPlayerList().getPlayers().contains(friend), "friend in the player list");
        h.assertTrue(friend.getGameProfile().getName().equals("Ally_1"), "name " + friend.getGameProfile().getName());
        h.assertTrue(foe.getGameProfile().getName().equals("Hostile_1"), "name " + foe.getGameProfile().getName());
        h.assertTrue(friend.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "survival");
        h.startSequence().thenIdle(5).thenExecute(() -> {
            h.assertTrue(friend.getMainHandItem().getItem() instanceof GunItem, "friend armed " + friend.getMainHandItem());
            h.assertTrue(foe.getMainHandItem().getItem() instanceof GunItem, "foe armed " + foe.getMainHandItem());
            clear(h, friend, foe);
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(server.getPlayerList().getPlayerByName("Ally_1") == null, "friend left");
            h.assertTrue(server.getPlayerList().getPlayerByName("Hostile_1") == null, "foe left");
            h.assertTrue(SoldierControl.status().isEmpty(), "orders left with them: " + SoldierControl.status());
        }).thenSucceed();
    }

    /** An enemy shoots a real player it can see, and hurts them. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_vs_person", timeoutTicks = 600)
    public static void enemyShootsAndHurtsAPerson(GameTestHelper h) {
        arena(h);
        ServerPlayer person = person(h, 1, 0);
        ServerPlayer foe = Soldiers.spawn(h.getLevel(), at(h, 15, 0), 90, SoldierSides.Side.ENEMY.spec(), null);
        h.assertTrue(foe != null, "spawned");
        String foeName = foe.getGameProfile().getName();
        h.succeedWhen(() -> {
            h.assertTrue(shots(foeName) > 0, "enemy has not fired");
            h.assertTrue(HITS.getOrDefault(person.getUUID(), 0) > 0, "person untouched, pvp "
                    + h.getLevel().getServer().isPvpAllowed());
            clear(h, foe, person);
        });
    }

    /** Friendly and enemy soldiers fight each other. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_sides", timeoutTicks = 600)
    public static void friendlyAndEnemySoldiersFightEachOther(GameTestHelper h) {
        arena(h);
        ServerPlayer friend = Soldiers.spawn(h.getLevel(), at(h, 1, 0), -90, SoldierSides.Side.FRIENDLY.spec(), null);
        ServerPlayer foe = Soldiers.spawn(h.getLevel(), at(h, 15, 0), 90, SoldierSides.Side.ENEMY.spec(), null);
        h.assertTrue(friend != null && foe != null, "spawned");
        String friendName = friend.getGameProfile().getName(), foeName = foe.getGameProfile().getName();
        h.succeedWhen(() -> {
            h.assertTrue(shots(foeName) > 0, "enemy has not fired");
            h.assertTrue(shots(friendName) > 0, "friendly has not fired");
            clear(h, friend, foe);
        });
    }

    /** A friendly never shoots a real player, however long it looks at one. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_friendly_holds", timeoutTicks = 300)
    public static void friendlyNeverShootsAPerson(GameTestHelper h) {
        arena(h);
        ServerPlayer person = person(h, 9, 0);
        ServerPlayer friend = Soldiers.spawn(h.getLevel(), at(h, 1, 0), -90, SoldierSides.Side.FRIENDLY.spec(), null);
        h.assertTrue(friend != null, "spawned");
        String friendName = friend.getGameProfile().getName();
        h.startSequence().thenIdle(200).thenExecute(() -> {
            h.assertTrue(shots(friendName) == 0, "friendly fired " + shots(friendName));
            h.assertTrue(HITS.getOrDefault(person.getUUID(), 0) == 0, "person was hit");
            clear(h, friend, person);
        }).thenSucceed();
    }

    /** The egg works in any dimension: the soldier ends up in that level, alive, and leaves from it. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_nether", timeoutTicks = 100)
    public static void soldierSpawnsInAnotherDimension(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerLevel nether = h.getLevel().getServer().getLevel(Level.NETHER);
        h.assertTrue(nether != null, "nether loaded");
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                nether.setBlock(new BlockPos(x, 79, z), Blocks.NETHERRACK.defaultBlockState(), 3);
                for (int y = 80; y <= 83; y++) nether.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        ServerPlayer foe = Soldiers.spawn(nether, new Vec3(0.5, 80, 0.5), 0, SoldierSides.Side.ENEMY.spec(), null);
        h.assertTrue(foe != null, "spawned");
        h.startSequence().thenIdle(10).thenExecute(() -> {
            h.assertTrue(foe.level() == nether, "level " + foe.level().dimension().location());
            h.assertTrue(foe.isAlive() && foe.getY() > 79, "alive at " + foe.position());
            clear(h, foe);
        }).thenSucceed();
    }

    /** Sets the gun's magazine and every spare magazine to {@code rounds} rounds. */
    private static void limitAmmunition(ServerPlayer p, int gunRounds, int spareRounds) {
        for (ItemStack stack : p.getInventory().items) {
            if (!Guns.isMagazine(stack)) continue;
            var round = MagFill.contents(stack).runs().get(0).round();
            stack.set(MagazineItems.CONTENTS.get(), new MagContents(List.of(new Run(round, spareRounds)), 1));
        }
        var gun = p.getMainHandItem();
        var state = Guns.state(gun);
        var mag = state.mag().orElseThrow();
        var round = mag.contents().runs().get(0).round();
        Guns.set(gun, state.withMag(Optional.of(new MagRef(mag.item(), new MagContents(List.of(new Run(round, gunRounds)), 1)))));
    }

    /** Half-empty spares are no reason to reload: a soldier does not swap one for another over and over. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_no_reload_loop", timeoutTicks = 400)
    public static void aSoldierDoesNotReloadIntoAnEquallyEmptyMagazine(GameTestHelper h) {
        arena(h);
        ServerPlayer friend = Soldiers.spawn(h.getLevel(), at(h, 1, 0), -90, SoldierSides.Side.FRIENDLY.spec(), null);
        h.assertTrue(friend != null, "spawned");
        String name = friend.getGameProfile().getName();
        h.startSequence().thenIdle(5).thenExecute(() -> limitAmmunition(friend, 6, 4)).thenIdle(250).thenExecute(() -> {
            h.assertTrue(reloads(name) == 0, "reloaded " + reloads(name) + " times for nothing");
            clear(h, friend);
        }).thenSucceed();
    }

    /** With a full spare in the pack the same soldier does reload. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_reloads", timeoutTicks = 400)
    public static void aSoldierReloadsIntoAFullMagazine(GameTestHelper h) {
        arena(h);
        ServerPlayer friend = Soldiers.spawn(h.getLevel(), at(h, 1, 0), -90, SoldierSides.Side.FRIENDLY.spec(), null);
        h.assertTrue(friend != null, "spawned");
        String name = friend.getGameProfile().getName();
        h.startSequence().thenIdle(5).thenExecute(() -> limitAmmunition(friend, 3, 30)).thenIdle(250).thenExecute(() -> {
            h.assertTrue(reloads(name) >= 1 && reloads(name) <= 2, "reloads " + reloads(name));
            clear(h, friend);
        }).thenSucceed();
    }

    private static int reloads(String name) {
        for (JsonElement e : SoldierControl.status()) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("name").getAsString().equals(name)) return o.get("reloads").getAsInt();
        }
        return -1;
    }

    /** Someone in plain sight a few blocks away is shot at within a couple of seconds, not after a cautious peek cycle. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "soldier_face_to_face", timeoutTicks = 90)
    public static void anEnemyFiresPromptlyOnSomeoneInPlainSight(GameTestHelper h) {
        arena(h);
        ServerPlayer person = person(h, 1, 0);
        ServerPlayer foe = Soldiers.spawn(h.getLevel(), at(h, 8, 0), 90, SoldierSides.Side.ENEMY.spec(), null);
        h.assertTrue(foe != null, "spawned");
        String name = foe.getGameProfile().getName();
        h.succeedWhen(() -> {
            h.assertTrue(shots(name) > 0, "enemy has not fired at someone 7 blocks away in the open");
            clear(h, foe, person);
        });
    }
}
