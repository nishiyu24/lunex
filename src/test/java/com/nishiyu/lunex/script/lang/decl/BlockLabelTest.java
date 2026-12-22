package com.nishiyu.lunex.script.lang.decl;

import com.nishiyu.lunex.script.lang.decl.BlockForm.Arg;
import com.nishiyu.lunex.script.lang.decl.BlockForm.ArgKind;
import com.nishiyu.lunex.script.lang.decl.BlockForm.Shape;
import com.nishiyu.lunex.script.lang.decl.BlockLabel.Fault;
import com.nishiyu.lunex.script.lang.decl.BlockLabel.Problem;
import com.nishiyu.lunex.script.lang.decl.BlockLabel.Slot;
import com.nishiyu.lunex.script.lang.decl.BlockLabel.Words;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ブロックのラベルの書式と検査（PK-0。DESIGN_PLAN.md B §8.5）。台帳のラベルは {@code ScriptLedgerTest} が確かめる。
 */
class BlockLabelTest {

    // ==========================================
    // 書式
    // ==========================================

    @Test
    void labelsAreWordsAndSlots() {
        BlockLabel l = parsed("{target} を速さ {speed} で攻撃する");
        assertEquals(List.of(new Slot("target", 0, 8), new Words(" を速さ "), new Slot("speed", 13, 20), new Words(" で攻撃する")), l.parts());
        assertEquals("{speed}", l.text().substring(l.slots().get(1).start(), l.slots().get(1).end()), "位置は元の文字を指す");
        assertEquals(List.of(new Words("体力")), parsed("体力").parts());
        // 隣り合う差し込みと、日本語・全角の名前（C# の識別子）
        assertEquals(List.of(new Slot("a", 0, 3), new Slot("速さ_2", 3, 9), new Words("！")), parsed("{a}{速さ_2}！").parts());
    }

    @Test
    void doubledBracesAreTheBracesThemselves() {
        assertEquals(List.of(new Words("{x} と }")), parsed("{{x}} と }}").parts());
        // 補間文字列と同じ読み方: {{ → {、{name} → 差し込み、}} → }
        assertEquals(List.of(new Words("{"), new Slot("name", 2, 8), new Words("}")), parsed("{{{name}}}").parts());
    }

    @Test
    void malformedLabelsAreRejectedWithPositions() {
        assertEquals(List.of(new Problem(Fault.SYNTAX, "{speed", 3, 9)), faults("速さ {speed"));
        assertEquals(List.of(new Problem(Fault.SYNTAX, "}", 5, 6)), faults("speed} だけ"));
        // 名前 1 つだけ。空白・書式・式・数で始まる名前は書けない
        for (String slot : List.of("{}", "{ a }", "{a:F1}", "{a.b}", "{a+1}", "{0}", "{a{b}")) {
            assertEquals(List.of(new Problem(Fault.SYNTAX, slot, 2, 2 + slot.length())), faults("x " + slot + " y"), slot);
        }
        assertEquals(List.of(new Problem(Fault.CONTROL, "", 1, 2), new Problem(Fault.CONTROL, "", 3, 4)), faults("a\nb\tc"));
        assertEquals(List.of(new Problem(Fault.CONTROL, "", 1, 2)), faults("a\u2028b"));
        for (String blank : List.of("", "   ", "{a}", "{a} {b}")) assertEquals(Fault.BLANK, faults(blank).get(0).fault(), "見せる文字がない: " + blank);
        // 誤りはまとめて返す
        assertEquals(List.of(Fault.SYNTAX, Fault.SYNTAX, Fault.CONTROL), faults("} {} \n").stream().map(Problem::fault).toList());
    }

    // ==========================================
    // 引数との過不足
    // ==========================================

    @Test
    void slotsMustMatchTheArguments() {
        List<Arg> args = List.of(arg("target", ArgKind.REQUIRED), arg("speed", ArgKind.OPTIONAL), arg("children", ArgKind.REST));
        assertEquals(List.of(), parsed("{target} {children} を").check(args), "省ける引数は書かなくてよい");
        assertEquals(List.of(), parsed("{children} {speed} {target} を").check(args), "順は自由");
        assertEquals(List.of(new Problem(Fault.UNKNOWN, "Target", 0, 8), new Problem(Fault.MISSING, "target", 0, 21)),
                parsed("{Target} を {children}").check(args), "大文字と小文字は区別する");
        assertEquals(List.of(new Problem(Fault.REPEATED, "target", 17, 25), new Problem(Fault.MISSING, "children", 0, 27)),
                parsed("{target} {speed} {target} を").check(args), "必須でも 2 度は書けない");
        // イベントで受け取る値は、書かなくてよいが 2 度は書けない
        List<Arg> event = List.of(arg("player", ArgKind.RECEIVED));
        assertEquals(List.of(), parsed("押されたとき").check(event));
        assertEquals(List.of(Fault.REPEATED), parsed("{player} と {player}").check(event).stream().map(Problem::fault).toList());
    }

