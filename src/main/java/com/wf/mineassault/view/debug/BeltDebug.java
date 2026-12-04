package com.wf.mineassault.view.debug;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.belt.api.BeltProbe;
import com.wf.wflib.geom.api.client.DebugLines;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.slf4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.wf.mineassault.view.ViewmodelRenderer;

/**
 * First-person belt diagnostics, {@code /ma belt}: {@code status} (why hidden / last probe frame / flag counts),
 * {@code probe} (metrics per frame; erratic => WARN + auto dump), {@code clear} (flag counts), {@code hud},
 * {@code gizmo} (chain green, rest grey, feed out red / cartridge blue, mouth yellow, guides magenta; drawn without
 * the link model), {@code record} (exact JSONL from a fresh chain), {@code dump} (probe ring; replay converges after
 * the restart). Replay: wflib {@code BeltReplayTest} {@code -PbeltReplay=<file>}. Off => one enum + a few fields per
 * frame.
 */
public final class BeltDebug implements ViewObserver {
    public static final BeltDebug INSTANCE = new BeltDebug();

    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
            .withZone(ZoneOffset.UTC);
    private static final int RING = 600;
    private static final long WARN_NANOS = 1_000_000_000L, DUMP_NANOS = 5_000_000_000L;
    private static final PoseStack IDENTITY = new PoseStack();
    private static final Vector4f CLIP = new Vector4f();

    private static BeltHidden hidden = BeltHidden.NO_MAG;
    @Nullable
    private static ResourceLocation gun, mag, link;
    private static boolean seated, boxed, spawn, handAuthored;
    private static int rounds, count, links, pinned, drawn;
    private static float shift, feedY = Float.NaN, handDist = Float.NaN;
    @Nullable
    private static BeltProbe probe;
    private static boolean hud, gizmo;
    @Nullable
    private static BufferedWriter recording;
    @Nullable
    private static Path recordFile;
    @Nullable
    private static BeltHidden recordedHidden;
    private static long lastWarn, lastDump;
    @Nullable
    private static Path lastDumpFile;
    private static long erratic;

    private BeltDebug() {
    }

    @Override
    public void beltHidden(BeltHidden why, @Nullable ResourceLocation gunId, @Nullable ResourceLocation magId,
                           @Nullable ResourceLocation linkId, int rounds) {
        hidden(why, gunId, magId, linkId, rounds);
    }

    @Override
    public void beltChain(BeltChain chain) {
        chain(chain);
    }

    @Override
    public void beltDrawn(BeltChain chain, ResourceLocation gunId, ResourceLocation magId, ResourceLocation linkId,
                          boolean seated, boolean boxed, boolean spawn, int rounds, int count, float shift, int drawn,
                          Vector3fc feed, @Nullable Matrix4fc clip, Vector3fc hand, boolean handAuthored,
                          Vector3fc feedOut, Vector3fc feedAxis, List<? extends Vector3fc> guides,
                          @Nullable Vector3fc end, @Nullable Vector3fc into) {
        drawn(chain, gunId, magId, linkId, seated, boxed, spawn, rounds, count, shift, drawn, feed, clip, hand,
                handAuthored);
        if (gizmo) {
            gizmo(chain, feed, feedOut, feedAxis, guides, end, into);
        }
    }

    private static void hidden(BeltHidden why, @Nullable ResourceLocation gunId, @Nullable ResourceLocation magId,
                       @Nullable ResourceLocation linkId, int r) {
        hidden = why;
        gun = gunId;
        mag = magId;
        link = linkId;
        rounds = r;
        links = pinned = drawn = 0;
        if (recording != null && recordedHidden != why) {
            JsonObject o = new JsonObject();
            o.addProperty("t", "hidden");
            o.addProperty("reason", why.name());
            write(o);
        }
        recordedHidden = why;
    }

    /** New chain: probe attached, reset line recorded. */
    private static void chain(BeltChain chain) {
        chain.probe(probe);
        if (recording != null) write(BeltProbe.resetJson(chain.pitch()));
    }

