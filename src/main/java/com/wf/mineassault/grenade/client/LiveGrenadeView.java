package com.wf.mineassault.grenade.client;

import com.wf.mineassault.grenade.LiveGrenade;
import com.wf.mineassault.pack.def.GrenadeDef;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** First-person extras of a {@link LiveGrenade}, by the def's warhead id. Register at client setup. */
public interface LiveGrenadeView {
    Map<ResourceLocation, LiveGrenadeView> BY_WARHEAD = new ConcurrentHashMap<>();

    static void register(ResourceLocation warhead, LiveGrenadeView view) {
        BY_WARHEAD.put(warhead, view);
    }

    static @Nullable LiveGrenadeView of(GrenadeDef def) {
        return BY_WARHEAD.get(def.warhead());
    }

    /**
     * One drawn frame; live scratch state, valid during the call. {@code view}: hand pass pose; {@code pin},
     * {@code offHand} (fist): view space metres; {@code turn}: grenade model -> view; {@code sincePull}: ticks,
     * meaningless while IDLE.
     */
    record Frame(LocalPlayer player, Matrix4fc view, Vector3fc pin, Quaternionfc turn, Vector3fc offHand,
                 LocalGrenade.Mode mode, float sincePull, float partialTick, int light, MultiBufferSource buffers) {
    }

    /** Off fist relative to the pin while the hands meet, view space metres; {@code pinch}: on a ring. */
    default Vector3fc offHand(Vector3fc pinch) {
        return pinch;
    }

    /** Before the grenade itself is submitted. */
    void draw(Frame f);
}
