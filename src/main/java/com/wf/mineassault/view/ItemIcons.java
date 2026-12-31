package com.wf.mineassault.view;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.mineassault.MineAssault;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GUI icons of dark models: drawn once per distinct stack, supersampled, tones lifted ({@link IconPass}) into
 * an atlas at the slot's on-screen size, one atlas per slot size. Requests of one frame are baked before the next; until
 * then the item's last icon stands in. Render thread.
 */
final class ItemIcons {
    /** Item drawn as the live renderer does it, without the icon's look. */
    interface Body {
        void draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers);
    }

    /** Cell-centred transform put before the item's own. */
    interface Framing {
        void apply(ItemStack stack, PoseStack pose);
    }

    /** Baking per frame; one icon per atlas always. */
    private static final long BUDGET_NANOS = 3_000_000L;
    /** Frames before an icon with a model still loading is baked again. */
    private static final int RETRY = 10;
    private static final float DEPTH = 1000;

    private static final List<Sheet> SHEETS = List.of(
            new Sheet("item_icons", 16, 28, 24, 16),
            new Sheet("item_icons_large", 28, 50, 28, 8));

    private static long frame;

    private record Key(Item item, DataComponentPatch patch) {
    }

    private record Request(ItemStack stack, Body body, Framing framing) {
    }

    private static final class Icon {
        final int cell;
        long used;
        /** Frame of the next bake; -1 = final. */
        long retry;

        Icon(int cell) {
            this.cell = cell;
        }
    }

    private ItemIcons() {
    }

    /** False => not a slot-sized upright GUI cell, or no room: draw the live model. */
    static boolean draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers, Body body,
                        Framing framing) {
        Matrix4f m = pose.last().pose();
        float slot = m.m00();
        if (m.m01() != 0 || m.m10() != 0 || slot < SHEETS.getFirst().slot / 2F) {
            return false;
        }
        for (Sheet sheet : SHEETS) {
            if (slot <= sheet.maxSlot) {
                return sheet.draw(stack, pose, buffers, body, framing);
            }
        }
        return false;
    }

    /** Before the frame draws anything. */
    static void bake() {
        frame++;
        int scale = (int) Minecraft.getInstance().getWindow().getGuiScale();
        SHEETS.forEach(sheet -> sheet.bake(scale));
    }

    /** Models, textures or content changed. */
    static void clear() {
        SHEETS.forEach(Sheet::clear);
    }

    private static final class Sheet {
        final ResourceLocation id;
        /** Slot and cell, GUI px: the rim and what overhangs the slot need the difference. Both even: whole screen px. */
        final int slot;
        final int cell;
        /** Largest slot drawn from this atlas, GUI px. */
        final int maxSlot;
        /** Cells per atlas side. */
        final int side;

        /** Least recently used first. */
        final LinkedHashMap<Key, Icon> icons = new LinkedHashMap<>(256, 0.75F, true);
        final Map<Item, Icon> last = new IdentityHashMap<>();
        final Map<Key, Request> requests = new LinkedHashMap<>();
        final ArrayDeque<Integer> free = new ArrayDeque<>();

        int scale;
        RenderTarget atlas;
        RenderTarget scratch;

        Sheet(String name, int slot, int cell, int maxSlot, int side) {
            id = MineAssault.id(name);
            this.slot = slot;
            this.cell = cell;
            this.maxSlot = maxSlot;
            this.side = side;
        }

        boolean draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers, Body body,
                     Framing framing) {
            Key key = new Key(stack.getItem(), stack.getComponentsPatch());
            Icon icon = icons.get(key);
            if (icon == null || icon.retry >= 0 && icon.retry <= frame) {
                if (icon == null && icons.size() == side * side && icons.firstEntry().getValue().used >= frame - 1) {
                    return false;
                }
                requests.putIfAbsent(key, new Request(stack.copy(), body, framing));
            }
            if (icon == null) {
                icon = last.get(stack.getItem());
            }
            if (icon != null) {
                icon.used = frame;
                float u = icon.cell % side / (float) side;
                float v = 1 - icon.cell / side / (float) side;
                IconLayer.draw(pose, buffers, id, (float) cell / slot, u, v, 1F / side);
            }
            return true;
        }

        void bake(int now) {
            if (now != scale && (atlas != null || !requests.isEmpty())) {
                resize(now);
            }
            if (requests.isEmpty()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            List<Map.Entry<Key, Request>> due = new ArrayList<>(requests.entrySet());
            requests.clear();
            RenderSystem.backupProjectionMatrix();
            RenderSystem.getModelViewStack().pushMatrix().identity();
            RenderSystem.applyModelViewMatrix();
            Lighting.setupFor3DItems();
            // Never baked first, then longest due: retries of the first slots must not starve the rest.
            due.sort(Comparator.comparingLong(e -> dueSince(e.getKey())));
            long end = System.nanoTime() + BUDGET_NANOS;
            for (var e : due) {
                Icon icon = icons.get(e.getKey());
                if (icon == null) {
                    icon = new Icon(take());
                    icons.put(e.getKey(), icon);
                }
                icon.used = frame;
                icon.retry = bake(mc, e.getValue(), icon.cell) ? -1 : frame + RETRY;
                last.put(e.getKey().item(), icon);
                if (System.nanoTime() >= end) {
                    break;
                }
            }
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            mc.getMainRenderTarget().bindWrite(true);
        }

        long dueSince(Key key) {
            Icon icon = icons.get(key);
            return icon == null ? -1 : icon.retry;
        }

        /** True => every model it draws was loaded. */
        boolean bake(Minecraft mc, Request r, int index) {
            int missing = GunModels.misses();
            scratch.clear(Minecraft.ON_OSX);
            scratch.bindWrite(true);
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, cell, cell, 0, -DEPTH, DEPTH),
                    VertexSorting.ORTHOGRAPHIC_Z);
            PoseStack pose = new PoseStack();
            pose.translate(cell / 2F, cell / 2F, 0);
            pose.scale(slot, -slot, slot);
            r.framing().apply(r.stack(), pose);
            pose.translate(-0.5F, -0.5F, -0.5F);
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            r.body().draw(r.stack(), pose, buffers);
            buffers.endBatch();
            DirectRenderer.flushGui();
            int px = cell * scale;
            int y = (side - 1 - index / side) * px;
            IconPass.run(scratch, atlas, index % side * px, y, y + side * px, px, scale);
            return GunModels.misses() == missing;
        }

        int take() {
            if (!free.isEmpty()) {
                return free.pop();
            }
            Icon oldest = icons.pollFirstEntry().getValue();
            last.values().remove(oldest);
            return oldest.cell;
        }

        void resize(int now) {
            scale = now;
            clear();
            if (atlas != null) {
                atlas.destroyBuffers();
                scratch.destroyBuffers();
            }
            int px = cell * scale;
            // Items below, their rims above.
            atlas = new TextureTarget(side * px, 2 * side * px, false, Minecraft.ON_OSX);
            scratch = new TextureTarget(px * IconPass.SAMPLES, px * IconPass.SAMPLES, true, Minecraft.ON_OSX);
            // Default clear = transparent white => bright fringe once edge pixels are averaged.
            scratch.setClearColor(0, 0, 0, 0);
            Minecraft.getInstance().getTextureManager().register(id, new AbstractTexture() {
                @Override
                public int getId() {
                    return atlas.getColorTextureId();
                }

                @Override
                public void releaseId() {
                }

                @Override
                public void load(ResourceManager manager) {
                }
            });
        }

        void clear() {
            icons.clear();
            last.clear();
            requests.clear();
            free.clear();
            for (int i = 0; i < side * side; i++) {
                free.add(i);
            }
        }
    }
}
