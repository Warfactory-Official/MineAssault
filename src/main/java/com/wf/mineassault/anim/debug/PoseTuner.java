package com.wf.mineassault.anim.debug;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.NodePoints;
import com.wf.mineassault.view.PoseOverrides;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/**
 * First-person pose tuner (view only, client): {@code /ma pose ...} + unbound keys nudge the held gun's hip offset
 * (view m: +x right, +y up, +z back), written to {@link PoseOverrides}; overlay shows the values and drawn eye relief.
 * Dev environment or permission 2.
 */
public final class PoseTuner {
    private static final String CATEGORY = "key.categories.mineassault";
    static final KeyMapping AXIS = key("pose_axis");
    static final KeyMapping PLUS = key("pose_plus");
    static final KeyMapping MINUS = key("pose_minus");
    static final KeyMapping EDITOR = new KeyMapping("key.mineassault.hold_editor", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, CATEGORY);
    static final String[] AXES = {"x", "y", "z"};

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
        e.register(EDITOR);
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
        while (EDITOR.consumeClick()) {
            if (def != null && net.minecraft.client.Minecraft.getInstance().screen == null) {
                HoldEditorScreen.open(def);
            }
        }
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

    /** Hip offset axis 0..2. */
    static void nudge(GunDef def, int axis, float delta) {
        on = true;
        Vector3f o = new Vector3f(PoseOverrides.effective(def).hipOffset());
        o.setComponent(axis, o.get(axis) + delta);
        PoseOverrides.set(def.id(), o);
    }

