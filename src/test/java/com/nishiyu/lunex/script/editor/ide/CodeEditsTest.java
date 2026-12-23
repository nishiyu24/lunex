package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.editor.ide.CodeEdits.Edit;
import com.nishiyu.lunex.script.editor.ide.CodeEdits.Sel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ゲーム内 IDE の文字の操作（PI-1）。{@code |} がカーソル、範囲なら {@code <} が始点で {@code >} がカーソル（後ろ向きは {@code >}〜{@code <}）。
 */
class CodeEditsTest {

    private static String run(String marked, BiFunction<String, Sel, Edit> op) {
        int caret = marked.indexOf('|');
        Sel sel;
        String text;
        if (caret >= 0) {
            text = marked.replace("|", "");
            sel = Sel.at(caret);
        } else {
            int a = marked.indexOf('<');
            int f = marked.indexOf('>');
            text = marked.replace("<", "").replace(">", "");
            sel = new Sel(a < f ? a : a - 1, f < a ? f : f - 1);
        }
        Edit e = op.apply(text, sel);
        if (e == null) return null;
        String out = e.apply(text);
        Sel s = e.after();
        if (s.isEmpty()) return out.substring(0, s.focus()) + "|" + out.substring(s.focus());
        StringBuilder sb = new StringBuilder(out);
        boolean forward = s.anchor() < s.focus();
        sb.insert(s.end(), forward ? '>' : '<').insert(s.start(), forward ? '<' : '>');
        return sb.toString();
    }

    private static String type(String marked, String text) {
        return run(marked, (s, sel) -> CodeEdits.insert(s, sel, text));
    }

    @Test
    void typingReplacesTheSelection() {
        assertEquals("abX|c", type("ab|c", "X"));
        assertEquals("aX|", type("a<bc>", "X"));
        assertEquals("aX|", type("a>bc<", "X"));
        assertEquals("a1\n2|b", type("a|b", "1\n2"));
    }

    @Test
    void aClosingBraceOnABlankLineMovesBackOneLevel() {
        assertEquals("{\n    if {\n    }|", type("{\n    if {\n        |", "}"));
        assertEquals("    x }|", type("    x |", "}"), "行に文字があれば動かさない");
        assertEquals("  }|", type("  |", "}"), "1 段に足りない字下げはそのまま");
    }

    @Test
    void enterKeepsTheIndentAndOpensBlocks() {
        assertEquals("    a\n    |", run("    a|", CodeEdits::newline));
        assertEquals("    a\n    |b", run("    a|b", CodeEdits::newline));
        assertEquals("if {\n    |", run("if {|", CodeEdits::newline));
        assertEquals("  {\n      |\n  }", run("  {|}", CodeEdits::newline));
        assertEquals("  { \n      |\n  }", run("  { | }", CodeEdits::newline));
        assertEquals("a\n|", run("a<bc\nd>", CodeEdits::newline));
        assertEquals("\n|    a", run("|    a", CodeEdits::newline), "行の先頭では、字下げを足さない");
    }

    @Test
    void backspaceRemovesOneIndentOrOneCharacter() {
        assertEquals("    |a", run("        |a", CodeEdits::backspace));
        assertEquals("    |a", run("      |a", CodeEdits::backspace), "半端な字下げは前の位置まで");
        assertEquals("a|", run("ab|", CodeEdits::backspace));
        assertEquals("a|b", run("a\n|b", CodeEdits::backspace));
        assertEquals("a|", run("a😀|", CodeEdits::backspace), "絵文字を半分にしない");
        assertEquals("|", run("か\u3099|", CodeEdits::backspace), "結合する濁点も一緒に消す");
        assertEquals("a|d", run("a<bc>d", CodeEdits::backspace));
        assertNull(run("|a", CodeEdits::backspace));
    }

    @Test
    void deleteAndWords() {
        assertEquals("a|c", run("a|bc", CodeEdits::delete));
        assertEquals("a|b", run("a|\nb", CodeEdits::delete));
        assertEquals("|", run("|👨‍👩‍👧", CodeEdits::delete));
        assertNull(run("a|", CodeEdits::delete));
        assertEquals("int |", run("int count|", CodeEdits::deleteWordBack));
        assertEquals("|", run("int  |", CodeEdits::deleteWordBack));
        assertEquals("a|", run("a.(|", CodeEdits::deleteWordBack));
        assertEquals("a|", run("a\n|", CodeEdits::deleteWordBack));
        assertEquals("|count", run("|int count", CodeEdits::deleteWordForward));
        assertEquals("a|b", run("a|\nb", CodeEdits::deleteWordForward));
        assertNull(run("a|", CodeEdits::deleteWordForward));
    }

