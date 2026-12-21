package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.NumberFormat;

/** 値を書式と幅で文字にする（{@code ToString("F1")}・{@code $"{x,5:F1}"}・{@code string.Format}。PC-6f）。 */
final class Formats {

    /** {@code string.Format} の番号と幅の上限（.NET と同じ）。 */
    private static final int LIMIT = 1_000_000;

    private Formats() {
    }

    static String number(Number n, String format) {
        boolean integer = n instanceof Integer;
        // NaN・無限大には、C# でも誤りになる書式を付けても文字がそのまま出る（.NET と同じ）
        boolean finite = integer || Double.isFinite(n.doubleValue());
        switch (finite ? NumberFormat.validity(format, integer) : NumberFormat.Validity.OK) {
            case INVALID -> throw new ScriptError(RuntimeCode.INVALID_FORMAT, format, integer ? "int" : "double");
            case UNSUPPORTED -> throw new ScriptError(RuntimeCode.FORMAT_NOT_SUPPORTED, format);
            default -> {
                return integer ? NumberFormat.format((int) n, format) : NumberFormat.format((double) n, format, Values.text(n));
            }
        }
    }

    /** 補間・{@code string.Format} の値 1 つ。書式を持たない値（文字列・bool・record など）の書式は、C# と同じく読み飛ばす。 */
    static String value(Object v, String format) {
        if (format == null || format.isEmpty()) return Values.text(v);
        if (v instanceof Number n) return number(n, format);
        if (v instanceof EnumValue && !format.equalsIgnoreCase("G")) throw new ScriptError(RuntimeCode.FORMAT_NOT_SUPPORTED, format);
        return Values.text(v);
    }

    /** {@code string.Format(format, args…)}。書き方の読み方は .NET 10 の CompositeFormat と同じ。 */
    static String composite(String f, Object[] args, int maxLength) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < f.length()) {
            char ch = f.charAt(i);
            if (ch != '{' && ch != '}') {
                sb.append(ch);
                i++;
                continue;
            }
            if (i + 1 < f.length() && f.charAt(i + 1) == ch) {
                sb.append(ch);
                i += 2;
                continue;
            }
            if (ch == '}') throw bad(i + 1);
            i++;
            // 番号
            int index = 0;
            int start = i;
            while (i < f.length() && isDigit(f.charAt(i)) && index < LIMIT) index = index * 10 + (f.charAt(i++) - '0');
            if (i == start) throw bad(i);
            i = skipSpaces(f, i);
            // 幅
            int width = 0;
            if (i < f.length() && f.charAt(i) == ',') {
                i = skipSpaces(f, i + 1);
                boolean left = i < f.length() && f.charAt(i) == '-';
                if (left) i++;
                start = i;
                while (i < f.length() && isDigit(f.charAt(i)) && width < LIMIT) width = width * 10 + (f.charAt(i++) - '0');
                if (i == start) throw bad(i);
                if (left) width = -width;
                i = skipSpaces(f, i);
            }
            // 書式
            String format = null;
            if (i < f.length() && f.charAt(i) == ':') {
                start = ++i;
                while (i < f.length() && f.charAt(i) != '}' && f.charAt(i) != '{') i++;
                format = f.substring(start, i);
            }
            if (i >= f.length() || f.charAt(i) != '}') throw bad(i);
            i++;
            if (index >= args.length) throw new ScriptError(RuntimeCode.FORMAT_INDEX, index, args.length);
            String text = value(args[index], format);
            if ((long) sb.length() + Math.max(Math.abs(width), text.length()) > maxLength) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, maxLength);
            sb.append(NumberFormat.align(text, width));
        }
        return sb.toString();
    }

    private static ScriptError bad(int at) {
        return new ScriptError(RuntimeCode.COMPOSITE_FORMAT, at);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int skipSpaces(String f, int i) {
        while (i < f.length() && f.charAt(i) == ' ') i++;
        return i;
    }
}