    /**
     * After update + submit. {@code clip}: projection * view (null: no off-screen cut). {@code hand}: off-hand IK
     * target, same (gun-pose) space as {@code feed}; {@code handAuthored}: current clip defines a HAND_LEFT motion
     * channel (false => {@code hand} is just the static grip, not a belt-drag candidate).
     */
    private static void drawn(BeltChain chain, ResourceLocation gunId, ResourceLocation magId, ResourceLocation linkId,
                      boolean isSeated, boolean isBoxed, boolean hasSpawn, int r, int c, float s, int d,
                      Vector3fc feed, @Nullable Matrix4fc clip, Vector3fc hand, boolean isHandAuthored) {
        gun = gunId;
        mag = magId;
        link = linkId;
        seated = isSeated;
        boxed = isBoxed;
        spawn = hasSpawn;
        rounds = r;
        count = c;
        shift = s;
        links = chain.links();
        pinned = chain.pinned();
        drawn = d;
        handAuthored = isHandAuthored;
        handDist = feed.distance(hand);
        if (clip != null) {
            clip.transform(CLIP.set(feed.x(), feed.y(), feed.z(), 1));
            feedY = CLIP.w > 0 ? CLIP.y / CLIP.w : Float.NaN;
        } else feedY = Float.NaN;
        hidden = links == 0 || d == 0 ? BeltHidden.NO_LINKS : clip != null && d < links + (s > 0 ? 1 : 0)
                ? BeltHidden.CUT_OFF_SCREEN : BeltHidden.DRAWN;
        recordedHidden = null;
        BeltProbe.Frame f = probe == null ? null : probe.last();
        if (f == null) return;
        if (recording != null) {
            JsonObject o = f.toJson();
            o.add("ctx", context());
            write(o);
        }
        if (!f.erratic()) return;
        erratic++;
        long now = System.nanoTime();
        if (now - lastWarn > WARN_NANOS) {
            lastWarn = now;
            LOG.warn("MA_BELT erratic {} {} | {}", gun, mag, f.summary());
        }
        if (now - lastDump > DUMP_NANOS) {
            lastDump = now;
            try {
                lastDumpFile = dump("belt-anomaly-");
                LOG.warn("MA_BELT ring dumped: {}", lastDumpFile);
            } catch (IOException e) {
                LOG.error("MA_BELT dump failed", e);
            }
        }
    }

    /** Lines in the hand pass buffers (flushed with the hand projection). */
    private static void gizmo(BeltChain chain, Vector3fc feed, Vector3fc out, Vector3fc axis, List<? extends Vector3fc> guides,
                      @Nullable Vector3fc end, @Nullable Vector3fc into) {
        VertexConsumer lines = Minecraft.getInstance().renderBuffers().bufferSource().getBuffer(RenderType.lines());
        float p = chain.pitch();
        for (int k = 1; k < chain.links(); k++) {
            line(lines, chain.restPosition(k - 1), chain.restPosition(k), 0.6F, 0.6F, 0.6F);
            line(lines, chain.position(k - 1), chain.position(k), 0.1F, 1, 0.1F);
        }
        ray(lines, feed, out, 3 * p, 1, 0.1F, 0.1F);
        ray(lines, feed, axis, 3 * p, 0.2F, 0.4F, 1);
        if (end != null && into != null) ray(lines, end, into, -3 * p, 1, 0.9F, 0.1F);
        for (Vector3fc g : guides) {
            DebugLines.line(IDENTITY, lines, g.x() - p, g.y(), g.z(), g.x() + p, g.y(), g.z(), 1, 0.2F, 1, 1);
            DebugLines.line(IDENTITY, lines, g.x(), g.y() - p, g.z(), g.x(), g.y() + p, g.z(), 1, 0.2F, 1, 1);
            DebugLines.line(IDENTITY, lines, g.x(), g.y(), g.z() - p, g.x(), g.y(), g.z() + p, 1, 0.2F, 1, 1);
        }
    }

