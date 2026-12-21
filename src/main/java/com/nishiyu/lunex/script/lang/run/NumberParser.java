package com.nishiyu.lunex.script.lang.run;

/**
 * 文字から数を読む（{@code int.Parse}・{@code double.Parse}・{@code TryParse}。PC-6f）。受ける形は .NET 10 の InvariantCulture と同じ:
 *
 * <ul>
 *   <li>int: 前後の空白・符号・0〜9。{@code 1,000}・{@code 5.0}・{@code 0x1F} は読めない</li>
 *   <li>double: さらに小数点・指数・整数の部分の {@code ,}（位置は問わない）と、{@code NaN}・{@code Infinity}・{@code -Infinity}（大文字小文字は
 *       問わない）。大きすぎる値は無限大になる（誤りではない）</li>
 *   <li>どちらも後ろに続く {@code \0} は読み飛ばす</li>
 * </ul>
 */
final class NumberParser {

    enum Status { OK, FORMAT, OVERFLOW }

    private NumberParser() {
    }

    /** 数として読む空白（.NET の数の読み取りは ASCII の空白だけ）。 */
    private static boolean isWhite(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int skipWhite(String s, int i) {
        while (i < s.length() && isWhite(s.charAt(i))) i++;
        return i;
    }

    /** 数の後ろ: 空白、続いて {@code \0} だけが残っているか。 */
    private static boolean endsAt(String s, int i) {
        i = skipWhite(s, i);
        while (i < s.length() && s.charAt(i) == '\0') i++;
        return i == s.length();
    }

    /** int を読む。{@code out[0]} に値（読めなければ 0）。 */
    static Status parseInt(String s, int[] out) {
        out[0] = 0;
        int i = skipWhite(s, 0);
        boolean negative = false;
        if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) negative = s.charAt(i++) == '-';
        int start = i;
        long v = 0;
        boolean overflow = false;
        for (; i < s.length() && isDigit(s.charAt(i)); i++) {
            if (overflow) continue;
            v = v * 10 + (s.charAt(i) - '0');
            overflow = v > (negative ? 2147483648L : 2147483647L);
        }
        // 桁が多すぎても、後ろに余計な文字があれば書式の誤り（.NET と同じ）
        if (i == start || !endsAt(s, i)) return Status.FORMAT;
        if (overflow) return Status.OVERFLOW;
        out[0] = (int) (negative ? -v : v);
        return Status.OK;
    }

    /** double を読む。{@code out[0]} に値（読めなければ 0）。 */
    static Status parseDouble(String s, double[] out) {
        out[0] = 0;
        int i = skipWhite(s, 0);
        StringBuilder number = new StringBuilder();
        if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) number.append(s.charAt(i++));
        boolean digits = false;
        for (; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isDigit(c)) {
                digits = true;
                number.append(c);
            } else if (c != ',' || !digits) {
                break;
            }
        }
        if (i < s.length() && s.charAt(i) == '.') {
            number.append('.');
            for (i++; i < s.length() && isDigit(s.charAt(i)); i++) {
                digits = true;
                number.append(s.charAt(i));
            }
        }
        if (!digits) return symbol(s, out);
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int e = i + 1;
            if (e < s.length() && (s.charAt(e) == '-' || s.charAt(e) == '+')) e++;
            if (e < s.length() && isDigit(s.charAt(e))) {
                while (e < s.length() && isDigit(s.charAt(e))) e++;
                number.append(s, i, e);
                i = e;
            }
        }
        if (!endsAt(s, i)) return Status.FORMAT;
        out[0] = Double.parseDouble(number.toString());
        return Status.OK;
    }

    /** {@code NaN}・{@code Infinity}（前後の空白は C# の Trim と同じ文字を除く）。 */
    private static Status symbol(String s, double[] out) {
        String t = Interpreter.trim(s);
        String body = t.startsWith("-") || t.startsWith("+") ? t.substring(1) : t;
        if (sameIgnoringAsciiCase(body, "nan")) {
            out[0] = Double.NaN;
            return Status.OK;
        }
        if (sameIgnoringAsciiCase(body, "infinity")) {
            out[0] = t.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            return Status.OK;
        }
        return Status.FORMAT;
    }

    private static boolean sameIgnoringAsciiCase(String s, String lower) {
        if (s.length() != lower.length()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
            if (c != lower.charAt(i)) return false;
        }
        return true;
    }
}
