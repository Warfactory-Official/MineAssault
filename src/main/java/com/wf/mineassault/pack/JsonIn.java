package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.internal.LazilyParsedNumber;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.wf.mineassault.pack.def.Named;
import com.wf.mineassault.pack.def.Transform;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Schema-checked JSON reads; problems go to a {@link Sink}, reads return a default and continue. */
final class JsonIn {
    static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    static final Pattern PATH = Pattern.compile("[a-z0-9_.\\-/]+");
    private static final Pattern INT = Pattern.compile("-?\\d+");

    private JsonIn() {
    }

    interface Sink {
        void add(String path, String message);
    }

    interface Item<T> {
        @Nullable
        T read(JsonElement e, String path, Sink s);
    }

    record Range(double lo, boolean loOpen, double hi, boolean hiOpen) {
        static final Range ANY = new Range(Double.NEGATIVE_INFINITY, false, Double.POSITIVE_INFINITY, false);
        static final Range NONNEG = new Range(0, false, Double.POSITIVE_INFINITY, false);
        static final Range ONE_UP = new Range(1, false, Double.POSITIVE_INFINITY, false);
        static final Range POS = new Range(0, true, Double.POSITIVE_INFINITY, false);
        static final Range UNIT = new Range(0, false, 1, false);
        static final Range UNIT_OPEN = new Range(0, false, 1, true);
        static final Range GE1 = new Range(1, false, Double.POSITIVE_INFINITY, false);
    }

    /** Strict JSON (no comments, NaN, trailing content, duplicate keys). */
    static JsonElement parse(String text) throws IOException {
        JsonReader r = new JsonReader(new StringReader(text));
        r.setLenient(false);
        JsonElement e = read(r);
        if (r.peek() != JsonToken.END_DOCUMENT) {
            throw new IOException("trailing content at " + r.getPath());
        }
        return e;
    }

    private static JsonElement read(JsonReader r) throws IOException {
        return switch (r.peek()) {
            case BEGIN_OBJECT -> {
                JsonObject o = new JsonObject();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    if (o.has(k)) {
                        throw new IOException("duplicate key '" + k + "' at " + r.getPath());
                    }
                    o.add(k, read(r));
                }
                r.endObject();
                yield o;
            }
            case BEGIN_ARRAY -> {
                JsonArray a = new JsonArray();
                r.beginArray();
                while (r.hasNext()) {
                    a.add(read(r));
                }
                r.endArray();
                yield a;
            }
            case STRING -> new JsonPrimitive(r.nextString());
            case NUMBER -> new JsonPrimitive(new LazilyParsedNumber(r.nextString()));
            case BOOLEAN -> new JsonPrimitive(r.nextBoolean());
            case NULL -> {
                r.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> throw new IOException("unexpected " + r.peek() + " at " + r.getPath());
        };
    }

    static String at(String path, String key) {
        return path.isEmpty() ? key : path + "." + key;
    }

    static String show(JsonElement e) {
        String s = e.toString();
        return s.length() > 40 ? s.substring(0, 40) + "..." : s;
    }

    static boolean isRl(String s) {
        int c = s.indexOf(':');
        return c > 0 && NAMESPACE.matcher(s.substring(0, c)).matches()
                && PATH.matcher(s.substring(c + 1)).matches();
    }

    // ------------------------------------------------------------------ element reads

    static double num(JsonElement e, String path, Sink s, Range r, double fallback) {
        if (!(e instanceof JsonPrimitive p) || !p.isNumber()) {
            s.add(path, "expected number, got " + show(e));
            return fallback;
        }
        double x = p.getAsDouble();
        if (x < r.lo || (r.loOpen && x == r.lo)) {
            s.add(path, x + " below " + (r.loOpen ? "(" : "[") + r.lo);
            return fallback;
        }
        if (x > r.hi || (r.hiOpen && x == r.hi)) {
            s.add(path, x + " above " + r.hi + (r.hiOpen ? ")" : "]"));
            return fallback;
        }
        return x;
    }

    static int integer(JsonElement e, String path, Sink s, int min, int fallback) {
        if (!(e instanceof JsonPrimitive p) || !p.isNumber() || !INT.matcher(p.getAsString()).matches()) {
            s.add(path, "expected int, got " + show(e));
            return fallback;
        }
        long x;
        try {
            x = p.getAsBigInteger().longValueExact();
        } catch (ArithmeticException ex) {
            x = Long.MAX_VALUE;
        }
        if (x < min) {
            s.add(path, x + " below [" + min);
            return fallback;
        }
        if (x > Integer.MAX_VALUE) {
            s.add(path, p.getAsString() + " above " + Integer.MAX_VALUE);
            return fallback;
        }
        return (int) x;
    }