    private static void line(VertexConsumer lines, Vector3fc a, Vector3fc b, float r, float g, float bl) {
        DebugLines.line(IDENTITY, lines, a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), r, g, bl, 1);
    }

    private static void ray(VertexConsumer lines, Vector3fc at, Vector3fc dir, float len, float r, float g, float b) {
        DebugLines.line(IDENTITY, lines, at.x(), at.y(), at.z(), at.x() + dir.x() * len, at.y() + dir.y() * len,
                at.z() + dir.z() * len, r, g, b, 1);
    }

    private static JsonObject context() {
        JsonObject o = new JsonObject();
        o.addProperty("gun", String.valueOf(gun));
        o.addProperty("mag", String.valueOf(mag));
        o.addProperty("seated", seated);
        o.addProperty("boxed", boxed);
        o.addProperty("spawn", spawn);
        o.addProperty("rounds", rounds);
        o.addProperty("shift", shift);
        o.addProperty("drawn", drawn);
        o.addProperty("feedClipY", feedY);
        o.addProperty("handDist", handDist);
        o.addProperty("handAuthored", handAuthored);
        return o;
    }

    public static List<String> status() {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "belt %s gun %s mag %s link %s", hidden, gun, mag, link));
        out.add(String.format(Locale.ROOT, "seated %b boxed %b spawn %b rounds %d count %d links %d pinned %d drawn %d shift %.2f feedClipY %.2f",
                seated, boxed, spawn, rounds, count, links, pinned, drawn, shift, feedY));
        out.add(String.format(Locale.ROOT, "handAuthored %b handDist %.3f", handAuthored, handDist));
        if (probe == null) {
            out.add("probe off (/ma belt probe)");
            return out;
        }
        BeltProbe.Frame f = probe.last();
        out.add(f == null ? "probe: no frame" : f.summary());
        StringBuilder counts = new StringBuilder("erratic " + erratic + " /" + probe.updates() + ":");
        for (BeltProbe.Flag flag : BeltProbe.Flag.values()) {
            if (probe.count(flag) > 0) counts.append(' ').append(flag).append('=').append(probe.count(flag));
        }
        out.add(counts.toString());
        if (lastDumpFile != null) out.add("last dump " + lastDumpFile);
        if (recordFile != null) out.add("recording " + recordFile);
        return out;
    }

    public static void onGui(RenderGuiEvent.Post e) {
        if (!hud) return;
        Minecraft mc = Minecraft.getInstance();
        GuiGraphics g = e.getGuiGraphics();
        int y = 4;
        for (String line : status()) {
            g.drawString(mc.font, line, 4, y, hidden == BeltHidden.DRAWN ? 0xFFFFFF : 0xFF8080);
            y += 10;
        }
    }

    private static Path dir() throws IOException {
        Path d = Minecraft.getInstance().gameDirectory.toPath().resolve(MineAssault.MOD_ID).resolve("diagnostics");
        Files.createDirectories(d);
        return d;
    }

    private static Path dump(String prefix) throws IOException {
        Path file = dir().resolve(prefix + STAMP.format(Instant.now()) + ".jsonl");
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            List<BeltProbe.Frame> frames = probe.frames();
            BeltChain chain = ViewmodelRenderer.beltChain();
            w.write(GSON.toJson(BeltProbe.resetJson(chain != null ? chain.pitch() : 0.0127F)));
            w.newLine();
            for (BeltProbe.Frame f : frames) {
                w.write(GSON.toJson(f.toJson()));
                w.newLine();
            }
        }
        return file;
    }

    private static void write(JsonObject o) {
        try {
            recording.write(GSON.toJson(o));
            recording.newLine();
        } catch (IOException e) {
            LOG.error("MA_BELT record write failed; stopped", e);
            stopRecording();
        }
    }

    @Nullable
    private static Path stopRecording() {
        if (recording == null) return null;
        Path f = recordFile;
        try {
            recording.close();
        } catch (IOException e) {
            LOG.warn("MA_BELT record close: {}", e.toString());
        }
        recording = null;
        recordFile = null;
        return f;
    }

    private static void enableProbe() {
        if (probe != null) return;
        probe = new BeltProbe(RING);
        erratic = 0;
        BeltChain chain = ViewmodelRenderer.beltChain();
        if (chain != null) chain.probe(probe);
    }

    public static void onCommands(RegisterClientCommandsEvent e) {
        LiteralArgumentBuilder<CommandSourceStack> belt = Commands.literal("belt")
                .then(Commands.literal("status").executes(c -> say(c, String.join("\n", status()))))
                .then(Commands.literal("probe").executes(c -> {
                    if (probe != null) {
                        BeltChain chain = ViewmodelRenderer.beltChain();
                        if (chain != null) chain.probe(null);
                        probe = null;
                        return say(c, "belt probe off");
                    }
                    enableProbe();
                    return say(c, "belt probe on (ring " + RING + " frames; erratic => WARN MA_BELT + dump)");
                }))
                .then(Commands.literal("hud").executes(c -> {
                    hud = !hud;
                    if (hud) enableProbe();
                    return say(c, "belt hud " + (hud ? "on" : "off"));
                }))
                .then(Commands.literal("gizmo").executes(c -> {
                    gizmo = !gizmo;
                    return say(c, "belt gizmo " + (gizmo ? "on: green chain, grey rest, red out, blue cartridge, yellow mouth, magenta guides" : "off"));
                }))
                .then(Commands.literal("clear").executes(c -> {
                    if (probe == null) return say(c, "probe off: /ma belt probe first");
                    probe.clearCounts();
                    erratic = 0;
                    return say(c, "belt flag counts cleared");
                }))
                .then(Commands.literal("dump").executes(c -> {
                    if (probe == null) return say(c, "probe off: /ma belt probe first");
                    try {
                        lastDumpFile = dump("belt-dump-");
                        return say(c, "belt ring dumped: " + lastDumpFile);
                    } catch (IOException ex) {
                        return say(c, "dump failed: " + ex.getMessage());
                    }
                }))
                .then(Commands.literal("record")
                        .then(Commands.literal("start").executes(c -> {
                            stopRecording();
                            try {
                                recordFile = dir().resolve("belt-record-" + STAMP.format(Instant.now()) + ".jsonl");
                                recording = Files.newBufferedWriter(recordFile, StandardCharsets.UTF_8);
                            } catch (IOException ex) {
                                return say(c, "record failed: " + ex.getMessage());
                            }
                            enableProbe();
                            recordedHidden = null;
                            ViewProbe.PROBE.beltReset = true;
                            return say(c, "belt recording " + recordFile);
                        }))
                        .then(Commands.literal("stop").executes(c -> {
                            Path f = stopRecording();
                            return say(c, f == null ? "not recording" : "belt record saved: " + f);
                        })));
        e.getDispatcher().register(Commands.literal("ma").then(belt));
    }

    private static int say(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }
}
