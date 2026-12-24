package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.BlockLabel;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.edit.BlockCaption;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ブロックのパレット（PL-5。DESIGN_PLAN.md B §8.4）。制御・変数・関数の組み込みのひな形と、台帳の項目（イベント・関数・項目）から作る。
 *
 * <p>ひな形の文字は Java が作り、ブラウザは {@code script_apply} の {@code insert} でそのまま送る。引数は型に合う値
 * （{@code 0}・{@code ""}・{@code false}・{@code null}・{@code []}・ラムダ）で埋め、決められない型（{@code Entity} など）は引数の名前を置く
 * （未宣言の名前として診断が付き、埋める場所が分かる）。省ける引数は書かない（名前付き引数で足す）。イベントは
 * {@code mob.Hurt += (amount, source, attacker) => { … };} の形にし、受け取る値の名前をラムダの引数にする（PC-3）。
 */
public final class BlockPalette {

    /**
     * パレットの 1 項目。{@code group} は見出し（{@code control}・{@code variable}・{@code event}・名前空間・型の名前）、
     * {@code category} は色分け、{@code statement} は文の並びに足す文字、{@code expression} は式の欄に置く文字（置けなければ null）。
     * {@code label} はコードの形の見出し、{@code title} はブロックのラベルと同じ言葉の見出し（PK-1。ラベルがなければ null）。
     * {@code task} なら {@code Task} を返す（待てる所に置くと {@code await} を付ける。{@link BlockEdit#awaiting}）。
     */
    public record Item(String group, String category, String label, String statement, String expression, Doc doc, String signature,
                       Doc title, boolean task) {
        Item(String group, String category, String label, String statement, String expression, Doc doc, String signature) {
            this(group, category, label, statement, expression, doc, signature, null, false);
        }

        /** 見出し（ラベルがなければコードの形）。 */
        public String heading(boolean japanese) {
            return title == null ? label : japanese ? title.ja() : title.en();
        }

        private Item titled(Doc t) {
            return new Item(group, category, label, statement, expression, doc, signature, t, task);
        }
    }

    /** パレットの項目を置く所。 */
    public enum Place { ANY, STATEMENT, EXPRESSION }

    private BlockPalette() {
    }

    /** 探す: 空白で区切った語をすべて含み、{@code place} に置ける項目（順はそのまま。PI-2）。言葉の見出しは {@code japanese} の言語のものを見る。 */
    public static List<Item> find(List<Item> items, String query, Place place, boolean japanese) {
        String[] words = query.strip().toLowerCase(Locale.ROOT).split("\\s+");
        return items.stream().filter(i -> switch (place) {
            case ANY -> true;
            case STATEMENT -> i.statement() != null;
            case EXPRESSION -> i.expression() != null;
        }).filter(i -> {
            String text = (i.label() + " " + i.heading(japanese) + " " + i.group() + " " + groupTitle(i.group(), japanese) + " "
                    + (japanese ? i.doc().ja() : i.doc().en()) + " " + i.signature()).toLowerCase(Locale.ROOT);
            for (String w : words) if (!text.contains(w)) return false;
            return true;
        }).toList();
    }

    /** 見出しの言葉（名前空間・型の名前はそのまま）。 */
    public static String groupTitle(String group, boolean japanese) {
        return switch (group) {
            case "own" -> japanese ? "自作ブロック" : "My blocks";
            case "control" -> japanese ? "制御" : "Control";
            case "variable" -> japanese ? "変数" : "Variables";
            case "function" -> japanese ? "関数" : "Functions";
            case "event" -> japanese ? "イベント" : "Events";
            case "value" -> japanese ? "値" : "Values";
            case "operator" -> japanese ? "演算" : "Operators";
            case "console" -> japanese ? "記録" : "Console";
            case "global" -> japanese ? "全体" : "Global";
            default -> group;
        };
    }

    public static List<Item> build(List<ScriptLedger.CatalogEntry> catalog, Declarations decls) {
        List<Item> out = new ArrayList<>();
        for (Item i : builtIns(decls)) out.add(i.titled(title(i, decls)));
        Set<String> seen = new HashSet<>();
        for (ScriptLedger.CatalogEntry e : catalog) {
            if (!seen.add(e.kind() + " " + e.qualified())) continue; // 呼び方の違う宣言は最初の 1 つ
            Item item = switch (e.kind()) {
                case EVENT -> event(decls, e);
                case FUNCTION -> function(decls, e);
                case PROPERTY, CONSTANT -> property(decls, e); // CONSTANT は enum の項目（Direction.Up）
                default -> null;
            };
            if (item != null) out.add(item);
        }
        return out;
    }

