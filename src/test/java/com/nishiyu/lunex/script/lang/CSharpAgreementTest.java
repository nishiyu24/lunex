package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.CSharpStubs;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lunex の検査器と C# のコンパイラが、同じプログラムを同じく通す・止めることを確かめる（PC-3）。
 * C# の設定は {@link DotNet}（.NET 10、Nullable=enable、null 許容の警告を誤りにする）。
 *
 * <ul>
 *   <li>{@link #BOTH_ACCEPT}: どちらも通す</li>
 *   <li>{@link #BOTH_REJECT}: どちらも誤り（Lunex だけが通すと、C# でないプログラムが動いてしまう）</li>
 *   <li>{@link #SUBSET}: C# では書けるが Lunex にはない書き方（部分集合の外。Lunex は誤りにする）。ここに足すのは、
 *       意図して入れていない機能だけ</li>
 * </ul>
 */
class CSharpAgreementTest {

    /** マシンの {@code void Main()} の本体。 */
    static final List<String> BOTH_ACCEPT = List.of(
            "int z = 1; Func<int, int> h = z => z; Console.WriteLine(h(z));",
            "Console.WriteLine(Sq(2)); int Sq(int v) => v * v;",
            "var e = Direction.Up; Console.WriteLine(e == null);",
            "dynamic d = 1; Console.WriteLine(d.Foo);",
            "while (true) { } Console.WriteLine(1);",
            "Console.WriteLine(1 + 2 + \"a\" + 1 + 2);",
            "Console.WriteLine(10 / 4);",
            "Console.WriteLine(\"a\" == null);",
            "string s = $\"{{}}\"; Console.WriteLine(s);",
            "int x = 0; x++; ++x; x--; Console.WriteLine(x);",
            "int x = 08;",
            "double d = 1_000.5; Console.WriteLine(d);",
            "int h = 0xFF; Console.WriteLine(h);",
            "Console.WriteLine(\"a\\u0041\");",
            "string s = \"x\"; s += 1;",
            "int x = 1; x <<= 33; Console.WriteLine(x);",
            "int x = 1; switch (x) { case 1: case 2: Console.WriteLine(1); break; default: break; }",
            "int x = 1; Console.WriteLine(x == 1 ? \"a\" : 2);",
            "Console.WriteLine(true ? 1 : 2.5);",
            "int? n = 1; Console.WriteLine(n ?? 2);",
            "string? s = null; Console.WriteLine(s?.Length);",
            "Console.WriteLine(Math.PI);",
            "Console.WriteLine(Random.Shared.Next(3));",
            "const double D = 1; double x = D / 0; Console.WriteLine(x);",
            "int x = (int)1e9; Console.WriteLine(x);",
            "int x = -2147483648 % -1;",
            "int x = 1 << 40; Console.WriteLine(x);",
            "List<int> l = [1]; foreach (var v in l) { Action a = () => { int w = v; }; }",
            "int z = 1; Func<int, int> h = x => { int z = x; return z; };",
            "int z = 1; void L() { int z = 2; } L();",
            "int z = 1; void L(int z) { } L(2);",
            "Func<int, int> h = z => z; int z = 1;",
            "int z = 1; Action a = () => { for (int z = 0; z < 1; z++) { } };",
            "Console.WriteLine(1e308 * 10);",
            "double d = 1e308; Console.WriteLine(d);");

    static final List<String> BOTH_REJECT = List.of(
            "int x = 2147483647 + 1;",
            "int x = 1 / 0;",
            "int x; Console.WriteLine(x);",
            "int x = 1; int x = 2;",
            "return 1;",
            "switch (1) { case 1: Console.WriteLine(1); case 2: break; }",
            "if (true) int y = 1;",
            "Console.WriteLine(1 == \"a\");",
            "int i = 1.5;",
            "bool b = 1;",
            "{ int a = 1; } int a = 2;",
            "for (int i = 0; i < 3; i++) { } Console.WriteLine(i);",
            "const int c = 1; c = 2;",
            "List<int> l = [1]; foreach (var v in l) v = 2;",
            "int F(bool b) { if (b) return 1; } Console.WriteLine(F(true));",
            "int x = 1; x;",
            "await Wait(1);",
            "int? n = null; int m = n;",
            "double d = 1; int k = d;",
            "int[] arr = [1, 2]; arr.Length = 3;",
            "var q = new Pos(1, 2);",
            "int x = 0; x += 1.5;",
            "int x = 0; x = x + 1.5;",
            "int x = 1; if (x = 2) { }",
            "string s = null; Console.WriteLine(s.Length);",
            "Console.WriteLine(-2147483648 / -1);",
            "var xs = new List<int>(); xs.Add(\"a\");",
            "Func<int> f = () => { };",
            "Action a = () => 1;",
            "void G() { return 1; }",
            "Console.WriteLine(1e400);",
            "int x = 3000000000;",
            "int x = 1; switch (x) { case 1: break; case 1: break; }",
            "if (1) { }",
            "const int A = 2147483647; int x = A + 1;",
            "const int A = 1; const int B = A - 1; int x = 5 / B;",
            "int x = (int)1e20;",
            "int x = (int)(0.0 / 0);",
            "int x = 65536 * 65536;",
            "int x = -(-2147483648);",
            "const int A = 1; int x = 1; switch (x) { case A: break; case 1: break; }",
            "string s = \"a\"; switch (s) { case \"a\": break; case \"a\": break; }",
            "double d = 1; switch (d) { case 1: break; case 1.0: break; }",
            "string? s = null; switch (s) { case null: break; case null: break; }",
            "while (true) int y = 1;",
            "for (;;) var y = 1;",
            "if (true) { } else int y = 1;",
            "if (true) void L() { }",
            "List<int> l = [1]; foreach (var v in l) v++;",
            "List<int> l = [1]; foreach (int v in l) { v += 1; }",
            "Action a = () => { int q = 1; { int q = 2; } };");

    static final List<String> SUBSET = List.of(
            "long l = 1; Console.WriteLine(l);",
            "Pos p = new Pos(1, 2, 3) { X = 5 };",
            "Pos p = new Pos(1, 2, 3); var q = p with { X = 5 }; Console.WriteLine(q);",
            "Console.WriteLine($\"{1.5:F2}\");",
            "byte b = 1;",
            "char c = 'a';",
            "string s = \"a\"; Console.WriteLine(s[0]);",
            "object o = 1; Console.WriteLine(o);",
            "int x = 1; Console.WriteLine(x is int);",
            "var t = (1, 2);",
            "int x = 5; x = x switch { 1 => 2, _ => 3 };",
            "int x = int.MaxValue;",
            "uint u = 1;",
            "float f = 1.5f;",
            "Console.WriteLine(1.5m);",
            "Console.WriteLine(@\"a\\b\");",
            "Console.WriteLine(\"\"\"raw\"\"\");",
            "List<int> l = [1, 2]; Console.WriteLine(l[^1]);",
            "List<int> l = [1, 2]; Console.WriteLine(l[0..1]);",
            "label: Console.WriteLine(1);",
            "try { } catch { }",
            "throw new Exception(\"x\");",
            "int x = default;",
            "var x = default(int);",
            "Console.WriteLine(nameof(Console));",
            "int? n = 1; Console.WriteLine(n.Value);",
            "string? s = null; Console.WriteLine(s!.Length);",
            "List<int> xs = [1]; Console.WriteLine(xs.Count());",
            "Console.WriteLine(int.Parse(\"1\"));");

    @Test
    void lunexAndCSharpAgree() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        ScriptLedger ledger = ScriptLedger.fromRegistries();
        Declarations decls = ledger.declarations(ledger.full(HostKind.MACHINE));
        Map<String, String> common = new LinkedHashMap<>();
        common.put("GlobalUsings.cs", "global using System;\nglobal using System.Collections.Generic;\nglobal using System.Linq;\n"
                + "global using System.Threading.Tasks;\n");
        common.put("LunexApi.cs", CSharpStubs.generate(ledger, ""));
        List<String> all = new ArrayList<>();
        all.addAll(BOTH_ACCEPT);
        all.addAll(BOTH_REJECT);
        all.addAll(SUBSET);
        Map<String, String> each = new LinkedHashMap<>();
        List<List<String>> lunex = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            String program = "public class Program : MachineScript {\npublic override void Main() {\n" + all.get(i) + "\n}\n}\n";
            each.put("S" + i + ".cs", "#nullable enable\nnamespace S" + i + "\n{\nusing " + CSharpStubs.namespaceOf(HostKind.MACHINE) + ";\n"
                    + program + "}\n");
            List<String> codes = new ArrayList<>();
            for (Diagnostic d : LunexScript.analyze(program, decls).diagnostics()) if (d.isError()) codes.add(d.code().id());
            lunex.add(codes);
        }
        Map<String, Set<String>> csharp = DotNet.errorsPerFile(DotNet.workDir("agreement"), common, each);
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            boolean lunexOk = lunex.get(i).isEmpty();
            boolean csOk = csharp.get("S" + i + ".cs").isEmpty();
            boolean expectLunex = i < BOTH_ACCEPT.size();
            boolean expectCs = i < BOTH_ACCEPT.size() || i >= BOTH_ACCEPT.size() + BOTH_REJECT.size();
            if (lunexOk != expectLunex || csOk != expectCs) {
                wrong.add(all.get(i) + "\n    Lunex: " + (lunexOk ? "通す" : lunex.get(i)) + "  C#: " + (csOk ? "通す" : csharp.get("S" + i + ".cs")));
            }
        }
        assertEquals(List.of(), wrong, "Lunex と C# の判断が表と違う");
    }
}
