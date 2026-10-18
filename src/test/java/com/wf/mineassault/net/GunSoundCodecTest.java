package com.wf.mineassault.net;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GunSoundCodecTest {
    /** The shooter id rides the wire: a live client tells its own recorded shot from another player's by it. */
    @Test
    void shooterSurvivesTheWire() {
        GunSound in = new GunSound(1234, ResourceLocation.fromNamespaceAndPath("mineassault", "gun.fire"), 1.5, 64.25,
                -3.0, 0.8F, 1.1F, 120F, 99L, 4096L);
        ByteBuf b = Unpooled.buffer();
        GunSound.CODEC.encode(b, in);
        assertEquals(in, GunSound.CODEC.decode(b));
        assertEquals(0, b.readableBytes());
    }
}
