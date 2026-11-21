package com.wf.mineassault.harness;

import com.wf.wflib.soldier.api.SoldierControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Local filming-world controls; never run against the replay server or a remote multiplayer server. */
final class HarnessStage {
    private HarnessStage() {}

    static void checkWorldName(String name) {
        if (!name.matches("[A-Za-z0-9_-]{1,48}")) throw new IllegalArgumentException("Invalid world name");
        if (!name.startsWith("wf_showcase_")) throw new IllegalArgumentException("Filming world names must start with wf_showcase_");
    }

    static String openWorld(String name) {
        checkWorldName(name);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null || mc.getSingleplayerServer() != null) throw new IllegalStateException("Return to the title screen first");
        if (!Files.isRegularFile(mc.gameDirectory.toPath().resolve("saves").resolve(name).resolve("level.dat"))) {
            throw new IllegalArgumentException("No saved filming world: " + name);
        }
        mc.createWorldOpenFlows().openWorld(name, () -> mc.setScreen(new TitleScreen()));
        // Modded saves can ask for a backup on reopen; take the native backup before continuing.
        for (int i = 0; i < 2 && mc.screen instanceof BackupConfirmScreen; i++) {
            var screen = mc.screen;
            Button backup = mc.screen.children().stream().filter(child -> child instanceof Button button
                    && button.getMessage().equals(Component.translatable("selectWorld.backupJoinConfirmButton")))
                    .map(child -> (Button) child).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Cannot find the world backup button"));
            backup.onPress();
            if (mc.screen == screen) break;
        }
        return "Opening " + name;
    }

    static String createWorld(String name) {
        checkWorldName(name);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null || mc.getSingleplayerServer() != null) throw new IllegalStateException("Return to the title screen first");
        if (Files.exists(mc.gameDirectory.toPath().resolve("saves").resolve(name))) {
            throw new IllegalArgumentException("World already exists; refusing to replace it: " + name);
        }
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, false, Difficulty.NORMAL, true,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(name, settings, new WorldOptions(1L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(), mc.screen);
        return "Creating " + name;
    }

    /** The scripted-bot tools drive WFLib's soldier AI, which is optional. */
    private static void needSoldiers() {
        if (!com.wf.mineassault.soldier.SoldierSystem.soldiers()) {
            throw new IllegalStateException("WFLib's soldier system is off (wflib-features.toml): scripted bots are unavailable");
        }
    }

    static <T> T onServer(Callable<T> task) {
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null || FlashbackBridge.replayServer() != null) {
            throw new IllegalStateException("Staging requires a live local singleplayer world, not a replay or remote server");
        }
        if (!server.getWorldData().getLevelName().startsWith("wf_showcase_")) {
            throw new IllegalStateException("Staging is restricted to disposable wf_showcase_ worlds");
        }
        try {
            return server.submit(() -> {
                try {
                    return task.call();
                } catch (Exception e) {
                    throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
                }
            }).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw cause instanceof RuntimeException r ? r : new IllegalStateException(cause);
        }
    }

    static JsonObject command(JsonObject args) {
        return onServer(() -> {
            MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
            JsonArray messages = new JsonArray();
            CommandSource output = new CommandSource() {
                public void sendSystemMessage(Component message) { messages.add(message.getString()); }
                public boolean acceptsSuccess() { return true; }
                public boolean acceptsFailure() { return true; }
                public boolean shouldInformAdmins() { return false; }
            };
            var source = server.createCommandSourceStack().withSource(output);
            if (args.has("as_player")) {
                ServerPlayer player = server.getPlayerList().getPlayerByName(args.get("as_player").getAsString());
                if (player == null) throw new IllegalArgumentException("Player is not online");
                source = source.withEntity(player).withPosition(player.position()).withLevel(player.serverLevel());
            }
            String command = args.get("command").getAsString();
            int[] result = {0};
            boolean[] success = {false};
            server.getCommands().performPrefixedCommand(source.withCallback((ok, value) -> {
                result[0] = value;
                success[0] = ok;
            }), command);
            JsonObject response = new JsonObject();
            response.addProperty("result", result[0]);
            response.addProperty("success", success[0]);
            response.add("messages", messages);
            return response;
        });
    }

    static JsonArray players() {
        return onServer(() -> {
            JsonArray result = new JsonArray();
            for (ServerPlayer p : Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayers()) {
                JsonObject player = new JsonObject();
                player.addProperty("name", p.getGameProfile().getName());
                player.addProperty("uuid", p.getUUID().toString());
                player.addProperty("scripted", p.getClass().getName().equals("carpet.patches.EntityPlayerMPFake"));
                player.addProperty("x", p.getX());
                player.addProperty("y", p.getY());
                player.addProperty("z", p.getZ());
                player.addProperty("health", p.getHealth());
                player.addProperty("item", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
                try {
                    Object hub = Class.forName("com.flansmod.warforge.common.WarForgeMod").getField("FACTIONS").get(null);
                    Object registry = hub.getClass().getField("registry").get(hub);
                    Object faction = registry.getClass().getMethod("getFactionOfPlayer", UUID.class).invoke(registry, p.getUUID());
                    if (faction != null) {
                        player.addProperty("faction", String.valueOf(FlashbackBridge.call(faction, "getName")));
                        player.addProperty("role", String.valueOf(FlashbackBridge.call(faction, "getRole", p.getUUID())));
                    }
                } catch (ClassNotFoundException e) {
                    // Warforge is optional for general cast staging.
                }
                result.add(player);
            }
            return result;
        });
    }

    static JsonObject faction(JsonObject args) {
        return onServer(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            ServerPlayer leader = server.getPlayerList().getPlayerByName(args.get("leader").getAsString());
            if (leader == null) throw new IllegalArgumentException("Leader is not online");
            Object hub = Class.forName("com.flansmod.warforge.common.WarForgeMod").getField("FACTIONS").get(null);
            Object registry = hub.getClass().getField("registry").get(hub);
            if (FlashbackBridge.call(registry, "getFactionOfPlayer", leader.getUUID()) != null) {
                throw new IllegalStateException("Leader already belongs to a faction");
            }
            BlockPos pos = new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
            var blockEntity = placeAs(leader, "warforge:citadelblock", pos);
            Object lifecycle = hub.getClass().getField("lifecycle").get(hub);
            boolean created = (boolean) FlashbackBridge.call(lifecycle, "requestCreate", blockEntity, leader,
                    args.get("name").getAsString(), args.get("colour").getAsInt());
            if (!created) throw new IllegalStateException("Warforge refused faction creation");
            JsonObject result = new JsonObject();
            result.addProperty("created", true);
            result.addProperty("name", args.get("name").getAsString());
            return result;
        });
    }

    /** {@code player} places {@code itemId} on the top face below {@code pos} through the item's normal placement. */
    private static BlockEntity placeAs(ServerPlayer player, String itemId, BlockPos pos) {
        if (!player.serverLevel().isEmptyBlock(pos)) throw new IllegalArgumentException(itemId + " position is occupied");
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
        if (item == Items.AIR) throw new IllegalStateException("Item is missing: " + itemId);
        ItemStack previous = player.getMainHandItem();
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
            var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
            item.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, previous);
        }
        var blockEntity = player.serverLevel().getBlockEntity(pos);
        if (blockEntity == null) throw new IllegalStateException(itemId + " placement was refused; inspect the position and Warforge claim rules");
        return blockEntity;
    }

    private static ServerPlayer online(JsonObject args, String key) {
        ServerPlayer p = Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayerByName(args.get(key).getAsString());
        if (p == null) throw new IllegalArgumentException(key + " is not online");
        return p;
    }

    private static Object hub() throws ReflectiveOperationException {
        return Class.forName("com.flansmod.warforge.common.WarForgeMod").getField("FACTIONS").get(null);
    }

    /** {@code player} places an item (siege camp, claim block, ...) through normal placement. */
    static JsonObject place(JsonObject args) {
        return onServer(() -> {
            BlockPos pos = new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
            var be = placeAs(online(args, "player"), args.get("item").getAsString(), pos);
            JsonObject result = new JsonObject();
            result.addProperty("placed", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()).toString());
            return result;
        });
    }

    /** The officer's start request for the camp at x/y/z toward (dx, dz), as the camp UI sends it; then all sieges. */
    static JsonArray siege(JsonObject args) {
        onServer(() -> {
            ServerPlayer officer = online(args, "officer");
            Object hub = hub();
            Class<?> dimPos = Class.forName("com.flansmod.warforge.common.util.DimBlockPos");
            Object camp = dimPos.getConstructor(ResourceKey.class, int.class, int.class, int.class)
                    .newInstance(officer.level().dimension(), args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
            FlashbackBridge.call(hub.getClass().getField("siegeService").get(hub), "requestStartSiege", officer, camp,
                    new Vec3i(args.get("dx").getAsInt(), 0, args.get("dz").getAsInt()));
            return null;
        });
        return sieges();
    }

    /** Warforge's server-side claim removal for the claim at x/y/z (e.g. a previous take's siege camp). */
    static JsonObject unclaim(JsonObject args) {
        return onServer(() -> {
            Object hub = hub();
            var level = Minecraft.getInstance().getSingleplayerServer().overworld();
            Object pos = Class.forName("com.flansmod.warforge.common.util.DimBlockPos")
                    .getConstructor(ResourceKey.class, int.class, int.class, int.class)
                    .newInstance(level.dimension(), args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
            JsonObject result = new JsonObject();
            result.addProperty("removed", (boolean) FlashbackBridge.call(hub.getClass().getField("claimService").get(hub),
                    "requestRemoveClaimServer", pos));
            return result;
        });
    }

    /** Resend WarForge's time update (yield/siege-day timers) to everyone: it only goes out at login and on day
     *  changes, so a recording started later would not contain it. */
    static String resync() {
        return onServer(() -> {
            Object packet = Class.forName("com.flansmod.warforge.common.WarClock").getMethod("timeUpdate").invoke(null);
            Object network = Class.forName("com.flansmod.warforge.common.WarForgeMod").getField("NETWORK").get(null);
            for (var m : network.getClass().getMethods()) {        // overloaded: pick the PacketBase one
                if (m.getName().equals("sendToAll") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(packet)) {
                    m.invoke(network, packet);
                    return "time update sent";
                }
            }
            throw new IllegalStateException("WarForge sendToAll(PacketBase) not found");
        });
    }

    static JsonArray sieges() {
        return onServer(() -> {
            Object hub = hub();
            Object registry = hub.getClass().getField("registry").get(hub);
            JsonArray out = new JsonArray();
            for (Object siege : (Collection<?>) FlashbackBridge.call(hub.getClass().getField("sieges").get(hub), "all")) {
                JsonObject o = new JsonObject();
                for (String side : new String[]{"attackingFaction", "defendingFaction"}) {
                    Object faction = FlashbackBridge.call(registry, "getFaction", siege.getClass().getField(side).get(siege));
                    o.addProperty(side, faction == null ? "?" : String.valueOf(FlashbackBridge.call(faction, "getName")));
                }
                o.addProperty("attack", (int) FlashbackBridge.call(siege, "getAttackProgress"));
                o.addProperty("attackThreshold", (int) FlashbackBridge.call(siege, "getAttackSuccessThreshold"));
                o.addProperty("defence", (int) FlashbackBridge.call(siege, "getDefenceProgress"));
                o.addProperty("defenceThreshold", (int) FlashbackBridge.call(siege, "getDefenceThreshold"));
                o.addProperty("finished", siege.getClass().getField("finished").getBoolean(siege));
                out.add(o);
            }
            return out;
        });
    }

    static JsonObject bot(JsonObject args) {
        needSoldiers();
        return onServer(() -> {
            ServerPlayer p = Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayerByName(args.get("name").getAsString());
            if (p != null && !p.getClass().getName().equals("carpet.patches.EntityPlayerMPFake"))
                throw new IllegalArgumentException("Only scripted players may be directed");
            return SoldierControl.order(args);
        });
    }

    static JsonArray squad(JsonObject args) {
        needSoldiers();
        return onServer(() -> SoldierControl.squad(args));
    }

    static String closeWorld() {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        onServer(() -> true); // validates local wf_showcase_ world and rejects replays/remote servers
        var recording = FlashbackBridge.recording(new JsonObject());
        if (recording.get("recording").getAsBoolean() || recording.get("saving").getAsBoolean())
            throw new IllegalStateException("Finish the recording and wait for its save before leaving");
        if (mc.getSingleplayerServer() == server) {
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
        }
        return "Closed filming world through Minecraft's save-and-disconnect path";
    }

    static JsonArray bots() {
        needSoldiers();
        return onServer(SoldierControl::status);
    }

    static String clearBots() {
        needSoldiers();
        return onServer(SoldierControl::clear);
    }

    static String arm(JsonObject args) {
        needSoldiers();
        return onServer(() -> {
            ServerPlayer p = online(args, "player");
            if (!p.getClass().getName().equals("carpet.patches.EntityPlayerMPFake")) throw new IllegalArgumentException("Only scripted players are armed");
            return SoldierControl.arm(p, ResourceLocation.parse(args.get("gun").getAsString()), args.has("mags") ? args.get("mags").getAsInt() : 4);
        });
    }
}