    // ==========================================
    // 見出し
    // ==========================================

    /** API のラベルの見出し。引数は {@code [名前]} と書く。 */
    private static Doc title(BlockForm f) {
        return f == null ? null : Doc.of(title(f.ja()), title(f.en()));
    }

    private static String title(BlockLabel l) {
        StringBuilder sb = new StringBuilder();
        for (BlockLabel.Part p : l.parts()) sb.append(p instanceof BlockLabel.Words w ? w.text() : "[" + ((BlockLabel.Slot) p).name() + "]");
        return sb.toString();
    }

    /** 組み込みのひな形の見出し。面に置いたときと同じラベルを使う（別に書くと食い違う）。中の文は … と書く（if と if・else を見分ける）。 */
    private static Doc title(Item i, Declarations decls) {
        String code = i.statement() != null ? (i.task() ? "await " : "") + i.statement() : "var x = " + i.expression() + ";";
        Source source = Source.of("class Title {\nasync Task Run() {\nwhile (true) {\n" + code + "\n}\n}\n}\n");
        LunexScript.Analysis a = LunexScript.analyze(source, decls.withoutEntry());
        int depth = 3; // クラス → メソッド → while
        if (a.syntax().hasErrors()) { // 文として置けないひな形（プロパティ・record）はクラスのメンバーとして読む
            source = Source.of("class Title {\n" + code + "\n}\n");
            a = LunexScript.analyze(source, decls.withoutEntry());
            if (a.syntax().hasErrors()) return null;
            depth = 1;
        }
        BlockTree tree = BlockTree.of(a.syntax());
        BlockView.View v = BlockView.build(tree, a.check());
        for (int d = 0; d < depth; d++) v = body(v).items().get(0);
        v = body(v).items().get(0);
        if (i.statement() == null) {
            v = v.rows().get(0).stream().filter(BlockView.Slot.class::isInstance).map(p -> ((BlockView.Slot) p).child()).findFirst().orElseThrow();
        }
        return v.caption() == null ? null : Doc.of(flat(v, true, source.text()), flat(v, false, source.text()));
    }

    private static BlockView.Body body(BlockView.View v) {
        for (List<BlockView.Part> row : v.rows()) for (BlockView.Part p : row) if (p instanceof BlockView.Body b) return b;
        throw new IllegalStateException(v.kind());
    }

    private static String flat(BlockView.View v, boolean ja, String text) {
        StringBuilder sb = new StringBuilder();
        List<BlockCaption.Piece> pieces = new ArrayList<>();
        for (List<BlockCaption.Piece> line : v.caption().lines(ja)) {
            if (!pieces.isEmpty()) pieces.add(new BlockCaption.Words(" "));
            pieces.addAll(line);
        }
        for (BlockCaption.Piece p : pieces) {
            switch (p) {
                case BlockCaption.Words w -> sb.append(w.text());
                case BlockCaption.Default d -> sb.append(d.value());
                case BlockCaption.Receiver r -> sb.append(text, v.caption().receiver().start(), v.caption().receiver().end());
                case BlockCaption.Ref r -> sb.append(switch (BlockCaption.resolve(v, r)) {
                    case BlockView.Slot s when s.child() != null -> text.substring(s.child().start(), s.child().end());
                    case BlockView.Name n -> n.role().equals("type") && pieces.indexOf(p) + 1 < pieces.size()
                            && pieces.get(pieces.indexOf(p) + 1) instanceof BlockCaption.Ref ? n.text() + " " : n.text();
                    case BlockView.Body b when p != pieces.get(pieces.size() - 1) -> "…";
                    case BlockView.Var x -> x.name();
                    default -> "";
                });
            }
        }
        return sb.toString().strip();
    }

    // ==========================================
    // 組み込み
    // ==========================================

