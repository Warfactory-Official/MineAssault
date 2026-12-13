package com.wf.mineassault.anim.debug;

import com.mojang.blaze3d.platform.Window;
import imgui.ImGui;
import imgui.ImGuiIO;
import imgui.flag.ImGuiConfigFlags;
import imgui.flag.ImGuiKey;
import imgui.gl3.ImGuiImplGl3;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.loading.FMLPaths;
import org.lwjgl.glfw.GLFW;

/**
 * One Dear ImGui context for the dev tools, drawn into the game window from a {@code Screen.render}. No GLFW
 * callbacks are installed: the screen forwards its own mouse / key / char events ({@link #key}, {@link #button},
 * {@link #scroll}, {@link #chars}), so nothing is left hooked once the screen closes. Layout persists in
 * {@code config/mineassault/imgui.ini}.
 */
public final class ImGuiHost {
    private static ImGuiImplGl3 gl3;
    private static boolean failed;
    private static long last;
    /** Multiplies the automatic (window-height based) font scale; the editor's "UI scale" slider. */
    public static float userScale = 1F;

    private ImGuiHost() {
    }

    /** Creates the context on first use; false (with the reason in {@link #failure}) when the natives cannot load. */
    public static boolean ready() {
        if (gl3 != null) {
            return true;
        }
        if (failed) {
            return false;
        }
        try {
            ImGui.createContext();
            ImGuiIO io = ImGui.getIO();
            Path ini = FMLPaths.CONFIGDIR.get().resolve("mineassault").resolve("imgui.ini");
            ini.getParent().toFile().mkdirs();
            io.setIniFilename(ini.toString());
            io.addConfigFlags(ImGuiConfigFlags.NavEnableKeyboard);
            gl3 = new ImGuiImplGl3();
            gl3.init("#version 150");
            return true;
        } catch (Throwable t) {
            failed = true;
            failure = t.toString();
            return false;
        }
    }

    public static String failure = "";

    /** Starts a frame sized to the game window; call {@link #end} after building the UI. */
    public static void begin() {
        Window w = Minecraft.getInstance().getWindow();
        ImGuiIO io = ImGui.getIO();
        io.setDisplaySize(w.getWidth(), w.getHeight());
        io.setDisplayFramebufferScale(1F, 1F);
        long now = System.nanoTime();
        io.setDeltaTime(last == 0 ? 1F / 60F : Math.min(0.1F, (now - last) / 1e9F));
        last = now;
        io.setFontGlobalScale(Math.max(1F, Math.min(2.5F, w.getHeight() / 1080F)) * userScale);
        var mouse = Minecraft.getInstance().mouseHandler;
        io.addMousePosEvent((float) mouse.xpos(), (float) mouse.ypos());
        gl3.newFrame();
        ImGui.newFrame();
    }

    public static void end() {
        ImGui.render();
        gl3.renderDrawData(ImGui.getDrawData());
    }

    /** Drops held keys / buttons so nothing sticks after the screen closes mid-press. */
    public static void release() {
        if (gl3 != null) {
            ImGuiIO io = ImGui.getIO();
            for (int b = 0; b < 3; b++) {
                io.addMouseButtonEvent(b, false);
            }
            for (int k : new int[]{ImGuiKey.LeftCtrl, ImGuiKey.RightCtrl, ImGuiKey.LeftShift, ImGuiKey.RightShift, ImGuiKey.LeftAlt, ImGuiKey.RightAlt}) {
                io.addKeyEvent(k, false);
            }
        }
    }

    public static boolean wantsMouse() {
        return gl3 != null && ImGui.getIO().getWantCaptureMouse();
    }

    public static boolean wantsKeyboard() {
        return gl3 != null && ImGui.getIO().getWantCaptureKeyboard();
    }

    public static boolean wantsText() {
        return gl3 != null && ImGui.getIO().getWantTextInput();
    }

    public static void button(int button, boolean down) {
        if (gl3 != null) {
            ImGui.getIO().addMouseButtonEvent(button, down);
        }
    }

    public static void scroll(double dx, double dy) {
        if (gl3 != null) {
            ImGui.getIO().addMouseWheelEvent((float) dx, (float) dy);
        }
    }

    public static void chars(int cp) {
        if (gl3 != null) {
            ImGui.getIO().addInputCharacter(cp);
        }
    }

    public static void key(int glfwKey, boolean down) {
        if (gl3 == null) {
            return;
        }
        int k = map(glfwKey);
        if (k != ImGuiKey.None) {
            ImGui.getIO().addKeyEvent(k, down);
        }
    }

    private static int map(int k) {
        if (k >= GLFW.GLFW_KEY_A && k <= GLFW.GLFW_KEY_Z) {
            return ImGuiKey.A + (k - GLFW.GLFW_KEY_A);
        }
        if (k >= GLFW.GLFW_KEY_0 && k <= GLFW.GLFW_KEY_9) {
            return ImGuiKey._0 + (k - GLFW.GLFW_KEY_0);
        }
        return switch (k) {
            case GLFW.GLFW_KEY_TAB -> ImGuiKey.Tab;
            case GLFW.GLFW_KEY_LEFT -> ImGuiKey.LeftArrow;
            case GLFW.GLFW_KEY_RIGHT -> ImGuiKey.RightArrow;
            case GLFW.GLFW_KEY_UP -> ImGuiKey.UpArrow;
            case GLFW.GLFW_KEY_DOWN -> ImGuiKey.DownArrow;
            case GLFW.GLFW_KEY_PAGE_UP -> ImGuiKey.PageUp;
            case GLFW.GLFW_KEY_PAGE_DOWN -> ImGuiKey.PageDown;
            case GLFW.GLFW_KEY_HOME -> ImGuiKey.Home;
            case GLFW.GLFW_KEY_END -> ImGuiKey.End;
            case GLFW.GLFW_KEY_INSERT -> ImGuiKey.Insert;
            case GLFW.GLFW_KEY_DELETE -> ImGuiKey.Delete;
            case GLFW.GLFW_KEY_BACKSPACE -> ImGuiKey.Backspace;
            case GLFW.GLFW_KEY_SPACE -> ImGuiKey.Space;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> ImGuiKey.Enter;
            case GLFW.GLFW_KEY_ESCAPE -> ImGuiKey.Escape;
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> ImGuiKey.Minus;
            case GLFW.GLFW_KEY_PERIOD, GLFW.GLFW_KEY_KP_DECIMAL -> ImGuiKey.Period;
            case GLFW.GLFW_KEY_LEFT_CONTROL -> ImGuiKey.LeftCtrl;
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> ImGuiKey.RightCtrl;
            case GLFW.GLFW_KEY_LEFT_SHIFT -> ImGuiKey.LeftShift;
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> ImGuiKey.RightShift;
            case GLFW.GLFW_KEY_LEFT_ALT -> ImGuiKey.LeftAlt;
            case GLFW.GLFW_KEY_RIGHT_ALT -> ImGuiKey.RightAlt;
            default -> ImGuiKey.None;
        };
    }
}
