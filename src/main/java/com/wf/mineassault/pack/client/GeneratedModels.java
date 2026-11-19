package com.wf.mineassault.pack.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.Display;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * In-memory resource pack, bottom of the stack (a pack's own files win), per def: glTF model =>
 * {@code models/item/<path>.json = builtin/entity} (vanilla hands the item to its {@code GemRenderItemRenderer}); none
 * => flat {@code item/generated} icon of {@code <ns>:item/<path>}, with a MineAssault silhouette of the def kind at that
 * texture path for packs that ship none.
 */
public final class GeneratedModels implements PackResources {
    /** Pack calibre items: WFLib template (GemRender cartridge renderer). */
    static final byte[] CARTRIDGE = "{\"parent\":\"wflib:item/cartridge\"}".getBytes(StandardCharsets.UTF_8);
    static final byte[] BUILTIN_ENTITY = "{\"parent\":\"builtin/entity\",\"gui_light\":\"side\"}"
            .getBytes(StandardCharsets.UTF_8);

    private final PackLocationInfo info;
    private final Map<ResourceLocation, byte[]> files;
    private final Set<String> namespaces = new HashSet<>();

    GeneratedModels(PackLocationInfo info, Map<ResourceLocation, byte[]> files) {
        this.info = info;
        this.files = files;
        files.keySet().forEach(rl -> namespaces.add(rl.getNamespace()));
    }

    /** Item model + fallback texture files keyed by resource location under {@code assets/}. */
    public static Map<ResourceLocation, byte[]> files(Content c) {
        Map<ResourceLocation, byte[]> out = new LinkedHashMap<>();
        c.guns().forEach((id, d) -> add(out, id, d.display(), "gun"));
        c.magazines().forEach((id, d) -> add(out, id, d.display(), "magazine"));
        c.calibres().values().forEach(cal -> out.put(cal.itemId().withPath(p -> "models/item/" + p + ".json"),
                CARTRIDGE));
        c.attachments().forEach((id, d) -> add(out, id, d.display(), "attachment"));
        c.grenades().forEach((id, d) -> add(out, id, d.display(), "grenade"));
        c.armor().forEach((id, d) -> add(out, id, d.display(), "armor"));
        c.backpacks().forEach((id, d) -> add(out, id, d.display(), "backpack"));
        c.cameras().forEach((id, d) -> add(out, id, d.display(), "camera"));
        return out;
    }

    private static void add(Map<ResourceLocation, byte[]> out, ResourceLocation id, Display d, String kind) {
        ResourceLocation model = id.withPath(p -> "models/item/" + p + ".json");
        if (d.model() != null) {
            out.put(model, BUILTIN_ENTITY);
            return;
        }
        out.put(model, ("{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"" + id.getNamespace()
                + ":item/" + id.getPath() + "\"}}").getBytes(StandardCharsets.UTF_8));
        out.put(id.withPath(p -> "textures/item/" + p + ".png"), fallback(kind));
    }

    private static final Map<String, byte[]> FALLBACK = new HashMap<>();

    private static byte[] fallback(String kind) {
        return FALLBACK.computeIfAbsent(kind, k -> {
            String path = "/assets/mineassault/textures/item/fallback_" + k + ".png";
            try (InputStream in = GeneratedModels.class.getResourceAsStream(path)) {
                if (in == null) {
                    throw new IllegalStateException("missing " + path);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    public static Pack pack(Content c) {
        PackLocationInfo info = new PackLocationInfo(MineAssault.MOD_ID + "/generated_item_models",
                Component.literal("MineAssault item models"), PackSource.BUILT_IN, Optional.empty());
        Map<ResourceLocation, byte[]> files = files(c);
        Pack p = Pack.readMetaAndCreate(info, new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo location) {
                return new GeneratedModels(location, files);
            }

            @Override
            public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
                return new GeneratedModels(location, files);
            }
        }, PackType.CLIENT_RESOURCES, new PackSelectionConfig(true, Pack.Position.BOTTOM, false));
        if (p == null) {
            throw new IllegalStateException("generated item model pack unreadable");
        }
        return p;
    }

    @Nullable
    @Override
    public IoSupplier<InputStream> getRootResource(String... elements) {
        return null;
    }

    @Nullable
    @Override
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
        byte[] b = type == PackType.CLIENT_RESOURCES ? files.get(location) : null;
        return b == null ? null : () -> new ByteArrayInputStream(b);
    }

    @Override
    public void listResources(PackType type, String namespace, String path, ResourceOutput out) {
        if (type != PackType.CLIENT_RESOURCES) {
            return;
        }
        String prefix = path + "/";
        files.forEach((rl, b) -> {
            if (rl.getNamespace().equals(namespace) && rl.getPath().startsWith(prefix)) {
                out.accept(rl, () -> new ByteArrayInputStream(b));
            }
        });
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == PackType.CLIENT_RESOURCES ? namespaces : Set.of();
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Override
    public <T> T getMetadataSection(MetadataSectionSerializer<T> s) {
        return s == PackMetadataSection.TYPE ? (T) new PackMetadataSection(info.title(),
                SharedConstants.getCurrentVersion().getPackVersion(PackType.CLIENT_RESOURCES), Optional.empty()) : null;
    }

    @Override
    public PackLocationInfo location() {
        return info;
    }

    @Override
    public void close() {
    }
}
