package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Mount tree addressing: path = slot keys from the gun down; {@code path[i > 0]} = slot of the attachment above. */
public final class Tree {
    public static final int MAX_DEPTH = 4;

    private Tree() {
    }

    /** Slot definition at {@code path}; null => no such slot (parent absent or declares none). */
    @Nullable
    public static GunDef.SlotDef slot(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        if (path.isEmpty() || path.size() > MAX_DEPTH) {
            return null;
        }
        if (path.size() == 1) {
            return gun.slots().get(path.getFirst());
        }
        Mount parent = mount(tree, path.subList(0, path.size() - 1));
        return parent == null ? null : parent.def().slots().get(path.getLast());
    }

    /** First mount of attachment kind {@code kind} directly in {@code level}; null => none. */
    @Nullable
    public static Mount kind(Map<Slot, Mount> level, Slot kind) {
        for (Mount m : level.values()) {
            if (m.def().slot().equals(kind)) {
                return m;
            }
        }
        return null;
    }

    /** Some mount at any depth of {@code level} satisfies {@code test}. */
    public static boolean any(Map<Slot, Mount> level, Predicate<Mount> test) {
        for (Mount m : level.values()) {
            if (test.test(m) || any(m.children(), test)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public static Mount mount(Map<Slot, Mount> tree, List<Slot> path) {
        Mount m = null;
        Map<Slot, Mount> level = tree;
        for (Slot s : path) {
            m = level.get(s);
            if (m == null) {
                return null;
            }
            level = m.children();
        }
        return m;
    }

    /** Model unit of the mount at {@code path} (empty: the gun), m. */
    public static float metresPerUnit(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        float mpu = gun.metresPerUnit();
        Map<Slot, Mount> level = tree;
        for (Slot s : path) {
            Mount m = level.get(s);
            mpu = m.def().metresPerUnit(mpu);
            level = m.children();
        }
        return mpu;
    }

    /** {@code tree} with {@code path} set to {@code m} (null => removed); parent must exist. */
    public static Map<Slot, Mount> with(Map<Slot, Mount> tree, List<Slot> path, @Nullable Mount m) {
        Map<Slot, Mount> out = new TreeMap<>(tree);
        Slot head = path.getFirst();
        if (path.size() == 1) {
            if (m == null) {
                out.remove(head);
            } else {
                out.put(head, m);
            }
            return Slot.sorted(out);
        }
        Mount child = tree.get(head);
        if (child == null) {
            throw new IllegalArgumentException("no mount at " + head);
        }
        out.put(head, child.withChildren(with(child.children(), path.subList(1, path.size()), m)));
        return Slot.sorted(out);
    }
}
