package com.wf.mineassault.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.wf.gemrender.particle.ParticleClock;
import com.wf.mineassault.fx.client.FxWorld;
import com.wf.mineassault.fx.debug.FxProbe;
import com.wf.mineassault.view.SpectateView;
import com.wf.wflib.audio.api.client.SoundScheduler;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.slf4j.Logger;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import com.wf.wflib.platform.ids.Ids;

/**
 * Test harness: a Model Context Protocol server (streamable HTTP, JSON responses) inside the client, so an MCP client
 * such as Claude Code can drive the game: Flashback's replay editor (through {@link FlashbackBridge}, Flashback itself
 * untouched) and MineAssault's own diagnostics. Modelled on the server in the Flashback fork.
 *
 * <p>Off unless asked: {@code -Dma.mcp.port=N}, or {@code <game dir>/mineassault/harness.json}
 * {@code {"mcp": 25581, "quiet": true}} ({@code quiet}: master volume muted and pause-on-lost-focus off for the
 * session, both restored on exit). Loopback only; a request with an {@code Origin} header is refused, so a web page
 * cannot drive it. Tools run on the render thread.</p>
 */
public final class HarnessMcp {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int MAX_BODY = 16 * 1024 * 1024;
    private static final int SHOT_WIDTH = 960;
    private static final String SERVER_NAME = "mineassault-harness";

