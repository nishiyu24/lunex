package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.StandardBlocks;
import com.nishiyu.lunex.script.lang.edit.BlockCaption;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** ブロックのラベルの見せ方（PK-1。DESIGN_PLAN.md B §8.7）。 */
class ScriptBlockCaptionTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();

    private record Shown(String text, BlockTree tree, BlockView.View root, BlockView.View code) {
    }

    private static Shown show(String text) {
        HostKind host = LedgerDeclarations.hostOf(text);
        LunexScript.Analysis a = LunexScript.analyze(text, LedgerDeclarations.of(host));
        assertFalse(a.syntax().hasErrors(), text);
        BlockTree t = BlockTree.of(a.syntax());
        return new Shown(text, t, BlockView.build(t, a.check(), LEDGER.blockForms(LEDGER.full(host))), BlockView.build(t, a.check(), Map.of()));
    }

    // ==========================================
    // 文字にする（試験だけ）: 欄は [ ]、札は < >、省いた引数の既定値は ( )、文の並びは字下げ
    // ==========================================

    private static String flat(Shown s, boolean ja) {
        StringBuilder sb = new StringBuilder();
        block(s, s.root(), ja, "", sb);
        return sb.toString();
    }

    private static void block(Shown s, BlockView.View v, boolean ja, String indent, StringBuilder sb) {
        if (v.caption() == null) {
            for (List<BlockView.Part> row : v.rows()) {
                StringBuilder line = new StringBuilder();
                for (BlockView.Part p : row) part(s, p, ja, indent, line, true);
                sb.append(line.charAt(0) == '\n' ? line.substring(1) : indent + line.toString().stripTrailing() + "\n");
            }
            return;
        }
        for (List<BlockCaption.Piece> row : v.caption().lines(ja)) {
            StringBuilder line = new StringBuilder();
            for (BlockCaption.Piece p : row) {
                switch (p) {
                    case BlockCaption.Words w -> line.append(w.text());
                    case BlockCaption.Default d -> line.append('(').append(d.value()).append(')');
                    case BlockCaption.Receiver r -> part(s, new BlockView.Slot("receiver", v.caption().receiver()), ja, indent, line, false);
                    case BlockCaption.Ref r -> part(s, BlockCaption.resolve(v, r), ja, indent, line, false);
                }
            }
            sb.append(line.charAt(0) == '\n' ? line.substring(1) : indent + line.toString().stripTrailing() + "\n");
        }
    }

    private static void part(Shown s, BlockView.Part p, boolean ja, String indent, StringBuilder line, boolean spaced) {
        switch (p) {
            case BlockView.Text t -> line.append(t.text());
            case BlockView.Name n -> line.append(n.text());
            case BlockView.Var x -> line.append('<').append(x.name()).append('>');
            case BlockView.Slot x -> {
                StringBuilder in = new StringBuilder();
                if (x.child() != null) block(s, x.child(), ja, indent + "    ", in);
                String t = in.toString();
                if (t.indexOf('\n') == t.length() - 1) line.append('[').append(t.strip()).append(']');
                else line.append('\n').append(t);
            }
            case BlockView.Body b -> {
                line.append('\n');
                for (BlockView.View item : b.items()) block(s, item, ja, indent + "    ", line);
                if (b.items().isEmpty()) line.append(indent).append("    …\n");
            }
        }
        if (spaced && line.length() > 0 && line.charAt(line.length() - 1) != '\n') line.append(' ');
    }

    // ==========================================
    // どの書き方でも: ラベルは rows の並べ替えで、何も失わない
    // ==========================================

    /** 文書の全例と、ここの見本。 */
    private static List<String> samples() throws Exception {
        List<String> out = new ArrayList<>(List.of(MOB, COMPUTER, AI, ScriptOwnBlockTest.PROGRAM));
        for (ScriptTestSupport.DocExample e : ScriptTestSupport.docExamples()) {
            assertFalse(Parser.parse(e.code()).hasErrors(), e.toString());
            out.add(e.code());
        }
        assertTrue(out.size() > 25, "例の数 " + out.size());
        return out;
    }

    private static void each(BlockView.View v, Consumer<BlockView.View> f) {
        f.accept(v);
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                if (p instanceof BlockView.Slot s && s.child() != null) each(s.child(), f);
                else if (p instanceof BlockView.Body b) b.items().forEach(i -> each(i, f));
            }
        }
        if (v.caption() != null && v.caption().receiver() != null) each(v.caption().receiver(), f);
    }

    @Test
    void captionsShowEveryFieldExactlyOnceInBothLanguages() throws Exception {
        int[] captions = {0};
        for (String text : samples()) {
            each(show(text).root(), v -> {
                if (v.caption() == null) return;
                captions[0]++;
                String code = text.substring(v.start(), v.end());
                List<BlockCaption.Piece> ja = v.caption().ja().stream().flatMap(List::stream).toList();
                List<BlockCaption.Piece> en = v.caption().en().stream().flatMap(List::stream).toList();
                List<List<Integer>> refs = refs(ja);
                assertEquals(refs.size(), new HashSet<>(refs).size(), () -> "同じ欄が 2 度出る: " + code);
                assertEquals(new HashSet<>(refs), new HashSet<>(refs(en)), () -> "日英で欄が違う: " + code);
                assertEquals(refs.size(), refs(en).size(), code);
                for (List<BlockCaption.Piece> side : List.of(ja, en)) {
                    assertEquals(v.caption().receiver() == null ? 0 : 1, side.stream().filter(BlockCaption.Receiver.class::isInstance).count(), code);
                    assertTrue(side.stream().noneMatch(p -> p instanceof BlockCaption.Words w && w.text().isEmpty()), code);
                }
                assertTrue(v.caption().ja().stream().noneMatch(List::isEmpty) && v.caption().en().stream().noneMatch(List::isEmpty), code);
                List<String> hidden = new ArrayList<>();
                hidden(v, List.of(), new HashSet<>(refs), hidden);
                // 数え上げの for は「1 ずつ増やして」と「手前まで」の言葉が、条件の左と更新を表す
                List<String> allowed = v.kind().equals("For") && !refs.contains(List.of(0, 1)) ? List.of("left", "update")
                        // 入口の名前は変えられず、「プログラムを始めたとき」が表す
                        : v.kind().equals("FunctionDecl") && ja.get(0) instanceof BlockCaption.Words w && w.text().startsWith("プログラムを始めたとき") ? List.of("var") : List.of();
                assertEquals(allowed, hidden.stream().sorted().toList(), () -> "見えない欄: " + code);
            });
        }
        assertTrue(captions[0] > 500, "ラベルの数 " + captions[0]);
    }

    private static List<List<Integer>> refs(List<BlockCaption.Piece> pieces) {
        return pieces.stream().filter(BlockCaption.Ref.class::isInstance).map(p -> ((BlockCaption.Ref) p).path()).toList();
    }

    /** ラベルに出ない欄・並び・札の役割。中の部品がラベルに出る欄は、箱だけを省いたもの（コメントを持っていてはならない）。 */
    private static void hidden(BlockView.View v, List<Integer> prefix, Set<List<Integer>> refs, List<String> out) {
        for (int r = 0; r < v.rows().size(); r++) {
            for (int p = 0; p < v.rows().get(r).size(); p++) {
                BlockView.Part part = v.rows().get(r).get(p);
                if (part instanceof BlockView.Text || part instanceof BlockView.Name) continue;
                List<Integer> path = new ArrayList<>(prefix);
                path.add(r);
                path.add(p);
                if (refs.contains(path)) continue;
                // await は、ラベルのある呼び出しの箱を省いて、その言葉をそのまま見せる（引数がなければ、出る部品もない）
                boolean waited = part instanceof BlockView.Slot s && s.role().equals("operand") && s.child().kind().equals("Call") && s.child().caption() != null;
                // イベントの登録は、イベントの名前を「…したとき」の言葉が表す
                boolean event = part instanceof BlockView.Slot s && s.role().equals("target") && v.category().equals("event");
                boolean opened = waited || event || refs.stream().anyMatch(x -> x.size() > path.size() && x.subList(0, path.size()).equals(path));
                if (opened) {
                    BlockView.View in = ((BlockView.Slot) part).child();
                    assertTrue(in.leading().isEmpty() && in.trailing().isEmpty() && in.dangling().isEmpty(), "隠した箱のコメント " + in);
                    hidden(in, path, refs, out);
                } else {
                    out.add(part instanceof BlockView.Slot s ? s.role() : part instanceof BlockView.Body b ? b.role() : "var");
                }
            }
        }
    }

    /** ラベルを付けても、コードの形・コメントの振り分け・ID は変わらない（文字 → ブロック → 文字も同じ）。 */
    @Test
    void captionsDoNotChangeTheCodeShape() throws Exception {
        // 受け手はラベルでだけ箱になる。そこに付いたコメントは、コードの形でもどこかに出る
        List<String> texts = new ArrayList<>(samples());
        texts.add("public class Program : MobScript {\n    double Hp(Mob a) => a /* だれ */ .Health;\n    public override async Task Main(Mob mob) { }\n}\n");
        assertTrue(bare(show(texts.get(texts.size() - 1)).root()).contains("だれ"));
        for (String text : texts) {
            Shown s = show(text);
            assertEquals(bare(s.code()), bare(s.root()));
            BlockTree.StmtList list = s.tree().lists().stream().filter(l -> !l.items().isEmpty()).findFirst().orElseThrow();
            BlockEdit.Result same = BlockEdit.apply(s.tree(), new BlockEdit.Move(s.tree().id(list.items().get(0)), list.ref(), 0));
            if (same.ok()) assertEquals(ScriptTestSupport.format(text), ScriptTestSupport.format(same.text()));
        }
    }

    private static String bare(BlockView.View v) {
        StringBuilder sb = new StringBuilder();
        sb.append(v.id()).append(v.kind()).append(v.leading()).append(v.trailing()).append(v.dangling()).append('(');
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Slot s -> sb.append(s.role()).append(s.child() == null ? "-" : bare(s.child()));
                    case BlockView.Body b -> b.items().forEach(i -> sb.append(bare(i)));
                    default -> sb.append(p);
                }
            }
        }
        return sb.append(')').toString();
    }

    // ==========================================
    // 言葉
    // ==========================================

    private static List<String> lines(String text, boolean ja) {
        return flat(show(text), ja).lines().map(String::strip).toList();
    }

    private static String mob(String body) {
        return "public class Program : MobScript {\n    async Task Go() {\n    }\n    public override async Task Main(Mob mob) {\n" + body + "\n    }\n}\n";
    }

    /** {@code body} の 1 つ目の文の 1 行目。 */
    private static String first(String body, boolean ja) {
        List<String> l = lines(mob(body), ja);
        return l.get(l.indexOf(ja ? "プログラムを始めたとき（使える値 <mob>）" : "when the program starts (with <mob>)") + 1);
    }

    private static void reads(String body, String ja, String en) {
        assertEquals(ja, first(body, true), body);
        assertEquals(en, first(body, false), body);
    }

    @Test
    void statementsReadAsSentences() {
        reads("for (int i = 0; i < 3; i++) { }", "<i> を [0] から [3] の手前まで 1 ずつ増やしてくり返す", "repeat counting <i> from [0] up to but not including [3]");
        reads("for (int i = 1; i <= 3; ++i) { }", "<i> を [1] から [3] まで 1 ずつ増やしてくり返す", "repeat counting <i> from [1] to [3]");
        reads("for (int i = 3; i > 0; i--) { }", "[変数 <i>（int）を [3] で作る] から始めて、[[i] > [0]] の間、毎回 [[i] を 1 減らす] をしながらくり返す",
                "start with [variable <i> (int) starting at [3]], repeat while [[i] > [0]], and each time do [decrease [i] by 1]");
        reads("for (int i = 0; /* 理由 */ i < 3; i++) { }", first("for (int i = 0; /* 理由 */ i < 3; i++) { }", true), first("for (int i = 0; /* 理由 */ i < 3; i++) { }", false));
        assertTrue(first("for (int i = 0; /* 理由 */ i < 3; i++) { }", true).contains("の間"), "コメントのある条件は隠さない");
        reads("const int N = 3;", "変わらない値 <N>（int）を [3] と決める", "constant <N> (int) is [3]");
        reads("int a = 1, b = 2;", first("int a = 1, b = 2;", false), first("int a = 1, b = 2;", true)); // 並べた宣言はコードの形
        reads("return;", "この関数を終える", "leave this function");
        reads("while (true) { break; }", "[true] の間くり返す", "repeat while [true]");
        assertTrue(lines(mob("while (true) { switch (1) { case 1: break; } break; }"), true).containsAll(List.of("この場合を終える", "くり返しを抜ける")));
        reads("int i = 0; i++;", "変数 <i>（int）を [0] で作る", "variable <i> (int) starting at [0]");
        assertTrue(lines(mob("int i = 0; int j = i++;"), true).stream().noneMatch(l -> l.contains("増やす")), "値も使う i++ はコードの形");
    }

    @Test
    void apiCallsReadWithTheirLabels() {
        reads("await mob.Dig(1, 2, Direction.Front);", "スロット [1] の道具で [前] を掘り、スロット [2] にしまう", "with the tool in slot [1], dig [front] and store drops in slot [2]");
        reads("await mob.Dig(direction: Direction.Front, toolSlot: 1, recoverySlot: 2);", "スロット [1] の道具で [前] を掘り、スロット [2] にしまう",
                "with the tool in slot [1], dig [front] and store drops in slot [2]");
        reads("mob.Refuel(1, count: 3);", "スロット [1] の燃料を燃やす、count [3]", "burn fuel from slot [1], count [3]");
        reads("int n = Random.Shared.Next(1, 7);", "変数 <n>（int）を [[1] から [7] の手前までの整数の乱数] で作る",
                "variable <n> (int) starting at [random integer from [1] up to but not including [7]]");
        // 受け手: 入口の引数は言わない。ほかは言う
        String other = "public class Program : MobScript {\n    double Hp(Mob other) => other.Health;\n    async Task Go(Mob other) { await other.Forward(); }\n"
                + "    public override async Task Main(Mob mob) { Console.WriteLine(mob.Health); }\n}\n";
        assertTrue(lines(other, true).containsAll(List.of("結果は [[other] の 体力]", "[other] が 前へ 1 マス進む", "記録に [体力] と出す")), flat(show(other), true));
        assertTrue(lines(other, false).containsAll(List.of("gives [[other]'s health]", "[other]: move forward 1 block", "write [health] to the log")), flat(show(other), false));
        // 自分で作った関数にはまだラベルがない（PK-2）
        reads("await Go();", "[Go ( )] が終わるのを待つ", "wait for [Go ( )]");
    }

    @Test
    void tasksSayWhenNobodyWaits() {
        reads("await mob.Forward();", "前へ 1 マス進む", "move forward 1 block");
        reads("mob.Forward();", "前へ 1 マス進む（待たずに始める）", "move forward 1 block (without waiting)");
    }

    @Test
    void behaviorTreesPutEachChildOnItsOwnLine() {
        List<String> ja = lines(AI, true);
        assertTrue(ja.contains("次を返す") && ja.stream().noneMatch(l -> l.endsWith("を返す") && l.length() > 5), "何行もある値は次の行に置く");
        int at = ja.indexOf("成功するまで上から順に試す");
        assertTrue(at > 0 && ja.get(at + 1).contains("の間だけ行う") && ja.get(at + 2).equals("同時に行う（成功の決め方 [\"any\"]）")
                && ja.get(at + 3).startsWith("[行動する") && ja.get(at + 5).startsWith("[失敗したら合わせて (3) 回まで試す"), String.join("\n", ja));
        assertTrue(ja.stream().anyMatch(l -> l.startsWith("見失ったら (なし)")), String.join("\n", ja));
        assertTrue(lines(AI, false).stream().noneMatch(l -> l.matches(".*[ぁ-んァ-ヶ一-龠、。（）].*")), flat(show(AI), false));
        assertTrue(lines(MOB, false).stream().noneMatch(l -> l.matches(".*[ぁ-んァ-ヶ一-龠、。（）].*")), flat(show(MOB), false));
        assertTrue(lines(COMPUTER, false).stream().noneMatch(l -> l.matches(".*[ぁ-んァ-ヶ一-龠、。（）].*")), flat(show(COMPUTER), false));
    }

    @Test
    void eventsShowTheirValuesAndBodyDirectly() {
        List<String> ja = lines(MOB, true);
        assertTrue(ja.containsAll(List.of("<player> に右クリックされたとき", "攻撃を受けたとき（使える値 <amount>・<source>・<attacker>）（中で待てる）")), String.join("\n", ja));
        // 名前で渡した関数・外す式は、関数の名前が見える
        List<String> named = lines(COMPUTER, true);
        assertTrue(named.containsAll(List.of("side 側のレッドストーンの強さが power に変わったとき", "[OnRedstone]", "[RedstoneChanged] -= [OnRedstone]")), String.join("\n", named));
    }

    /** {@code ?.} は「なければ何もしない」が隠れるので、コードの形で見せる。 */
    @Test
    void nullConditionalAccessStaysAsCode() {
        String src = "public class Program : AiScript {\n    bool Low(Entity? enemy) => enemy?.Health < 5.0;\n    bool Hurt(Entity enemy) => enemy.Health < 5.0;\n"
                + "    public override Node Main(Mob mob) {\n        return Bt.Check(() => true);\n    }\n}\n";
        List<String> seen = new ArrayList<>();
        each(show(src).root(), v -> {
            String code = src.substring(v.start(), v.end());
            if (code.matches("enemy\\??\\.Health")) seen.add(code + (v.caption() != null));
        });
        assertEquals(List.of("enemy?.Healthfalse", "enemy.Healthtrue"), seen);
        assertTrue(flat(show(src), true).contains("?."), flat(show(src), true));
    }

    // ==========================================
    // 補間の穴・書き換え
    // ==========================================

    @Test
    void interpolationHolesAreFields() {
        String src = mob("double hp = 1; Console.WriteLine($\"{{a}} {hp,6:F1} / {mob.Type}\");");
        Shown s = show(src);
        BlockView.View[] text = {null};
        each(s.root(), v -> {
            if (v.kind().equals("InterpolatedString")) text[0] = v;
        });
        List<BlockView.Slot> holes = text[0].rows().get(0).stream().filter(BlockView.Slot.class::isInstance).map(BlockView.Slot.class::cast).toList();
        assertEquals(List.of("hole", "width", "hole"), holes.stream().map(BlockView.Slot::role).toList());
        assertTrue(text[0].rows().get(0).contains(new BlockView.Text("{{a}} ", "lit")), text[0].toString());
        BlockEdit.Result r = BlockEdit.apply(s.tree(), new BlockEdit.Replace(holes.get(0).child().id(), "hp > 1 ? hp : 2"));
        assertTrue(r.ok() && r.text().contains("$\"{{a}} {(hp > 1 ? hp : 2),6:F1} / {mob.Type}\""), r.reason() + r.text());
        assertTrue(BlockEdit.apply(s.tree(), new BlockEdit.Replace(holes.get(2).child().id(), "\"x\" + hp")).ok());
    }

    /** ラベルにしか出ない受け手の欄も、置き換えられる。 */
    @Test
    void theReceiverFieldCanBeReplaced() {
        String src = "public class Program : MobScript {\n    double Hp(Mob a, Mob b) => a.Health;\n    public override async Task Main(Mob mob) { }\n}\n";
        Shown s = show(src);
        BlockView.View[] receiver = {null};
        each(s.root(), v -> {
            if (v.caption() != null && v.caption().receiver() != null) receiver[0] = v.caption().receiver();
        });
        BlockEdit.Result r = BlockEdit.apply(s.tree(), new BlockEdit.Replace(receiver[0].id(), "b"));
        assertTrue(r.ok() && r.text().contains("=> b.Health"), r.reason() + r.text());
    }

    @Test
    void awaitIsAddedOnlyWhereItCanWait() {
        String src = ScriptTestSupport.format("public class Program : MobScript {\n    void Plain() { int here = 1; }\n    public override async Task Main(Mob mob) {\n"
                + "        int there = 2;\n        mob.Click += player => { int inner = 3; };\n        await mob.Forward();\n    }\n}\n");
        BlockTree t = show(src).tree();
        assertTrue(insert(t, src, "int here = 1;").contains("        mob.Forward();\n        int here"), "async でない関数");
        assertTrue(insert(t, src, "int there = 2;").contains("        await mob.Forward();\n        int there"));
        assertTrue(insert(t, src, "int inner = 3;").contains("            mob.Forward();\n            int inner"), "async の中の async でないラムダ");
        int call = node(t, src, "mob.Forward()");
        assertEquals(new BlockEdit.Replace(call, "mob.Back()"), BlockEdit.awaiting(t, new BlockEdit.Replace(call, "mob.Back()")), "親がもう await");
        int two = node(t, src, "2");
        assertEquals(new BlockEdit.Replace(two, "await mob.Back()"), BlockEdit.awaiting(t, new BlockEdit.Replace(two, "mob.Back()")));
        assertEquals(new BlockEdit.Delete(two), BlockEdit.awaiting(t, new BlockEdit.Delete(two)));
        assertEquals(new BlockEdit.Insert("999:body", 0, "x();"), BlockEdit.awaiting(t, new BlockEdit.Insert("999:body", 0, "x();")), "ない並びはそのまま（適用が断る）");
    }

    private static int node(BlockTree t, String src, String code) {
        for (int i = 0; i < t.size(); i++) if (src.substring(t.node(i).span().start(), t.node(i).span().end()).equals(code)) return i;
        throw new AssertionError(code);
    }

    private static String insert(BlockTree t, String src, String before) {
        String list = t.listOf((Ast.Stmt) t.node(node(t, src, before))).ref();
        int index = t.list(list).items().indexOf(t.node(node(t, src, before)));
        BlockEdit.Result r = BlockEdit.apply(t, BlockEdit.awaiting(t, new BlockEdit.Insert(list, index, "mob.Forward();")));
        assertTrue(r.ok(), r.reason());
        return r.text();
    }

    // ==========================================
    // 標準ライブラリ
    // ==========================================

    /** 標準の宣言とラベルに過不足がなく、呼び方ごとの引数の名前も同じ。 */
    @Test
    void theStandardLibraryIsFullyLabeled() {
        Declarations d = Declarations.standard().build();
        Set<String> expected = new TreeSet<>();
        for (Map.Entry<String, Type> g : d.globals().entrySet()) {
            if (g.getValue() instanceof Type.Opaque o && o.isNamespace()) add(expected, g.getKey(), o);
        }
        for (Map.Entry<String, Type> g : d.namedTypes().entrySet()) {
            if (g.getValue() instanceof Type.Opaque o && !o.isNamespace()) add(expected, o.name(), o);
        }
        Set<String> actual = new TreeSet<>();
        StandardBlocks.FORMS.forEach((name, forms) -> {
            for (BlockForm f : forms) actual.add(name + f.args().stream().map(BlockForm.Arg::name).toList());
        });
        actual.remove("Wait[ticks]"); // ホストが足す
        assertEquals(expected, actual);
    }

    private static void add(Set<String> out, String owner, Type.Opaque o) {
        for (String name : o.memberNames()) {
            if (o.declaringType(name) != o) continue;
            Type t = o.member(name);
            List<Type> all = t instanceof Type.Overloads x ? new ArrayList<>(x.signatures()) : List.of(t);
            for (Type one : all) {
                out.add(owner + "." + name + (one instanceof Type.Function f ? f.params().stream().map(Type.Param::name).toList() : List.of()));
            }
        }
    }

    private static final String MOB = """
            public class Program : MobScript {
                private static int steps = 0;
                const int LIMIT = 3;
                async Task<bool> Go(Mob other, int times = 2) {
                    for (int i = 0; i < times; i++) {
                        if (!await other.Forward()) return false;
                    }
                    return true;
                }
                int Twice(int x) => x * 2;
                public override async Task Main(Mob mob) {
                    mob.Click += player => {
                        Console.WriteLine($"{player.Type}: {player.Health:F1}");
                    };
                    mob.Hurt += async (amount, source, attacker) => {
                        await Wait(20);
                    };
                    while (true) {
                        if (mob.GetEnergy() > 0 && mob.IsBlock(Direction.Front, "minecraft:stone", height: 1)) {
                            await mob.Dig(1, 2, Direction.Front);
                        } else {
                            mob.Forward();
                        }
                        int n = await mob.PushItem(Direction.Up, 1, 64);
                        steps += n;
                        steps++;
                        var ok = await Go(mob);
                        foreach (var x in new List<int> { }) break;
                        for (int k = 10; k > 0; k--) continue;
                        switch (n) {
                            case 0:
                                Console.WriteLine();
                                break;
                            case > 3 when ok:
                                break;
                            default:
                                break;
                        }
                        try {
                            throw new InvalidOperationException("x");
                        } catch (Exception e) when (n > 1) {
                            Console.WriteLine(e.Message);
                        } finally {
                            mob.Refuel(1);
                            mob.Refuel(1, count: 3);
                        }
                        int r = Random.Shared.Next(1, 7) + Math.Max(1, n);
                        string word = ok ? "a" : "b";
                    }
                }
            }
            """.replace("new List<int> { }", "new List<int>()");

    private static final String COMPUTER = """
            public class Program : ComputerScript {
                public override void Main() {
                    Tick += () => {
                        Server.Chat("hi");
                    };
                    RedstoneChanged += OnRedstone;
                    RedstoneChanged -= OnRedstone;
                    Http.Request("http://a", body: "x");
                    if (int.TryParse("1", out var number)) Computer.Reboot("self");
                }
                void OnRedstone(Direction side, int power) {
                }
            }
            """;

    private static final String AI = """
            public class Program : AiScript {
                public override Node Main(Mob mob) {
                    Entity? enemy = null;
                    mob.Sense("@monster", found: e => {
                        enemy = e;
                    });
                    return Bt.Selector(
                        Bt.When(() => enemy != null, Bt.Run(() => mob.AttackMelee(enemy!, speed: 1.3, hits: 2))),
                        Bt.Parallel("any", Bt.Run(() => mob.LookAround()), Bt.Loop(Bt.Check(() => mob.Burning()))),
                        Bt.Retry(Bt.Check(() => enemy!.Health < 5.0)));
                }
            }
            """;
}
