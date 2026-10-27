package com.wf.mineassault;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.ContentReloadedEvent;
import com.wf.mineassault.pack.PackException;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.round.Round;
import com.wf.wflib.MissileModels;
import com.wf.wflib.item.MissilePresetRegistry;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Content reload: server {@code /reload} (read off-thread, swap on the server thread, clients told) and client
 * reconcile against a remote server ({@link PackHandshake}). Registry-bound change => {@link PackException}, old
 * content kept.
 */
public final class ContentReload {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int SHOWN = 8;

    private ContentReload() {
    }

    /** {@code packsDir} + launch-time jar packs -> linked, checked content; registry-bound change => throws. */
    public static Content read(Path packsDir) {
        long t0 = System.nanoTime();
        Content c = PackLoader.link(PackLoader.load(MineAssault.jarPacks(), packsDir, ModList.get()::isLoaded));
        PackLoader.checkWarheads(c, WarheadRegistry::exists);
        PackLoader.checkLaunchers(c, MissilePresetRegistry::exists, WarheadRegistry::exists, MissileModels::exists,
                BuiltInRegistries.ITEM::containsKey);
        List<String> frozen = restartRequired(MineAssault.content(), c);
        if (!frozen.isEmpty()) {
            throw new PackException(frozen);
        }
        MineAssault.log(c, t0);
        return c;
    }

    /** Owning thread of {@link MineAssault#content}: server thread, or the client's when no server runs in-process. */
    public static void apply(Content c) {
        MineAssault.content(c);
        ModContent.rebind(c);
        Round.clear();
        NeoForge.EVENT_BUS.post(new ContentReloadedEvent(c));
    }

    /**
     * Facts fixed at registration: item ids (+ model presence: client item extensions), creative tabs, WFLib ammo,
     * AHF pose sets, gun default state.
     */
    static List<String> restartRequired(Content old, Content fresh) {
        List<String> out = new ArrayList<>();
        ids(out, "magazines", old.magazines().keySet(), fresh.magazines().keySet());
        ids(out, "attachments", old.attachments().keySet(), fresh.attachments().keySet());
        ids(out, "guns", old.guns().keySet(), fresh.guns().keySet());
        ids(out, "grenades", old.grenades().keySet(), fresh.grenades().keySet());
        ids(out, "armor", old.armor().keySet(), fresh.armor().keySet());
        ids(out, "backpacks", old.backpacks().keySet(), fresh.backpacks().keySet());
        if (out.isEmpty()) {
            frozen(old, fresh, out);
        }
        return out.stream().map(m -> "restart required: " + m).toList();
    }

    private static void frozen(Content old, Content fresh, List<String> out) {
        Map<String, ModContent.Tab> oldTabs = byId(ModContent.tabs(old)), freshTabs = byId(ModContent.tabs(fresh));
        changed(out, "creative tabs", oldTabs, freshTabs);
        // TODO(wflib): Ammo frozen at item registration; no replace.
        changed(out, "calibres (WFLib ammo)", old.calibres(), fresh.calibres());
        changed(out, "rounds (WFLib ammo)", added(old), added(fresh));
        // TODO(ahf): PoseLibrary registers once; no replace.
        changed(out, "pose sets", old.poseSets(), fresh.poseSets());
        Map<ResourceLocation, Boolean> oldModels = new LinkedHashMap<>(), freshModels = new LinkedHashMap<>();
        modelled(old, oldModels);
        modelled(fresh, freshModels);
        changed(out, "item model presence", oldModels, freshModels);
        changed(out, "armour slot / durability / model / nvgMount / occupies / skins", frozenArmor(old), frozenArmor(fresh));
        Set<ResourceLocation> state = new TreeSet<>();
        old.guns().forEach((id, g) -> {
            if (!ModContent.initial(old, g).equals(ModContent.initial(fresh, fresh.guns().get(id)))) {
                state.add(id);
            }
        });
        if (!state.isEmpty()) {
            out.add("default gun state (slot defaults, fire modes, disposable load) changed: " + state);
        }
    }

