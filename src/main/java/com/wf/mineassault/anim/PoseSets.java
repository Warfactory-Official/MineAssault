package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.pose.PoseLibrary;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Third-person body animation sets: TACZ default player-animator files, shipped at
 * {@code assets/mineassault/player_animator/}. Registered with AHF's pose library at construction on both sides (the
 * rig reads them on a dedicated server); the client also plays them through PlayerAnimator.
 */
public final class PoseSets {
    public static final ResourceLocation RIFLE = MineAssault.id("rifle_default");
    public static final ResourceLocation PISTOL = MineAssault.id("pistol_default");
    public static final ResourceLocation MINIGUN = MineAssault.id("minigun");
    public static final Set<ResourceLocation> IDS = Set.of(RIFLE, PISTOL, MINIGUN);

    private static final Map<ResourceLocation, JsonObject> FILES = new LinkedHashMap<>();

    private PoseSets() {
    }

    /** Once, mod construction. */
    public static void register() {
        for (ResourceLocation id : IDS) {
            JsonObject json = read(id);
            FILES.put(id, json);
            PoseLibrary.register(id, json);
        }
        AhfHooks.addHeldGun(stack -> stack.getItem() instanceof GunItem);
        AhfHooks.addPoseSet(e -> e.getMainHandItem().getItem() instanceof GunItem g ? g.def().poseSet() : null);
    }

    /** Third-person one-shot of a gun action; null => none. Both sides (render clip, server rig). */
    @Nullable
    public static GunPoses.Once once(GunAction action) {
        return switch (action) {
            case FIRE, FIRE_LAST -> GunPoses.Once.FIRE;
            case RELOAD_TACTICAL, RELOAD_EMPTY, LOAD_START, LOAD_LOOP, BELT_LINK, UNLOAD -> GunPoses.Once.RELOAD;
            default -> null;
        };
    }

    /** Parsed file (client PlayerAnimator reads the same tree). */
    public static JsonObject file(ResourceLocation id) {
        JsonObject j = FILES.get(id);
        if (j == null) {
            throw new IllegalStateException("pose set " + id + " not registered");
        }
        return j;
    }

    private static JsonObject read(ResourceLocation id) {
        String path = "/assets/" + id.getNamespace() + "/player_animator/" + id.getPath() + ".json";
        try (InputStream in = PoseSets.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing " + path);
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
