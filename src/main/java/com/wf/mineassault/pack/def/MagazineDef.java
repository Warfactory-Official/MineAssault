package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.joml.Vector2fc;

import java.util.List;

/** {@code hudShape} empty => generated from {@code feed}. */
public record MagazineDef(ResourceLocation id, Display display, ResourceLocation calibre, int capacity, Feed feed,
                          int maxLinks, float massKg, List<Vector2fc> hudShape) {
    public static final int MAX_HUD_POINTS = 32;

    public enum Feed implements Named {
        BOX("box"), BELT("belt");

        private final String key;

        Feed(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
