package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.api.event.ContentReloadedEvent;
import com.wf.wflib.barrel.api.BarrelTypes;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagazineItems;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Magazines, guns, backpacks into {@link PackItems}; part items ({@link Parts}); quick-change barrel types. */
public final class GunItems {
    private GunItems() {
    }

    public static void register(RegisterEvent event, Content content) {
        if (event.getRegistryKey().equals(Registries.ITEM)) {
            event.register(Registries.ITEM, helper -> {
                content.magazines().values().forEach(d -> PackItems.put(helper, d.id(), new PackMagazineItem(d)));
                content.guns().values().forEach(d -> PackItems.put(helper, d.id(), new GunItem(d)));
                content.backpacks().values().forEach(d -> PackItems.put(helper, d.id(), new PackBackpackItem(d)));
                Parts.register(helper, content);
            });
            barrelTypes(content);
        }
    }

    public static void onReloaded(ContentReloadedEvent e) {
        barrelTypes(MineAssault.content());
        Parts.rebind(MineAssault.content());
    }

    /** Quick-change gun barrels -> WFLib types, named after the gun. */
    private static void barrelTypes(Content content) {
        BarrelTypes.reload(MineAssault.MOD_ID, content.guns().values().stream()
                .flatMap(g -> g.barrel().type().stream()
                        .map(t -> new BarrelTypes.Type(t, PackItems.items().get(g.id()).getDescription(), g.barrel())))
                .toList());
    }

    public static void onModifyDefaultComponents(ModifyDefaultComponentsEvent event) {
        PackItems.items().values().forEach(i -> {
            switch (i) {
                case GunItem g -> event.modify(g,
                        b -> b.set(GunContent.GUN_STATE.get(), PackItems.initial(MineAssault.content(), g.def())));
                case PackMagazineItem m -> event.modify(m, b -> b.set(MagazineItems.CONTENTS.get(), MagContents.EMPTY));
                default -> {
                }
            }
        });
    }
}
