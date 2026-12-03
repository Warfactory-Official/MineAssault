using System.Text;

namespace AnimImport.A3;

/// <summary>Read-only view of an uncompressed PBO; entry names are lower-case with backslashes.</summary>
public sealed class Pbo : IDisposable {
    private const uint VersionMime = 0x56657273;
    private readonly FileStream _stream;
    private readonly Dictionary<string, (long Offset, int Size, uint Mime)> _entries = new();

    public Pbo(string path) {
        _stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 1 << 16);
        Path = path;

        using var reader = new BinaryReader(_stream, Encoding.Latin1, leaveOpen: true);
        var order = new List<(string Name, int Size, uint Mime)>();

        while (true) {
            string name = CString(reader);
            uint mime = reader.ReadUInt32();

            reader.ReadUInt32();
            reader.ReadUInt32();
            reader.ReadUInt32();

            int size = (int)reader.ReadUInt32();

            if (name.Length == 0) {
                if (mime != VersionMime) {
                    break;
                }

                while (CString(reader).Length > 0) {
                    CString(reader);
                }

                continue;
            }

            order.Add((name.ToLowerInvariant(), size, mime));
        }

        long offset = _stream.Position;

        foreach (var (name, size, mime) in order) {
            _entries[name] = (offset, size, mime);
            offset += size;
        }
    }

    public string Path { get; }

    public IEnumerable<string> Names => _entries.Keys;

    public bool Contains(string name) => _entries.ContainsKey(name.ToLowerInvariant());

    public byte[] Read(string name) {
        var (offset, size, mime) = _entries[name.ToLowerInvariant()];

        if (mime != 0) {
            throw new NotSupportedException($"{name}: compressed PBO entry");
        }

        var data = new byte[size];

        _stream.Seek(offset, SeekOrigin.Begin);
        _stream.ReadExactly(data);

        return data;
    }

    private static string CString(BinaryReader reader) {
        var sb = new StringBuilder();

        for (char c; (c = (char)reader.ReadByte()) != 0;) {
            sb.Append(c);
        }

        return sb.ToString();
    }

    public void Dispose() => _stream.Dispose();
}
