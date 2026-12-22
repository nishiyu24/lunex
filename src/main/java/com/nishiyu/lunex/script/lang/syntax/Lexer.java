package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.DiagCode;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * 字句解析。ソース全体を先に字句の列にする。補間文字列 {@code $"…{x}…"} の {@code {…}} は波括弧の深さを積んで追う。
 * コメントは字句とは別の列に集める。
 *
 * <p>数値は C# と同じく、小数点・指数・末尾の {@code d} があれば double、なければ int（値は {@link Long} で持ち、範囲は検査器が確かめる）。
 * 文字列は {@code "…"}・逐語的 {@code @"…"}・生文字列 {@code """…"""}（PC-6h。中の改行は、ソースの改行の形によらず {@code \n}）、文字は {@code 'a'}。
 */
public final class Lexer {

    /** 文法で使う語。 */
    public static final Set<String> GRAMMAR_KEYWORDS = Set.of(
            "var", "const", "if", "else", "for", "foreach", "in", "while", "do", "switch", "case", "default",
            "break", "continue", "return", "true", "false", "null", "new", "async", "await",
            "void", "int", "double", "bool", "char", "string", "dynamic",
            // PC-1: プログラムの外枠とメンバーの修飾子
            "using", "class", "public", "private", "protected", "internal", "static", "readonly", "override");

    /** 名前に使えない語。C# の予約語（使わない語も含む。C# で名前にできない語は Lunex でも名前にできない）と、Lunex が文脈によらず予約する語。 */
    public static final Set<String> KEYWORDS;

    static {
        Set<String> all = new java.util.HashSet<>(GRAMMAR_KEYWORDS);
        all.addAll(Set.of(
                "struct", "interface", "enum", "record", "this", "base", "try", "catch", "finally", "throw",
                "namespace", "goto", "yield", "typeof", "is", "as",
                "abstract", "virtual", "sealed", "partial", "delegate",
                "float", "long", "byte", "short", "decimal", "uint", "ulong", "object",
                // そのほかの C# の予約語（PC-3。C# で名前にできないので、Lunex でも名前にしない）
                "checked", "unchecked", "event", "explicit", "implicit", "extern", "fixed", "lock", "operator",
                "out", "ref", "params", "sbyte", "ushort", "sizeof", "stackalloc", "unsafe", "volatile"));
        KEYWORDS = Set.copyOf(all);
    }

    /** 長いものから順に照合する記号（C# の記号だけ。{@code >>>}・{@code >>>=} は C# 11 の記号で、使えない演算子として読む）。 */
    private static final String[] PUNCTUATORS = {
            ">>>=", "<<=", ">>=", ">>>", "??=",
            "=>", "..", "==", "!=", "<=", ">=", "&&", "||", "??", "?.", "++", "--", "+=", "-=", "*=", "/=", "%=",
            "&=", "|=", "^=", "<<", ">>",
            "{", "}", "(", ")", "[", "]", ";", ",", "<", ">", "+", "-", "*", "/", "%", "&", "|", "^",
            "!", "~", "?", ":", "=", "."};

    private final String s;
    private final List<Diagnostic> diagnostics;
    private final List<Token> tokens = new ArrayList<>();
    private final List<Comment> comments = new ArrayList<>();
    /** 補間文字列の {…} の中にいる間、置換ごとの {波括弧の深さ, 丸括弧・角括弧の深さ}。 */
    private final Deque<int[]> interpDepth = new ArrayDeque<>();
    private int pos;
    private boolean newlineBefore;

    private Lexer(Source source, int start, List<Diagnostic> diagnostics) {
        this.s = source.text();
        this.pos = start;
        this.diagnostics = diagnostics;
    }

    public record Result(List<Token> tokens, List<Comment> comments) {
    }

    public static Result lex(Source source, List<Diagnostic> diagnostics) {
        return lex(source, 0, diagnostics);
    }

    /** {@code start} から最後まで。 */
    static Result lex(Source source, int start, List<Diagnostic> diagnostics) {
        Lexer lx = new Lexer(source, start, diagnostics);
        lx.run();
        return new Result(lx.tokens, lx.comments);
    }

