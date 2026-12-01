package dev.overtooth.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small part of JSON that Overtooth Duplex control packets use: objects, arrays, strings, numbers, true/false/null.
 * Values are Map&lt;String,Object&gt;, List&lt;Object&gt;, String, Double, Boolean or null. Kept inside the SDK so the core has no
 * dependency on a platform JSON library and behaves the same on a phone and in a unit test.
 */
public final class Json {
    private final String text;
    private int at;

    private Json(String text) {
        this.text = text;
    }

    /** Parses a JSON document. Throws {@link IllegalArgumentException} if it is not valid. */
    public static Object parse(String text) {
        Json p = new Json(text);
        p.space();
        Object value = p.value();
        p.space();
        if (p.at != text.length()) throw p.bad("text after the value");
        return value;
    }

    /** Parses a document that must be an object. An empty or blank text is an empty object. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(String text) {
        if (text == null || text.trim().isEmpty()) return new LinkedHashMap<>();
        Object value = parse(text);
        if (!(value instanceof Map)) throw new IllegalArgumentException("JSON object expected");
        return (Map<String, Object>) value;
    }

    private IllegalArgumentException bad(String what) {
        return new IllegalArgumentException("bad JSON at " + at + ": " + what);
    }

    private void space() {
        while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) at++;
    }

    private Object value() {
        if (at >= text.length()) throw bad("ended early");
        char c = text.charAt(at);
        if (c == '{') return map();
        if (c == '[') return list();
        if (c == '"') return string();
        if (text.startsWith("true", at)) { at += 4; return Boolean.TRUE; }
        if (text.startsWith("false", at)) { at += 5; return Boolean.FALSE; }
        if (text.startsWith("null", at)) { at += 4; return null; }
        int start = at;
        while (at < text.length() && "+-0123456789.eE".indexOf(text.charAt(at)) >= 0) at++;
        if (start == at) throw bad("unexpected character");
        try {
            return Double.valueOf(text.substring(start, at));
        } catch (NumberFormatException e) {
            throw bad("number");
        }
    }

    private Map<String, Object> map() {
        Map<String, Object> out = new LinkedHashMap<>();
        at++;
        space();
        if (at < text.length() && text.charAt(at) == '}') { at++; return out; }
        while (true) {
            space();
            if (at >= text.length() || text.charAt(at) != '"') throw bad("key expected");
            String key = string();
            space();
            if (at >= text.length() || text.charAt(at) != ':') throw bad("':' expected");
            at++;
            space();
            out.put(key, value());
            space();
            if (at >= text.length()) throw bad("ended early");
            char c = text.charAt(at++);
            if (c == '}') return out;
            if (c != ',') throw bad("',' or '}' expected");
        }
    }

    private List<Object> list() {
        List<Object> out = new ArrayList<>();
        at++;
        space();
        if (at < text.length() && text.charAt(at) == ']') { at++; return out; }
        while (true) {
            space();
            out.add(value());
            space();
            if (at >= text.length()) throw bad("ended early");
            char c = text.charAt(at++);
            if (c == ']') return out;
            if (c != ',') throw bad("',' or ']' expected");
        }
    }

    private String string() {
        StringBuilder out = new StringBuilder();
        at++;
        while (true) {
            if (at >= text.length()) throw bad("string not closed");
            char c = text.charAt(at++);
            if (c == '"') return out.toString();
            if (c != '\\') { out.append(c); continue; }
            if (at >= text.length()) throw bad("string not closed");
            char e = text.charAt(at++);
            switch (e) {
                case 'n': out.append('\n'); break;
                case 't': out.append('\t'); break;
                case 'r': out.append('\r'); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'u':
                    if (at + 4 > text.length()) throw bad("\\u escape");
                    out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                    at += 4;
                    break;
                default: out.append(e);
            }
        }
    }

    /** Writes a value built from Map, List, String, Number, Boolean and null, without spaces (as the reference does). */
    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) out.append(',');
                first = false;
                write(out, String.valueOf(e.getKey()));
                out.append(':');
                write(out, e.getValue());
            }
            out.append('}');
        } else if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) out.append(',');
                first = false;
                write(out, item);
            }
            out.append(']');
        } else if (value instanceof String) {
            out.append('"');
            for (char c : ((String) value).toCharArray()) {
                if (c == '"' || c == '\\') out.append('\\').append(c);
                else if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                else out.append(c);
            }
            out.append('"');
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) out.append((long) d);   // 16000, not 16000.0
            else out.append(d);
        } else {
            out.append(value);
        }
    }

    /** A number field as int, or {@code fallback} if it is absent or not a number. */
    public static int intOf(Map<String, Object> map, String key, int fallback) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    /** A string field, or {@code fallback} if it is absent or not a string. */
    public static String stringOf(Map<String, Object> map, String key, String fallback) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : fallback;
    }
}
