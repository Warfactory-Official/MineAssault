package com.wf.mineassault.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.view.PoseOverrides;
import com.wf.mineassault.client.view.ViewmodelRenderer;
import com.wf.mineassault.client.view.NodePoints;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.Locale;

/**
 * First-person pose tuner (view only, client): {@code /ma pose ...} + unbound keys nudge the held gun's hip offset
 * (view m: +x right, +y up, +z back) and ADS eye relief, written to {@link PoseOverrides}; overlay shows the values.
 * Dev environment or permission 2.
 */
public final class PoseTuner {
    private static final String CATEGORY = "key.categories.mineassault";
    static final KeyMapping AXIS = key("pose_axis");
    static final KeyMapping PLUS = key("pose_plus");
    static final KeyMapping MINUS = key("pose_minus");
    static final String[] AXES = {"x", "y", "z", "relief"};

    static boolean on;
    static int axis;
    static float step = 0.002F;

    private PoseTuner() {
    }

    private static KeyMapping key(String name) {
        return new KeyMapping("key.mineassault." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM,
                InputConstants.UNKNOWN.getValue(), CATEGORY);
    }

    public static void registerKeys(RegisterKeyMappingsEvent e) {
        e.register(AXIS);
        e.register(PLUS);
        e.register(MINUS);
    }

    public static void registerLayer(RegisterGuiLayersEvent e) {
        e.registerAbove(VanillaGuiLayers.HOTBAR, MineAssault.id("pose_tuner"), PoseTuner::render);
    }

    static boolean allowed(CommandSourceStack s) {
        return !FMLEnvironment.production || s.hasPermission(2);
    }

    @Nullable
    private static GunDef held() {
        GunItem g = LocalGun.held();
        return g == null ? null : g.def();
    }

    public static void onTick(ClientTickEvent.Post e) {
        GunDef def = held();
        while (AXIS.consumeClick()) {
            axis = (axis + 1) % AXES.length;
            on = true;
        }
        while (PLUS.consumeClick()) {
            if (def != null) {
                nudge(def, axis, step);
            }
        }
        while (MINUS.consumeClick()) {
            if (def != null) {
                nudge(def, axis, -step);
            }
        }
    }

    /** Axis 0..2 hip offset, 3 eye relief (from the drawn relief when the pack sets none). */
    static void nudge(GunDef def, int axis, float delta) {
        on = true;
        PoseOverrides.Entry e = PoseOverrides.get(def.id());
        GunDef.Pose p = PoseOverrides.effective(def);
        if (axis < 3) {
            Vector3f o = new Vector3f(p.hipOffset());
            o.setComponent(axis, o.get(axis) + delta);
            PoseOverrides.set(def.id(), o, e == null ? null : e.eyeRelief());
        } else {
            float r = p.eyeRelief() != null ? p.eyeRelief() : ViewmodelRenderer.relief();
            PoseOverrides.set(def.id(), e == null ? null : e.offset(), Float.isFinite(r) ? r + delta : null);
        }
    }

    public static void onCommands(RegisterClientCommandsEvent e) {
        LiteralArgumentBuilder<CommandSourceStack> pose = Commands.literal("pose").requires(PoseTuner::allowed)
                .executes(c -> toggle(c, !on))
                .then(Commands.literal("on").executes(c -> toggle(c, true)))
                .then(Commands.literal("off").executes(c -> toggle(c, false)))
                .then(Commands.literal("hip").then(Commands.argument("x", FloatArgumentType.floatArg())
                        .then(Commands.argument("y", FloatArgumentType.floatArg())
                                .then(Commands.argument("z", FloatArgumentType.floatArg()).executes(PoseTuner::hip)))))
                .then(Commands.literal("relief")
                        .then(Commands.literal("clear").executes(c -> relief(c, null)))
                        .then(Commands.argument("m", FloatArgumentType.floatArg())
                                .executes(c -> relief(c, FloatArgumentType.getFloat(c, "m")))))
                .then(Commands.literal("step").then(Commands.argument("m", FloatArgumentType.floatArg(1e-4F, 0.05F))
                        .executes(c -> {
                            step = FloatArgumentType.getFloat(c, "m");
                            return 1;
                        })));
        for (int i = 0; i < AXES.length; i++) {
            int a = i;
            pose.then(Commands.literal("nudge").then(Commands.literal(AXES[i])
                    .then(Commands.argument("d", FloatArgumentType.floatArg()).executes(c -> {
                        GunDef def = requireHeld(c);
                        if (def != null) {
                            nudge(def, a, FloatArgumentType.getFloat(c, "d"));
                        }
                        return 1;
                    }))));
        }
        pose.then(Commands.literal("reset").executes(c -> {
            GunDef def = requireHeld(c);
            if (def != null) {
                PoseOverrides.set(def.id(), null, null);
            }
            return 1;
        })).then(Commands.literal("print").executes(PoseTuner::print))
                .then(Commands.literal("nodes")
                        .executes(c -> nodes(c, !NodePoints.enabled()))
                        .then(Commands.literal("on").executes(c -> nodes(c, true)))
                        .then(Commands.literal("off").executes(c -> nodes(c, false))));
        e.getDispatcher().register(Commands.literal("ma").then(pose));
    }

