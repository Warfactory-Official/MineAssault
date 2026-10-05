package com.wf.mineassault.client.view;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.client.anim.MotionBinding;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Headless runtime trace of a family motion bound onto a real target: {@code -PmotionTrace=<request.json>} from
 * {@code tools/ma.py motion-check}. Real {@link MotionBinding}, {@link GltfPose}; no client.
 */
class MotionTraceTest {
    private static final String REQUEST = System.getProperty("mineassault.motionTrace", "");

    record Loaded(JsonObject json, GltfPaletteLayout layout, Map<String, GltfAnimation> clips) {
        NodeTable table() { return layout.nodeTable(); }
    }

    static Loaded load(Path glb) throws IOException {
        GltfModel model = new GltfModelReader().read(glb);
        GltfPaletteLayout layout = GltfPaletteLayout.of(model);
        Map<String, GltfAnimation> clips = new HashMap<>();
        for (AnimationModel animation : model.getAnimationModels()) {
            clips.put(animation.getName(), GltfAnimation.of(animation.getName(),
                    GltfAnimationCreator.createGltfAnimation(animation), layout.nodeTable()));
        }
        return new Loaded(json(glb), layout, clips);
    }

    static JsonObject json(Path glb) throws IOException {
        ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(glb)).order(ByteOrder.LITTLE_ENDIAN);
        int length = bytes.getInt(12);
        return JsonParser.parseString(new String(bytes.array(), 20, length, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static Matrix4f[] palette(int size) {
        Matrix4f[] result = new Matrix4f[size];
        for (int i = 0; i < size; i++) result[i] = new Matrix4f();
        return result;
    }

    @Test
    void traceBoundMotion() throws IOException {
        assumeFalse(REQUEST.isEmpty(), "set -PmotionTrace=<request.json>");
        JsonObject request = JsonParser.parseString(Files.readString(Path.of(REQUEST))).getAsJsonObject();
        JsonObject motionJson = request.getAsJsonObject("motion");
        JsonObject targetJson = request.getAsJsonObject("target");
        Loaded motionModel = load(Path.of(motionJson.get("glb").getAsString()));
        Loaded targetModel = load(Path.of(targetJson.get("glb").getAsString()));
        MotionRig motionRig = MotionRig.read(motionModel.json(), ModelFrames.read(motionModel.json()));
        ModelFrames targetFrames = ModelFrames.read(targetModel.json());
        MotionTargetRig targetRig = MotionTargetRig.read(targetModel.json(), targetFrames);
        SemanticRig semantic = SemanticRig.read(targetModel.json(), targetFrames);
        MotionDef definition = new MotionDef(ResourceLocation.parse(motionJson.get("id").getAsString()),
                ResourceLocation.parse(motionJson.get("family").getAsString()), GunAction.INSPECT,
                ResourceLocation.parse(motionJson.get("model").getAsString()), motionJson.get("clip").getAsString(),
                motionJson.get("start").getAsFloat(), motionJson.get("end").getAsFloat(),
                motionJson.get("speed").getAsFloat());
        float metres = targetJson.get("metresPerUnit").getAsFloat();
        NodeTable table = targetModel.table();
        Matrix4f[] base = palette(targetModel.layout().size());
        GltfPose.evaluate(targetModel.layout(), targetModel.clips().get(targetJson.get("idleClip").getAsString()),
                targetJson.get("idleTime").getAsFloat(), base);
        GltfAnimation bound = MotionBinding.bind(definition, motionRig, motionModel.layout(),
                motionModel.clips().get(definition.clip()), targetRig, semantic, table, base, metres);

        int[] handTarget = {table.slotOfName(targetRig.get(MotionChannel.HAND_RIGHT).gltfNodeName()),
                table.slotOfName(targetRig.get(MotionChannel.HAND_LEFT).gltfNodeName())};
        Matrix4f[] posed = palette(targetModel.layout().size());
        Vector3f hand = new Vector3f();
        JsonArray frames = new JsonArray();
        for (var time : request.getAsJsonArray("clipTimes")) {
            float t = time.getAsFloat();
            GltfPose.evaluate(targetModel.layout(), bound, t, posed);
            JsonObject frame = new JsonObject();
            frame.addProperty("clipTime", t);
            JsonArray nodes = new JsonArray();
            for (Matrix4f node : posed) nodes.add(matrix(node));
            frame.add("nodes", nodes);
            JsonArray hands = new JsonArray();
            for (int side = 0; side < 2; side++) {
                hands.add(vector(posed[handTarget[side]].getTranslation(hand)));
            }
            frame.add("hands", hands);
            frames.add(frame);
        }
        JsonObject out = new JsonObject();
        JsonArray names = new JsonArray();
        for (int slot = 0; slot < table.nodeCount(); slot++) names.add(table.nodeName(slot));
        out.add("nodeNames", names);
        JsonArray baseOut = new JsonArray();
        for (Matrix4f node : base) baseOut.add(matrix(node));
        out.add("base", baseOut);
        out.add("frames", frames);
        Files.writeString(Path.of(request.get("out").getAsString()), new Gson().toJson(out));
    }

    private static JsonArray matrix(Matrix4f m) {
        float[] values = m.get(new float[16]);
        JsonArray result = new JsonArray();
        for (float value : values) result.add(value);
        return result;
    }

    private static JsonArray vector(Vector3f v) {
        JsonArray result = new JsonArray();
        result.add(v.x);
        result.add(v.y);
        result.add(v.z);
        return result;
    }
}