    private static List<Item> builtIns(Declarations decls) {
        List<Item> out = new ArrayList<>();
        out.add(stmt("control", "control", "if", "if (true) {\n}", "条件が成り立てば中を実行する", "Runs the body when the condition holds"));
        out.add(stmt("control", "control", "if … else", "if (true) {\n} else {\n}", "条件で 2 つに分ける", "Chooses one of two bodies"));
        out.add(stmt("control", "control", "if int.TryParse", "if (int.TryParse(\"0\", out var number)) {\n}", "文字を整数として読めたら中を実行する（number が読めた値）",
                "Runs the body when the text is an integer (number holds it)"));
        out.add(stmt("control", "control", "while", "while (false) {\n}", "条件が成り立つ間くり返す", "Repeats while the condition holds"));
        out.add(stmt("control", "control", "for", "for (int i = 0; i < 10; i++) {\n}", "回数を数えてくり返す（i は中だけで使える）",
                "Counts and repeats (i is usable only inside)"));
        out.add(stmt("control", "control", "foreach", "foreach (var item in new List<int>()) {\n}", "並びの要素ごとにくり返す（item は中だけで使える）",
                "Repeats for each element (item is usable only inside)"));
        out.add(stmt("control", "control", "foreach (key, value)", "foreach (var (key, value) in new Dictionary<string, int>()) {\n}",
                "Dictionary の鍵と値の組ごとにくり返す", "Repeats for each key and value of a Dictionary"));
        out.add(stmt("control", "control", "switch", "switch (0) {\n    case 0:\n        break;\n    default:\n        break;\n}",
                "値で分ける", "Chooses by value"));
        out.add(stmt("control", "control", "break", "break;", "くり返し・switch を抜ける", "Leaves the loop or switch"));
        out.add(stmt("control", "control", "continue", "continue;", "くり返しの次の回へ進む", "Goes to the next iteration"));
        out.add(stmt("control", "control", "return", "return;", "関数を終える", "Leaves the function"));
        out.add(stmt("control", "control", "try … catch", "try {\n} catch (Exception e) {\n"
                        + (decls.globals().containsKey("Console") ? "    Console.WriteLine(e.Message);\n" : "") + "}",
                "失敗したら catch の中を実行する（e.Message が誤りの文）", "Runs the catch body when something fails (e.Message is the text of the error)"));
        out.add(stmt("control", "control", "try … finally", "try {\n} finally {\n}", "失敗しても、途中で抜けても、finally の中を最後に実行する",
                "Runs the finally body at the end, even after a failure or an early exit"));
        out.add(stmt("control", "control", "throw", "throw new InvalidOperationException(\"\");", "誤りを起こす（受ける catch へ移る。なければ止まる）",
                "Raises an error (goes to the catch that takes it, or stops the task)"));
        out.add(stmt("variable", "variable", "int", "int count = 0;", "整数の変数", "Integer variable"));
        out.add(stmt("variable", "variable", "double", "double value = 0.0;", "小数の変数", "Decimal variable"));
        out.add(stmt("variable", "variable", "string", "string text = \"\";", "文字列の変数", "String variable"));
        out.add(stmt("variable", "variable", "char", "char letter = 'a';", "文字 1 つの変数", "Variable holding one character"));
        out.add(stmt("variable", "variable", "bool", "bool flag = false;", "真偽の変数", "Boolean variable"));
        out.add(stmt("variable", "variable", "var", "var data = 0;", "型を初期値から決める変数", "Variable typed by its initial value"));
        out.add(stmt("variable", "variable", "HashSet", "var seen = new HashSet<string>();", "重なりのない集まり（Add・Contains・Remove）",
                "Collection without duplicates (Add, Contains, Remove)"));
        out.add(stmt("variable", "variable", "Queue", "var queue = new Queue<int>();", "先に入れたものから取り出す列（Enqueue・Dequeue）",
                "First-in, first-out queue (Enqueue, Dequeue)"));
        out.add(stmt("variable", "variable", "Stack", "var stack = new Stack<int>();", "後に入れたものから取り出す山（Push・Pop）",
                "Last-in, first-out stack (Push, Pop)"));
        out.add(stmt("variable", "variable", "var (a, b)", "var (a, b) = (0, 0);", "タプル・record を分けて変数に入れる",
                "Splits a tuple or record into variables"));
        out.add(stmt("variable", "variable", "const", "const int LIMIT = 10;", "変えない値", "Constant value"));
        out.add(stmt("function", "function", "function", "void helper() {\n}", "関数を作る（引数と戻り値の型を書く）",
                "Defines a function (write the parameter and return types)"));
        out.add(stmt("function", "function", "function → int", "int compute(int x) {\n    return x;\n}", "値を返す関数", "Function returning a value"));
        out.add(stmt("variable", "variable", "property", "int Count { get; set; }", "名前で読み書きする値（クラスの中に置く）",
                "Value read and written by name (place it inside the class)"));
        out.add(stmt("variable", "variable", "property => …", "int Total => 0;", "読むたびに計算する値（クラスの中に置く）",
                "Value computed each time it is read (place it inside the class)"));
        out.add(stmt("function", "class", "record", "record Point(int X, int Y);", "項目をまとめた値の型を作る（クラスの中に置く。new Point(1, 2) で作る）",
                "Declares a type grouping values (place it inside the class; create one with new Point(1, 2))"));
        if (decls.globals().containsKey("Console")) {
            out.add(new Item("console", "call", "Console.WriteLine", "Console.WriteLine(\"\");", null,
                    new Doc("文字を記録に出す（1 行）", "Writes a line to the log"), "void (object? value)"));
            out.add(new Item("console", "call", "Console.Write", "Console.Write(\"\");", null,
                    new Doc("文字を記録に出す（改行しない。次に書く文字は同じ行に続く）", "Writes to the log without ending the line"), "void (object? value)"));
        }
        if (decls.globals().containsKey("Wait")) {
            out.add(new Item("control", "control", "Wait", "Wait(20);", null,
                    new Doc("tick 数だけ待つ（async の関数の中で await する）", "Waits for ticks (await it inside an async function)"), "Task (int ticks)",
                    null, true));
        }
        for (String[] v : new String[][]{{"0", "整数", "Integer"}, {"0.0", "小数", "Decimal"}, {"\"\"", "文字列", "String"},
                {"'a'", "文字 1 つ", "Character"},
                {"(0, 0)", "値の組（タプル）", "Tuple"}, {"true", "真", "True"}, {"false", "偽", "False"}, {"null", "値なし", "No value"},
                {"$\"{0:F1}\"", "数を書式で文字にする（F1 は小数点以下 1 桁、N0 は 3 桁区切り、P0 は %）", "Number as text with a format (F1: one decimal, N0: thousands separators, P0: percent)"},
                {"int.Parse(\"0\")", "文字を整数として読む（読めなければ誤り）", "Reads text as an integer (an error if it is not one)"},
                {"double.Parse(\"0\")", "文字を小数として読む（読めなければ誤り）", "Reads text as a decimal number (an error if it is not one)"}}) {
            out.add(new Item("value", "value", v[0], null, v[0], new Doc(v[1], v[2]), ""));
        }
        for (String[] v : new String[][]{{"a + b", "0 + 0", "足す・つなげる", "Add or concatenate"}, {"a == b", "0 == 0", "等しい", "Equals"},
                {"a < b", "0 < 0", "より小さい", "Less than"}, {"a && b", "true && true", "かつ", "And"},
                {"a || b", "true || true", "または", "Or"}, {"!a", "!true", "でない", "Not"},
                {"a is …", "0 is > 0", "パターンに合うか（is null・is > 0 and < 10・is Mob m）", "Whether the value matches a pattern (is null, is > 0 and < 10, is Mob m)"},
                {"a switch { … }", "0 switch { 0 => \"zero\", _ => \"other\" }", "パターンで値を選ぶ（すべての値を扱う。_ は残りすべて）",
                        "Chooses a value by pattern (must handle every value; _ matches the rest)"},
                {"a with { … }", "value with { X = 0 }", "record の写しを作り、書いた項目だけを変える", "Copies a record, changing only the listed properties"},
                {"a[^1]", "value[^1]", "配列・List・文字列の後ろから 1 番目", "Last element of an array, List or string"},
                {"a[1..3]", "value[1..3]", "1 番目から 3 番目の前までの写し（端は省ける）", "Copy of elements 1 up to, but not including, 3 (either end can be left out)"},
                {"a!", "value!", "null でないとみなす（実行時には確かめない）", "Treats the value as not null (not checked at run time)"},
                {"nameof(a)", "nameof(value)", "名前を文字列にする", "The name as a string"}}) {
            out.add(new Item("operator", "operator", v[0], null, v[1], new Doc(v[2], v[3]), ""));
        }
        return out;
    }

