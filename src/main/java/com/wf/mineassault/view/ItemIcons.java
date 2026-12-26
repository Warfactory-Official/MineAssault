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
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GUI icons of dark models: drawn once per distinct stack, supersampled, exposed and edge-lit ({@link IconPass}) into
 * an atlas at the slot's on-screen size. Requests of one frame are baked before the next; until then the item's last
 * icon stands in. Render thread.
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

    /** Slot and cell, GUI px: the contour and what overhangs the slot need the difference. */
    private static final int SLOT = 16;
    private static final int CELL = 28;
    /** Cells per atlas side. */
    private static final int SIDE = 16;
    /** Baking per frame; one icon always. */
    private static final long BUDGET_NANOS = 3_000_000L;
    /** Frames before an icon with a model still loading is baked again. */
    private static final int RETRY = 10;
    /** On-screen size over the atlas's, beyond which the live model is drawn. */
    private static final float MAX_SCALE = 1.5F;
    private static final float DEPTH = 1000;

    private static final ResourceLocation ATLAS = MineAssault.id("item_icons");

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

    /** Least recently used first. */
    private static final LinkedHashMap<Key, Icon> ICONS = new LinkedHashMap<>(256, 0.75F, true);
    private static final Map<Item, Icon> LAST = new IdentityHashMap<>();
    private static final Map<Key, Request> REQUESTS = new LinkedHashMap<>();
    private static final ArrayDeque<Integer> FREE = new ArrayDeque<>();

    private static int scale;
    private static long frame;
    private static RenderTarget atlas;
    private static RenderTarget scratch;

    private ItemIcons() {
    }

    /** False => not a slot-sized upright GUI cell, or no room: draw the live model. */
    static boolean draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, Body body,
                        Framing framing) {
        Matrix4f m = pose.last().pose();
        float slot = m.m00();
        if (scale == 0 || m.m01() != 0 || m.m10() != 0 || slot < SLOT / 2F || slot > SLOT * MAX_SCALE) {
            return false;
        }
        Key key = new Key(stack.getItem(), stack.getComponentsPatch());
        Icon icon = ICONS.get(key);
        if (icon == null || icon.retry >= 0 && icon.retry <= frame) {
            if (icon == null && ICONS.size() == SIDE * SIDE && ICONS.firstEntry().getValue().used >= frame - 1) {
                return false;
            }
            REQUESTS.putIfAbsent(key, new Request(stack.copy(), body, framing));
        }
        if (icon == null) {
            icon = LAST.get(stack.getItem());
        }
        if (icon != null) {
            icon.used = frame;
            float u = icon.cell % SIDE / (float) SIDE;
            float v = 1 - icon.cell / SIDE / (float) SIDE;
            FlatIcon.unshaded(pose, buffers, ATLAS, light, (float) CELL / SLOT, u, v, 1F / SIDE);
        }
        return true;
    }

    /** Before the frame draws anything. */
    static void bake() {
        frame++;
        Minecraft mc = Minecraft.getInstance();
        int now = (int) mc.getWindow().getGuiScale();
        if (now != scale) {
            resize(now);
        }
        if (REQUESTS.isEmpty()) {
            return;
        }
        List<Map.Entry<Key, Request>> due = new ArrayList<>(REQUESTS.entrySet());
        REQUESTS.clear();
        RenderSystem.backupProjectionMatrix();
        RenderSystem.getModelViewStack().pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
        Lighting.setupFor3DItems();
        // Never baked first, then longest due: retries of the first slots must not starve the rest.
        due.sort(Comparator.comparingLong(e -> dueSince(e.getKey())));
        long end = System.nanoTime() + BUDGET_NANOS;
        for (var e : due) {
            Icon icon = ICONS.get(e.getKey());
            if (icon == null) {
                icon = new Icon(cell());
                ICONS.put(e.getKey(), icon);
            }
            icon.used = frame;
            icon.retry = bake(mc, e.getValue(), icon.cell) ? -1 : frame + RETRY;
            LAST.put(e.getKey().item(), icon);
            if (System.nanoTime() >= end) {
                break;
            }
        }
        RenderSystem.getModelViewStack().popMatrix();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.restoreProjectionMatrix();
        mc.getMainRenderTarget().bindWrite(true);
    }

    private static long dueSince(Key key) {
        Icon icon = ICONS.get(key);
        return icon == null ? -1 : icon.retry;
    }

    /** True => every model it draws was loaded. */
    private static boolean bake(Minecraft mc, Request r, int cell) {
        int missing = GunModels.misses();
        scratch.clear(Minecraft.ON_OSX);
        scratch.bindWrite(true);
        GL30.glClearBufferfv(GL11.GL_COLOR, 0, new float[4]); // the target clears to white, which bleeds into see-through edges
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, CELL, CELL, 0, -DEPTH, DEPTH),
                VertexSorting.ORTHOGRAPHIC_Z);
        PoseStack pose = new PoseStack();
        pose.translate(CELL / 2F, CELL / 2F, 0);
        pose.scale(SLOT, -SLOT, SLOT);
        r.framing().apply(r.stack(), pose);
        pose.translate(-0.5F, -0.5F, -0.5F);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        r.body().draw(r.stack(), pose, buffers);
        buffers.endBatch();
        DirectRenderer.flushGui();
        int px = CELL * scale;
        IconPass.run(scratch, atlas, cell % SIDE * px, (SIDE - 1 - cell / SIDE) * px, px, scale);
        return GunModels.misses() == missing;
    }

    private static int cell() {
        if (!FREE.isEmpty()) {
            return FREE.pop();
        }
        Icon oldest = ICONS.pollFirstEntry().getValue();
        LAST.values().remove(oldest);
        return oldest.cell;
    }

    private static void resize(int now) {
        scale = now;
        clear();
        if (atlas != null) {
            atlas.destroyBuffers();
            scratch.destroyBuffers();
        }
        int px = CELL * scale;
        atlas = new TextureTarget(SIDE * px, SIDE * px, false, Minecraft.ON_OSX);
        scratch = new TextureTarget(px * IconPass.SAMPLES, px * IconPass.SAMPLES, true, Minecraft.ON_OSX);
        Minecraft.getInstance().getTextureManager().register(ATLAS, new AbstractTexture() {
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

    /** Models, textures or content changed. */
    static void clear() {
        ICONS.clear();
        LAST.clear();
        REQUESTS.clear();
        FREE.clear();
        for (int i = 0; i < SIDE * SIDE; i++) {
            FREE.add(i);
        }
    }
}
