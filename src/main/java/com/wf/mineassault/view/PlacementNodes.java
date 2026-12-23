package com.wf.mineassault.view;

import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.IntStream;

/** Fitted gun-level attachments' slot {@code hide} + placement {@code hide} / {@code show} as node slots; {@code show} beats {@code def.hide}. */
public record PlacementNodes(int[] hide, int[] show) {
    public static final PlacementNodes NONE = new PlacementNodes(new int[0], new int[0]);

    public static PlacementNodes of(GunDef def, GunState s, NodeTable t) {
        IntStream.Builder hide = IntStream.builder(), show = IntStream.builder();
        for (Map.Entry<Slot, Mount> e : s.attachments().entrySet()) {
            GunDef.SlotDef sd = def.slots().get(e.getKey());
            if (sd == null) {
                continue;
            }
            sd.hide().forEach(n -> hide.add(t.slotOfName(n)));
            GunDef.Placement pl = sd.placement().get(e.getValue().def().id());
            if (pl == null) {
                continue;
            }
            pl.hide().forEach(n -> hide.add(t.slotOfName(n)));
            pl.show().forEach(n -> show.add(t.slotOfName(n)));
        }
        int[] h = hide.build().filter(i -> i >= 0).sorted().distinct().toArray();
        int[] v = show.build().filter(i -> i >= 0).sorted().distinct().toArray();
        return h.length == 0 && v.length == 0 ? NONE : new PlacementNodes(h, v);
    }

    public boolean shows(int slot) {
        return Arrays.binarySearch(show, slot) >= 0;
    }

    /** {@code defHidden} minus {@link #show}, plus {@link #hide}. */
    public int[] hidden(int[] defHidden) {
        return IntStream.concat(Arrays.stream(defHidden).filter(h -> !shows(h)), Arrays.stream(hide)).distinct()
                .toArray();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PlacementNodes p && Arrays.equals(hide, p.hide) && Arrays.equals(show, p.show);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(hide) + Arrays.hashCode(show);
    }
}
