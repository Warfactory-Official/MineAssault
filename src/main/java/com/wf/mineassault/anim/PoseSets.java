package com.wf.mineassault.anim;

import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.GunPoses;
import com.wf.ahf.pose.PoseClip;
import com.wf.ahf.pose.PoseLibrary;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.PoseFile;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Third-person body animation sets: AHF animation GLBs (TACZ default sets baked), shipped at
 * {@code assets/mineassault/animations/}, plus pack sets ({@code Content.poseSets}). Registered with AHF's pose
 * library at construction on both sides (the rig reads them on a dedicated server); the client draws them through
 * AHF {@code RenderPose}.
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

    private static final Map<ResourceLocation, PoseFile> FILES = new LinkedHashMap<>();

    private PoseSets() {
    }

    /** Gun on the left shoulder (`_mirror` upper clip); another mod's set (CombinedAssault seats) owns its shoulder. */
    public static boolean leftShoulder(@Nullable GunPoses.Selection sel) {
        return sel != null && sel.mirror() && ids().contains(sel.set());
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
    public static void register(Map<ResourceLocation, PoseFile> packSets) {
        List<ResourceLocation> builtIn = new ArrayList<>(IDS);
        EXTRA.values().forEach(x -> builtIn.add(x.set()));
        for (ResourceLocation id : builtIn) {
            PoseFile file = read(id);
            List<String> p = problems(file.glb());
            if (!p.isEmpty()) {
                throw new IllegalStateException(id + ": " + p);
            }
            FILES.put(id, file);
        }
        FILES.putAll(packSets);
        FILES.forEach((id, file) -> {
            try {
                PoseLibrary.register(id, new ByteArrayInputStream(file.glb()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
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

    /** Load errors of an AHF animation GLB; empty => {@link PoseLibrary#register} accepts it. */
    public static List<String> problems(byte[] glb) {
        Map<String, PoseClip> clips;
        try {
            clips = PoseClip.read(glb);
        } catch (RuntimeException e) {
            return List.of("invalid clip: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
        List<String> out = new ArrayList<>();
        for (String r : REQUIRED) {
            if (!clips.containsKey(r)) {
                out.add("missing clip '" + r + "'");
            }
        }
        return out;
    }

    private static PoseFile read(ResourceLocation id) {
        String path = "/assets/" + id.getNamespace() + "/animations/" + id.getPath() + ".glb";
        try (InputStream in = PoseSets.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing " + path);
            }
            return new PoseFile(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