    private void run() {
        while (true) {
            skipTrivia();
            if (pos >= s.length()) {
                add(Token.Kind.EOF, pos, pos, null);
                return;
            }
            int start = pos;
            char c = s.charAt(pos);
            if ((c == '$' || c == '@') && unsupportedString()) {
                continue;
            } else if (c == '@' && at(pos + 1, '"')) {
                pos++;
                lexVerbatim(start);
            } else if (c == '"' && quotes(pos) >= 3) {
                lexRaw(start);
            } else if (c == '$' && at(pos + 1, '"')) {
                pos += 2;
                lexInterpolated(start, true);
            } else if (c == '}' && !interpDepth.isEmpty() && interpDepth.peek()[0] == 0) {
                interpDepth.pop();
                pos++;
                lexInterpolated(start, false);
            } else if (c == ':' && !interpDepth.isEmpty() && interpDepth.peek()[0] == 0 && interpDepth.peek()[1] == 0) {
                // 括弧の外の : は書式の始まり（C# と同じ。?: は括弧で囲む）。書式は } までの文字そのもの
                pos++;
                while (pos < s.length() && s.charAt(pos) != '}' && s.charAt(pos) != '"' && !isLineTerminator(s.charAt(pos))) pos++;
                add(Token.Kind.INTERP_FORMAT, start, pos, s.substring(start + 1, pos));
            } else if (c == '"') {
                String value = readQuoted('"');
                add(Token.Kind.STRING, start, pos, value);
            } else if (c == '\'') {
                String value = readQuoted('\'');
                if (value.length() == 1) {
                    add(Token.Kind.CHAR, start, pos, value.charAt(0));
                } else {
                    // 1 文字でない（'…' で文字列を書いたときも）。値のない字句にして、続きの型の誤りを出さない
                    error(DiagCode.CHAR_LITERAL, start, pos);
                    add(Token.Kind.CHAR, start, pos, null);
                }
            } else if (isDigit(c) || (c == '.' && pos + 1 < s.length() && isDigit(s.charAt(pos + 1)))) {
                lexNumber();
            } else if (isIdentStart(s.codePointAt(pos)) || c == '\\') {
                lexIdentifier();
            } else {
                lexPunct();
            }
        }
    }

    private void add(Token.Kind kind, int start, int end, Object value) {
        tokens.add(new Token(kind, s.substring(start, end), value, new Span(start, end), newlineBefore));
        newlineBefore = false;
    }

    private void error(DiagCode code, int start, int end, Object... args) {
        diagnostics.add(Diagnostic.of(code, new Span(start, Math.max(start, end)), args));
    }

    // ------------------------------------------------------------------
    // 空白とコメント
    // ------------------------------------------------------------------