    private static Map<ResourceLocation, ArmorDef.Frozen> frozenArmor(Content c) {
        Map<ResourceLocation, ArmorDef.Frozen> out = new LinkedHashMap<>();
        c.armor().forEach((id, a) -> out.put(id, a.frozen()));
        return out;
    }

    private static void ids(List<String> out, String type, Set<ResourceLocation> old, Set<ResourceLocation> fresh) {
        Set<ResourceLocation> added = new TreeSet<>(fresh), removed = new TreeSet<>(old);
        added.removeAll(old);
        removed.removeAll(fresh);
        if (!added.isEmpty() || !removed.isEmpty()) {
            out.add(type + ": added " + added + ", removed " + removed);
        }
    }

    private static <K extends Comparable<K>> void changed(List<String> out, String what, Map<K, ?> old,
                                                          Map<K, ?> fresh) {
        Set<K> keys = new TreeSet<>(old.keySet());
        keys.addAll(fresh.keySet());
        keys.removeIf(k -> Objects.equals(old.get(k), fresh.get(k)));
        if (!keys.isEmpty()) {
            out.add(what + " changed: " + keys);
        }
    }

    private static Map<String, ModContent.Tab> byId(Map<ContentPack, ModContent.Tab> tabs) {
        return tabs.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().id(), Map.Entry::getValue,
                (a, b) -> a, LinkedHashMap::new));
    }

    private static Map<ResourceLocation, Object> added(Content c) {
        Map<ResourceLocation, Object> out = new LinkedHashMap<>();
        c.rounds().forEach((id, r) -> {
            if (r.adds()) {
                out.put(id, r.variant());
            }
        });
        return out;
    }

    private static void modelled(Content c, Map<ResourceLocation, Boolean> out) {
        Function<Display, Boolean> has = d -> d.model() != null;
        c.guns().forEach((id, d) -> out.put(id, has.apply(d.display())));
        c.magazines().forEach((id, d) -> out.put(id, has.apply(d.display())));
        c.attachments().forEach((id, d) -> out.put(id, has.apply(d.display())));
    }

    /** {@code /reload} only: a world load reuses the content read at mod construction. */
    static void onAddReloadListeners(AddReloadListenerEvent e) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        e.addListener(new SimplePreparableReloadListener<Content>() {
            @Override
            protected Content prepare(ResourceManager resources, ProfilerFiller profiler) {
                try {
                    return read(MineAssault.packsDir());
                } catch (PackException ex) {
                    LOG.error("MineAssault content reload refused, old content kept:\n  {}",
                            String.join("\n  ", ex.problems()));
                    server.execute(() -> tellOps(server, ex.problems()));
                    throw ex;
                }
            }

            @Override
            protected void apply(Content c, ResourceManager resources, ProfilerFiller profiler) {
                ContentReload.apply(c);
                PackHandshake.broadcast();
            }
        });
    }

    private static void tellOps(MinecraftServer server, List<String> problems) {
        StringBuilder b = new StringBuilder("MineAssault content reload refused, old content kept:");
        problems.stream().limit(SHOWN).forEach(p -> b.append("\n").append(p));
        if (problems.size() > SHOWN) {
            b.append("\n... ").append(problems.size() - SHOWN).append(" more in the server log");
        }
        Component msg = Component.literal(b.toString());
        server.getPlayerList().getPlayers().stream().filter(p -> p.hasPermissions(2))
                .forEach(p -> p.sendSystemMessage(msg));
    }

    /** Refusal text for a client; null => none. */
    @Nullable
    public static String problem(@Nullable PackException e) {
        if (e == null) {
            return null;
        }
        StringBuilder b = new StringBuilder("MineAssault content reload failed:");
        e.problems().stream().limit(SHOWN).forEach(p -> b.append("\n").append(p));
        return b.toString();
    }
}
