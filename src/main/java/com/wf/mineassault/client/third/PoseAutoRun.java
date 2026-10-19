package com.wf.mineassault.client.third;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.wf.wflib.client.fx.WFLights;
import com.wf.mineassault.client.fx.FlashlightFlare;
import com.wf.mineassault.client.fx.MuzzleFx;
import net.minecraft.client.CameraType;
import net.minecraft.client.Screenshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Unattended pose test (harness): with {@code <game dir>/mineassault/pose_auto.json} present at startup
 * ({@code {"replay": "<zip>", "from": 0, "ticks": 1200}}) the client opens that Flashback replay from the title
 * screen, plays {@code ticks} ticks from replay tick {@code from} in third person on the recorded player,
 * runs {@link PoseTrace} over it, logs {@code POSE_AUTO} lines and quits (master volume muted meanwhile, restored on
 * quit; the file renamed {@code .done}). No file => inert. Driven by {@code tools/pose_auto.py}.
 */
public final class PoseAutoRun {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Path TRIGGER = FMLPaths.GAMEDIR.get().resolve("mineassault").resolve("pose_auto.json");
    private static final JsonObject CONFIG = load();
    private static final String REPLAY = CONFIG == null || !CONFIG.has("replay") ? null
            : CONFIG.get("replay").getAsString();
    /** {@code {"live": "KNEEL", "level": 0, "walk": false, "ticks": 400}}: the same sampling on the local player. */
    private static final String LIVE = CONFIG == null || !CONFIG.has("live") ? null : CONFIG.get("live").getAsString();
    private static final String WORLD = "ma_pose_test";
    /** Ticks to wait on the title screen, after the resource reload, before opening the replay. */
    private static final int BOOT_TICKS = 100;
    /** Ticks the replay world gets to load chunks and entities before sampling. */
    private static final int SETTLE_TICKS = 160;
    private static final int GIVE_UP_TICKS = 12_000;

    private enum Phase {BOOT, OPENING, SETTLE, RUN, LIVE_WORLD, LIVE_SETTLE, LIVE_RUN, DONE}

    private static Phase phase = Phase.BOOT;
    private static int wait;
    private static int total;
    private static int startedAt;
    /** Last replay tick seen while sampling, and the client ticks it has held. */
    private static int lastTick = -1;
    private static int stalled;
    private static final int STALL_TICKS = 300;
    private static final int FROM = CONFIG == null || !CONFIG.has("from") ? 0 : CONFIG.get("from").getAsInt();
    private static final int TICKS = CONFIG == null || !CONFIG.has("ticks") ? 1200 : CONFIG.get("ticks").getAsInt();
    /** {@code "flashProbe": true}: log WFLights' submitted flashes every tick (seek-landing vs natural playback). */
    private static final boolean FLASH_PROBE = CONFIG != null && CONFIG.has("flashProbe")
            && CONFIG.get("flashProbe").getAsBoolean();
    /** {@code "front": true}: camera in front of the recorded player; {@code "shots": N}: N screenshots, taken while a
     * flashlight flare is drawn (screenshots/ma_flare_*.png). */
    /** {@code "first": true}: leave the camera alone (a harness drives it). */
    private static final boolean FIRST = CONFIG != null && CONFIG.has("first") && CONFIG.get("first").getAsBoolean();
    private static final boolean FRONT = CONFIG != null && CONFIG.has("front") && CONFIG.get("front").getAsBoolean();
    private static final int SHOTS = CONFIG == null || !CONFIG.has("shots") ? 0 : CONFIG.get("shots").getAsInt();
    private static final boolean FLARE_OFF = CONFIG != null && CONFIG.has("flareOff") && CONFIG.get("flareOff").getAsBoolean();
    /** {@code "sweep": [..]}: flare brightness multiplier per screenshot. */
    private static final float[] SWEEP = sweep();
    private static int shotsTaken;
    private static final int SHOT_GAP = CONFIG == null || !CONFIG.has("shotGap") ? 40 : CONFIG.get("shotGap").getAsInt();
    private static int lastShot = -1000;
    private static double volume = -1;
    /** The user's setting while the harness has it off; null => not touched. */
    private static Boolean pauseOnLostFocus;
    private static Class<?> flashback;

    private PoseAutoRun() {
    }

    public static boolean enabled() {
        return REPLAY != null && !REPLAY.isBlank() || LIVE != null;
    }

