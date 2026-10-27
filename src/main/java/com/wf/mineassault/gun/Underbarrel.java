package com.wf.mineassault.gun;

import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Underbarrel weapon: first fitted attachment with a {@code weapon}, depth first in {@link Slot} order. Selected
 * ({@link GunState#under}) => fire, reload, unload, cycle act on its {@link Mount#rounds} / {@link Mount#chamber} /
 * {@link Mount#bolt} through a view state ({@link Armed}); none fitted => the host fires.
 */
public final class Underbarrel {
    private Underbarrel() {
    }

    /**
     * What the trigger drives: {@code def} + {@code state} (host, or the underbarrel's view: its feed + chamber + bolt,
     * {@code fireModes[0]}, no attachments). {@code path}: underbarrel mount, null = host.
     */
    public record Armed(GunDef def, GunState state, @Nullable List<Slot> path) {
        public boolean under() {
            return path != null;
        }

        /** {@code host} with {@code after} (a successor of {@link #state}) written back. */
        public GunState put(GunState host, GunState after) {
            if (path == null) {
                return after;
            }
            Mount m = Tree.mount(host.attachments(), path);
            return host.withTree(Tree.with(host.attachments(), path, m.withLoaded(after.internal(), after.chamber(),
                    after.bolt())));
        }
    }

    @Nullable
    public static List<Slot> path(Map<Slot, Mount> tree) {
        List<Slot> path = new ArrayList<>(2);
        return find(tree, path) ? List.copyOf(path) : null;
    }

    /** Fitted underbarrel's weapon, selected or not; null => none. */
    @Nullable
    public static GunDef weapon(GunState s) {
        List<Slot> path = path(s.attachments());
        return path == null ? null : Tree.mount(s.attachments(), path).def().weapon();
    }

    private static boolean find(Map<Slot, Mount> level, List<Slot> path) {
        for (Map.Entry<Slot, Mount> entry : level.entrySet()) {
            Slot slot = entry.getKey();
            Mount m = entry.getValue();
            if (m == null) {
                continue;
            }
            path.add(slot);
            if (m.def().weapon() != null || find(m.children(), path)) {
                return true;
            }
            path.removeLast();
        }
        return false;
    }

    /** Selected underbarrel's mount path; null => host fires. */
    @Nullable
    public static List<Slot> selected(GunState s) {
        return s.under() ? path(s.attachments()) : null;
    }

    public static Armed armed(GunDef host, GunState s) {
        List<Slot> path = selected(s);
        if (path == null) {
            return new Armed(host, s, null);
        }
        Mount m = Tree.mount(s.attachments(), path);
        GunDef w = m.def().weapon();
        return new Armed(w, new GunState(Optional.empty(), m.rounds(), m.chamber(), m.bolt(),
                w.fireModes().getFirst(), Map.of()), path);
    }
}
