using System.Text;

namespace AnimImport.A3;

/// <summary>Class of a rapified config; keys and class names are case-insensitive.</summary>
public sealed class CfgClass(string name, string baseName, CfgClass? outer) {
    public string Name { get; } = name;
    public string BaseName { get; } = baseName;
    public CfgClass? Outer { get; } = outer;
    public Dictionary<string, object> Values { get; } = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, CfgClass> Classes { get; } = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>Declared or inherited value of <paramref name="key"/>; the base is looked up in this class's container, then outward.</summary>
    public object? Get(string key) {
        for (var c = this; c != null; c = c.Base()) {
            if (c.Values.TryGetValue(key, out var value)) {
                return value;
            }
        }

        return null;
    }

    public string? Text(string key) => Get(key) as string;

    public double? Number(string key) => Get(key) switch { float f => f, int i => i, string s when double.TryParse(s, System.Globalization.CultureInfo.InvariantCulture, out double d) => d, _ => null };

    public CfgClass? Base() {
        if (BaseName.Length == 0) {
            return null;
        }

        for (var scope = Outer; scope != null; scope = scope.Outer) {
            for (var s = scope; s != null; s = s.Base()) {
                if (s.Classes.TryGetValue(BaseName, out var found) && found != this) {
                    return found;
                }
            }
        }

        return null;
    }

    /// <summary>Child class, declared here or in a base.</summary>
    public CfgClass? Child(string name) {
        for (var c = this; c != null; c = c.Base()) {
            if (c.Classes.TryGetValue(name, out var found)) {
                return found;
            }
        }

        return null;
    }
}

/// <summary>Reader of rapified <c>config.bin</c> files.</summary>
public sealed class RapConfig {
    private readonly byte[] _b;
    private int _p;

    private RapConfig(byte[] data) => _b = data;

    public static CfgClass Parse(byte[] data) {
        if (data[0] != 0 || Encoding.ASCII.GetString(data, 1, 3) != "raP") {
            throw new InvalidDataException("not a rapified config");
        }

        var reader = new RapConfig(data) { _p = 16 };

        return reader.Body("", null);
    }

    private CfgClass Body(string name, CfgClass? outer) {
        var cls = new CfgClass(name, CString(), outer);
        int count = Compressed();

        for (int i = 0; i < count; i++) {
            byte type = _b[_p++];

            switch (type) {
                case 0: {
                    string childName = CString();
                    int offset = BitConverter.ToInt32(_b, _p);

                    _p += 4;

                    int save = _p;

                    _p = offset;
                    cls.Classes[childName] = Body(childName, cls);
                    _p = save;

                    break;
                }
                case 1: {
                    byte sub = _b[_p++];
                    string key = CString();

                    cls.Values[key] = sub switch { 0 => CString(), 1 => Float(), 2 => Int(), _ => throw new InvalidDataException($"value subtype {sub}") };

                    break;
                }
                case 2:
                    cls.Values[CString()] = Array();

                    break;
                case 3:
                    CString();

                    break;
                case 4:
                    cls.Classes.Remove(CString());

                    break;
                case 5: {
                    _p += 4;

                    string key = CString();
                    var added = Array();

                    cls.Values[key] = cls.Values.TryGetValue(key, out var old) && old is object[] existing ? existing.Concat(added).ToArray() : added;

                    break;
                }
                default:
                    throw new InvalidDataException($"entry type {type}");
            }
        }

        return cls;
    }

    private object[] Array() {
        int count = Compressed();
        var items = new object[count];

        for (int i = 0; i < count; i++) {
            byte type = _b[_p++];

            items[i] = type switch { 0 => CString(), 1 => Float(), 2 => Int(), 3 => Array(), _ => throw new InvalidDataException($"array element {type}") };
        }

        return items;
    }

    private string CString() {
        int end = System.Array.IndexOf(_b, (byte)0, _p);
        string s = Encoding.Latin1.GetString(_b, _p, end - _p);

        _p = end + 1;

        return s;
    }

    private float Float() {
        float f = BitConverter.ToSingle(_b, _p);

        _p += 4;

        return f;
    }

    private int Int() {
        int i = BitConverter.ToInt32(_b, _p);

        _p += 4;

        return i;
    }

    private int Compressed() {
        int value = _b[_p++];

        for (int shift = 7, b = value; (b & 0x80) != 0; shift += 7) {
            b = _b[_p++];
            value += (b - 1) << shift;
        }

        return value;
    }
}