    private static float[] sweep() {
        if (CONFIG == null || !CONFIG.has("sweep")) {
            return null;
        }
        var a = CONFIG.getAsJsonArray("sweep");
        float[] out = new float[a.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = a.get(i).getAsFloat();
        }
        FlashlightFlare.alphaScale = out.length > 0 ? out[0] : 1;
        return out;
    }

    private static JsonObject load() {
        try {
            return Files.exists(TRIGGER) ? JsonParser.parseString(Files.readString(TRIGGER)).getAsJsonObject() : null;
        } catch (IOException | RuntimeException e) {
            LOG.error("POSE_AUTO: bad {}", TRIGGER, e);
            return null;
        }
    }

    public static void onTick(ClientTickEvent.Post e) {
        if (!enabled() || phase == Phase.DONE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (++total > GIVE_UP_TICKS) {
            quit("gave up in phase " + phase);
            return;
        }
        try {
            if (FLASH_PROBE && flashback != null && mc.level != null && server() != null
                    && (phase == Phase.SETTLE || phase == Phase.RUN)) {
                LOG.info("POSE_AUTO flash tick={} gt={} count={} made={} energy={} age={}..{}",
                        call(server(), "getReplayTick"), mc.level.getGameTime(), WFLights.flashes,
                        MuzzleFx.lightsMade, lightField("flashEnergy"), lightField("flashAgeMin"),
                        lightField("flashAgeMax"));
            }
            step(mc);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            LOG.error("POSE_AUTO failed", ex);
            quit("error: " + ex);
        }
    }

    private static void step(Minecraft mc) throws ReflectiveOperationException {
        switch (phase) {
            case BOOT -> {
                if (mc.level == null && mc.screen instanceof TitleScreen && mc.getOverlay() == null
                        && ++wait > BOOT_TICKS) {
                    volume = mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).get();
                    mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
                    // The window lives on a hidden workspace without focus: the pause menu would stop the replay.
                    pauseOnLostFocus = mc.options.pauseOnLostFocus;
                    mc.options.pauseOnLostFocus = false;
                    if (LIVE != null) {
                        createWorld(mc);
                        LOG.info("POSE_AUTO live world {} stance {}", WORLD, LIVE);
                        phase = Phase.LIVE_WORLD;
                        wait = 0;
                        return;
                    }
                    FlashlightFlare.forceOff = FLARE_OFF;
                    flashback = Class.forName("com.moulberry.flashback.Flashback");
                    flashback.getMethod("openReplayWorld", Path.class).invoke(null, Path.of(REPLAY));
                    LOG.info("POSE_AUTO opening {}", REPLAY);
                    phase = Phase.OPENING;
                    wait = 0;
                }
            }
            case OPENING -> {
                if (mc.level != null && mc.player != null && server() != null && ++wait > SETTLE_TICKS) {
                    Object server = server();
                    total = (int) call(server, "getTotalReplayTicks");
                    if (FROM > 0) {
                        server.getClass().getMethod("goToReplayTick", int.class).invoke(server, FROM);
                    }
                    server.getClass().getField("replayPaused").setBoolean(server, false);
                    phase = Phase.SETTLE;
                    wait = 0;
                }
            }
            case SETTLE -> {
                // A seek lands over a few ticks; sample only once the replay has moved on from it.
                play(server());
                if (mc.screen != null) {
                    mc.setScreen(null);
                }
                if (++wait > SETTLE_TICKS) {
                    PoseTrace.start();
                    wait = 0;
                    startedAt = (int) call(server(), "getReplayTick");
                    LOG.info("POSE_AUTO sampling from replay tick {} of {}", startedAt, total);
                    phase = Phase.RUN;
                }
            }
            case LIVE_WORLD -> {
                if (mc.level != null && mc.player != null && ++wait > SETTLE_TICKS) {
                    mc.player.connection.sendCommand("wfcore_thirdperson on");
                    mc.player.connection.sendCommand(String.format("mineassault stance @s %s 0 false %d", LIVE,
                            CONFIG.has("level") ? CONFIG.get("level").getAsInt() : 0));
                    phase = Phase.LIVE_SETTLE;
                    wait = 0;
                }
            }
            case LIVE_SETTLE -> {
                clearScreen(mc);
                follow(mc);
                if (++wait > SETTLE_TICKS) {
                    PoseTrace.start();
                    LOG.info("POSE_AUTO sampling live");
                    phase = Phase.LIVE_RUN;
                    wait = 0;
                }
            }
            case LIVE_RUN -> {
                clearScreen(mc);
                follow(mc);
                mc.options.keyUp.setDown(CONFIG.has("walk") && CONFIG.get("walk").getAsBoolean());
                if (++wait >= TICKS) {
                    mc.options.keyUp.setDown(false);
                    quit("live done");
                }
            }
            case RUN -> {
                if (mc.screen != null) {
                    mc.setScreen(null);
                }
                Object server = server();
                play(server);
                follow(mc);
                int at = (int) call(server, "getReplayTick");
                if (shotsTaken < SHOTS && FlashlightFlare.strongest > 0.05F && at - lastShot >= SHOT_GAP) {
                    Screenshot.grab(mc.gameDirectory, "ma_flare_" + at + "_a" + FlashlightFlare.alphaScale + ".png",
                            mc.getMainRenderTarget(), c -> {
                            });
                    lastShot = at;
                    shotsTaken++;
                    if (SWEEP != null && shotsTaken < SWEEP.length) {
                        FlashlightFlare.alphaScale = SWEEP[shotsTaken];
                    }
                    LOG.info("POSE_AUTO screenshot at replay tick {} (flare strength {})", at, FlashlightFlare.strongest);
                }
                stalled = at == lastTick ? stalled + 1 : 0;
                lastTick = at;
                if (stalled > STALL_TICKS) {
                    quit("replay stalled at tick " + at);
                    return;
                }
                if (total % 100 == 0 || ++wait % 100 == 0) {
                    LOG.info("POSE_AUTO flare offered={} drawn={} strongest={}", FlashlightFlare.offered,
                            FlashlightFlare.drawn, FlashlightFlare.strongest);
                    LOG.info("POSE_AUTO replay tick {} paused={} rate={} {}", at,
                            server.getClass().getField("replayPaused").getBoolean(server),
                            server.getClass().getMethod("getDesiredTickRate", boolean.class).invoke(server, false),
                            PoseTrace.status());
                }
                if (at - startedAt >= TICKS || at >= total - 1) {
                    quit("done at replay tick " + at);
                }
            }
            default -> {
            }
        }
    }

