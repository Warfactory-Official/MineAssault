using System.Buffers.Binary;
using System.Text;

namespace AnimImport.A3;

/// <summary>Rest pivots of the human skeleton (<c>skeletonpivots.p3d</c>, binarized): one vertex per named selection, pelvis at the origin, left = +X, forward = -Z.</summary>
public static class Pivots {
    /// <summary>Selection name to pivot, in the Arma animation frame (+X right, +Z forward).</summary>
    public static Dictionary<string, V> Read(byte[] model) {
        int at = FindSelections(model, out int count);
        var names = new List<string>();
        var index = new List<int>();

        for (int i = 0; i < count; i++) {
            int end = Array.IndexOf(model, (byte)0, at);

            names.Add(Encoding.ASCII.GetString(model, at, end - at));
            at = end + 1;
            index.Add(BinaryPrimitives.ReadUInt16LittleEndian(model.AsSpan(at + 18)));
            at += 26;
        }

        int vertices = index.Max() + 1;
        var points = Vertices(model, at, vertices);
        var result = new Dictionary<string, V>(StringComparer.OrdinalIgnoreCase);

        for (int i = 0; i < count; i++) {
            var p = points[index[i]];

            result[names[i]] = new V(-p.X, p.Y, -p.Z);
        }

        return result;
    }

    private static int FindSelections(byte[] b, out int count) {
        var key = "spine\0"u8;

        for (int p = 4; p + key.Length < b.Length; p++) {
            if (b.AsSpan(p, key.Length).SequenceEqual(key)) {
                count = (int)BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(p - 4));

                if (count is > 50 and < 500) {
                    return p;
                }
            }
        }

        throw new InvalidDataException("no named selections");
    }

    private static V[] Vertices(byte[] b, int from, int vertices) {
        for (int k = from; k + 5 < b.Length; k++) {
            if (BinaryPrimitives.ReadUInt32LittleEndian(b.AsSpan(k)) == vertices && b[k + 4] == 2) {
                int pos = k + 5;
                byte[] raw;

                try {
                    raw = Lzo1x.Decompress(b, ref pos, vertices * 12);
                }
                catch (Exception e) when (e is IndexOutOfRangeException or InvalidDataException) {
                    continue;
                }

                var points = new V[vertices];

                for (int i = 0; i < vertices; i++) {
                    points[i] = new V(BitConverter.ToSingle(raw, 12 * i), BitConverter.ToSingle(raw, 12 * i + 4), BitConverter.ToSingle(raw, 12 * i + 8));
                }

                if (points.All(p => double.IsFinite(p.X + p.Y + p.Z) && Math.Abs(p.X) < 3 && Math.Abs(p.Y) < 3 && Math.Abs(p.Z) < 3)) {
                    return points;
                }
            }
        }

        throw new InvalidDataException("no vertex block");
    }
}