    /** Duration {@code "<n>s"} (seconds) or {@code "<n>t"} (ticks), {@code n >= 0} => ticks, rounded. */
    static int ticks(JsonElement e, String path, Sink s, int fallback) {
        String v = e instanceof JsonPrimitive p && p.isString() ? p.getAsString().trim() : "";
        char unit = v.isEmpty() ? 0 : v.charAt(v.length() - 1);
        if (unit == 's' || unit == 't') {
            try {
                double n = Double.parseDouble(v.substring(0, v.length() - 1));
                if (n >= 0 && Double.isFinite(n)) {
                    return (int) Math.round(unit == 's' ? n * 20 : n);
                }
            } catch (NumberFormatException ignored) {
                // reported below
            }
        }
        s.add(path, "expected duration \"<n>s\" or \"<n>t\", got " + show(e));
        return fallback;
    }

    @Nullable
    static String string(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isEmpty()) {
            s.add(path, "expected non-empty string, got " + show(e));
            return null;
        }
        return p.getAsString();
    }

    @Nullable
    static ResourceLocation rl(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonPrimitive p) || !p.isString() || !isRl(p.getAsString())) {
            s.add(path, "invalid resource location " + show(e));
            return null;
        }
        return ResourceLocation.parse(p.getAsString());
    }

    /** {@code #ns:path} => the tag id. */
    @Nullable
    static ResourceLocation tag(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonPrimitive p) || !p.isString() || !p.getAsString().startsWith("#")
                || !isRl(p.getAsString().substring(1))) {
            s.add(path, "invalid tag " + show(e));
            return null;
        }
        return ResourceLocation.parse(p.getAsString().substring(1));
    }

    static <E extends Enum<E> & Named> E choice(JsonElement e, String path, Sink s, Class<E> type, E fallback) {
        if (e instanceof JsonPrimitive p && p.isString()) {
            for (E c : type.getEnumConstants()) {
                if (c.key().equals(p.getAsString())) {
                    return c;
                }
            }
        }
        s.add(path, show(e) + " not in " + keys(type));
        return fallback;
    }

    static <E extends Enum<E> & Named> String keys(Class<E> type) {
        return Arrays.stream(type.getEnumConstants()).map(Named::key).collect(Collectors.joining(", ", "[", "]"));
    }

    @Nullable
    static Vector3f vec3(JsonElement e, String path, Sink s) {
        if (!(e instanceof JsonArray a) || a.size() != 3) {
            s.add(path, "expected [x, y, z], got " + show(e));
            return null;
        }
        return new Vector3f((float) num(a.get(0), path + "[0]", s, Range.ANY, 0),
                (float) num(a.get(1), path + "[1]", s, Range.ANY, 0), (float) num(a.get(2), path + "[2]", s, Range.ANY, 0));
    }

    static Transform transform(JsonElement e, String path, Sink s) {
        JsonObjectReader transformObject = JsonObjectReader.of(e, path, s);
        Vector3f translation = transformObject.vec3("translate", new Vector3f());
        Vector3f rotation = transformObject.vec3("rotate", new Vector3f());
        Vector3f scale = transformObject.vec3("scale", new Vector3f(1, 1, 1));
        transformObject.end();
        return new Transform(translation, rotation, scale);
    }

    static <T> List<T> list(JsonElement e, String path, Sink s, Item<T> item, boolean nonEmpty, boolean unique) {
        if (!(e instanceof JsonArray a)) {
            s.add(path, "expected list, got " + show(e));
            return List.of();
        }
        if (nonEmpty && a.isEmpty()) {
            s.add(path, "empty");
        }
        if (unique && new HashSet<>(a.asList()).size() != a.size()) {
            s.add(path, "duplicates");
        }
        List<T> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) {
            T t = item.read(a.get(i), path + "[" + i + "]", s);
            if (t != null) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    /** Keys read by {@code key} (null => skipped), insertion order kept. */
    static <K, V> Map<K, V> map(JsonElement e, String path, Sink s, Item<K> key, Item<V> value) {
        if (!(e instanceof JsonObject o)) {
            s.add(path, "expected object, got " + show(e));
            return Map.of();
        }
        Map<K, V> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> en : o.entrySet()) {
            K k = key.read(new JsonPrimitive(en.getKey()), path + " key", s);
            V v = value.read(en.getValue(), path + "." + en.getKey(), s);
            if (k != null && v != null) {
                out.put(k, v);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ objects

    /**
     * Reads typed fields from one JSON object while tracking which fields were consumed.
     * Call {@link #end()} after reading the object to report any unrecognized fields.
     */
    static final class JsonObjectReader {
        final JsonObject json;
        final String path;
        final Sink sink;
        private final Set<String> seen = new HashSet<>();

        private JsonObjectReader(JsonObject json, String path, Sink sink) {
            this.json = json;
            this.path = path;
            this.sink = sink;
        }

        static JsonObjectReader of(JsonElement e, String path, Sink s) {
            if (e instanceof JsonObject o) {
                return new JsonObjectReader(o, path, s);
            }
            s.add(path, "expected object, got " + show(e));
            return new JsonObjectReader(new JsonObject(), path, s);
        }

        @Nullable
        JsonElement get(String key) {
            seen.add(key);
            return json.get(key);
        }

        boolean has(String key) {
            return json.has(key);
        }

        String at(String key) {
            return JsonIn.at(path, key);
        }

        @Nullable
        JsonElement required(String key) {
            JsonElement e = get(key);
            if (e == null) {
                sink.add(path, "missing required '" + key + "'");
            }
            return e;
        }

        void end() {
            for (String k : json.keySet()) {
                if (!seen.contains(k)) {
                    sink.add(path, "unknown field '" + k + "'");
                }
            }
        }

        float num(String key, double def, Range r) {
            JsonElement e = get(key);
            return (float) (e == null ? def : JsonIn.num(e, at(key), sink, r, def));
        }

        float reqNum(String key, Range r) {
            JsonElement e = required(key);
            return (float) (e == null ? 0 : JsonIn.num(e, at(key), sink, r, 0));
        }

        int integer(String key, int def, int min) {
            JsonElement e = get(key);
            return e == null ? def : JsonIn.integer(e, at(key), sink, min, def);
        }

        int reqTicks(String key) {
            JsonElement e = required(key);
            return e == null ? 0 : JsonIn.ticks(e, at(key), sink, 0);
        }

        int reqInt(String key, int min) {
            JsonElement e = required(key);
            return e == null ? min : JsonIn.integer(e, at(key), sink, min, min);
        }

        boolean bool(String key, boolean def) {
            Boolean b = optBool(key);
            return b == null ? def : b;
        }

        @Nullable
        Boolean optBool(String key) {
            JsonElement e = get(key);
            if (e == null) {
                return null;
            }
            if (!(e instanceof JsonPrimitive p) || !p.isBoolean()) {
                sink.add(at(key), "expected bool, got " + show(e));
                return null;
            }
            return p.getAsBoolean();
        }

        @Nullable
        String str(String key) {
            JsonElement e = get(key);
            return e == null ? null : string(e, at(key), sink);
        }

        String reqStr(String key) {
            JsonElement e = required(key);
            String v = e == null ? null : string(e, at(key), sink);
            return v == null ? "" : v;
        }

        @Nullable
        ResourceLocation rl(String key) {
            JsonElement e = get(key);
            return e == null ? null : JsonIn.rl(e, at(key), sink);
        }

        @Nullable
        ResourceLocation reqRl(String key) {
            JsonElement e = required(key);
            return e == null ? null : JsonIn.rl(e, at(key), sink);
        }

        <E extends Enum<E> & Named> E choice(String key, Class<E> type, E def) {
            JsonElement e = get(key);
            return e == null ? def : JsonIn.choice(e, at(key), sink, type, def);
        }

        <E extends Enum<E> & Named> E reqChoice(String key, Class<E> type, E fallback) {
            JsonElement e = required(key);
            return e == null ? fallback : JsonIn.choice(e, at(key), sink, type, fallback);
        }

        @Nullable
        JsonObjectReader obj(String key) {
            JsonElement e = get(key);
            return e == null ? null : JsonObjectReader.of(e, at(key), sink);
        }

        JsonObjectReader reqObj(String key) {
            JsonElement e = required(key);
            return e == null ? JsonObjectReader.of(new JsonObject(), at(key), sink)
                    : JsonObjectReader.of(e, at(key), sink);
        }

        Vector3f vec3(String key, Vector3f def) {
            JsonElement e = get(key);
            Vector3f v = e == null ? null : JsonIn.vec3(e, at(key), sink);
            return v == null ? def : v;
        }

        @Nullable
        Vector3f optVec3(String key) {
            JsonElement e = get(key);
            return e == null ? null : JsonIn.vec3(e, at(key), sink);
        }

        @Nullable
        Transform optTransform(String key) {
            JsonElement e = get(key);
            return e == null ? null : JsonIn.transform(e, at(key), sink);
        }

        Transform transform(String key) {
            Transform t = optTransform(key);
            return t == null ? Transform.IDENTITY : t;
        }

        <T> List<T> list(String key, Item<T> item, boolean nonEmpty, boolean unique) {
            JsonElement e = get(key);
            return e == null ? List.of() : JsonIn.list(e, at(key), sink, item, nonEmpty, unique);
        }

        <T> List<T> reqList(String key, Item<T> item, boolean nonEmpty, boolean unique) {
            JsonElement e = required(key);
            return e == null ? List.of() : JsonIn.list(e, at(key), sink, item, nonEmpty, unique);
        }

        <K, V> Map<K, V> map(String key, Item<K> k, Item<V> v) {
            JsonElement e = get(key);
            return e == null ? Map.of() : JsonIn.map(e, at(key), sink, k, v);
        }
    }
}