    private static Item stmt(String group, String category, String label, String code, String ja, String en) {
        return new Item(group, category, label, code, null, new Doc(ja, en), "");
    }

    // ==========================================
    // 台帳から
    // ==========================================

    /**
     * 持ち主の書き方。API の入れ物（{@code Http}）はそのまま、型の名前はホストの入口の引数の名前で受ける（{@code Mob} → {@code mob}）。
     */
    private static String receiver(Declarations decls, String owner) {
        if (owner == null || owner.isEmpty()) return "";
        if (decls.globals().get(owner) instanceof com.nishiyu.lunex.script.lang.types.Type.Opaque o && o.isNamespace()) return owner + ".";
        if (decls.globals().get(owner) instanceof com.nishiyu.lunex.script.lang.types.Type.TypeName) return owner + "."; // 台帳の enum
        return Character.toLowerCase(owner.charAt(0)) + owner.substring(1) + ".";
    }

    private static Item event(Declarations decls, ScriptLedger.CatalogEntry e) {
        String[] parts = split(e.qualified());
        List<String> params = e.paramNames();
        String lambdaParams = params.size() == 1 ? params.get(0) : "(" + String.join(", ", params) + ")";
        String target = receiver(decls, parts[0]) + parts[1];
        String code = target + " += " + lambdaParams + " => {\n};";
        return new Item("event", "event", target, code, null, e.doc(), e.signature(), title(e.block()), false);
    }

