package com.wf.mineassault.labs;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.labs.gametest.GunParityGameTest;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.wflib.labs.api.LabContent;
import com.wf.wflib.labs.api.LabContents;
import com.wf.wflib.labs.api.LabLauncher;
import com.wf.wflib.labs.api.LabLaunchers;
import com.wf.wflib.labs.api.LabProducers;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class LabsSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "labs";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "aim", "fire", "wflib:labs");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, GunParityGameTest.class);
        LabProducers.register(new GunProducer());
        LabProducers.register(new SustainedProducer());
        LabContents.register(new Content());
        LabLaunchers.registerLazy(MineAssault.MOD_ID + ":guns", () -> GunConfigs.all().stream().<LabLauncher>map(GunLauncher::new).toList());
    }

    private static final class Content implements LabContent {
        @Override
        public String id() {
            return MineAssault.MOD_ID + ":packs";
        }

        @Override
        public Map<String, String> packs() {
            Map<String, String> out = new TreeMap<>();
            for (ContentPack p : MineAssault.content().packs()) {
                out.put(p.id(), p.sha256());
            }
            return out;
        }

        @Override
        public boolean dev(String contentId) {
            ResourceLocation id = ResourceLocation.tryParse(contentId);
            if (id == null) {
                return false;
            }
            ContentPack owner = GunConfigs.packOf(id);
            return GunConfigs.dev(owner);
        }
    }
}
