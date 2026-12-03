using System.Buffers.Binary;
using System.Text;

namespace AnimImport.A3;

/// <summary>
/// Binarized RTM (<c>BMTR</c> 5). Frames are local per-bone transforms in the Arma frame (+X right, +Y up, +Z forward): the rotation is stored as the matrix
/// transposed, so <see cref="Rot"/> holds the conjugated quaternion (a rotation of coordinate vectors); the pelvis position is absolute, the others relative
/// to the rest pivots. <see cref="Step"/> is the ground travel of one loop of the planted foot (the body moves by its negative).
/// </summary>
public sealed class RtmClip {
    public required string[] Bones { get; init; }
    public required V Step { get; init; }
    /// <summary>Phase of each frame in [0, 1].</summary>
    public required double[] Times { get; init; }
    /// <summary>[frame][bone].</summary>
    public required Q[][] Rot { get; init; }
    public required V[][] Pos { get; init; }

    public int Frames => Times.Length;

    public static RtmClip Parse(byte[] b) {
        if (Encoding.ASCII.GetString(b, 0, 4) != "BMTR" || BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(4)) != 5) {
            throw new InvalidDataException("not a BMTR 5 file");
        }

        var step = new V(F(b, 9), F(b, 13), F(b, 17));
        int frames = (int)BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(21));
        int bones = (int)BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(33));
        int pos = 37;
        var names = new string[bones];

        for (int i = 0; i < bones; i++) {
            int end = Array.IndexOf(b, (byte)0, pos);

            names[i] = Encoding.ASCII.GetString(b, pos, end - pos);
            pos = end + 1;
        }

        int events = (int)BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(pos + 4));

        pos += 8;

        for (int e = 0; e < events; e++) {
            pos = Array.IndexOf(b, (byte)0, pos + 4) + 6;
        }

        if (BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(pos)) != frames) {
            throw new InvalidDataException("frame count not after events");
        }

        pos += 4;

        var times = new double[frames];
        byte mode = b[pos++];
        byte[] raw;

        if (mode == 0) {
            raw = b[pos..(pos + 4 * frames)];
            pos += 4 * frames;
        }
        else if (mode == 2) {
            raw = Lzo1x.Decompress(b, ref pos, 4 * frames);
        }
        else {
            throw new InvalidDataException($"time block mode {mode}");
        }

        for (int i = 0; i < frames; i++) {
            times[i] = BitConverter.ToSingle(raw, 4 * i);
        }

        var rot = new Q[frames][];
        var posn = new V[frames][];

        for (int f = 0; f < frames; f++) {
            int count = (int)BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(pos));

            pos += 4;

            if (count != bones) {
                throw new InvalidDataException($"frame {f}: {count} bones");
            }

            mode = b[pos++];

            int size = bones * 14;

            if (mode == 0) {
                raw = b[pos..(pos + size)];
                pos += size;
            }
            else if (mode == 2) {
                raw = Lzo1x.Decompress(b, ref pos, size);
            }
            else {
                throw new InvalidDataException($"frame {f}: mode {mode}");
            }

            rot[f] = new Q[bones];
            posn[f] = new V[bones];

            for (int i = 0; i < bones; i++) {
                int o = 14 * i;
                double x = BinaryPrimitives.ReadInt16LittleEndian(raw.AsSpan(o)), y = BinaryPrimitives.ReadInt16LittleEndian(raw.AsSpan(o + 2));
                double z = BinaryPrimitives.ReadInt16LittleEndian(raw.AsSpan(o + 4)), w = BinaryPrimitives.ReadInt16LittleEndian(raw.AsSpan(o + 6));
                int p = o + 8;

                rot[f][i] = x == 0 && y == 0 && z == 0 && w == 0 ? Q.Identity : new Q(-x, -y, -z, w).Normalized();
                posn[f][i] = new V((double)BinaryPrimitives.ReadHalfLittleEndian(raw.AsSpan(p)), (double)BinaryPrimitives.ReadHalfLittleEndian(raw.AsSpan(p + 2)), (double)BinaryPrimitives.ReadHalfLittleEndian(raw.AsSpan(p + 4)));
            }
        }

        return new RtmClip { Bones = names, Step = step, Times = times, Rot = rot, Pos = posn };
    }

    private static float F(byte[] b, int at) => BitConverter.ToSingle(b, at);
}
