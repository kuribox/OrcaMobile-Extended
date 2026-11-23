package ru.ytkab0bp.slicebeam.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON reader/writer.
 *
 * <p>Deliberately self-contained: {@link HttpApi} must compile and run on a plain JVM (that is how the
 * routes are tested without a phone, see {@code tools/engine-harness}), and {@code org.json} on the
 * desktop is a stub that throws.
 */
public final class Json {

    private Json() {}

    // ------------------------------------------------------------------ writing

    /** Escapes a string into a JSON string literal, quotes included. Null becomes {@code null}. */
    public static String str(String value) {
        if (value == null) return "null";
        StringBuilder sb = new StringBuilder(value.length() + 16);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static String num(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "0";
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return Long.toString((long) value);
        }
        return trimZeros(Double.toString(value));
    }

    private static String trimZeros(String text) {
        if (text.indexOf('.') < 0) return text;
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') end--;
        if (end > 0 && text.charAt(end - 1) == '.') end--;
        return text.substring(0, end);
    }

    public static String arr(double[] values) {
        if (values == null) return "null";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(num(values[i]));
        }
        return sb.append(']').toString();
    }

    public static String arr(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(str(values.get(i)));
        }
        return sb.append(']').toString();
    }

    // ------------------------------------------------------------------ reading

    public static Object parse(String text) throws JsonException {
        if (text == null) throw new JsonException("empty body");
        Parser parser = new Parser(text);
        Object value = parser.readValue();
        parser.skipWhitespace();
        if (!parser.atEnd()) throw new JsonException("trailing characters at " + parser.pos);
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) throws JsonException {
        Object value = parse(text);
        if (!(value instanceof Map)) throw new JsonException("expected an object");
        return (Map<String, Object>) value;
    }

    /** Reads a string field, or {@code fallback} when absent/blank. */
    public static String string(Map<String, Object> object, String key, String fallback) {
        Object value = object == null ? null : object.get(key);
        if (value == null) return fallback;
        String text = String.valueOf(value);
        return text.isEmpty() ? fallback : text;
    }

    public static double number(Map<String, Object> object, String key, double fallback) {
        Object value = object == null ? null : object.get(key);
        if (value instanceof Number) return ((Number) value).doubleValue();
        if (value instanceof String) {
            try {
                return Double.parseDouble((String) value);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    /** Reads {@code key} as a 3-element vector; returns null when it is absent or malformed. */
    public static double[] vector(Map<String, Object> object, String key) {
        Object value = object == null ? null : object.get(key);
        if (!(value instanceof List)) return null;
        List<?> list = (List<?>) value;
        if (list.size() != 3) return null;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            Object item = list.get(i);
            if (!(item instanceof Number)) return null;
            out[i] = ((Number) item).doubleValue();
        }
        return out;
    }

    /** Flattens a JSON object of scalars into string values, as config values are all strings. */
    public static Map<String, String> flatten(Map<String, Object> object) {
        Map<String, String> out = new LinkedHashMap<>();
        if (object == null) return out;
        for (Map.Entry<String, Object> entry : object.entrySet()) {
            Object value = entry.getValue();
            if (value == null) continue;
            if (value instanceof Number) {
                out.put(entry.getKey(), num(((Number) value).doubleValue()));
            } else if (value instanceof Boolean) {
                out.put(entry.getKey(), ((Boolean) value) ? "1" : "0");
            } else if (value instanceof String) {
                out.put(entry.getKey(), (String) value);
            } else if (value instanceof List) {
                StringBuilder sb = new StringBuilder();
                for (Object item : (List<?>) value) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append(item instanceof Number
                            ? num(((Number) item).doubleValue()) : String.valueOf(item));
                }
                out.put(entry.getKey(), sb.toString());
            }
        }
        return out;
    }

    public static class JsonException extends Exception {
        public JsonException(String message) {
            super(message);
        }
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        Object readValue() throws JsonException {
            skipWhitespace();
            if (atEnd()) throw new JsonException("unexpected end");
            char c = text.charAt(pos);
            switch (c) {
                case '{': return readObject();
                case '[': return readArray();
                case '"': return readString();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default: return readNumber();
            }
        }

        private void expect(String literal) throws JsonException {
            if (!text.startsWith(literal, pos)) throw new JsonException("bad literal at " + pos);
            pos += literal.length();
        }

        private Map<String, Object> readObject() throws JsonException {
            Map<String, Object> out = new LinkedHashMap<>();
            pos++; // {
            skipWhitespace();
            if (!atEnd() && text.charAt(pos) == '}') {
                pos++;
                return out;
            }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                if (atEnd() || text.charAt(pos) != ':') throw new JsonException("expected ':' at " + pos);
                pos++;
                out.put(key, readValue());
                skipWhitespace();
                if (atEnd()) throw new JsonException("unterminated object");
                char c = text.charAt(pos++);
                if (c == '}') return out;
                if (c != ',') throw new JsonException("expected ',' at " + (pos - 1));
            }
        }

        private List<Object> readArray() throws JsonException {
            List<Object> out = new ArrayList<>();
            pos++; // [
            skipWhitespace();
            if (!atEnd() && text.charAt(pos) == ']') {
                pos++;
                return out;
            }
            while (true) {
                out.add(readValue());
                skipWhitespace();
                if (atEnd()) throw new JsonException("unterminated array");
                char c = text.charAt(pos++);
                if (c == ']') return out;
                if (c != ',') throw new JsonException("expected ',' at " + (pos - 1));
            }
        }

        private String readString() throws JsonException {
            if (atEnd() || text.charAt(pos) != '"') throw new JsonException("expected string at " + pos);
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) throw new JsonException("unterminated string");
                char c = text.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (atEnd()) throw new JsonException("bad escape");
                char esc = text.charAt(pos++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > text.length()) throw new JsonException("bad \\u escape");
                        sb.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        pos += 4;
                        break;
                    default: throw new JsonException("bad escape \\" + esc);
                }
            }
        }

        private Object readNumber() throws JsonException {
            int start = pos;
            while (pos < text.length() && "+-0123456789.eE".indexOf(text.charAt(pos)) >= 0) pos++;
            if (start == pos) throw new JsonException("unexpected character at " + start);
            try {
                return Double.valueOf(text.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new JsonException("bad number at " + start);
            }
        }
    }
}