    private void skipTrivia() {
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029') {
                newlineBefore = true;
                pos++;
            } else if (c == ' ' || c == '\t' || c == '\u000B' || c == '\f' || c == '\u00A0' || c == '\uFEFF'
                    || Character.getType(c) == Character.SPACE_SEPARATOR) {
                pos++;
            } else if (c == '/' && pos + 1 < s.length() && s.charAt(pos + 1) == '/') {
                int start = pos;
                while (pos < s.length() && !isLineTerminator(s.charAt(pos))) pos++;
                comments.add(new Comment(Comment.Kind.LINE, s.substring(start, pos), new Span(start, pos)));
            } else if (c == '/' && pos + 1 < s.length() && s.charAt(pos + 1) == '*') {
                int start = pos;
                int close = s.indexOf("*/", pos + 2);
                if (close < 0) {
                    error(DiagCode.UNTERMINATED_COMMENT, start, s.length());
                    pos = s.length();
                    return;
                }
                pos = close + 2;
                String text = s.substring(start, pos);
                if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) newlineBefore = true;
                comments.add(new Comment(Comment.Kind.BLOCK, text, new Span(start, pos)));
            } else {
                return;
            }
        }
    }

    static boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean isIdentStart(int cp) {
        return cp == '_' || Character.isUnicodeIdentifierStart(cp);
    }

    static boolean isIdentPart(int cp) {
        return cp == '_' || (Character.isUnicodeIdentifierPart(cp) && !Character.isIdentifierIgnorable(cp));
    }

    /** 文字の全体が名前 1 つの形か（予約語かどうかは調べない）。 */
    public static boolean isIdentifier(String text) {
        if (text.isEmpty() || !isIdentStart(text.codePointAt(0))) return false;
        return text.codePoints().skip(1).allMatch(Lexer::isIdentPart);
    }

    // ------------------------------------------------------------------
    // 名前と予約語
    // ------------------------------------------------------------------

    private void lexIdentifier() {
        int start = pos;
        boolean escaped = false;
        while (pos < s.length()) {
            int cp = s.codePointAt(pos);
            if (cp == '\\') {
                escaped = true;
                pos++;
                continue;
            }
            if (pos == start ? !isIdentStart(cp) : !isIdentPart(cp)) break;
            pos += Character.charCount(cp);
        }
        if (escaped) error(DiagCode.UNSUPPORTED_IDENTIFIER_ESCAPE, start, pos);
        if (pos == start) { // '\' だけ
            pos++;
            error(DiagCode.UNEXPECTED_CHAR, start, pos, "'\\'");
            return;
        }
        String word = s.substring(start, pos);
        add(KEYWORDS.contains(word) ? Token.Kind.KEYWORD : Token.Kind.IDENT, start, pos, null);
    }

    // ------------------------------------------------------------------
    // 記号
    // ------------------------------------------------------------------

    private void lexPunct() {
        int start = pos;
        for (String p : PUNCTUATORS) {
            if (s.startsWith(p, pos)) {
                // ?. の後ろが数字なら三項演算子（a?.5:b）
                if (p.equals("?.") && pos + 2 < s.length() && isDigit(s.charAt(pos + 2))) continue;
                pos += p.length();
                if (!interpDepth.isEmpty()) {
                    if (p.equals("{")) interpDepth.peek()[0]++;
                    else if (p.equals("}")) interpDepth.peek()[0]--;
                    else if (p.equals("(") || p.equals("[")) interpDepth.peek()[1]++;
                    else if (p.equals(")") || p.equals("]")) interpDepth.peek()[1]--;
                }
                add(Token.Kind.PUNCT, start, pos, null);
                return;
            }
        }
        int cp = s.codePointAt(pos);
        pos += Character.charCount(cp);
        error(DiagCode.UNEXPECTED_CHAR, start, pos, "'" + new String(Character.toChars(cp)) + "'");
    }

    // ------------------------------------------------------------------
    // 数値
    // ------------------------------------------------------------------

    private void lexNumber() {
        int start = pos;
        Object value = null;
        boolean bad = false;
        char c = s.charAt(pos);
        if (c == '0' && pos + 1 < s.length() && "xXbB".indexOf(s.charAt(pos + 1)) >= 0) {
            int radix = Character.toLowerCase(s.charAt(pos + 1)) == 'x' ? 16 : 2;
            pos += 2;
            int digitsStart = pos;
            while (pos < s.length() && (Character.digit(s.charAt(pos), 16) >= 0 || s.charAt(pos) == '_')) pos++;
            String digits = s.substring(digitsStart, pos);
            if (digits.isEmpty() || digits.startsWith("_") || digits.endsWith("_")) bad = true;
            long v = 0;
            for (int i = 0; i < digits.length() && !bad; i++) {
                if (digits.charAt(i) == '_') continue;
                int d = Character.digit(digits.charAt(i), radix);
                if (d < 0 || v > (Long.MAX_VALUE - d) / radix) bad = true;
                else v = v * radix + d;
            }
            value = v;
        } else {
            boolean fraction = false;
            while (pos < s.length() && (isDigit(s.charAt(pos)) || s.charAt(pos) == '_')) pos++;
            if (pos + 1 < s.length() && s.charAt(pos) == '.' && isDigit(s.charAt(pos + 1))) {
                fraction = true;
                pos++;
                while (pos < s.length() && (isDigit(s.charAt(pos)) || s.charAt(pos) == '_')) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                int save = pos;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                if (pos < s.length() && isDigit(s.charAt(pos))) {
                    fraction = true;
                    while (pos < s.length() && (isDigit(s.charAt(pos)) || s.charAt(pos) == '_')) pos++;
                } else {
                    pos = save + 1;
                    bad = true;
                }
            }
            String raw = s.substring(start, pos);
            if (pos < s.length() && (s.charAt(pos) == 'd' || s.charAt(pos) == 'D')) {
                fraction = true;
                pos++;
            }
            if (raw.contains("__") || raw.endsWith("_") || raw.contains("_.") || raw.contains("._")
                    || raw.contains("_e") || raw.contains("_E")) bad = true;
            String digits = raw.replace("_", "");
            try {
                if (fraction) value = Double.parseDouble(digits);
                else value = Long.parseLong(digits);
            } catch (NumberFormatException e) {
                bad = true;
            }
        }
        if (pos < s.length() && "fFmMlLuU".indexOf(s.charAt(pos)) >= 0) {
            char suffix = Character.toLowerCase(s.charAt(pos));
            pos++;
            String typeName = switch (suffix) {
                case 'f' -> "float";
                case 'm' -> "decimal";
                case 'l' -> "long";
                default -> "uint";
            };
            error(DiagCode.UNSUPPORTED_NUMERIC_TYPE, start, pos, typeName);
        } else if (pos < s.length() && isIdentStart(s.codePointAt(pos))) {
            // 3in などの続き
            while (pos < s.length() && isIdentPart(s.codePointAt(pos))) pos += Character.charCount(s.codePointAt(pos));
            bad = true;
        }
        if (bad) {
            error(DiagCode.INVALID_NUMBER, start, pos, s.substring(start, pos));
            if (value == null) value = 0L;
        }
        add(Token.Kind.NUMBER, start, pos, value);
    }

    // ------------------------------------------------------------------
    // 文字列と補間文字列
    // ------------------------------------------------------------------

    private boolean at(int i, char c) {
        return i < s.length() && s.charAt(i) == c;
    }

    /** {@code i} から続く {@code "} の数。 */
    private int quotes(int i) {
        int n = 0;
        while (at(i + n, '"')) n++;
        return n;
    }

    /** 逐語的・生文字列の補間（{@code $@"…"}・{@code @$"…"}・{@code $"""…"""}・{@code $$"""…"""}）は使えない。普通の文字列として読み飛ばす。 */
    private boolean unsupportedString() {
        int start = pos;
        int i = pos;
        boolean verbatim = false;
        int dollars = 0;
        while (at(i, '$') || at(i, '@')) {
            if (s.charAt(i++) == '@') verbatim = true;
            else dollars++;
        }
        int q = quotes(i);
        if (dollars == 0 || q == 0 || !(verbatim || q >= 3)) return false;
        String prefix = s.substring(start, i) + (verbatim ? "\"" : "\"\"\"");
        pos = i;
        int errors = diagnostics.size();
        if (verbatim) lexVerbatim(start);
        else lexRaw(start);
        while (diagnostics.size() > errors) diagnostics.remove(diagnostics.size() - 1);
        error(DiagCode.UNSUPPORTED_STRING, start, pos, prefix);
        return true;
    }

    /** {@code @"…"}（{@code pos} は {@code "}）。エスケープはなく、{@code ""} が {@code "} 1 つ。改行も書ける。 */
    private void lexVerbatim(int start) {
        pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= s.length()) {
                error(DiagCode.UNTERMINATED_STRING, start, pos);
                break;
            }
            char c = s.charAt(pos);
            if (c == '"') {
                pos++;
                if (!at(pos, '"')) break;
            }
            pos++;
            sb.append(c);
        }
        add(Token.Kind.STRING, start, pos, lf(sb.toString()));
    }

    /** 文字列の中の改行を {@code \n} にそろえる（書式化したソースの改行は LF なので、保存しても値が変わらない）。 */
    static String lf(String text) {
        return text.indexOf('\r') < 0 ? text : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * 生文字列 {@code """…"""}（{@code pos} は最初の {@code "}。C# 11）。{@code "} を 3 つ以上並べて始め、同じ数で終わる。中にエスケープはない。
     * 始まりの後で改行したら複数行の形で、終わりの行の字下げを各行から取り除く（最初と最後の改行は含まない）。
     */
    private void lexRaw(int start) {
        int n = quotes(pos);
        pos += n;
        int i = pos;
        while (i < s.length() && isBlank(s.charAt(i))) i++;
        String value = i < s.length() && isLineTerminator(s.charAt(i)) ? readRawLines(start, n, i) : readRawLine(start, n);
        add(Token.Kind.STRING, start, pos, value);
    }

    private static boolean isBlank(char c) {
        return !isLineTerminator(c) && (c == '\t' || c == '\u000B' || c == '\f' || Character.getType(c) == Character.SPACE_SEPARATOR);
    }

    private String readRawLine(int start, int n) {
        int from = pos;
        while (pos < s.length() && !isLineTerminator(s.charAt(pos))) {
            int q = quotes(pos);
            if (q >= n) {
                String value = s.substring(from, pos);
                pos += q;
                if (q > n) error(DiagCode.RAW_STRING_QUOTES, start, pos);
                return value;
            }
            pos += Math.max(q, 1);
        }
        error(DiagCode.UNTERMINATED_STRING, start, pos);
        return s.substring(from, pos);
    }

    /** 複数行の形。{@code lineEnd} は始まりの行の改行の位置。 */
    private String readRawLines(int start, int n, int lineEnd) {
        List<String> lines = new ArrayList<>();
        pos = lineEnd;
        while (true) {
            if (pos >= s.length()) {
                error(DiagCode.UNTERMINATED_STRING, start, pos);
                return String.join("\n", lines);
            }
            pos += s.startsWith("\r\n", pos) ? 2 : 1;
            int from = pos;
            while (pos < s.length() && isBlank(s.charAt(pos))) pos++;
            int q = quotes(pos);
            if (q >= n) {
                String indent = s.substring(from, pos);
                pos += q;
                if (q > n) error(DiagCode.RAW_STRING_QUOTES, start, pos);
                if (lines.isEmpty()) error(DiagCode.RAW_STRING_EMPTY, start, pos);
                return dedent(lines, indent, start);
            }
            boolean quoted = false;
            while (pos < s.length() && !isLineTerminator(s.charAt(pos))) {
                int k = quotes(pos);
                if (k >= n && !quoted) {
                    error(DiagCode.RAW_STRING_QUOTES, pos, pos + k);
                    quoted = true;
                }
                pos += Math.max(k, 1);
            }
            lines.add(s.substring(from, pos));
        }
    }

    private String dedent(List<String> lines, String indent, int start) {
        boolean reported = false;
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line.startsWith(indent)) {
                out.add(line.substring(indent.length()));
            } else if (indent.startsWith(line)) {
                out.add(""); // 字下げより短い空白だけの行
            } else {
                if (!reported) error(DiagCode.RAW_STRING_INDENT, start, pos);
                reported = true;
                out.add(line);
            }
        }
        return String.join("\n", out);
    }

    private String readQuoted(char quote) {
        int start = pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= s.length() || isLineTerminator(s.charAt(pos))) {
                error(DiagCode.UNTERMINATED_STRING, start, pos);
                break;
            }
            char c = s.charAt(pos);
            if (c == quote) {
                pos++;
                break;
            }
            if (c == '\\') {
                readEscape(sb);
            } else {
                sb.append(c);
                pos++;
            }
        }
        return sb.toString();
    }

    /** {@code $"} または {@code }} の直後から、次の {@code {} か閉じの {@code "} まで。 */
    private void lexInterpolated(int start, boolean head) {
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= s.length() || isLineTerminator(s.charAt(pos))) {
                error(DiagCode.UNTERMINATED_STRING, start, pos);
                add(head ? Token.Kind.INTERP_FULL : Token.Kind.INTERP_TAIL, start, pos, sb.toString());
                return;
            }
            char c = s.charAt(pos);
            if (c == '"') {
                pos++;
                add(head ? Token.Kind.INTERP_FULL : Token.Kind.INTERP_TAIL, start, pos, sb.toString());
                return;
            }
            if (c == '{' && pos + 1 < s.length() && s.charAt(pos + 1) == '{') {
                sb.append('{');
                pos += 2;
            } else if (c == '}' && pos + 1 < s.length() && s.charAt(pos + 1) == '}') {
                sb.append('}');
                pos += 2;
            } else if (c == '{') {
                pos++;
                add(head ? Token.Kind.INTERP_HEAD : Token.Kind.INTERP_MIDDLE, start, pos, sb.toString());
                interpDepth.push(new int[]{0, 0});
                return;
            } else if (c == '}') {
                pos++;
                error(DiagCode.INTERPOLATION_BRACE, pos - 1, pos);
                sb.append('}');
            } else if (c == '\\') {
                readEscape(sb);
            } else {
                sb.append(c);
                pos++;
            }
        }
    }

    /** C# のエスケープ（{@code \" \' \\ \0 \a \b \f \n \r \t \v \}uXXXX {@code \}UXXXXXXXX）。 */
    private void readEscape(StringBuilder sb) {
        int start = pos;
        pos++; // '\'
        if (pos >= s.length() || isLineTerminator(s.charAt(pos))) {
            error(DiagCode.INVALID_ESCAPE, start, pos, "\\");
            return;
        }
        char c = s.charAt(pos++);
        switch (c) {
            case 'n' -> sb.append('\n');
            case 't' -> sb.append('\t');
            case 'r' -> sb.append('\r');
            case 'b' -> sb.append('\b');
            case 'f' -> sb.append('\f');
            case 'v' -> sb.append('\u000B');
            case 'a' -> sb.append('\u0007');
            case '0' -> sb.append('\0');
            case '"', '\'', '\\' -> sb.append(c);
            case 'u', 'U' -> {
                int count = c == 'u' ? 4 : 8;
                int v = hex(pos, count);
                if (v < 0 || v > 0x10FFFF) {
                    int end = Math.min(s.length(), pos + count);
                    error(DiagCode.INVALID_ESCAPE, start, end, s.substring(start, end));
                } else {
                    sb.appendCodePoint(v);
                    pos += count;
                }
            }
            default -> error(DiagCode.INVALID_ESCAPE, start, pos, s.substring(start, pos));
        }
    }

    private int hex(int at, int count) {
        if (at + count > s.length()) return -1;
        long v = 0;
        for (int i = at; i < at + count; i++) {
            int d = Character.digit(s.charAt(i), 16);
            if (d < 0) return -1;
            v = v * 16 + d;
        }
        return v > Integer.MAX_VALUE ? -1 : (int) v;
    }
}
