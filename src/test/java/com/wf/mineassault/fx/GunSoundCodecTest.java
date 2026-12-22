package com.wf.mineassault.fx;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import com.wf.wflib.audio.api.Report;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GunSoundCodecTest {
    /** The shooter id rides the wire: a live client tells its own recorded shot from another player's by it. */
    @Test
    void shooterSurvivesTheWire() {
        GunSound in = new GunSound(1234, Ids.of("mineassault", "gun.fire"), 1.5, 64.25,
                -3.0, 0.8F, 1.1F, 120F, 99L, 4096L);
        ByteBuf b = Unpooled.buffer();
        GunSound.CODEC.encode(b, in);
        assertEquals(in, GunSound.CODEC.decode(b));
        assertEquals(0, b.readableBytes());
    }

    /** The fired variant rides the event: trackers eject its case. */
    @Test
    void firedRoundSurvivesTheWire() {
        com.wf.mineassault.pack.PackTestHost.load(java.util.List.of(),
                java.nio.file.Path.of(System.getProperty("mineassault.testPacks")), ns -> false);
        for (java.util.Optional<ResourceLocation> round : java.util.List.of(java.util.Optional.<ResourceLocation>empty(),
                java.util.Optional.of(Ids.parse("wflib:5.56x45/tracer")))) {
            GunEvent in = new GunEvent(7, com.wf.mineassault.pack.def.GunAction.FIRE, 12L, round);
            ByteBuf b = Unpooled.buffer();
            GunEvent.CODEC.encode(b, in);
            assertEquals(in, GunEvent.CODEC.decode(b));
            assertEquals(0, b.readableBytes());
        }
    }

    @Test
    void reportRoundTrips() {
        GunReport in = new GunReport(1234, Report.SHOTGUN, true, 1.5, 64.25, -3, 98765432101L);
        ByteBuf b = Unpooled.buffer();
        GunReport.CODEC.encode(b, in);
        assertEquals(in, GunReport.CODEC.decode(b));
        assertEquals(0, b.readableBytes());
    }
}
