package com.wf.mineassault.pack;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads the JSON chunk from either a separate glTF or a glTF 2.0 binary container. */
final class GlbJson {
    private static final int MAGIC = 0x46546C67;
    private static final int JSON = 0x4E4F534A;

    private GlbJson() {
    }

    static JsonObject read(Path path) throws IOException {
        if (!path.getFileName().toString().endsWith(".glb")) {
            return JsonIn.parse(Files.readString(path)).getAsJsonObject();
        }
        byte[] bytes = Files.readAllBytes(path);
        if (bytes.length < 20) {
            throw new IOException("GLB header too short");
        }
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != MAGIC || b.getInt() != 2 || b.getInt() != bytes.length) {
            throw new IOException("invalid GLB header");
        }
        int length = b.getInt();
        if (b.getInt() != JSON || length < 2 || length > bytes.length - 20) {
            throw new IOException("missing or invalid GLB JSON chunk");
        }
        JsonObject doc = JsonIn.parse(new String(bytes, 20, length, StandardCharsets.UTF_8)).getAsJsonObject();
        if (doc.has("buffers") && doc.getAsJsonArray("buffers").size() > 0) {
            int next = 20 + length;
            if (next + 8 > bytes.length) {
                throw new IOException("GLB has no BIN chunk");
            }
            b.position(next);
            int binaryLength = b.getInt();
            if (b.getInt() != 0x004E4942 || binaryLength < 0 || binaryLength % 4 != 0
                    || next + 8L + binaryLength != bytes.length
                    || doc.getAsJsonArray("buffers").get(0).getAsJsonObject().get("byteLength").getAsInt()
                    > binaryLength) {
                throw new IOException("invalid GLB BIN chunk");
            }
        }
        return doc;
    }
}