    private static final String TOOLS = """
            [
              {"name": "recording",
               "description": "Flashback take controls in a live world: start with label, mark with label, pause with paused, finish, or status. Finish saves asynchronously; poll status until saving=false and file is present. Rejects overlapping takes and same-tick marker replacement.",
               "inputSchema": {"type":"object","properties":{"action":{"type":"string","enum":["status","start","mark","pause","finish"]},"label":{"type":"string"},"paused":{"type":"boolean"}}}},
              {"name": "create_stage_world",
               "description": "From the title screen, create a new flat local filming world. Never replaces an existing save. Poll get_status until levelLoaded and screen=none.",
               "inputSchema": {"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}},
              {"name": "open_stage_world",
               "description": "From the title screen, reopen an existing wf_showcase_ filming save; does not create or replace worlds. Poll get_status for levelLoaded and screen=none.",
               "inputSchema": {"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}},
              {"name": "stage_command",
               "description": "Run a server console command in a live local singleplayer staging world, optionally with a player's entity/position context. Returns actual command result and feedback. Refuses replays and remote servers.",
               "inputSchema": {"type":"object","properties":{"command":{"type":"string"},"as_player":{"type":"string"}},"required":["command"]}},
              {"name": "stage_players",
               "description": "Actual online server players in the local filming world: stable UUID, scripted-player flag, position, health, equipment and optional Warforge faction/role.",
               "inputSchema": {"type":"object","properties":{}}},
              {"name": "stage_faction",
               "description": "Off-camera local setup: place a real citadel as the named leader and create a Warforge faction through its normal validation. Does not replace existing blocks or faction membership.",
               "inputSchema": {"type":"object","properties":{"leader":{"type":"string"},"name":{"type":"string"},"colour":{"type":"integer"},"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["leader","name","colour","x","y","z"]}},
              {"name": "stage_place",
               "description": "A player places an item (siege camp, claim block, ...) through the item's normal placement on the top face below x/y/z. Returns the placed block entity type.",
               "inputSchema": {"type":"object","properties":{"player":{"type":"string"},"item":{"type":"string"},"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["player","item","x","y","z"]}},
              {"name": "stage_siege",
               "description": "The officer's Warforge siege start request for the camp at x/y/z toward cardinal (dx, dz), as the camp UI sends it. Returns all sieges (factions, progress, thresholds); an empty list means Warforge refused.",
               "inputSchema": {"type":"object","properties":{"officer":{"type":"string"},"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"},"dx":{"type":"integer"},"dz":{"type":"integer"}},"required":["officer","x","y","z","dx","dz"]}},
              {"name": "stage_unclaim",
               "description": "Warforge's server-side removal of the claim at x/y/z (filming world), e.g. a previous take's siege camp; returns removed:false when Warforge refuses (citadel, under siege, no claim).",
               "inputSchema": {"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]}},
              {"name": "stage_resync",
               "description": "Resend WarForge's time update (next yield / siege day) to all players, e.g. right after a recording starts so the replay contains it.",
               "inputSchema": {"type":"object","properties":{}}},
              {"name": "stage_sieges",
               "description": "Active Warforge sieges: factions, attack/defence progress and thresholds, finished flag.",
               "inputSchema": {"type":"object","properties":{}}},
              {"name": "stage_arm",
               "description": "Give a scripted player a MineAssault gun with its first magazine full, a chambered round and N spare full magazines (default 4).",
               "inputSchema": {"type":"object","properties":{"player":{"type":"string"},"gun":{"type":"string"},"mags":{"type":"integer"}},"required":["player","gun"]}},
              {"name": "stage_bot",
               "description": "Merge an order into a scripted player's combat director: team, squad, role (rifle|medic|mg|marksman), mode (post|hold|advance), anchor [x,y,z], path [[x,y,z]...], sprint, crouch, lean, fire (off|burst|auto), burst/pause ticks, spread, range, spawn [x,y,z,yaw], respawn_ticks, gun, mags, arm, grenades, throw and at. Bots use real shots, finite medical supplies, squad rescue, reloads and respawns.",
               "inputSchema": {"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}},
              {"name": "stage_bots",
               "description": "Combat director state per bot: team, fire mode, waypoints left, current target, last fire verdict, shots, reloads, deaths. Pass clear:true to stop and forget all bots.",
               "inputSchema": {"type":"object","properties":{"clear":{"type":"boolean"}}}},
              {"name": "stage_squad",
               "description": "Give registered scripted squad members a shared formation objective. Riflemen take forward slots, medics and machine guns stay behind. Movement, shared contacts and rescue are coordinated automatically. Optional squad filters a fire-team within team.",
               "inputSchema": {"type":"object","properties":{"team":{"type":"string"},"squad":{"type":"string"},"anchor":{"type":"array","items":{"type":"number"},"minItems":3,"maxItems":3},"mode":{"type":"string","enum":["advance","hold","post"]}},"required":["team","anchor"]}},
              {"name": "close_stage_world",
               "description": "Save and leave a local wf_showcase_ filming world for the title screen. Refuses ordinary saves, remote servers and replays. Finish the current recording first.",
               "inputSchema": {"type":"object","properties":{}}},
              {"name": "get_status",
               "description": "Game, replay and harness state: screen, whether a level is loaded, fps, the camera/player, Flashback (inReplay, replay name, tick/totalTicks at 20/s, paused, speed, exporting), the flashlight flare counters and the pose trace.",
               "inputSchema": {"type": "object", "properties": {}}},
              {"name": "list_replays",
               "description": "Replay files (relative to Flashback's replay folder) that open_replay accepts.",
               "inputSchema": {"type": "object", "properties": {}}},
              {"name": "open_replay",
               "description": "Opens a replay (from the title screen or another replay). Poll get_status until inReplay and totalTicks > 0; allow a minute or two for the world to load.",
               "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"]}},
              {"name": "playback",
               "description": "All optional: tick jumps there (applying keyframes; allow a moment), paused pauses/resumes, speed is the multiplier (1 = normal).",
               "inputSchema": {"type": "object", "properties": {"tick": {"type": "integer"}, "paused": {"type": "boolean"}, "speed": {"type": "number"}}}},
              {"name": "set_camera",
               "description": "Moves the free camera; x, y, z is where the camera (its eye) is. No lasting effect while an enabled camera keyframe track covers the tick. yaw 0 = south (+Z), 90 = west; pitch 90 = straight down.",
               "inputSchema": {"type": "object", "properties": {"x": {"type": "number"}, "y": {"type": "number"}, "z": {"type": "number"}, "yaw": {"type": "number"}, "pitch": {"type": "number"}, "roll": {"type": "number"}}, "required": ["x", "y", "z", "yaw", "pitch"]}},
              {"name": "camera_mode",
               "description": "Third-person mode of the view: first, back or front (front = in front of the camera entity, looking back at it). hold: true re-applies it every tick.",
               "inputSchema": {"type": "object", "properties": {"mode": {"type": "string", "enum": ["first", "back", "front"]}, "hold": {"type": "boolean"}}, "required": ["mode"]}},
              {"name": "spectate",
               "description": "Puts the camera on a player's eyes (as spectating them does): player (name or entity id), or none / omitted to return to the viewer. Check the first-person gun with camera_mode first + screenshot.",
               "inputSchema": {"type": "object", "properties": {"player": {"type": "string"}}}},
              {"name": "players",
               "description": "Players in the loaded level: name, entity id, position, yaw/pitch, pose and held item. localPlayerId in get_status is the recorded player in a replay.",
               "inputSchema": {"type": "object", "properties": {}}},
              {"name": "frame_player",
               "description": "Puts the free camera at a distance from a player, looking at them: player (name or entity id; default the replay's recorded player), distance (blocks, default 3), side (front = in front of where they face, back, left, right; default front), height (camera height over their feet, default 1.6).",
               "inputSchema": {"type": "object", "properties": {"player": {"type": "string"}, "distance": {"type": "number"}, "side": {"type": "string", "enum": ["front", "back", "left", "right"]}, "height": {"type": "number"}}}},
              {"name": "get_editor_state",
               "description": "The open replay's editor state as JSON: scenes, each with keyframeTracks (array index = track number) holding keyframesByTick, and visual settings.",
               "inputSchema": {"type": "object", "properties": {}}},
              {"name": "set_keyframes",
               "description": "Adds or replaces keyframes in the current scene: track (index from get_editor_state) or type (CAMERA, CAMERA_ORBIT, CAMERA_ROLL, CAMERA_SHAKE, FOV, SPEED, TIMELAPSE, TIME_OF_DAY, FREEZE, TRACK_ENTITY, BLOCK_OVERRIDE, AUDIO: the first track of that type, or a new one). keyframes maps tick to keyframe JSON in get_editor_state's format, e.g. {\\"type\\":\\"camera\\",\\"position\\":[x,y,z],\\"yaw\\":0,\\"pitch\\":0,\\"roll\\":0,\\"interpolation_type\\":\\"SMOOTH\\"}. Undoable in the editor.",
               "inputSchema": {"type": "object", "properties": {"track": {"type": "integer"}, "type": {"type": "string"}, "keyframes": {"type": "object", "additionalProperties": {"type": "object"}}}, "required": ["keyframes"]}},
              {"name": "remove_keyframes",
               "description": "Removes the keyframes at the given ticks from a track of the current scene. Undoable.",
               "inputSchema": {"type": "object", "properties": {"track": {"type": "integer"}, "ticks": {"type": "array", "items": {"type": "integer"}}}, "required": ["track", "ticks"]}},
              {"name": "screenshot",
               "description": "The game view as last rendered (no editor UI), as an image. Optionally also saved: file = path to write the full-size PNG.",
               "inputSchema": {"type": "object", "properties": {"file": {"type": "string"}, "max_width": {"type": "integer"}}}},
              {"name": "export_screenshot",
               "description": "Flashback's own screenshot: a one-frame export of the current tick from the current camera, the same path as the editor's screenshot button (whole tick, partial tick 0). Writes the PNG to file; poll get_status until exporting is false. For checking what an export renders against the live view.",
               "inputSchema": {"type": "object", "properties": {"file": {"type": "string"}, "width": {"type": "integer"}, "height": {"type": "integer"}, "transparent": {"type": "boolean"}}, "required": ["file"]}},
              {"name": "export_video",
               "description": "Flashback's video export of start_tick..end_tick (default the whole replay) from the current camera, with the editor's last saved export settings (container, codec, encoder, frame rate, audio). Writes file; poll get_status until exporting is false. For checking exported audio and video against the live view.",
               "inputSchema": {"type": "object", "properties": {"file": {"type": "string"}, "start_tick": {"type": "integer"}, "end_tick": {"type": "integer"}, "width": {"type": "integer"}, "height": {"type": "integer"}, "record_audio": {"type": "boolean"}, "hide_gui": {"type": "boolean"}}, "required": ["file"]}},
              {"name": "send_command",
               "description": "Runs a slash command as the local player (no leading slash), e.g. 'wfcore_thirdperson on'.",
               "inputSchema": {"type": "object", "properties": {"command": {"type": "string"}}, "required": ["command"]}},
              {"name": "key",
               "description": "Presses a key mapping by its name (e.g. key.mineassault.reload, key.mineassault.inspect, key.attack) without the keyboard: action click (default, one press), down (press and keep held) or up (release). In game only (no screen open).",
               "inputSchema": {"type":"object","properties":{"name":{"type":"string"},"action":{"type":"string","enum":["click","down","up"]}},"required":["name"]}},
              {"name": "gun_trace",
               "description": "Per drawn frame since the last gun_state reset (up to 900): [ms, sprint, ads, rightPalm x, y, w, leftPalm x, y, w] with x, y in NDC (beyond +-1 = off screen, w <= 0 = behind the camera).",
               "inputSchema": {"type":"object","properties":{"watch":{"type":"string","description":"node name to log (empty = stop)"},"read_watch":{"type":"boolean","description":"return the watched node log: [ms, 3x3 rotation row-major]"}}}},
              {"name": "gun_state",
               "description": "The held gun's feed state (magazine item and rounds, internal rounds, chamber, seated cell, bolt), whether a clip is playing and its time / length, and the grip anchors' screen box (NDC) with frames outside the view since the last reset. reset: true alone starts tracking; reset with read: true reads then restarts.",
               "inputSchema": {"type":"object","properties":{"reset":{"type":"boolean"},"read":{"type":"boolean"}}}},
              {"name": "pose_trace",
               "description": "MineAssault's pose trace: action start | mark (label) | status | stop. Stop analyses the sampled legs/torso (splay, twist, snaps; live vs replay) and returns the summary.",
               "inputSchema": {"type": "object", "properties": {"action": {"type": "string", "enum": ["start", "mark", "status", "stop"]}, "label": {"type": "string"}}, "required": ["action"]}},
              {"name": "flare",
               "description": "Flashlight flare harness: force_off (draw nothing), alpha_scale (brightness multiplier). Returns the counters: offered lamps, drawn, strongest visibility.",
               "inputSchema": {"type": "object", "properties": {"force_off": {"type": "boolean"}, "alpha_scale": {"type": "number"}}}},
              {"name": "harness_settings",
               "description": "Session-only settings, restored on exit: mute (master volume 0), pause_on_lost_focus (turn off so an unfocused or hidden window keeps the replay running) and sound_log (one MA_SOUND line in the game log per started gun sound: event, resolved file, distance, timing).",
               "inputSchema": {"type": "object", "properties": {"mute": {"type": "boolean"}, "pause_on_lost_focus": {"type": "boolean"}, "sound_log": {"type": "boolean"}, "spill": {"type": "number"}, "spill_outer": {"type": "number"}, "spill_shadow": {"type": "boolean"}}}},
              {"name": "pda",
               "description": "Drives WFLib's PDA by reflection: raise (focus the held PDA, as holding use does), terminal (open the Terminal app), line (type a line into the Terminal and submit it), lower. Give wflib:pda and hold it first.",
               "inputSchema": {"type": "object", "properties": {"raise": {"type": "boolean"}, "lower": {"type": "boolean"}, "terminal": {"type": "boolean"}, "line": {"type": "string"}}}},
              {"name": "respawn",
               "description": "Clicks Respawn on the death screen (the local player). Reports whether the player was dead.",
               "inputSchema": {"type": "object", "properties": {}}},
              {"name": "quit_game",
               "description": "Closes the game (settings restored).",
               "inputSchema": {"type": "object", "properties": {}}}
            ]
            """;

