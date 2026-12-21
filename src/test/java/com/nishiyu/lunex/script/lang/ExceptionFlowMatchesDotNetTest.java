package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.run.Limits;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PC-6g: {@code try}・{@code catch}・{@code when}・{@code finally}・{@code throw}・{@code break}・{@code continue}・{@code return}・{@code await}・
 * LINQ を乱数で入れ子にした関数を作り、出力（どの順に何を通ったか）を .NET と比べる。種は固定（失敗したら同じプログラムで調べられる）。
 * 一部は、3 命令ごとの中断と保存・復元をはさんでも同じ出力になることも確かめる。
 */
class ExceptionFlowMatchesDotNetTest {

    private static final int PROGRAMS = 100;
    private static final int SLICED = 12;
    private static final String[] TYPES = {"Exception", "FormatException", "InvalidOperationException", "ArithmeticException", "DivideByZeroException", "SystemException"};
    private static final String[] THROWN = {"DivideByZeroException", "FormatException", "InvalidOperationException", "ArithmeticException", "Exception"};

    private Random random;
    private int id;
    private int variables;
    private boolean async;

    /** 文を書く場所。{@code loop}: 抜けられるくり返しの中、{@code inFinally}: return を書けない、{@code inCatch}: {@code throw;} を書ける、{@code error}: 見える例外の変数。 */
    private record Place(boolean loop, boolean inFinally, boolean inCatch, String error) {
        Place looping() {
            return new Place(true, inFinally, inCatch, error);
        }
    }

    private String created() {
        return "new " + THROWN[random.nextInt(THROWN.length)] + "(\"m" + id++ + "\")";
    }

    private String condition() {
        return switch (random.nextInt(5)) {
            case 0 -> "n % 2 == 0";
            case 1 -> "n % 3 == 1";
            case 2 -> "C(" + id++ + ", n > " + random.nextInt(12) + ")";
            case 3 -> "n < " + random.nextInt(10);
            default -> "k == " + random.nextInt(3);
        };
    }

    private String statement(int depth, Place p) {
        switch (random.nextInt(depth <= 0 ? 9 : 17)) {
            case 0, 1 -> {
                return "P($\"" + id++ + " {n}\");";
            }
            case 2 -> {
                return "n += " + (1 + random.nextInt(3)) + ";";
            }
            case 3 -> {
                return "if (" + condition() + ") throw " + created() + ";";
            }
            case 4 -> {
                return "if (" + condition() + ") " + (p.inFinally ? "n++;" : "return R(" + id++ + ", n);");
            }
            case 5 -> {
                return p.loop ? "if (" + condition() + ") " + (random.nextBoolean() ? "break;" : "continue;") : "n++;";
            }
            case 6 -> {
                return p.inCatch ? "if (" + condition() + ") throw;" : "n += Z(n);";
            }
            case 7 -> {
                return async && random.nextBoolean() ? "await Wait(1);" : "n += Z(n % 4);";
            }
            case 8 -> {
                return p.error == null ? "P($\"" + id++ + "\");"
                        : "if (" + condition() + ") throw new Exception(\"w\" + " + p.error + ".Message, " + p.error + ");";
            }
            case 9, 10 -> {
                String v = "i" + variables++;
                return "for (int " + v + " = 0; " + v + " < 3; " + v + "++) { " + block(depth - 1, p.looping()) + " }";
            }
            case 11 -> {
                String v = "x" + variables++;
                return "foreach (var " + v + " in new List<int>([1, 2, 3]).Where(q => q + Z(q) != " + random.nextInt(4) + ")) { n += " + v + "; "
                        + block(depth - 1, p.looping()) + " }";
            }
            default -> {
                return tryStatement(depth, p);
            }
        }
    }

    private String tryStatement(int depth, Place p) {
        StringBuilder s = new StringBuilder("try { " + block(depth - 1, p) + " }");
        List<String> taken = new ArrayList<>(); // 前の catch（when なし）が受ける型。C# と同じく、受け尽くした型は書けない
        int catches = random.nextInt(3);
        int written = 0;
        for (int i = 0; i < catches; i++) {
            String t = TYPES[random.nextInt(TYPES.length)];
            if (taken.contains("Exception") || taken.contains("SystemException") && !t.equals("Exception")
                    || taken.contains("ArithmeticException") && t.equals("DivideByZeroException") || taken.contains(t)) {
                continue;
            }
            String v = "e" + variables++;
            s.append(" catch (").append(t).append(' ').append(v).append(')');
            if (random.nextInt(3) == 0) s.append(" when (").append(random.nextInt(4) == 0 ? "Z(n % 3) > 0 || " : "").append(condition()).append(')');
            else taken.add(t);
            s.append(" { P(").append(v).append(".Message); ").append(block(depth - 1, new Place(p.loop, p.inFinally, true, v))).append(" }");
            written++;
        }
        if (written == 0 || random.nextBoolean()) s.append(" finally { ").append(block(depth - 1, new Place(false, true, false, null))).append(" }");
        return s.toString();
    }

    private String block(int depth, Place p) {
        StringBuilder s = new StringBuilder();
        int n = 1 + random.nextInt(3);
        for (int i = 0; i < n; i++) s.append(i == 0 ? "" : " ").append(statement(depth, p));
        return s.toString();
    }

    private String program(long seed) {
        random = new Random(seed);
        id = 0;
        variables = 0;
        async = seed % 2 == 0;
        StringBuilder m = new StringBuilder("""
                void P(string s) { Console.WriteLine(s); }
                bool C(int i, bool b) { P($"c{i} {b}"); return b; }
                int R(int i, int v) { P($"r{i} {v}"); return v; }
                int Z(int v) { if (v == 3) throw new FormatException("z"); return v % 2; }
                """);
        String call = async ? "await F" : "F";
        for (int f = 0; f < 3; f++) {
            m.append(async ? "async Task<int>" : "int").append(" F").append(f).append("(int k) { int n = k; ")
                    .append(block(4, new Place(false, false, false, null))).append(" return n; }\n");
        }
        m.append(async ? "async Task" : "void").append(" Run() { for (int f = 0; f < 3; f++) for (int k = 0; k < 4; k++) { P($\"-- {f} {k}\"); try { int v = f switch { 0 => ")
                .append(call).append("0(k), 1 => ").append(call).append("1(k), _ => ").append(call)
                .append("2(k) }; P($\"= {v}\"); } catch (Exception e) { P($\"! {e.Message} {e.InnerException?.Message}\"); } } }\n@@\nRun();");
        return m.toString();
    }

    @Test
    void generatedProgramsPrintTheSameAsDotNet() throws IOException {
        List<String> cases = new ArrayList<>();
        for (int i = 0; i < PROGRAMS; i++) cases.add(program(7000 + i));
        for (String c : cases.subList(0, SLICED)) {
            String src = CSharpAgreementTest.program(c);
            ScriptRunner whole = ScriptRunner.start(src);
            whole.ticks(2000);
            assertEquals(List.of(), whole.errorIds(), src);
            ScriptRunner sliced = ScriptRunner.start(src, Limits.DEFAULT.withTaskBudget(3).withInstanceBudget(3));
            for (int t = 0; t < 12_000 && sliced.logs.size() < whole.logs.size(); t++) {
                sliced.ticks(1);
                if (t % 3 == 0) sliced.saveAndRestore();
            }
            assertEquals(whole.logs, sliced.logs, src);
        }
        CSharpRunTest.assertSameAsDotNet(cases, "exceptionflow");
    }
}
