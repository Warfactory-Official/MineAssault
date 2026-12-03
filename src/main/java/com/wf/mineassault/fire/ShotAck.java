package com.wf.mineassault.fire;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;

/**
 * One shot's verdict. {@code roundKeys}: WFLib round keys, one per pellet (rocket: entity id); empty when refused.
 * Travels in {@link Batch}: one per player per server tick, sent after that tick's inventory sync; {@code rolls}:
 * the server's {@code FireMath.shotSeed} index after its last ack.
 */
public record ShotAck(int seq, boolean accepted, long[] roundKeys) {
    public record Batch(int rolls, List<ShotAck> acks) implements CustomPacketPayload {
        public static final Type<Batch> TYPE = new Type<>(MineAssault.id("shot_acks"));
        /** Acks one player gets per tick; beyond => the rest of that tick's packets unacked (flood). */
        public static final int MAX_ACKS = 256;
        public static final StreamCodec<ByteBuf, Batch> CODEC = StreamCodec.of(Batch::write, Batch::read);

        public Batch {
            acks = List.copyOf(acks);
        }

        private static void write(ByteBuf b, Batch batch) {
            ByteBufCodecs.VAR_INT.encode(b, batch.rolls);
            ByteBufCodecs.VAR_INT.encode(b, batch.acks.size());
            for (ShotAck a : batch.acks) {
                ByteBufCodecs.VAR_INT.encode(b, a.seq);
                b.writeBoolean(a.accepted);
                ByteBufCodecs.VAR_INT.encode(b, a.roundKeys.length);
                for (long k : a.roundKeys) {
                    b.writeLong(k);
                }
            }
        }

        private static Batch read(ByteBuf b) {
            int rolls = ByteBufCodecs.VAR_INT.decode(b);
            int n = ByteBufCodecs.VAR_INT.decode(b);
            if (n < 1 || n > MAX_ACKS) {
                throw new DecoderException("shot acks: " + n);
            }
            List<ShotAck> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int seq = ByteBufCodecs.VAR_INT.decode(b);
                boolean ok = b.readBoolean();
                int k = ByteBufCodecs.VAR_INT.decode(b);
                if (k < 0 || k > GunDef.MAX_PELLETS) {
                    throw new DecoderException("shot ack: " + k + " keys");
                }
                long[] keys = new long[k];
                for (int j = 0; j < k; j++) {
                    keys[j] = b.readLong();
                }
                out.add(new ShotAck(seq, ok, keys));
            }
            return new Batch(rolls, out);
        }

        @Override
        public Type<Batch> type() {
            return TYPE;
        }
    }
}