    @Test
    void formsRejectLabelsThatDoNotFitTheSignature() {
        String sig = "Act (Entity target, double speed = 1.2)";
        assertEquals(List.of("（日本語）に必須の引数 {target} がない", "（英語）の {targt} は引数にない（引数: [target, speed]）", "（英語）に必須の引数 {target} がない"),
                problems("攻撃する", "attack {targt}", sig));
        assertEquals(List.of("（日本語）に {target} が 2 度ある"), problems("{target} が {target} を", "attack {target}", sig));
        assertEquals(List.of("（英語）の 8 文字目の {target を読めない（差し込みは {引数の名前}、波括弧そのものは {{ と }}）"),
                problems("{target} を攻撃する", "attack {target", sig));
        assertEquals(List.of("（英語）の 7 文字目に改行などの制御文字がある"), problems("{target} を攻撃する", "attack\n{target}", sig));
        assertEquals(List.of("（英語）に見せる文字がない"), problems("{target} を攻撃する", "{target}", sig));
        assertEquals(List.of("（日英）がそろっていない"), problems("{target} を攻撃する", " ", sig));
        // 片方の言語でだけ speed が「詳しい設定」に隠れる
        assertEquals(List.of("は日英で差し込みが違う（日本語 [speed, target]、英語 [target]）"),
                problems("{target} を速さ {speed} で攻撃する", "attack {target}", sig));
        // 型が読めないのはラベルの誤りではない（宣言の検証が出す）
        assertEquals(List.of(), problems("攻撃する", "attack", "Act (Entity"));
    }

    // ==========================================
    // 形
    // ==========================================

    @Test
    void shapeAndArgumentTypesComeFromTheSignature() {
        record Case(String signature, Shape shape, String result, boolean awaitable) {
        }
        for (Case c : List.of(new Case("void ()", Shape.STATEMENT, "", false), new Case("Task ()", Shape.STATEMENT, "", true),
                new Case("bool ()", Shape.CONDITION, "bool", false), new Case("observe bool ()", Shape.CONDITION, "bool", false),
                new Case("Task<bool> ()", Shape.CONDITION, "bool", true), new Case("bool? ()", Shape.VALUE, "bool?", false),
                new Case("Task<HttpResponse> ()", Shape.VALUE, "HttpResponse", true), new Case("double", Shape.VALUE, "double", false),
                new Case("Dictionary<string, int[]> ()", Shape.VALUE, "Dictionary<string, int[]>", false))) {
            BlockForm f = form("する", "do", c.signature());
            assertEquals(c, new Case(c.signature(), f.shape(), f.result(), f.awaitable()));
        }
        BlockForm f = form("{url} と {rest}", "{url} and {rest}",
                "string (string url, Func<bool>? test = null, string text = \"a = b, c\", double x = 1.5, params Node[] rest)");
        assertEquals(List.of(new Arg("url", "string", ArgKind.REQUIRED, null, true), new Arg("test", "Func<bool>?", ArgKind.OPTIONAL, "null", true),
                new Arg("text", "string", ArgKind.OPTIONAL, "\"a = b, c\"", true), new Arg("x", "double", ArgKind.OPTIONAL, "1.5", true),
                new Arg("rest", "Node[]", ArgKind.REST, null, true)), f.args());
    }

    @Test
    void optionalArgumentsAreHiddenOnlyWhileTheyHaveNoValue() {
        BlockForm f = form("{target} を速さ {speed} で攻撃する", "attack {target} at speed {speed}",
                "Act (Entity target, double speed = 1.2, int cooldown = 20, int hits = 0)");
        // ラベルにある省ける引数は、値がなくても欄を出す（既定値を薄く見せる）。ラベルにないものは「詳しい設定」
        assertEquals("[target] を速さ [speed=1.2?] で攻撃する ⚙cooldown,hits", show(f.layout(true, false, Set.of("target"))));
        assertEquals("[target] を速さ [speed] で攻撃する ⚙cooldown,hits", show(f.layout(true, false, Set.of("target", "speed"))));
        // コードで値を渡していれば、ラベルになくても名前を付けて見せる
        assertEquals("[target] を速さ [speed=1.2?] で攻撃する hits:[hits] ⚙cooldown", show(f.layout(true, false, Set.of("target", "hits"))));
        // 英語では語順が変わる
        assertEquals("attack [target] at speed [speed=1.2?] ⚙cooldown,hits", show(f.layout(false, false, Set.of("target"))));
        // 入口の引数でない受け手は先頭の欄に出す
        assertEquals("<受け手>[target] を速さ [speed=1.2?] で攻撃する ⚙cooldown,hits", show(f.layout(true, true, Set.of("target"))));
        assertThrows(IllegalArgumentException.class, () -> f.layout(true, false, Set.of("sped")));
    }

