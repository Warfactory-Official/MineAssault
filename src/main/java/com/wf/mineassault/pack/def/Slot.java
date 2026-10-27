package com.wf.mineassault.pack.def;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Mount point key. {@link #KINDS}: attachment kinds (an attachment's own {@code slot}); a kind-keyed slot holds that
 * kind only, any other key = extra mount point holding any kind it {@code accepts}. Order: kinds in {@link #KINDS}
 * order, then by key.
 */
public record Slot(String key) implements Named, Comparable<Slot> {
    public static final int MAX_KEY = 32;
    private static final Pattern KEY = Pattern.compile("[a-z0-9_]{1," + MAX_KEY + "}");
    private static final Class<?> UNMODIFIABLE_SORTED = Collections.unmodifiableSortedMap(new TreeMap<>()).getClass();
    public static final Slot SIGHT = new Slot("sight"), BARREL = new Slot("barrel"), GRIP = new Slot("grip"),
            STOCK = new Slot("stock"), LASER = new Slot("laser"), FLASHLIGHT = new Slot("flashlight"),
            SLIDE = new Slot("slide"), CHARM = new Slot("charm"), SKIN = new Slot("skin"),
            MAGNIFIER = new Slot("magnifier"), MOUNT = new Slot("mount"), BIPOD = new Slot("bipod");
    public static final List<Slot> KINDS = List.of(SIGHT, BARREL, GRIP, STOCK, LASER, FLASHLIGHT, SLIDE, CHARM, SKIN,
            MAGNIFIER, MOUNT, BIPOD);

    public static final Codec<Slot> CODEC = Codec.STRING.comapFlatMap(k -> valid(k)
            ? DataResult.success(new Slot(k)) : DataResult.error(() -> "bad slot key " + k), Slot::key);
    public static final StreamCodec<ByteBuf, Slot> STREAM_CODEC = ByteBufCodecs.stringUtf8(MAX_KEY)
            .map(Slot::new, Slot::key);

    public Slot {
        if (!valid(key)) {
            throw new IllegalArgumentException("bad slot key " + key);
        }
    }

    public static boolean valid(String key) {
        return KEY.matcher(key).matches();
    }

    /** Attachment kind of {@code key}; null => none. */
    @Nullable
    public static Slot kind(String key) {
        for (Slot k : KINDS) {
            if (k.key.equals(key)) {
                return k;
            }
        }
        return null;
    }

    /** Immutable copy iterating in slot order. */
    public static <V> SortedMap<Slot, V> sorted(Map<Slot, V> m) {
        return m instanceof SortedMap<Slot, V> s && s.getClass() == UNMODIFIABLE_SORTED ? s
                : Collections.unmodifiableSortedMap(new TreeMap<>(m));
    }

    @Override
    public int compareTo(Slot o) {
        int a = rank(), b = o.rank();
        return a != b ? Integer.compare(a, b) : key.compareTo(o.key);
    }

    private int rank() {
        int i = KINDS.indexOf(this);
        return i < 0 ? KINDS.size() : i;
    }

    @Override
    public String toString() {
        return key;
    }
}
