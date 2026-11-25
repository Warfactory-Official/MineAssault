package com.wf.mineassault.gun;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;

/**
 * Barrel item models: a gun's barrel assembly {@code <gun model stem>_barrel.glb} beside its model
 * ({@code tools/barrel_models.py}). Part barrel => first member with one; spare barrel => first gun of its type.
 */
public final class BarrelModels {
    private BarrelModels() {
    }

    /** {@code gun}'s barrel model; null => no model or no file. */
    @Nullable
    public static ResourceLocation of(Content c, GunDef gun) {
        ResourceLocation model = gun.display().model();
        if (model == null || !model.getPath().endsWith(".glb")) {
            return null;
        }
        ResourceLocation barrel = model.withPath(p -> p.substring(0, p.length() - 4) + "_barrel.glb");
        for (ContentPack pack : c.packs()) {
            if (pack.defs().contains(gun.id())) {
                return Files.isRegularFile(pack.pack().root().resolve("assets").resolve(barrel.getNamespace())
                        .resolve(barrel.getPath())) ? barrel : null;
            }
        }
        return null;
    }

    @Nullable
    public static ResourceLocation of(Content c, Parts.Entry entry) {
        for (ResourceLocation id : entry.members()) {
            GunDef g = c.guns().get(id);
            ResourceLocation m = g == null ? null : of(c, g);
            if (m != null) {
                return m;
            }
        }
        return null;
    }

    /** First gun of quick-change {@code type} with a barrel model. */
    @Nullable
    public static ResourceLocation ofType(Content c, ResourceLocation type) {
        for (GunDef g : c.guns().values()) {
            if (g.barrel().type().filter(type::equals).isPresent()) {
                ResourceLocation m = of(c, g);
                if (m != null) {
                    return m;
                }
            }
        }
        return null;
    }
}