    @Test
    void shorterOverloadsUseTheSameLabel() {
        Doc label = Doc.of("{times} 回まで試す {child}", "try up to {times} times {child}");
        String full = "Node (int times, Node child)";
        List<String> problems = new ArrayList<>();
        BlockForm shorter = BlockForm.ofOverload(label, "Node (Node child)", full, Map.of("times", "3"), problems);
        BlockForm longer = BlockForm.ofOverload(label, full, full, Map.of("times", "3"), problems);
        assertEquals(List.of(), problems);
        assertEquals(List.of(new Arg("times", "int", ArgKind.OPTIONAL, "3", false), new Arg("child", "Node", ArgKind.REQUIRED, null, true)), shorter.args());
        assertTrue(longer.args().get(0).declared());
        assertEquals("[times=3?] 回まで試す [child]", show(shorter.layout(true, false, Set.of("child"))));
        assertEquals("[times] 回まで試す [child]", show(longer.layout(true, false, Set.of("times", "child"))));
    }

    @Test
    void eventValuesAreNeverHidden() {
        List<String> problems = new ArrayList<>();
        BlockForm f = BlockForm.ofEvent(Doc.of("{side} の信号が変わったとき", "when the signal on {side} changes"), List.of("Direction", "int"),
                List.of("side", "power"), problems);
        assertEquals(List.of(), problems);
        assertEquals(Shape.EVENT, f.shape());
        assertEquals("[side?] の信号が変わったとき power:[power?]", show(f.layout(true, false, Set.of())), "ラベルにない値は後ろに出す");
        assertNull(BlockForm.ofEvent(Doc.of("{x} のとき", "when {x}"), List.of(), List.of(), problems));
        assertEquals(2, problems.size(), problems.toString());
    }

    // ==========================================
    // 補助
    // ==========================================

    private static BlockLabel parsed(String text) {
        List<Problem> problems = new ArrayList<>();
        BlockLabel l = BlockLabel.parse(text, problems);
        assertEquals(List.of(), problems, text);
        return l;
    }

    private static List<Problem> faults(String text) {
        List<Problem> problems = new ArrayList<>();
        assertNull(BlockLabel.parse(text, problems), text);
        return problems;
    }

    private static Arg arg(String name, ArgKind kind) {
        return new Arg(name, "int", kind, kind == ArgKind.OPTIONAL ? "0" : null, true);
    }

    private static List<String> problems(String ja, String en, String signature) {
        List<String> problems = new ArrayList<>();
        assertNull(BlockForm.ofMember(Doc.of(ja, en), signature, problems));
        return problems;
    }

    private static BlockForm form(String ja, String en, String signature) {
        List<String> problems = new ArrayList<>();
        BlockForm f = BlockForm.ofMember(Doc.of(ja, en), signature, problems);
        assertEquals(List.of(), problems, signature);
        return f;
    }

    /** {@code [a]} は値のある欄、{@code [a=1?]} は値のない欄（既定値）、{@code a:[a]} はラベルの外の欄、{@code ⚙} は「詳しい設定」。 */
    static String show(BlockForm.Layout layout) {
        StringBuilder sb = new StringBuilder();
        for (BlockForm.Piece p : layout.shown()) {
            switch (p) {
                case BlockForm.Receiver r -> sb.append("<受け手>");
                case BlockForm.Words w -> sb.append(w.text());
                case BlockForm.Field f -> {
                    if (!f.labeled()) sb.append(' ').append(f.arg().name()).append(':');
                    sb.append('[').append(f.arg().name());
                    if (!f.given()) sb.append(f.arg().defaultValue() == null ? "" : "=" + f.arg().defaultValue()).append('?');
                    sb.append(']');
                }
            }
        }
        if (!layout.details().isEmpty()) sb.append(" ⚙").append(String.join(",", layout.details().stream().map(Arg::name).toList()));
        return sb.toString();
    }
}
