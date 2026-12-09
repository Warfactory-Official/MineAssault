package com.wf.mineassault.gun;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.Pouches;
import com.wf.mineassault.pack.def.BackpackDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.backpack.api.BackpackItem;
import com.wf.wflib.backpack.api.BackpackSpec;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** WFLib backpack from a pack def; spec follows {@code /reload}, built on first use ({@link PackCarrierItem}). */
public final class PackBackpackItem extends BackpackItem implements PackItem {
    private volatile BackpackDef def;
    private volatile BackpackSpec spec;

    public PackBackpackItem(BackpackDef def) {
        super(new Properties());
        this.def = def;
    }

    public BackpackDef def() {
        return def;
    }

    @Override
    public Display display() {
        return def().display();
    }

    @Override
    public BackpackSpec spec() {
        BackpackSpec s = spec;
        if (s == null) {
            BackpackDef d = def;
            s = new BackpackSpec(d.slots(), d.massKg(), d.maxLoadKg(), d.contentWeight(),
                    d.maxWeapons() < 0 ? List.of() : List.of(new BackpackSpec.Limit(g -> g.getItem() instanceof GunItem,
                            d.maxWeapons(), Component.translatable("mineassault.backpack.weapons"))),
                    Pouches.of(d.pouches()));
            spec = s;
        }
        return s;
    }

    @Override
    public ResourceLocation model() {
        return def.display().model();
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.backpacks().get(def.id());
        spec = null;
    }
}
