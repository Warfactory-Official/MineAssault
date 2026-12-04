package com.wf.mineassault.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeHide;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Idle clip of a pack item per fitted attachments + shown rounds; parked parts hidden in every variant. Render thread.
 */
final class PackItemClips {
    @Nullable
    private final GunDef gun;
    /** Grenade pin / spoon node names; null => not a grenade. */
    @Nullable
    private final String[] grenadeNodes;
    private NodeTable table;
    @Nullable
    private GltfAnimation idle;
    private float idleTime;
    /** Hides of every variant: parked parts. */
    private final List<PoseDriver> fixedHide = new ArrayList<>();
    private int[] defHide = new int[0];
    /** Idle clip per shown round count, current placement. */
    private final Map<Integer, GltfAnimation> variants = new HashMap<>();
    @Nullable
    private Map<Slot, Mount> lastFitted;
    private PlacementNodes lastPlaced = PlacementNodes.NONE;
    private int lastRounds = -1;
    private GltfAnimation lastVariant;
    /** {@code parts.roundNodes}: slots + counts. */
    private int[] roundSlots = new int[0], roundCounts = new int[0];
    /** {@code GRENADE_LIVE}: pin + spoon hidden; {@code GRENADE_SPOON}: spoon subtree alone. */
    @Nullable
    private GltfAnimation liveClip;
    @Nullable
    private GltfAnimation spoonClip;

    PackItemClips(@Nullable GunDef gun, @Nullable String[] grenadeNodes) {
        this.gun = gun;
        this.grenadeNodes = grenadeNodes;
    }

    float idleTime() {
        return idleTime;
    }

    /**
     * Resolves clips for {@code m}; {@code heldRound}: node slot hidden always, -1 => none. {@code bodyOut} = idle
     * body box ({@link PackItemBody#measure}). Returns the idle palette, model space.
     */
    Matrix4f[] load(GemRenderGltfModel m, int heldRound, float[] bodyOut) {
        NodeTable t = m.layout().nodeTable();
        table = t;
        idle = null;
        idleTime = 0;
        fixedHide.clear();
        variants.clear();
        lastFitted = null;
        lastRounds = -1;
        List<PoseDriver> hide = new ArrayList<>();
        if (gun != null) {
            List<GunDef.Segment> segs = gun.animations().get(GunAction.IDLE);
            if (segs != null) {
                GunDef.Segment s = segs.getFirst();
                idle = s.clip().equals("*") ? null : m.animation(s.clip());
                idleTime = s.playbackStart();
            }
            defHide = gun.hide().stream().mapToInt(t::slotOfName).toArray();
            for (int n : defHide) {
                hide.add(NodeHide.of(t, n));
            }
            roundSlots = gun.parts().roundNodes().keySet().stream().mapToInt(t::slotOfName).toArray();
            roundCounts = gun.parts().roundNodes().values().stream().mapToInt(Integer::intValue).toArray();
            if (heldRound >= 0) {
                fixedHide.add(NodeHide.of(t, heldRound));
            }
        }
        hide.addAll(fixedHide);
        var palette = m.newPalette();
        GltfPose.evaluate(m.layout(), with(idle, hide), idleTime, palette);
        for (int slot : PackItemBody.measure(m.bounds(), palette, bodyOut)) {
            if (!t.isPosable(slot)) {
                continue; // skin palette slot or fixed node: no scale channel
            }
            fixedHide.add(NodeHide.of(t, slot));
        }
        GltfPose.evaluate(m.layout(), variant(PlacementNodes.NONE), idleTime, palette);
        if (grenadeNodes != null) {
            grenadeClips(t);
        }
        return palette;
    }

    @Nullable
    GltfAnimation clip(ItemStack stack) {
        if (gun == null) {
            PackItem.Look look = stack.getItem() instanceof PackItem p ? p.look(stack) : PackItem.Look.ASSEMBLED;
            if (look == PackItem.Look.LIVE && liveClip != null) {
                return liveClip;
            }
            if (look == PackItem.Look.SPOON && spoonClip != null) {
                return spoonClip;
            }
            return variant(PlacementNodes.NONE);
        }
        GunState s = Guns.state(stack);
        if (s.attachments() != lastFitted) {
            lastFitted = s.attachments();
            lastPlaced = PlacementNodes.of(gun, s, table);
            variants.clear();
            lastRounds = -1;
        }
        int rounds = GunLogic.internalFeed(gun) ? s.internal().total() : s.mag().map(MagRef::live).orElse(0);
        if (rounds != lastRounds) {
            lastRounds = rounds;
            lastVariant = variants.computeIfAbsent(rounds, r -> variant(lastPlaced, r));
        }
        return lastVariant;
    }

    @Nullable
    private static GltfAnimation with(@Nullable GltfAnimation clip, List<PoseDriver> extra) {
        if (extra.isEmpty()) {
            return clip;
        }
        PoseDriver[] d = extra.toArray(PoseDriver[]::new);
        return clip == null ? GltfAnimation.procedural("hide", d) : clip.with(d);
    }

    private void grenadeClips(NodeTable t) {
        List<PoseDriver> live = new ArrayList<>(fixedHide);
        int spoon = -1;
        for (String name : grenadeNodes) {
            int slot = name == null ? -1 : t.slotOfName(name);
            if (slot >= 0) {
                live.add(NodeHide.of(t, slot));
            }
            if (name != null && name.equals(grenadeNodes[1])) {
                spoon = slot;
            }
        }
        liveClip = with(idle, live);
        if (spoon < 0) {
            spoonClip = null;
            return;
        }
        int[] parents = t.parentSlots();
        Set<Integer> keep = new HashSet<>();
        for (int s = spoon; s >= 0; s = parents[s]) {
            keep.add(s);
        }
        List<PoseDriver> only = new ArrayList<>();
        for (int s = 0; s < t.nodeCount(); s++) {
            if (keep.contains(s) || !t.isPosable(s)) {
                continue;
            }
            boolean underSpoon = false;
            for (int a = parents[s]; a >= 0; a = parents[a]) {
                underSpoon |= a == spoon;
            }
            if (!underSpoon) {
                only.add(NodeHide.of(t, s));
            }
        }
        spoonClip = with(idle, only);
    }

    /** Idle clip: {@code def.hide} minus placement show, plus placement hide. */
    private GltfAnimation variant(PlacementNodes placed) {
        return variant(placed, Integer.MAX_VALUE);
    }

    /** {@link #variant(PlacementNodes)} + round nodes past {@code rounds} hidden. */
    private GltfAnimation variant(PlacementNodes placed, int rounds) {
        List<PoseDriver> hide = new ArrayList<>(fixedHide);
        for (int n : placed.hidden(defHide)) {
            hide.add(NodeHide.of(table, n));
        }
        for (int i = 0; i < roundSlots.length; i++) {
            if (rounds <= roundCounts[i]) {
                hide.add(NodeHide.of(table, roundSlots[i]));
            }
        }
        return with(idle, hide);
    }
}