    public static void onCommands(RegisterClientCommandsEvent e) {
        LiteralArgumentBuilder<CommandSourceStack> pose = Commands.literal("pose").requires(PoseTuner::allowed)
                .executes(c -> toggle(c, !on))
                .then(Commands.literal("on").executes(c -> toggle(c, true)))
                .then(Commands.literal("off").executes(c -> toggle(c, false)))
                .then(Commands.literal("hip").then(Commands.argument("x", FloatArgumentType.floatArg())
                        .then(Commands.argument("y", FloatArgumentType.floatArg())
                                .then(Commands.argument("z", FloatArgumentType.floatArg()).executes(PoseTuner::hip)))))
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
                PoseOverrides.set(def.id(), null);
            }
            return 1;
        })).then(Commands.literal("print").executes(PoseTuner::print))
                .then(Commands.literal("nodes")
                        .executes(c -> nodes(c, !NodePoints.enabled()))
                        .then(Commands.literal("on").executes(c -> nodes(c, true)))
                        .then(Commands.literal("off").executes(c -> nodes(c, false))));
        LiteralArgumentBuilder<CommandSourceStack> hold = Commands.literal("hold").requires(PoseTuner::allowed)
                .executes(c -> {
                    GunDef def = requireHeld(c);
                    if (def != null) {
                        // a chat screen is open while the command runs: open the editor after it closes
                        net.minecraft.client.Minecraft.getInstance().tell(() -> HoldEditorScreen.open(def));
                    }
                    return 1;
                })
                .then(Commands.literal("save").executes(c -> {
                    try {
                        com.wf.mineassault.anim.HoldEdits.save();
                        c.getSource().sendSuccess(() -> Component.literal("saved " + com.wf.mineassault.anim.HoldEdits.file()), false);
                    } catch (java.io.IOException ex) {
                        c.getSource().sendFailure(Component.literal(ex.toString()));
                    }
                    return 1;
                }))
                // /ma hold play <action> | pause | resume | seek <seconds>: the editor's preview clock
                .then(Commands.literal("play").then(Commands.argument("action", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
                    String name = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "action");
                    for (com.wf.mineassault.pack.def.GunAction a : com.wf.mineassault.pack.def.GunAction.values()) {
                        if (a.key().equalsIgnoreCase(name)) {
                            com.wf.mineassault.gun.client.LocalGun.previewHold(false);
                            com.wf.mineassault.gun.client.LocalGun.preview(a);
                            return 1;
                        }
                    }
                    c.getSource().sendFailure(Component.literal("no action " + name));
                    return 0;
                })))
                .then(Commands.literal("pause").executes(c -> { com.wf.mineassault.gun.client.LocalGun.previewHold(true); return 1; }))
                .then(Commands.literal("resume").executes(c -> { com.wf.mineassault.gun.client.LocalGun.previewHold(false); return 1; }))
                .then(Commands.literal("seek").then(Commands.argument("t", FloatArgumentType.floatArg(0)).executes(c -> {
                    com.wf.mineassault.gun.client.LocalGun.previewHold(true);
                    com.wf.mineassault.gun.client.LocalGun.previewSeek(FloatArgumentType.getFloat(c, "t"));
                    return 1;
                })))
                .then(Commands.literal("reset").executes(c -> {
                    GunDef def = requireHeld(c);
                    if (def != null) {
                        com.wf.mineassault.anim.HoldEdits.replace(def.id(), null);
                    }
                    return 1;
                }))
                // /ma hold set <node> <tx> <ty> <tz> <rx> <ry> <rz> <scale>: the held gun's edit of one node (absolute)
                .then(Commands.literal("set").then(Commands.argument("node", com.mojang.brigadier.arguments.StringArgumentType.string())
                        .then(Commands.argument("tx", FloatArgumentType.floatArg()).then(Commands.argument("ty", FloatArgumentType.floatArg())
                        .then(Commands.argument("tz", FloatArgumentType.floatArg()).then(Commands.argument("rx", FloatArgumentType.floatArg())
                        .then(Commands.argument("ry", FloatArgumentType.floatArg()).then(Commands.argument("rz", FloatArgumentType.floatArg())
                        .then(Commands.argument("scale", FloatArgumentType.floatArg(0.01F)).executes(c -> {
                            GunDef def = requireHeld(c);
                            if (def != null) {
                                var ed = com.wf.mineassault.anim.HoldEdits.edit(def.id(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c, "node"));
                                ed.tx = FloatArgumentType.getFloat(c, "tx"); ed.ty = FloatArgumentType.getFloat(c, "ty");
                                ed.tz = FloatArgumentType.getFloat(c, "tz"); ed.rx = FloatArgumentType.getFloat(c, "rx");
                                ed.ry = FloatArgumentType.getFloat(c, "ry"); ed.rz = FloatArgumentType.getFloat(c, "rz");
                                ed.scale = FloatArgumentType.getFloat(c, "scale");
                                com.wf.mineassault.anim.HoldEdits.changed();
                            }
                            return 1;
                        }))))))))));
        e.getDispatcher().register(Commands.literal("ma").then(pose).then(hold));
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
            PoseOverrides.set(def.id(), new Vector3f(FloatArgumentType.getFloat(c, "x"),
                    FloatArgumentType.getFloat(c, "y"), FloatArgumentType.getFloat(c, "z")));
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

    /** Pose tuner readout top-left while tuning; allocates (dev tool). */
    public record Overlay() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    GunDef def = held();
                    if (!on || def == null) {
                        return;
                    }
                    GunDef.Pose p = PoseOverrides.effective(def);
                    String[] lines = {
                            "pose " + def.id() + (PoseOverrides.get(def.id()) != null ? " (override)" : ""),
                            mark(0) + String.format(Locale.ROOT, "hip x %+.1f mm", p.hipOffset().x() * 1000),
                            mark(1) + String.format(Locale.ROOT, "hip y %+.1f mm", p.hipOffset().y() * 1000),
                            mark(2) + String.format(Locale.ROOT, "hip z %+.1f mm", p.hipOffset().z() * 1000),
                            String.format(Locale.ROOT, "eye relief %.1f mm", ViewmodelRenderer.relief() * 1000),
                            String.format(Locale.ROOT, "step %.1f mm", step * 1000)};
                    float ly = 4;
                    for (String l : lines) {
                        ev.canvas.text(l, 4, ly, 0xFFFFFFFF, true);
                        ly += 10;
                    }
                }
            };
        }
    }

    private static String mark(int a) {
        return a == axis ? "> " : "  ";
    }
}
