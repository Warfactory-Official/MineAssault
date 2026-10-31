package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.BackpackDef;
import com.wf.wflib.backpack.api.BackpackItem;
import com.wf.wflib.backpack.api.BackpackSpec;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import com.wf.mineassault.pack.PackItem;

/** WFLib backpack from a pack def; spec follows {@code /reload}. */
public final class PackBackpackItem extends BackpackItem implements PackItem {
    private volatile BackpackDef def;
    private volatile BackpackSpec spec;

    public PackBackpackItem(BackpackDef def) {
        super(new Properties());
        bind(def);
    }

    private void bind(BackpackDef def) {
        this.def = def;
        this.spec = new BackpackSpec(def.slots(), def.massKg(), def.maxLoadKg(), def.contentWeight(),
                def.maxWeapons() < 0 ? List.of() : List.of(new BackpackSpec.Limit(s -> s.getItem() instanceof GunItem,
                        def.maxWeapons(), Component.translatable("mineassault.backpack.weapons"))));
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
        return spec;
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
        bind(content.backpacks().get(def.id()));
    }
}