    /** Flashback opens a replay paused and may re-pause it: keep it playing at normal speed. */
    private static void play(Object server) throws ReflectiveOperationException {
        server.getClass().getField("replayPaused").setBoolean(server, false);
        Method rate = server.getClass().getMethod("getDesiredTickRate", boolean.class);
        if ((float) rate.invoke(server, false) < 1.0F) {
            server.getClass().getMethod("setDesiredTickRate", float.class, boolean.class).invoke(server, 20.0F, false);
        }
    }

    /** WFLights' harness fields, by reflection: only a harness build of WFLib has them. */
    private static Object lightField(String name) {
        try {
            return WFLights.class.getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            return "n/a";
        }
    }

    private static void clearScreen(Minecraft mc) {
        if (mc.screen != null) {
            mc.setScreen(null);
        }
    }

    /** A throwaway flat creative world (the driver deletes it afterwards). */
    private static void createWorld(Minecraft mc) {
        LevelSettings settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                new GameRules(), WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(1L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value()
                        .createWorldDimensions(), mc.screen);
    }

    private static Object server() throws ReflectiveOperationException {
        return flashback.getMethod("getReplayServer").invoke(null);
    }

    private static Object call(Object o, String name) throws ReflectiveOperationException {
        Method m = o.getClass().getMethod(name);
        return m.invoke(o);
    }

    /** Third person back from the camera entity (the recorded player under Flashback), so the body is drawn. */
    private static void follow(Minecraft mc) {
        if (FIRST) {
            return;
        }
        mc.options.setCameraType(FRONT ? CameraType.THIRD_PERSON_FRONT : CameraType.THIRD_PERSON_BACK);
    }

    private static void quit(String why) {
        phase = Phase.DONE;
        LOG.info("POSE_AUTO {}", why);
        if (pauseOnLostFocus != null) {
            Minecraft.getInstance().options.pauseOnLostFocus = pauseOnLostFocus;
        }
        if (volume >= 0) {
            Minecraft.getInstance().options.getSoundSourceOptionInstance(SoundSource.MASTER).set(volume);
        }
        try {
            Files.move(TRIGGER, TRIGGER.resolveSibling("pose_auto.json.done"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOG.warn("POSE_AUTO: could not retire {}", TRIGGER, e);
        }
        if (PoseTrace.on()) {
            PoseTrace.Result r = PoseTrace.finish();
            LOG.info("POSE_AUTO {} findings, {}", r.report().findings().size(), r.where());
        }
        LOG.info("POSE_AUTO exit");
        Minecraft.getInstance().stop();
    }
}
