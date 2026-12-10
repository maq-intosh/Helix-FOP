package helix;

import java.util.Arrays;

/**
 * Minimal JSON reader for provider replies. Standard library only, and it stores
 * object fields and array items in plain arrays with counters.
 */
final class ProviderJson {
    private static final int MAX_DEPTH = 64;
    private final String text;
    private int pos;

    static final class Value {
        final char kind; // o = object, a = array, s = string, n = number, b = boolean, z = null
        final String scalar;
        private String[] names = new String[4];
        private Value[] items = new Value[4];
        private int size;

        private Value(char kind, String scalar) {
            this.kind = kind;
            this.scalar = scalar;
        }

        private void add(String name, Value value) {
            if (size == items.length) {
                items = Arrays.copyOf(items, size * 2);
                names = Arrays.copyOf(names, size * 2);
            }
            names[size] = name;
            items[size++] = value;
        }

        int size() { return size; }

        Value at(int index) {
            return kind == 'a' && index >= 0 && index < size ? items[index] : null;
        }

        Value field(String name) {
            if (kind != 'o') return null;
            for (int i = 0; i < size; i++) {
                if (names[i].equals(name)) return items[i];
            }
            return null;
        }

        String string(String name) {
            Value value = field(name);
            return value != null && value.kind == 's' ? value.scalar : null;
        }
    }

    private ProviderJson(String text) { this.text = text; }

    static Value parse(String text) {
        ProviderJson parser = new ProviderJson(text);
        parser.skipSpace();
        Value value = parser.value(0);
        parser.skipSpace();
        if (parser.pos != text.length()) throw parser.error();
        return value;
    }

    private Value value(int depth) {
        if (depth > MAX_DEPTH) throw error();
        if (pos >= text.length()) throw error();
        char ch = text.charAt(pos);
        switch (ch) {
            case '{': return object(depth);
            case '[': return array(depth);
            case '"': return new Value('s', string());
            case 't': return literal("true", 'b');
            case 'f': return literal("false", 'b');
            case 'n': return literal("null", 'z');
            default: return number();
        }
    }

    private Value object(int depth) {
        Value object = new Value('o', null);
        pos++;
        skipSpace();
        if (peek('}')) { pos++; return object; }
        while (true) {
            skipSpace();
            if (!peek('"')) throw error();
            String name = string();
            skipSpace();
            expect(':');
            skipSpace();
            object.add(name, value(depth + 1));
            skipSpace();
            if (peek(',')) { pos++; continue; }
            expect('}');
            return object;
        }
    }

    private Value array(int depth) {
        Value array = new Value('a', null);
        pos++;
        skipSpace();
        if (peek(']')) { pos++; return array; }
        while (true) {
            skipSpace();
            array.add(null, value(depth + 1));
            skipSpace();
            if (peek(',')) { pos++; continue; }
            expect(']');
            return array;
        }
    }

    private String string() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (pos < text.length()) {
            char ch = text.charAt(pos++);
            if (ch == '"') return out.toString();
            if (ch < 0x20) throw error();
            if (ch != '\\') { out.append(ch); continue; }
            if (pos >= text.length()) throw error();
            char esc = text.charAt(pos++);
            switch (esc) {
                case '"' -> out.append('"');
                case '\\' -> out.append('\\');
                case '/' -> out.append('/');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (pos + 4 > text.length()) throw error();
                    try {
                        out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                    } catch (NumberFormatException bad) {
                        throw error();
                    }
                    pos += 4;
                }
                default -> throw error();
            }
        }
        throw error();
    }

    private Value number() {
        int start = pos;
        while (pos < text.length() && "+-0123456789.eE".indexOf(text.charAt(pos)) >= 0) pos++;
        if (start == pos) throw error();
        return new Value('n', text.substring(start, pos));
    }

    private Value literal(String word, char kind) {
        if (!text.startsWith(word, pos)) throw error();
        pos += word.length();
        return new Value(kind, word);
    }

    private boolean peek(char ch) { return pos < text.length() && text.charAt(pos) == ch; }

    private void expect(char ch) {
        if (!peek(ch)) throw error();
        pos++;
    }

    private void skipSpace() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }

    private IllegalArgumentException error() {
        return new IllegalArgumentException("Malformed JSON");
    }
}