    private static Item function(Declarations decls, ScriptLedger.CatalogEntry e) {
        List<Diagnostic> diags = new ArrayList<>();
        Ast.TypeNode t = Parser.parseType(e.signature(), true, diags);
        boolean observer = false;
        if (t instanceof Ast.ObservedType o) {
            observer = true;
            t = o.inner;
        }
        if (!(t instanceof Ast.FunctionSig sig) || !diags.isEmpty()) return null;
        String[] parts = split(e.qualified());
        List<String> args = new ArrayList<>();
        for (Ast.TypeMember m : sig.params) {
            if (m.optional || m.rest) continue;
            args.add(placeholder(m.type, m.name));
        }
        String call = receiver(decls, parts[0]) + parts[1] + "(" + String.join(", ", args) + ")";
        boolean task = sig.result instanceof Ast.NamedType r && r.name.equals("Task");
        boolean returnsValue = !(sig.result instanceof Ast.NamedType nt && (nt.name.equals("void") || task && nt.args.isEmpty()));
        String group = parts[0].isEmpty() ? "global" : parts[0];
        return new Item(group, observer ? "operator" : "call", receiver(decls, parts[0]) + parts[1], call + ";", returnsValue ? call : null,
                e.doc(), e.signature(), title(e.block()), task);
    }

    private static Item property(Declarations decls, ScriptLedger.CatalogEntry e) {
        String[] parts = split(e.qualified());
        String code = receiver(decls, parts[0]) + parts[1];
        return new Item(parts[0].isEmpty() ? "global" : parts[0], "variable", code, null, code, e.doc(), e.signature(),
                title(e.block()), false);
    }

    /** {@code Http.Get} → {@code [Http, Get]}、{@code Wait} → {@code ["", Wait]}。 */
    private static String[] split(String qualified) {
        int dot = qualified.lastIndexOf('.');
        return dot < 0 ? new String[]{"", qualified} : new String[]{qualified.substring(0, dot), qualified.substring(dot + 1)};
    }

    // ==========================================
    // 自作ブロック（PK-2）
    // ==========================================

    /** このプログラムの、正しいラベル {@code [Block("…")]} の付いたメソッド（書いた順）。 */
    static List<Item> own(Ast.Program program, String text, CheckResult check, Declarations decls) {
        return methods(program.classDecl(), text, check, decls, "own", null, Doc.EMPTY);
    }

    /**
     * 補助クラスのファイル {@code file} の自作ブロックのうち、ほかのファイルから使えるもの（PC-7c）。見出しの分類はクラスの名前。
     * このホストで検査して誤りのある補助クラスは、使うとプログラムが動かなくなるので出さない。
     *
     * @param files 同じワークスペースのファイル（{@code file} が使う補助クラスを探す）
     */
    static List<Item> shared(Source file, List<Source> files, Declarations decls) {
        if (!file.text().contains("[")) return List.of();
        Parser.Result parsed = Parser.parse(file);
        Ast.ClassDecl c = parsed.program().classDecl();
        if (parsed.hasErrors() || !LunexScript.isLibrary(parsed) || c.members.stream().noneMatch(s -> s instanceof Ast.FunctionDecl f && f.block != null)) return List.of();
        LunexScript.Analysis a = LunexScript.analyzeFile(parsed, true, files, decls);
        if (a.hasErrors()) return List.of();
        String name = c.name.name;
        return List.copyOf(methods(c, file.text(), a.check(), decls, name, name,
                Doc.of("補助クラス " + name + "（" + file.name() + "）", "Helper class " + name + " (" + file.name() + ")")));
    }

