package com.wf.mineassault.soldier;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Puts spawn-egg soldiers into the world as players and takes them out again. Server thread only. */
public final class Soldiers {
    /** A soldier is a loaded chunk-loading player and a full AI tick; this many at once is plenty. */
    public static final int CAP = 40;

    /** The two sides of an egg. Friendlies follow whoever placed them; enemies shoot every real player. */
    public enum Side {
        FRIENDLY("friendly", "Ally", false,
                List.of("ma_rifles:m4a1", "ma_rifles:mk18", "ma_assault:hk416", "ma_scar:mk16"),
                List.of("mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ach",
                        "mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ucp_uniform",
                        "mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ucp_uniform_legs",
                        "mwarchive:bundeswehr/armor/bwuniformdesert_feet")),
        ENEMY("enemy", "Hostile", true,
                List.of("ma_rifles:akm", "ma_rifles:aks_74", "ma_assault:ak_12", "ma_rifles:ak_74m"),
                List.of("mwarchive:armed_forces_of_the_russian_federation/armor/6b47",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_chest",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_legs",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_feet"));

        public final String team, prefix;
        private final boolean huntsPlayers;
        final List<String> guns, armour;

        public boolean huntsPlayers() {
            return huntsPlayers;
        }

        Side(String team, String prefix, boolean huntsPlayers, List<String> guns, List<String> armour) {
            this.team = team;
            this.prefix = prefix;
            this.huntsPlayers = huntsPlayers;
            this.guns = guns;
            this.armour = armour;
        }
    }

    private static final EquipmentSlot[] ARMOUR_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final ResourceLocation FRAG = SoldierAi.FRAG;

    private Soldiers() {
    }

    /** True while a soldier's join or death would otherwise show in chat. */
    public static boolean quiet() {
        return SoldierPlayer.quiet;
    }

    /**
     * Spawns a soldier standing at {@code at}. {@code owner} (nullable) is who a friendly follows.
     *
     * @return the soldier, or null when the cap is reached or no armed loadout exists in the installed packs
     */
    public static ServerPlayer spawn(ServerLevel level, Vec3 at, float yaw, Side side, ServerPlayer owner) {
        MinecraftServer server = level.getServer();
        ResourceLocation gun = gun(side);
        if (SoldierAi.soldiers() >= CAP || gun == null) return null;
        String name = freeName(server, side);
        GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes(("mineassault:soldier:" + name).getBytes(StandardCharsets.UTF_8)), name);
        forgetFiles(server, profile.getId());                       // leftovers of an earlier soldier of that name
        SoldierPlayer p = new SoldierPlayer(server, level, profile);
        SoldierPlayer.quiet = true;
        try {
            server.getPlayerList().placeNewPlayer(SoldierConnection.INSTANCE, p,
                    new CommonListenerCookie(profile, 0, p.clientInformation(), false));
        } finally {
            SoldierPlayer.quiet = false;
        }
        p.setGameMode(GameType.SURVIVAL);
        p.teleportTo(level, at.x, at.y, at.z, yaw, 0);
        p.setHealth(20);
        p.markPlaced();
        p.showSkinLayers();
        p.connection.resetPosition();
        level.getChunkSource().move(p);
        server.getPlayerList().broadcastAll(new ClientboundRotateHeadPacket(p, (byte) (yaw * 256 / 360)), level.dimension());
        server.getPlayerList().broadcastAll(new ClientboundTeleportEntityPacket(p), level.dimension());
        wear(p, side);

        SoldierAi.Bot b = SoldierAi.soldier(server, name, side.team, side.huntsPlayers, owner == null ? null : owner.getUUID());
        b.gun = gun;
        b.arm = true;
        b.grenades = grenades();
        b.spawn = at;
        b.spawnYaw = yaw;
        b.anchor = at;
        b.mode = SoldierAi.Mode.HOLD;
        b.holdRadius = side.huntsPlayers ? 8 : (int) SoldierBrain.ESCORT_RADIUS;
        b.watchYaw = yaw;
        return p;
    }

    /** Takes a soldier out of the world (the player list entry goes; nothing of it is kept on disk). */
    public static void remove(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        if (server == null || server.getPlayerList().getPlayer(p.getUUID()) != p) return;
        SoldierPlayer.quiet = true;
        try {
            server.getPlayerList().remove(p);
        } finally {
            SoldierPlayer.quiet = false;
        }
        forgetFiles(server, p.getUUID());
    }

    /** Server shutting down: no soldier is saved with the world. */
    public static void removeAll(MinecraftServer server) {
        for (ServerPlayer p : new ArrayList<>(server.getPlayerList().getPlayers())) {
            if (p instanceof SoldierPlayer) remove(p);
        }
        SoldierAi.forget(server);
    }

    /** The lowest unused {@code Ally_1}, {@code Hostile_2}, ... */
    static String freeName(MinecraftServer server, Side side) {
        for (int n = 1; ; n++) {
            String name = side.prefix + "_" + n;
            if (server.getPlayerList().getPlayerByName(name) == null) return name;
        }
    }

    /** One frag and two smoke grenades, for whichever of them are installed. */
    private static List<ResourceLocation> grenades() {
        return java.util.stream.Stream.of(FRAG, SoldierAi.SMOKE, SoldierAi.SMOKE).filter(BuiltInRegistries.ITEM::containsKey).toList();
    }

    private static void wear(ServerPlayer p, Side side) {
        for (int i = 0; i < ARMOUR_SLOTS.length; i++) {
            Item piece = item(ResourceLocation.tryParse(side.armour.get(i)));
            if (piece != null) p.setItemSlot(ARMOUR_SLOTS[i], new ItemStack(piece));
        }
    }

    /** The side's first installed preferred gun, else any installed gun the AI can load; null if there is none. */
    static ResourceLocation gun(Side side) {
        List<ResourceLocation> preferred = side.guns.stream().map(ResourceLocation::tryParse).toList();
        return pick(preferred, BuiltInRegistries.ITEM.keySet().stream().sorted().toList());
    }

    static ResourceLocation pick(List<ResourceLocation> preferred, Iterable<ResourceLocation> installed) {
        for (ResourceLocation id : preferred) if (id != null && usable(id)) return id;
        for (ResourceLocation id : installed) if (usable(id)) return id;
        return null;
    }

    /** A gun with a detachable magazine, which is the only kind the AI knows how to reload. */
    private static boolean usable(ResourceLocation id) {
        return item(id) instanceof GunItem g && !GunLogic.internalFeed(g.def()) && !g.def().magazines().isEmpty();
    }

    private static Item item(ResourceLocation id) {
        return id != null && BuiltInRegistries.ITEM.containsKey(id) ? BuiltInRegistries.ITEM.get(id) : null;
    }

    private static void forgetFiles(MinecraftServer server, UUID id) {
        for (Path file : List.of(server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"),
                server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat_old"),
                server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(id + ".json"),
                server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).resolve(id + ".json"))) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // a stale file is harmless: the next soldier of that name starts from a clean slate anyway
            }
        }
    }

    static String describe(ResourceLocation id) {
        return id == null ? "none" : id.toString().toLowerCase(Locale.ROOT);
    }
}