    private static volatile CameraType holdCamera;
    private static Double mutedFrom;
    private static Boolean pauseFrom;
    private static int port;

    private HarnessMcp() {
    }

    /** Client setup: starts the server if the harness is switched on. */
    public static void start() {
        int p = Integer.getInteger("ma.mcp.port", 0);
        boolean quiet = false;
        Path file = FMLPaths.GAMEDIR.get().resolve("mineassault").resolve("harness.json");
        if (p <= 0 && Files.exists(file)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                p = o.has("mcp") ? o.get("mcp").getAsInt() : 0;
                quiet = o.has("quiet") && o.get("quiet").getAsBoolean();
            } catch (IOException | RuntimeException e) {
                LOG.warn("MA harness: bad {}", file, e);
            }
        }
        if (p <= 0) {
            return;
        }
        port = p;
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, HarnessMcp::onTick);
        NeoForge.EVENT_BUS.addListener(HarnessMcp::onFrame);
        NeoForge.EVENT_BUS.addListener(HarnessMcp::onTickPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, HarnessMcp::onShutdown);
        boolean q = quiet;
        Minecraft.getInstance().execute(() -> {
            settings(q ? true : null, false);
        });
        Thread thread = new Thread(() -> serve(port), "MA harness MCP");
        thread.setDaemon(true);
        thread.start();
    }

    /** Harness: RenderFrameEvent.Pre and ClientTickEvent.Pre as seen by an ordinary listener. */
    private static volatile long frames, tickPre;

    private static void onFrame(RenderFrameEvent.Pre e) {
        frames++;
    }

    private static void onTickPre(ClientTickEvent.Pre e) {
        tickPre++;
    }

    private static Object schedulerField(String name) {
        try {
            var f = SoundScheduler.class.getDeclaredField(name);
            f.setAccessible(true);
            Object v = f.get(null);
            return v instanceof Collection<?> c ? (Object) c.size() : v;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "n/a";
        }
    }

    private static void onTick(ClientTickEvent.Post e) {
        CameraType hold = holdCamera;
        Minecraft mc = Minecraft.getInstance();
        if (hold != null && mc.options.getCameraType() != hold) {
            mc.options.setCameraType(hold);
        }
    }

    private static void onShutdown(GameShuttingDownEvent e) {
        restore(Minecraft.getInstance());
    }

    /** WFLib's PDA, by reflection (the harness does not link WFLib's client classes). */
    private static String pda(JsonObject a) throws ReflectiveOperationException {
        Class<?> client = Class.forName("com.wf.wflib.pda.api.client.PdaClient");
        StringBuilder out = new StringBuilder();
        if (a.has("terminal") && a.get("terminal").getAsBoolean()) {
            Class<?> apps = Class.forName("com.wf.wflib.pda.api.client.PdaApps");
            Object app = apps.getMethod("get", ResourceLocation.class)
                    .invoke(null, Ids.of("wflib", "terminal"));
            client.getMethod("open", Class.forName("com.wf.wflib.pda.api.client.PdaApp")).invoke(null, app);
            out.append("terminal open: ").append(app != null).append('\n');
        }
        if (a.has("raise") && a.get("raise").getAsBoolean()) {
            var f = client.getDeclaredField("focused");
            f.setAccessible(true);
            f.setBoolean(null, true);
            out.append("raised\n");
        }
        if (a.has("line")) {
            var m = Class.forName("com.wf.wflib.pda.api.client.TerminalApp").getDeclaredMethod("submit", String.class);
            m.setAccessible(true);
            m.invoke(null, a.get("line").getAsString());
            out.append("submitted: ").append(a.get("line").getAsString()).append('\n');
        }
        if (a.has("lower") && a.get("lower").getAsBoolean()) {
            client.getMethod("lower").invoke(null);
            out.append("lowered\n");
        }
        return out.toString();
    }

    private static void restore(Minecraft mc) {
        if (mutedFrom != null) {
            mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(mutedFrom);
            mutedFrom = null;
        }
        if (pauseFrom != null) {
            mc.options.pauseOnLostFocus = pauseFrom;
            pauseFrom = null;
        }
    }

    // --- HTTP / JSON-RPC ---------------------------------------------------------------------------------------

    private static void serve(int port) {
        try (ServerSocket server = new ServerSocket(port, 8, InetAddress.getLoopbackAddress())) {
            LOG.info("MA harness MCP listening on http://127.0.0.1:{}/mcp", port);
            while (true) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(10_000);
                    handle(socket);
                } catch (Exception e) {
                    LOG.debug("MA harness MCP request failed", e);
                }
            }
        } catch (IOException e) {
            LOG.warn("MA harness MCP not started (port {} in use?): {}", port, e.toString());
        }
    }

    // shortcut: one request per connection, handled one at a time; fine for a single local MCP client

    private static void handle(Socket socket) throws IOException {
        InputStream in = new BufferedInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int b = in.read();
            if (b < 0 || head.size() > 65536) {
                return;
            }
            head.write(b);
            matched = b == "\r\n\r\n".charAt(matched) ? matched + 1 : (b == '\r' ? 1 : 0);
        }
        String[] lines = head.toString(StandardCharsets.ISO_8859_1).split("\r\n");
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(colon + 1).trim());
            }
        }
        // Browsers send Origin on cross-site requests; no MCP client does.
        if (headers.containsKey("origin")) {
            respond(out, "403 Forbidden", null);
            return;
        }
        if (!lines[0].startsWith("POST ")) {
            respond(out, "405 Method Not Allowed", null);
            return;
        }
        int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
        if (length < 0 || length > MAX_BODY) {
            respond(out, "413 Payload Too Large", null);
            return;
        }
        JsonObject request;
        try {
            request = JsonParser.parseString(new String(in.readNBytes(length), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (RuntimeException e) {
            respond(out, "400 Bad Request", null);
            return;
        }
        if (!request.has("id")) {
            respond(out, "202 Accepted", null);
            return;
        }
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", request.get("id"));
        try {
            JsonObject params = request.has("params") && request.get("params").isJsonObject()
                    ? request.getAsJsonObject("params") : new JsonObject();
            response.add("result", dispatch(request.get("method").getAsString(), params));
        } catch (Exception e) {
            JsonObject error = new JsonObject();
            error.addProperty("code", e instanceof NoSuchMethodException ? -32601 : -32603);
            error.addProperty("message", String.valueOf(e.getMessage()));
            response.add("error", error);
        }
        respond(out, "200 OK", response.toString());
    }

    private static void respond(OutputStream out, String status, String json) throws IOException {
        byte[] body = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static JsonObject dispatch(String method, JsonObject params) throws Exception {
        JsonObject result = new JsonObject();
        switch (method) {
            case "initialize" -> {
                result.addProperty("protocolVersion", params.has("protocolVersion")
                        ? params.get("protocolVersion").getAsString() : "2025-03-26");
                JsonObject caps = new JsonObject();
                caps.add("tools", new JsonObject());
                result.add("capabilities", caps);
                JsonObject info = new JsonObject();
                info.addProperty("name", SERVER_NAME);
                info.addProperty("version", "1");
                result.add("serverInfo", info);
            }
            case "ping" -> {
            }
            case "tools/list" -> result.add("tools", JsonParser.parseString(TOOLS));
            case "tools/call" -> {
                String name = params.get("name").getAsString();
                JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject()
                        ? params.getAsJsonObject("arguments") : new JsonObject();
                try {
                    result.add("content", Minecraft.getInstance().submit(() -> {
                        try {
                            return call(name, args);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }).get(180, TimeUnit.SECONDS));
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    result.add("content", text(cause.getClass().getSimpleName() + ": " + cause.getMessage()));
                    result.addProperty("isError", true);
                }
            }
            default -> throw new NoSuchMethodException("Method not found: " + method);
        }
        return result;
    }

    private static JsonArray text(String text) {
        JsonObject item = new JsonObject();
        item.addProperty("type", "text");
        item.addProperty("text", text);
        JsonArray content = new JsonArray();
        content.add(item);
        return content;
    }

    // --- tools (render thread) ---------------------------------------------------------------------------------

    private static JsonArray call(String name, JsonObject a) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        switch (name) {
            case "recording":
                return text(FlashbackBridge.recording(a).toString());
            case "create_stage_world":
                return text(HarnessStage.createWorld(a.get("name").getAsString()));
            case "open_stage_world":
                return text(HarnessStage.openWorld(a.get("name").getAsString()));
            case "stage_command":
                return text(HarnessStage.command(a).toString());
            case "stage_players":
                return text(HarnessStage.players().toString());
            case "stage_faction":
                return text(HarnessStage.faction(a).toString());
            case "stage_place":
                return text(HarnessStage.place(a).toString());
            case "stage_siege":
                return text(HarnessStage.siege(a).toString());
            case "stage_unclaim":
                return text(HarnessStage.unclaim(a).toString());
            case "stage_resync":
                return text(HarnessStage.resync());
            case "stage_sieges":
                return text(HarnessStage.sieges().toString());
            case "stage_arm":
                return text(HarnessStage.arm(a));
            case "stage_bot":
                return text(HarnessStage.bot(a).toString());
            case "stage_squad":
                return text(HarnessStage.squad(a).toString());
            case "close_stage_world":
                return text(HarnessStage.closeWorld());
            case "stage_bots":
                return text(a.has("clear") && a.get("clear").getAsBoolean() ? HarnessStage.clearBots() : HarnessStage.bots().toString());
            case "get_status":
                return text(status(mc).toString());
            case "list_replays": {
                Path folder = FlashbackBridge.replayFolder();
                try (Stream<Path> files = Files.walk(folder)) {
                    return text(String.join("\n", files.filter(p -> p.toString().endsWith(".zip"))
                            .map(p -> folder.relativize(p).toString()).sorted().toList()));
                }
            }
            case "open_replay": {
                if (!ready(mc)) {
                    throw new IllegalStateException("The game is still starting up; wait until get_status says ready");
                }
                Path folder = FlashbackBridge.replayFolder().toAbsolutePath().normalize();
                Path path = folder.resolve(a.get("name").getAsString()).normalize();
                if (!path.startsWith(folder) || !Files.isRegularFile(path)) {
                    throw new IllegalArgumentException("No such replay: " + a.get("name").getAsString());
                }
                FlashbackBridge.openReplay(path);
                return text("Opening " + folder.relativize(path) + "; poll get_status until inReplay and totalTicks > 0");
            }
            case "playback":
                FlashbackBridge.playback(a.has("tick") ? a.get("tick").getAsInt() : null,
                        a.has("paused") ? a.get("paused").getAsBoolean() : null,
                        a.has("speed") ? a.get("speed").getAsFloat() : null);
                return text("ok");
            case "set_camera":
                FlashbackBridge.setCamera(a.get("x").getAsDouble(), a.get("y").getAsDouble(), a.get("z").getAsDouble(),
                        a.get("yaw").getAsDouble(), a.get("pitch").getAsDouble(),
                        a.has("roll") ? a.get("roll").getAsDouble() : 0, true);
                return text("ok");
            case "camera_mode": {
                CameraType type = switch (a.get("mode").getAsString()) {
                    case "first" -> CameraType.FIRST_PERSON;
                    case "back" -> CameraType.THIRD_PERSON_BACK;
                    case "front" -> CameraType.THIRD_PERSON_FRONT;
                    default -> throw new IllegalArgumentException("mode: first | back | front");
                };
                mc.options.setCameraType(type);
                holdCamera = a.has("hold") && a.get("hold").getAsBoolean() ? type : null;
                return text("ok");
            }
            case "spectate": {
                String who = a.has("player") ? a.get("player").getAsString() : "none";
                if (who.equals("none")) {
                    mc.setCameraEntity(mc.player);
                    return text("camera back on the local player");
                }
                for (Player q : mc.level.players()) {
                    if (q.getGameProfile().getName().equals(who) || String.valueOf(q.getId()).equals(who)) {
                        mc.setCameraEntity(q);
                        return text("camera on " + q.getGameProfile().getName() + ", holding " + q.getMainHandItem());
                    }
                }
                throw new IllegalArgumentException("no such player: " + who);
            }
            case "players":
                return text(players(mc).toString());
            case "frame_player":
                return text(framePlayer(mc, a));
            case "get_editor_state":
                return text(FlashbackBridge.editorStateJson());
            case "set_keyframes":
                return text(FlashbackBridge.setKeyframes(a));
            case "remove_keyframes":
                return text(FlashbackBridge.removeKeyframes(a));
            case "screenshot":
                return screenshot(mc, a);
            case "export_screenshot": {
                Path file = Path.of(a.get("file").getAsString()).toAbsolutePath();
                Files.createDirectories(file.getParent());
                return text(FlashbackBridge.exportScreenshot(file, a.has("width") ? a.get("width").getAsInt() : null,
                        a.has("height") ? a.get("height").getAsInt() : null,
                        a.has("transparent") && a.get("transparent").getAsBoolean()));
            }
            case "export_video": {
                Path file = Path.of(a.get("file").getAsString()).toAbsolutePath();
                Files.createDirectories(file.getParent());
                return text(FlashbackBridge.exportVideo(file, a.has("start_tick") ? a.get("start_tick").getAsInt() : null,
                        a.has("end_tick") ? a.get("end_tick").getAsInt() : null,
                        a.has("width") ? a.get("width").getAsInt() : null,
                        a.has("height") ? a.get("height").getAsInt() : null,
                        a.has("record_audio") ? a.get("record_audio").getAsBoolean() : null,
                        a.has("hide_gui") ? a.get("hide_gui").getAsBoolean() : null));
            }
            case "send_command":
                if (mc.player == null) {
                    throw new IllegalStateException("No player");
                }
                mc.player.connection.sendCommand(a.get("command").getAsString());
                return text("sent");
            case "key":
                return text(key(mc, a));
            case "gun_trace":
                if (a.has("watch")) {
                    String n = a.get("watch").getAsString();
                    GunProbe.watch(n.isEmpty() ? null : n);
                    return text("watching " + n);
                }
                return text(a.has("read_watch") ? GunProbe.watchTrace() : GunProbe.trace());
            case "gun_state":
                if (a.has("reset") && a.get("reset").getAsBoolean() && !a.has("read")) {
                    GunProbe.INSTANCE.reset();
                    return text("reset");
                }
                return text(GunProbe.state(a.has("reset") && a.get("reset").getAsBoolean()));
            case "pose_trace":
                return text(switch (a.get("action").getAsString()) {
                    case "start" -> PoseTrace.start();
                    case "mark" -> PoseTrace.mark(a.has("label") ? a.get("label").getAsString() : "mark");
                    case "status" -> PoseTrace.status();
                    case "stop" -> PoseTrace.stop();
                    default -> throw new IllegalArgumentException("action: start | mark | status | stop");
                });
            case "flare":
                if (a.has("force_off")) {
                    FxProbe.PROBE.forceOff = a.get("force_off").getAsBoolean();
                }
                if (a.has("alpha_scale")) {
                    FxProbe.PROBE.alphaScale = a.get("alpha_scale").getAsFloat();
                }
                return text(flare().toString());
            case "harness_settings":
                if (a.has("spill")) {
                    FxProbe.PROBE.spillTest = a.get("spill").getAsDouble() < 0 ? Double.NaN
                            : a.get("spill").getAsDouble();
                }
                if (a.has("spill_outer")) {
                    FxProbe.PROBE.spillOuterTest = a.get("spill_outer").getAsFloat() <= 0
                            ? Float.NaN : a.get("spill_outer").getAsFloat();
                }
                if (a.has("spill_shadow")) {
                    FxProbe.PROBE.spillShadowTest = a.get("spill_shadow").getAsBoolean();
                }
                if (a.has("sound_log")) {
                    FxProbe.PROBE.log = a.get("sound_log").getAsBoolean();
                }
                settings(a.has("mute") ? a.get("mute").getAsBoolean() : null,
                        a.has("pause_on_lost_focus") ? a.get("pause_on_lost_focus").getAsBoolean() : null);
                return text("ok");
            case "pda":
                try {
                    return text(pda(a));
                } catch (ReflectiveOperationException e) {
                    throw new IOException("pda: " + e, e);
                }
            case "respawn": {
                boolean dead = mc.player != null && mc.player.isDeadOrDying();
                if (dead) {
                    mc.execute(() -> mc.player.respawn());
                }
                return text("{\"wasDead\":" + dead + "}");
            }
            case "quit_game":
                restore(mc);
                var integrated = mc.getSingleplayerServer();
                if (integrated != null && integrated.getClass().getSimpleName().equals("ReplayServer")) {
                    // Minecraft.stop() ends Flashback's replay server mid-tick, and the rest of that tick still renders
                    // a frame with no camera entity: the game exits through a crash report. Shutdown hooks stop the
                    // server the same way, so the JVM is halted after the options are written.
                    mc.options.save();
                    new Thread(() -> {
                        try {
                            Thread.sleep(300);
                        } catch (InterruptedException ignored) {
                        }
                        Runtime.getRuntime().halt(0);
                    }, "ma-harness-exit").start();
                    return text("stopping");
                }
                mc.stop();
                return text("stopping");
            default:
                throw new IllegalArgumentException("Unknown tool: " + name);
        }
    }

    private static String key(Minecraft mc, JsonObject a) {
        String name = a.get("name").getAsString();
        KeyMapping key = Arrays.stream(mc.options.keyMappings).filter(k -> k.getName().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No such key mapping: " + name));
        String action = a.has("action") ? a.get("action").getAsString() : "click";
        switch (action) {
            case "click" -> KeyMapping.click(key.getKey());
            case "down" -> {
                key.setDown(true);
                KeyMapping.click(key.getKey());
            }
            case "up" -> key.setDown(false);
            default -> throw new IllegalArgumentException("action: click | down | up");
        }
        return action + " " + name;
    }

    /** Past start-up: no loading overlay, and the title screen or a world. Opening a replay before this breaks mods that
     * build their lookups after the first resource reload (Jade throws in the replay's player placement). */
    private static boolean ready(Minecraft mc) {
        return mc.getOverlay() == null && (mc.level != null || mc.screen instanceof TitleScreen);
    }

    private static void settings(Boolean mute, Boolean pauseOnLostFocus) {
        Minecraft mc = Minecraft.getInstance();
        if (mute != null) {
            if (mute && mutedFrom == null) {
                mutedFrom = mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).get();
                mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
            } else if (!mute && mutedFrom != null) {
                mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(mutedFrom);
                mutedFrom = null;
            }
        }
        if (pauseOnLostFocus != null) {
            if (pauseFrom == null) {
                pauseFrom = mc.options.pauseOnLostFocus;
            }
            mc.options.pauseOnLostFocus = pauseOnLostFocus;
        }
    }

    private static JsonArray players(Minecraft mc) {
        JsonArray out = new JsonArray();
        if (mc.level == null) {
            return out;
        }
        for (Player p : mc.level.players()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.getGameProfile().getName());
            o.addProperty("id", p.getId());
            o.addProperty("x", p.getX());
            o.addProperty("y", p.getY());
            o.addProperty("z", p.getZ());
            o.addProperty("yaw", p.getYRot());
            o.addProperty("pitch", p.getXRot());
            o.addProperty("pose", p.getPose().name());
            o.addProperty("held", String.valueOf(p.getMainHandItem().getItem()));
            out.add(o);
        }
        return out;
    }

    private static String framePlayer(Minecraft mc, JsonObject a) {
        if (mc.level == null) {
            throw new IllegalStateException("No level loaded");
        }
        Player target = null;
        String who = a.has("player") ? a.get("player").getAsString() : null;
        for (Player p : mc.level.players()) {
            if (who == null ? p.getId() == FlashbackBridge.localPlayerId()
                    : p.getGameProfile().getName().equalsIgnoreCase(who) || String.valueOf(p.getId()).equals(who)) {
                target = p;
            }
        }
        if (target == null) {
            throw new IllegalArgumentException("No such player" + (who == null ? " (no recorded player)" : ": " + who));
        }
        double distance = a.has("distance") ? a.get("distance").getAsDouble() : 3;
        double height = a.has("height") ? a.get("height").getAsDouble() : 1.6;
        String side = a.has("side") ? a.get("side").getAsString() : "front";
        double turn = switch (side) {
            case "front" -> 0;
            case "back" -> 180;
            case "left" -> -90;
            case "right" -> 90;
            default -> throw new IllegalArgumentException("side: front | back | left | right");
        };
        // Minecraft: facing yaw -> (-sin, cos).
        double yaw = Math.toRadians(target.getYRot() + turn);
        double x = target.getX() - Math.sin(yaw) * distance;
        double z = target.getZ() + Math.cos(yaw) * distance;
        double y = target.getY() + height;
        double dx = target.getX() - x, dz = target.getZ() - z, dy = target.getY() + target.getEyeHeight() - y;
        float lookYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float lookPitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        FlashbackBridge.setCamera(x, y, z, lookYaw, lookPitch, 0, true);
        return String.format(Locale.ROOT, "camera at %.2f %.2f %.2f yaw %.1f pitch %.1f, looking at %s", x, y, z, lookYaw,
                lookPitch, target.getGameProfile().getName());
    }

    /**
     * "Falling back" lines in this session's log: Flywheel gave up on a shader program (a GLSL error in a material or
     * light patch) and silently stops drawing what it instances, which is every particle, casing and projectile.
     * Anything above 0 is a broken shader.
     */
    private static int flywheelFallbacks() {
        try (Stream<String> lines = Files.lines(FMLPaths.GAMEDIR.get().resolve("logs").resolve("latest.log"),
                StandardCharsets.ISO_8859_1)) {
            return (int) lines.filter(l -> l.contains("[flywheel/backend/]: Falling back")).count();
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    private static JsonObject flare() {
        JsonObject o = new JsonObject();
        o.addProperty("offered", FxProbe.PROBE.offered);
        o.addProperty("drawn", FxProbe.PROBE.drawn);
        o.addProperty("strongest", FxProbe.PROBE.strongest);
        o.addProperty("forceOff", FxProbe.PROBE.forceOff);
        o.addProperty("alphaScale", FxProbe.PROBE.alphaScale);
        return o;
    }

    private static JsonObject status(Minecraft mc) {
        JsonObject o = new JsonObject();
        o.addProperty("harnessPort", port);
        o.addProperty("ready", ready(mc));
        o.addProperty("screen", mc.screen == null ? "none" : mc.screen.getClass().getSimpleName());
        o.addProperty("levelLoaded", mc.level != null);
        o.addProperty("fps", mc.getFps());
        o.addProperty("cameraType", mc.options.getCameraType().name());
        if (mc.gameRenderer.getMainCamera().isInitialized()) {
            // What is actually rendered from: the entity's eye, not its feet.
            var cam = mc.gameRenderer.getMainCamera();
            JsonObject c = new JsonObject();
            c.addProperty("x", cam.getPosition().x);
            c.addProperty("y", cam.getPosition().y);
            c.addProperty("z", cam.getPosition().z);
            c.addProperty("yaw", cam.getYRot());
            c.addProperty("pitch", cam.getXRot());
            o.add("renderCamera", c);
        }
        if (mc.player != null) {
            JsonObject p = new JsonObject();
            p.addProperty("x", mc.player.getX());
            p.addProperty("y", mc.player.getY());
            p.addProperty("z", mc.player.getZ());
            p.addProperty("yaw", mc.player.getYRot());
            p.addProperty("pitch", mc.player.getXRot());
            o.add("player", p);
        }
        JsonObject fb = new JsonObject();
        fb.addProperty("present", FlashbackBridge.present());
        if (FlashbackBridge.present()) {
            FlashbackBridge.replayStatus().entrySet().forEach(e -> fb.add(e.getKey(), e.getValue()));
            fb.add("recording", FlashbackBridge.recordingStatus());
        }
        o.add("flashback", fb);
        o.add("flare", flare());
        JsonObject fx = new JsonObject();
        fx.addProperty("shotsLocal", FxProbe.PROBE.shotsLocal);
        fx.addProperty("shotsFromEvents", FxProbe.PROBE.shotsEvent);
        fx.addProperty("ownEventsDroppedLive", FxProbe.PROBE.eventsDroppedSelf);
        fx.addProperty("muzzleShotCalls", FxProbe.PROBE.shotCalls);
        fx.addProperty("flashes", FxProbe.PROBE.flashes);
        fx.addProperty("casingsSpawned", FxProbe.PROBE.casings);
        fx.addProperty("casingFallbacks", FxProbe.PROBE.fallbacks);
        fx.addProperty("particlesAlive", FxWorld.alive());
        fx.addProperty("particleClock", ParticleClock.seconds());
        Player spec = SpectateView.target();
        fx.addProperty("spectating", spec == null ? "" : spec.getGameProfile().getName());
        o.add("fx", fx);
        o.addProperty("flywheelFallbacks", flywheelFallbacks());
        JsonObject au = new JsonObject();
        au.addProperty("soundIn", FxProbe.PROBE.soundIn);
        au.addProperty("soundSkipped", FxProbe.PROBE.soundSkipped);
        au.addProperty("heldDroppedStale", FxProbe.PROBE.soundStale);
        au.addProperty("soundQueued", FxProbe.PROBE.soundQueued);
        au.addProperty("soundPlayed", FxProbe.PROBE.soundPlayed);
        au.addProperty("schedulerStarted", SoundScheduler.started());
        au.addProperty("frameEventsSeen", frames);
        au.addProperty("gameRendererRenders", FxProbe.PROBE.renders);
        au.addProperty("framesSynthesised", FxProbe.PROBE.synthesised);
        au.addProperty("clientTickPreSeen", tickPre);
        au.addProperty("schedulerTicks", String.valueOf(schedulerField("ticks")));
        au.addProperty("schedulerQueued", String.valueOf(schedulerField("QUEUE")));
        au.addProperty("masterVolume", mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).get());
        o.add("audio", au);
        o.addProperty("poseTrace", PoseTrace.status());
        return o;
    }

    private static JsonArray screenshot(Minecraft mc, JsonObject a) throws IOException {
        byte[] png;
        int max = a.has("max_width") ? a.get("max_width").getAsInt() : SHOT_WIDTH;
        try (NativeImage full = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            if (a.has("file")) {
                Path file = Path.of(a.get("file").getAsString()).toAbsolutePath();
                Files.createDirectories(file.getParent());
                full.writeToFile(file);
            }
            int width = Math.min(full.getWidth(), max);
            int height = Math.max(1, full.getHeight() * width / full.getWidth());
            try (NativeImage scaled = new NativeImage(width, height, false)) {
                full.resizeSubRectTo(0, 0, full.getWidth(), full.getHeight(), scaled);
                png = scaled.asByteArray();
            }
        }
        JsonObject item = new JsonObject();
        item.addProperty("type", "image");
        item.addProperty("data", Base64.getEncoder().encodeToString(png));
        item.addProperty("mimeType", "image/png");
        JsonArray content = new JsonArray();
        content.add(item);
        return content;
    }
}
