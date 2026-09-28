package com.wf.mineassault.gun;

import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

/** Round kind per position; position 1 = bottom = fired last. {@code mix == null} => all {@code primary}. */
public record LoadPreset(Holder<Item> primary, @Nullable Mix mix) {

    public static LoadPreset of(Holder<Item> primary) {
        return new LoadPreset(primary, null);
    }

    public Holder<Item> roundAt(int position) {
        return mix != null && mix.pattern().matches(position, mix.count()) ? mix.round() : primary;
    }

    public record Mix(Holder<Item> round, Pattern pattern, int count) {
        public Mix {
            if (count < 1) {
                throw new IllegalArgumentException("mix count " + count + " < 1");
            }
        }
    }

    public enum Pattern {
        EVERY_NTH {
            @Override
            boolean matches(int position, int n) {
                return (position - 1) % n == 0;
            }
        },
        LAST_N {
            @Override
            boolean matches(int position, int n) {
                return position <= n;
            }
        };

        abstract boolean matches(int position, int n);
    }
}