    /** {@code library} は補助クラスの名前（開いているファイルのものなら null）。補助クラスなら、ほかのファイルから見えるものだけ。 */
    private static List<Item> methods(Ast.ClassDecl c, String text, CheckResult check, Declarations decls, String group, String library, Doc doc) {
        List<Item> out = new ArrayList<>();
        if (c == null) return out;
        for (Ast.Stmt s : c.members) {
            if (!(s instanceof Ast.FunctionDecl f) || f.block == null || f.name.name.equals(Declarations.ENTRY_NAME)) continue;
            if (library != null && !Ast.has(f.modifiers, Ast.Modifier.PUBLIC) && !Ast.has(f.modifiers, Ast.Modifier.INTERNAL)) continue;
            BlockForm form = BlockForm.ofMethod(f, text, new ArrayList<>());
            if (form == null) continue;
            Type.Function type = check.resolutions().get(f.name) instanceof Symbol sym && sym.type() instanceof Type.Function t ? t : null;
            List<String> args = new ArrayList<>();
            for (int i = 0; i < f.params.size(); i++) {
                Ast.Param p = f.params.get(i);
                if (p.defaultValue == null) args.add(argument(p, type == null ? null : type.params().get(i).type(), decls));
            }
            String name = library == null ? f.name.name : library + "." + f.name.name;
            String call = name + "(" + String.join(", ", args) + ")";
            String signature = text.substring(f.returnType.span().start(), f.returnType.span().end()) + " "
                    + form.args().stream().map(a -> a.type() + " " + a.name() + (a.defaultValue() == null ? "" : " = " + a.defaultValue()))
                    .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
            out.add(new Item(group, "call", name, call + ";", form.shape() == BlockForm.Shape.STATEMENT ? null : call, doc, signature,
                    title(form), form.awaitable()));
        }
        return out;
    }

    /** 自作ブロックの引数に置く値。入口と同じ型（{@code Mob}）なら入口の引数、enum なら最初の項目。 */
    private static String argument(Ast.Param p, Type type, Declarations decls) {
        if (type instanceof Type.EnumType e && !e.members().isEmpty()) return e.name() + "." + e.members().keySet().iterator().next();
        if (type != null && decls.entry() != null) {
            for (Type.Param q : decls.entry().params()) if (q.type().equals(type)) return q.name();
        }
        return placeholder(p.type, p.name.name);
    }

    /** 型に合う値。決められなければ引数の名前（未宣言の名前として診断が付く）。 */
    static String placeholder(Ast.TypeNode type, String name) {
        return switch (type) {
            case Ast.NullableType n -> "null";
            case Ast.ArrayType a -> "[]";
            case Ast.LiteralType l -> Formatter.quote(l.value);
            case Ast.NamedType n -> switch (n.name) {
                case "int" -> "0";
                case "double" -> "0.0";
                case "string" -> "\"\"";
                case "char" -> "'a'";
                case "bool" -> "false";
                case "dynamic" -> "null";
                case "Dictionary", "List", "HashSet", "Queue", "Stack", "StringBuilder" -> "new()";
                case "Action", "Func" -> {
                    int arity = n.args.size() - (n.name.equals("Func") ? 1 : 0);
                    List<String> ps = new ArrayList<>();
                    for (int i = 0; i < arity; i++) ps.add(arity == 1 ? "x" : "x" + (i + 1));
                    String head = arity == 1 ? ps.get(0) : "(" + String.join(", ", ps) + ")";
                    if (n.name.equals("Action")) yield head + " => {\n}";
                    yield head + " => " + placeholder(n.args.get(n.args.size() - 1), "value");
                }
                default -> name;
            };
            default -> name;
        };
    }

    /** 試験用: 文字の小文字の検索語。 */
    static String searchText(Item i) {
        return (i.label() + " " + i.heading(true) + " " + i.heading(false) + " " + i.group() + " " + i.doc().ja() + " " + i.doc().en()).toLowerCase(Locale.ROOT);
    }
}
