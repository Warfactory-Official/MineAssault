package com.wf.mineassault;

import com.wf.mineassault.aim.AimSystem;
import com.wf.mineassault.anim.AnimSystem;
import com.wf.mineassault.attach.AttachSystem;
import com.wf.mineassault.coop.CoopSystem;
import com.wf.mineassault.fire.FireSystem;
import com.wf.mineassault.fx.FxSystem;
import com.wf.mineassault.grenade.GrenadeSystem;
import com.wf.mineassault.guided.GuidedSystem;
import com.wf.mineassault.gun.GunSystem;
import com.wf.mineassault.harness.HarnessSystem;
import com.wf.mineassault.labs.LabsSystem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackSystem;
import com.wf.mineassault.soldier.SoldierSystem;
import com.wf.mineassault.stance.StanceSystem;
import com.wf.mineassault.view.ViewSystem;
import com.wf.wflib.core.api.WFSystems;
import com.wf.wflib.packs.api.PackHost;
import com.wf.wflib.packs.api.PackHosts;
import com.wf.wflib.packs.api.PackSpec;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

import java.util.List;

@Mod(MineAssault.MOD_ID)
public final class MineAssault {
    public static final String MOD_ID = "mineassault";
    /** Declaration order = {@code register} order = relative order of same-priority listeners. */
    public static final List<MineAssaultSystem> SYSTEMS = List.of(
            new PackSystem(),
            new GunSystem(),
            new AttachSystem(),
            new AimSystem(),
            new StanceSystem(),
            new GrenadeSystem(),
            new com.wf.mineassault.camera.CameraSystem(),
            new FireSystem(),
            new GuidedSystem(),
            new CoopSystem(),
            new FxSystem(),
            new AnimSystem(),
            new ViewSystem(),
            new SoldierSystem(),
            new HarnessSystem(),
            new LabsSystem());

    private static volatile Content content = Content.EMPTY;
    private static PackHost packs;

    public MineAssault(IEventBus modBus, ModContainer container, Dist dist) {
        WFSystems.require(MOD_ID, "wflib:packs");
        // WFLib's soldiers are optional: guns, packs and everything else work without them, and the soldier pieces of MineAssault stand down
        // (see SoldierSystem#soldiers)
        packs = PackHosts.register(packSpec());
        WFSystems.define(MOD_ID, modBus, container, SYSTEMS);
        if (dist.isClient()) {
            WFSystems.startClient(MOD_ID, modBus);
        }
    }

    public static PackSpec packSpec() {
        return PackSpec.builder(MOD_ID, "MineAssault content").keys("tab").packFormat(34)
                .hashed(MineAssault::hashed).clientResources().build();
    }

    public static PackHost packs() {
        return packs;
    }

    /** Hash set: defs, pose sets, model frames. */
    static boolean hashed(String path) {
        if (path.startsWith("mineassault/")) {
            return path.endsWith(".json");
        }
        if (!path.startsWith("assets/")) {
            return false;
        }
        String[] parts = path.split("/");
        return path.endsWith(".gltf") || path.endsWith(".glb")
                || parts.length > 3 && parts[2].equals("player_animator") && path.endsWith(".json");
    }

    /** Installed packs; linked at item registration, replaced by a content reload. */
    public static Content content() {
        return content;
    }

    public static void content(Content c) {
        content = c;
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
