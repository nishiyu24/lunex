package com.nishiyu.lunex.script.lang.run;

/**
 * {@code ToUpper}・{@code ToLower}（PC-3。.NET の InvariantGlobalization での大文字・小文字と同じ）。1 文字ずつの単純な対応で、
 * 文字数は変わらない（Java の {@code toUpperCase} は {@code ß} を {@code SS} にするが、.NET は {@code ß} のまま）。
 * 文化に依らない（トルコ語の i などの特別な規則はなく、.NET と同じく İ・ı・ſ は変えない）。Java の文字の表が古い分は表で足す。
 */
public final class Casing {

    private Casing() {
    }

    public static String upper(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int mapped = upper(cp);
            if (mapped != cp && sb == null) sb = new StringBuilder(s.length()).append(s, 0, i);
            if (sb != null) sb.appendCodePoint(mapped);
            i += Character.charCount(cp);
        }
        return sb == null ? s : sb.toString();
    }

    public static String lower(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int mapped = lower(cp);
            if (mapped != cp && sb == null) sb = new StringBuilder(s.length()).append(s, 0, i);
            if (sb != null) sb.appendCodePoint(mapped);
            i += Character.charCount(cp);
        }
        return sb == null ? s : sb.toString();
    }

    /** {@code char.ToUpper}（サロゲートの片方だけなら変えない。PC-6h）。 */
    public static char upper(char c) {
        return (char) upper((int) c);
    }

    /** {@code char.ToLower}。 */
    public static char lower(char c) {
        return (char) lower((int) c);
    }

    /**
     * Java の文字の表より新しい Unicode（16.0。.NET 10 が使う）で足された対応。試験（{@code CSharpRunTest}）が .NET と
     * すべての文字を比べて見つけたもの。
     */
    private static final java.util.Map<Integer, Integer> UPPER_EXTRA = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> LOWER_EXTRA = new java.util.HashMap<>();

    static {
        int[][] pairs = {{0x19B, 0xA7DC}, {0x264, 0xA7CB}, {0x1C8A, 0x1C89}, {0xA7CD, 0xA7CC}, {0xA7DB, 0xA7DA}};
        for (int[] p : pairs) {
            // {小文字, 大文字}
            UPPER_EXTRA.put(p[0], p[1]);
            LOWER_EXTRA.put(p[1], p[0]);
        }
        // ガライ文字（U+10D50〜U+10D65 が大文字、U+10D70〜U+10D85 が小文字）
        for (int i = 0; i <= 0x15; i++) {
            LOWER_EXTRA.put(0x10D50 + i, 0x10D70 + i);
            UPPER_EXTRA.put(0x10D70 + i, 0x10D50 + i);
        }
    }

    private static int upper(int cp) {
        Integer extra = UPPER_EXTRA.get(cp);
        if (extra != null) return extra;
        // .NET の文化に依らない対応は、トルコ語の ı（U+0131）と長い s（U+017F）を大文字にしない
        if (cp == 0x131 || cp == 0x17F) return cp;
        int m = Character.toUpperCase(cp);
        // 対応先が別の面になるものは変えない（.NET は UTF-16 の長さを変えない）
        return Character.charCount(m) == Character.charCount(cp) ? m : cp;
    }

    private static int lower(int cp) {
        Integer extra = LOWER_EXTRA.get(cp);
        if (extra != null) return extra;
        // .NET の文化に依らない対応は、トルコ語の İ（U+0130）を小文字にしない
        if (cp == 0x130) return cp;
        int m = Character.toLowerCase(cp);
        return Character.charCount(m) == Character.charCount(cp) ? m : cp;
    }
}