    private static int nodes(CommandContext<CommandSourceStack> c, boolean on) {
        NodePoints.set(on);
        c.getSource().sendSuccess(() -> Component.literal("Node points " + (on ? "on" : "off")), false);
        return 1;
    }

    private static int toggle(CommandContext<CommandSourceStack> c, boolean v) {
        on = v;
        return 1;
    }

    @Nullable
    private static GunDef requireHeld(CommandContext<CommandSourceStack> c) {
        GunDef def = held();
        if (def == null) {
            c.getSource().sendFailure(Component.literal("hold a MineAssault gun"));
        }
        return def;
    }

    private static int hip(CommandContext<CommandSourceStack> c) {
        GunDef def = requireHeld(c);
        if (def != null) {
            on = true;
            PoseOverrides.Entry e = PoseOverrides.get(def.id());
            PoseOverrides.set(def.id(), new Vector3f(FloatArgumentType.getFloat(c, "x"),
                    FloatArgumentType.getFloat(c, "y"), FloatArgumentType.getFloat(c, "z")),
                    e == null ? null : e.eyeRelief());
        }
        return 1;
    }

    private static int relief(CommandContext<CommandSourceStack> c, @Nullable Float m) {
        GunDef def = requireHeld(c);
        if (def != null) {
            on = true;
            PoseOverrides.Entry e = PoseOverrides.get(def.id());
            PoseOverrides.set(def.id(), e == null ? null : e.offset(), m);
        }
        return 1;
    }

    /** Chat: gun id + effective {@code "pose"} snippet, click copies it. */
    private static int print(CommandContext<CommandSourceStack> c) {
        GunDef def = requireHeld(c);
        if (def == null) {
            return 0;
        }
        String json = PoseOverrides.snippet(def);
        c.getSource().sendSuccess(() -> Component.literal(def.id() + " ").append(Component.literal(json)
                .withStyle(s -> s.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, json))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("copy"))))),
                false);
        return 1;
    }

    private static void render(GuiGraphics g, DeltaTracker dt) {
        GunDef def = held();
        Minecraft mc = Minecraft.getInstance();
        if (!on || def == null || mc.options.hideGui) {
            return;
        }
        GunDef.Pose p = PoseOverrides.effective(def);
        String[] lines = {
                "pose " + def.id() + (PoseOverrides.get(def.id()) != null ? " (override)" : ""),
                mark(0) + String.format(Locale.ROOT, "hip x %+.1f mm", p.hipOffset().x() * 1000),
                mark(1) + String.format(Locale.ROOT, "hip y %+.1f mm", p.hipOffset().y() * 1000),
                mark(2) + String.format(Locale.ROOT, "hip z %+.1f mm", p.hipOffset().z() * 1000),
                mark(3) + String.format(Locale.ROOT, "eye relief %s (drawn %.1f mm, push %+.1f mm)",
                        p.eyeRelief() == null ? "default" : String.format(Locale.ROOT, "%.1f mm", p.eyeRelief() * 1000),
                        ViewmodelRenderer.relief() * 1000, ViewmodelRenderer.push() * 1000),
                String.format(Locale.ROOT, "step %.1f mm", step * 1000)};
        int y = 4;
        for (String l : lines) {
            g.drawString(mc.font, l, 4, y, 0xFFFFFF);
            y += 10;
        }
    }

    private static String mark(int a) {
        return a == axis ? "> " : "  ";
    }
}