    @Test
    void tabIndentsLinesAndShiftTabTakesItBack() {
        assertEquals("ab  |", run("ab|", CodeEdits::indent), "次の 4 の倍数まで");
        assertEquals("    a<b\n    c>d", run("a<b\nc>d", CodeEdits::indent));
        assertEquals("<    ab\n\n    c>\nd", run("<ab\n\nc>\nd", CodeEdits::indent), "空行には足さない");
        assertEquals("<    ab\n>cd", run("<ab\n>cd", CodeEdits::indent), "範囲が行の先頭で終わるなら、その行は含めない");
        assertEquals("    a>b\n    c<d", run("a>b\nc<d", CodeEdits::indent), "後ろ向きの選択");
        assertEquals("a<b\nc>d", run("    a<b\n  c>d", CodeEdits::outdent));
        assertEquals("|ab", run("  |  ab", CodeEdits::outdent));
        assertEquals("|ab", run("\t|ab", CodeEdits::outdent));
        assertNull(run("ab|", CodeEdits::outdent));
    }

    private static String move(String marked, String key, boolean word, boolean extend) {
        return run(marked, (s, sel) -> new Edit(0, 0, "", CodeEdits.move(s, sel, key, word, extend)));
    }

    @Test
    void movingGoesByCharactersWordsAndLines() {
        assertEquals("a\n|b", move("a|\nb", "ArrowRight", false, false), "次の行の先頭を飛ばさない");
        assertEquals("a|\nb", move("a\n|b", "ArrowLeft", false, false));
        assertEquals("😀|", move("|😀", "ArrowRight", false, false));
        assertEquals("a|", move("a|", "ArrowRight", false, false));
        assertEquals("|a", move("|a", "ArrowLeft", false, false));
        assertEquals("a|bc", move("a<bc>", "ArrowLeft", false, false), "選択があれば、その端へ");
        assertEquals("abc|", move("a>bc<", "ArrowRight", false, false));
        assertEquals("a<bc>", move("a<b>c", "ArrowRight", false, true));
        assertEquals("int |count", move("int count|", "ArrowLeft", true, false));
        assertEquals("a\n  b|\nc", move("a\n | b\nc", "End", false, false));
        assertEquals("a\n>  b<\nc", move("a\n  b|\nc", "Home", false, true));
        assertEquals("|a\nb", move("a\nb|", "Home", true, false));
        assertEquals("a\nb|", move("|a\nb", "End", true, false));
        assertNull(CodeEdits.move("a", Sel.at(0), "a", false, false));
    }

    // ==========================================
    // 色分け
    // ==========================================

    private static String paint(String text, Highlighter.Mark... marks) {
        return Highlighter.lines(text, true, List.of(marks)).stream().map(line -> line.stream()
                .map(r -> r.style().isEmpty() ? r.text() : "[" + r.style() + ":" + r.text() + "]").collect(Collectors.joining())).collect(Collectors.joining("\n"));
    }

    @Test
    void colorsComeFromTheRealLexer() {
        assertEquals("[k:var] x = [n:1]; [c:// メモ \"x\"]", paint("var x = 1; // メモ \"x\""));
        assertEquals("[t:Console].[f:WriteLine]([s:\"var\"]);", paint("Console.WriteLine(\"var\");"));
        assertEquals("[c:/* a]\n[c:var b */] c", paint("/* a\nvar b */ c"), "行をまたぐコメント");
        assertEquals("[s:$\"a{]x[s:}b\"]", paint("$\"a{x}b\""));
        assertEquals("[s:@\"a]\n[s:var\"]", paint("@\"a\nvar\""), "行をまたぐ文字列");
        assertEquals("", paint(""));
        assertEquals("a\n\n", paint("a\n\n"));
        paint("\"閉じていない $\" { } @ `"); // 途中の文字でも例外にしない
        assertEquals("var x", Highlighter.lines("var x", false, List.of()).get(0).get(0).text(), ".cs 以外は色を付けない");
    }

    @Test
    void marksAreDrawnOverTheColors() {
        assertEquals("[k:v][k err:ar][err: x]", paint("var x", new Highlighter.Mark(1, 5, true)));
        assertEquals("[warn:a][err:b]c", paint("abc", new Highlighter.Mark(0, 2, false), new Highlighter.Mark(1, 2, true)), "誤りが警告に勝つ");
        assertEquals("[err:a]\n[err:b]", paint("a\nb", new Highlighter.Mark(0, 3, true)));
        assertEquals("a", paint("a", new Highlighter.Mark(5, 9, true)), "範囲の外");
    }
}
