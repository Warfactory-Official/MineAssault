package com.wf.mineassault.pack;

import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GlbJsonTest {
    @TempDir
    Path dir;

    @Test
    void readsEmbeddedJsonChunk() throws Exception {
        byte[] json = "{\"asset\":{\"version\":\"2.0\"}}".getBytes(StandardCharsets.UTF_8);
        int padded = (json.length + 3) & ~3;
        ByteBuffer b = ByteBuffer.allocate(12 + 8 + padded + 8 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46546C67).putInt(2).putInt(b.capacity());
        b.putInt(padded).putInt(0x4E4F534A).put(json);
        while (b.position() < 20 + padded) {
            b.put((byte) ' ');
        }
        b.putInt(4).putInt(0x004E4942).putInt(7);
        Path p = dir.resolve("demo.glb");
        Files.write(p, b.array());
        assertEquals("2.0", GlbJson.read(p).getAsJsonObject("asset").get("version").getAsString());
        b.putInt(0, 0);
        Files.write(p, b.array());
        assertThrows(IOException.class, () -> GlbJson.read(p));
    }

    @Test
    void gemRenderReaderAcceptsEmbeddedGeometry() throws Exception {
        String text = """
                {"asset":{"version":"2.0"},"buffers":[{"byteLength":36}],
                 "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"name":"gunModel","mesh":0}],"scenes":[{"nodes":[0]}],"scene":0}
                """;
        byte[] json = text.getBytes(StandardCharsets.UTF_8);
        int padded = (json.length + 3) & ~3;
        ByteBuffer b = ByteBuffer.allocate(12 + 8 + padded + 8 + 36).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46546C67).putInt(2).putInt(b.capacity());
        b.putInt(padded).putInt(0x4E4F534A).put(json);
        while (b.position() < 20 + padded) {
            b.put((byte) ' ');
        }
        b.putInt(36).putInt(0x004E4942);
        for (float value : new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}) {
            b.putFloat(value);
        }
        assertFalse(new GltfModelReader().readWithoutReferences(new ByteArrayInputStream(b.array()))
                .getSceneModels().isEmpty());
    }
}
