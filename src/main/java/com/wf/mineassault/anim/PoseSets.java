package com.wf.mineassault.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.pose.PoseClip;
import com.norwood.ahf.pose.PoseLibrary;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Third-person body animation sets: TACZ default player-animator files, shipped at
 * {@code assets/mineassault/player_animator/}, plus pack sets ({@code Content.poseSets}). Registered with AHF's pose
 * library at construction on both sides (the rig reads them on a dedicated server); the client also plays them through
 * PlayerAnimator.
 */
public final class PoseSets {
    public static final ResourceLocation RIFLE = MineAssault.id("rifle_default");
    public static final ResourceLocation PISTOL = MineAssault.id("pistol_default");
    public static final ResourceLocation MINIGUN = MineAssault.id("minigun");
    public static final ResourceLocation RPG = MineAssault.id("rpg");
    /** Gun sets ({@code thirdPerson.animation} built-ins). */
    public static final Set<ResourceLocation> IDS = Set.of(RIFLE, PISTOL, MINIGUN, RPG);
    /** Built-in sets of other systems + their AHF pose set provider, added after the gun's. */
    public static final OrderedRegistry<Extra> EXTRA = OrderedRegistry.create("mineassault:pose_sets");
    /** {@link GunPoses#fallback} roots of the standing selection; absent => no body pose while standing. */
    public static final List<String> REQUIRED = List.of("hold_upper", "hold_lower");

    private static final Map<ResourceLocation, JsonObject> FILES = new LinkedHashMap<>();

    private PoseSets() {
    }

    public record Extra(ResourceLocation set, Function<LivingEntity, ResourceLocation> poseSet) {
    }

    /**
     * Set of a gun: {@code thirdPerson.animation}, else {@code pose.hold}, else stockless (no {@code butt}) => pistol
     * (first person: {@code WeaponPose.pistol}; rig length is client-only).
     */
    public static ResourceLocation of(GunDef def) {
        if (def.poseSet() != null) {
            return def.poseSet();
        }
        GunDef.Hold hold = def.pose().hold();
        if (hold != null) {
            return hold == GunDef.Hold.PISTOL ? PISTOL : RIFLE;
        }
        SemanticRig rig = MineAssault.content().semanticRigs().get(def.id());
        return rig != null && !rig.has(RigRole.BUTT) ? PISTOL : RIFLE;
    }

    /** Once, mod construction; {@code packSets} validated by {@link #problems}. */
    public static void register(Map<ResourceLocation, JsonObject> packSets) {
        List<ResourceLocation> builtIn = new ArrayList<>(IDS);
        EXTRA.values().forEach(x -> builtIn.add(x.set()));
        for (ResourceLocation id : builtIn) {
            JsonObject json = read(id);
            List<String> p = problems(json);
            if (!p.isEmpty()) {
                throw new IllegalStateException(id + ": " + p);
            }
            FILES.put(id, json);
        }
        FILES.putAll(packSets);
        FILES.forEach(PoseLibrary::register);
        AhfHooks.addHeldGun(stack -> stack.getItem() instanceof GunItem);
        AhfHooks.addPoseSet(e -> e.getMainHandItem().getItem() instanceof GunItem g ? of(g.def()) : null);
        // over-the-shoulder launchers: sight + backblast side fixed
        AhfHooks.addRightShoulderOnly(stack -> stack.getItem() instanceof GunItem g && of(g.def()).equals(RPG));
        EXTRA.values().forEach(x -> AhfHooks.addPoseSet(x.poseSet()));
        ServerGunMotion.register();
        GunOutline.register();
    }

    /**
     * Third-person one-shot of a gun action; null => none. Both sides (render clip, server rig). Reloads: none (the
     * gun's family motion moves gun + hands, {@code ThirdPersonGuns}; a body clip would move the hold under it).
     */
    @Nullable
    public static GunPoses.Once once(GunAction action) {
        return switch (action) {
            case FIRE, FIRE_LAST, FIRE_ADS, FIRE_LAST_ADS -> GunPoses.Once.FIRE;
            default -> null;
        };
    }

    /** Built-in and pack ids, registration order. */
    public static Set<ResourceLocation> ids() {
        return Collections.unmodifiableSet(FILES.keySet());
    }

    /** Load errors of a player-animator file; empty => {@link PoseLibrary#register} accepts it. */
    public static List<String> problems(JsonObject file) {
        if (!(file.get("animations") instanceof JsonObject anims)) {
            return List.of("no 'animations' object");
        }
        Map<String, PoseClip> clips;
        try {
            clips = PoseClip.parseFile(file);
        } catch (RuntimeException e) {
            return List.of("invalid clip: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
        List<String> out = new ArrayList<>();
        if (clips.size() != anims.size()) {
            out.add("clip names collide ignoring case");
        }
        for (String r : REQUIRED) {
            if (!clips.containsKey(r)) {
                out.add("missing clip '" + r + "'");
            }
        }
        for (Map.Entry<String, JsonElement> a : anims.entrySet()) {
            if (a.getValue() instanceof JsonObject clip && clip.get("bones") instanceof JsonObject bones) {
                for (Map.Entry<String, JsonElement> b : bones.entrySet()) {
                    if (b.getValue() instanceof JsonObject bone && bone.get("rotation") != null) {
                        rotationEnds(a.getKey() + " " + b.getKey(), bone.get("rotation"), out);
                    }
                }
            }
        }
        return out;
    }

    /**
     * PA blends a track's ends with the incoming angle clamped to [-180, 180) (end: 3-tick tail to stop; start: before a
     * late first key), numerically => an end key a turn away swings the bone the long way round.
     */
    private static void rotationEnds(String where, JsonElement rot, List<String> out) {
        if (!(rot instanceof JsonObject keys)) {
            angles(where, rot, out);
            return;
        }
        Map.Entry<String, JsonElement> first = null;
        Map.Entry<String, JsonElement> last = null;
        for (Map.Entry<String, JsonElement> k : keys.entrySet()) {
            double t = Double.parseDouble(k.getKey());
            if (first == null || t < Double.parseDouble(first.getKey())) {
                first = k;
            }
            if (last == null || t > Double.parseDouble(last.getKey())) {
                last = k;
            }
        }
        if (last == null) {
            return;
        }
        angles(where + " @" + last.getKey(), post(last.getValue()), out);
        if (Double.parseDouble(first.getKey()) > 0) {
            angles(where + " @" + first.getKey(), post(first.getValue()), out);
        }
    }

    /** Value the key leaves at: {@code post}, else {@code vector} (bare array: itself). */
    private static JsonElement post(JsonElement key) {
        JsonElement v = key instanceof JsonObject o ? o.has("post") ? o.get("post") : o.get("vector") : key;
        return v instanceof JsonObject o ? o.get("vector") : v;
    }

    private static void angles(String where, JsonElement v, List<String> out) {
        if (!(v instanceof JsonArray a)) {
            return;
        }
        for (JsonElement e : a) {
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() && Math.abs(e.getAsDouble()) > 180) {
                out.add(where + ": end rotation " + a + " outside +-180 (shift the track by whole turns)");
                return;
            }
        }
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
