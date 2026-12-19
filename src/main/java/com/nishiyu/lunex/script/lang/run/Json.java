package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code Json.Parse}。オブジェクトは {@link ScriptMap}、配列は {@link ScriptArray}。
 * 数は小数点・指数がなく int の範囲なら int、それ以外は double。入れ子は 128 段まで。
 */
final class Json {

    private static final int MAX_DEPTH = 128;

    private final String s;
    private final Limits limits;
    private int i;

    private Json(String s, Limits limits) {
        this.s = s;
        this.limits = limits;
    }

    static Object parse(String text, Limits limits) {
        Json p = new Json(text, limits);
        p.ws();
        Object v = p.value(0);
        p.ws();
        if (p.i < text.length()) throw p.error("unexpected " + p.peekText());
        return v;
    }

    private ScriptError error(String what) {
        return new ScriptError(RuntimeCode.JSON_SYNTAX, i + 1, what);
    }

    private String peekText() {
        return i < s.length() ? "'" + s.charAt(i) + "'" : "end of input";
    }

    private void ws() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) throw error("nesting deeper than " + MAX_DEPTH);
        if (i >= s.length()) throw error("unexpected end of input");
        char c = s.charAt(i);
        switch (c) {
            case '{' -> {
                i++;
                ScriptMap m = new ScriptMap();
                ws();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return m;
                }
                while (true) {
                    ws();
                    if (i >= s.length() || s.charAt(i) != '"') throw error("expected a key but found " + peekText());
                    String key = string();
                    ws();
                    expect(':');
                    ws();
                    m.entries.put(key, value(depth + 1));
                    if (m.entries.size() > limits.maxCollectionSize()) {
                        throw new ScriptError(RuntimeCode.COLLECTION_TOO_LARGE, limits.maxCollectionSize());
                    }
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    expect('}');
                    return m;
                }
            }
            case '[' -> {
                i++;
                List<Object> items = new ArrayList<>();
                ws();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return new ScriptArray(items);
                }
                while (true) {
                    ws();
                    items.add(value(depth + 1));
                    if (items.size() > limits.maxCollectionSize()) {
                        throw new ScriptError(RuntimeCode.COLLECTION_TOO_LARGE, limits.maxCollectionSize());
                    }
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    expect(']');
                    return new ScriptArray(items);
                }
            }
            case '"' -> {
                return string();
            }
            case 't' -> {
                word("true");
                return Boolean.TRUE;
            }
            case 'f' -> {
                word("false");
                return Boolean.FALSE;
            }
            case 'n' -> {
                word("null");
                return null;
            }
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) return number();
                throw error("unexpected " + peekText());
            }
        }
    }

    private void expect(char c) {
        if (i >= s.length() || s.charAt(i) != c) throw error("expected '" + c + "' but found " + peekText());
        i++;
    }

    private void word(String w) {
        if (!s.startsWith(w, i)) throw error("unexpected " + peekText());
        i += w.length();
    }

    private String string() {
        i++; // "
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (i >= s.length()) throw error("unterminated string");
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c < 0x20) throw error("control character in string");
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (i >= s.length()) throw error("unterminated string");
            char e = s.charAt(i++);
            switch (e) {
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    if (i + 4 > s.length()) throw error("bad unicode escape");
                    try {
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                    } catch (NumberFormatException ex) {
                        throw error("bad unicode escape");
                    }
                    i += 4;
                }
                default -> throw error("bad escape \\" + e);
            }
        }
    }

    private Object number() {
        int start = i;
        if (s.charAt(i) == '-') i++;
        if (i >= s.length()) throw error("bad number");
        if (s.charAt(i) == '0') {
            i++;
        } else if (s.charAt(i) >= '1' && s.charAt(i) <= '9') {
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        } else {
            throw error("bad number");
        }
        boolean integral = true;
        if (i < s.length() && s.charAt(i) == '.') {
            integral = false;
            i++;
            int d = i;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (d == i) throw error("bad number");
        }
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            integral = false;
            i++;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            int d = i;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (d == i) throw error("bad number");
        }
        String text = s.substring(start, i);
        if (integral) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
                // int の範囲外は double
            }
        }
        return Double.parseDouble(text);
    }
}
