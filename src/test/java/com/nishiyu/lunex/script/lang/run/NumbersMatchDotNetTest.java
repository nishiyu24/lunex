package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.DotNet;
import com.nishiyu.lunex.script.lang.types.NumberFormat;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-6f: 数の書式・{@code int.Parse}・{@code double.Parse}・{@code string.Format} の結果を、境界の値と乱数（種は固定）で .NET 10 と 1 件ずつ比べる。
 * Lunex が「使えない」とする書式（{@link NumberFormat.Validity#UNSUPPORTED}）だけは比べず、数を確かめる。
 */
class NumbersMatchDotNetTest {

    private static final String READER = """
            using System;
            using System.IO;
            using System.Text;
            public static class Runner {
                static string Hex(string s) => "=" + Convert.ToHexString(Encoding.BigEndianUnicode.GetBytes(s));
                static string Text(string hex) => Encoding.BigEndianUnicode.GetString(Convert.FromHexString(hex.Substring(1)));
                static string Bits(double d) => "=" + (double.IsNaN(d) ? "NaN" : BitConverter.DoubleToInt64Bits(d).ToString());
                static string Run(Func<string> f) {
                    try { return f(); } catch (FormatException) { return "format"; } catch (OverflowException) { return "overflow"; }
                }
                public static void Main() {
                    var sb = new StringBuilder();
                    foreach (string line in File.ReadAllLines("cases.txt")) {
                        string[] p = line.Split(' ');
                        sb.Append(Run(() => p[0] switch {
                            "double" => Hex(BitConverter.Int64BitsToDouble(long.Parse(p[1])).ToString(Text(p[2]))),
                            "int" => Hex(int.Parse(p[1]).ToString(Text(p[2]))),
                            "parse-int" => int.TryParse(Text(p[1]), out int n) ? "=" + n : Run(() => "?" + int.Parse(Text(p[1]))),
                            "parse-double" => double.TryParse(Text(p[1]), out double d) ? Bits(d) : Run(() => "?" + double.Parse(Text(p[1]))),
                            "format" => Hex(string.Format(Text(p[1]), 1234.5, "ab", null)),
                            _ => throw new InvalidOperationException(line)
                        })).Append('\\n');
                    }
                    File.WriteAllText("results.txt", sb.ToString());
                }
            }
            """;

    private static String hex(String s) {
        return "=" + java.util.HexFormat.of().withUpperCase().formatHex(s.getBytes(StandardCharsets.UTF_16BE));
    }

    private static List<String> formats() {
        List<String> out = new ArrayList<>(List.of("", "F2 ", " F2", "0.00", "#,##0", "é", "F-1", "F1.5", "f02", "D05", "f0000000001", "ı", "ſ"));
        for (char c = 'A'; c <= 'Z'; c++) {
            for (String digits : new String[]{"", "0", "1", "5"}) {
                out.add(c + digits);
                out.add(Character.toLowerCase(c) + digits);
            }
        }
        for (String c : new String[]{"F", "N", "P", "E", "D", "X"}) for (String d : new String[]{"2", "3", "8", "15", "16", "17", "20", "99", "100", "999999999", "1000000000"}) out.add(c + d);
        out.removeIf(f -> f.length() > 4 && f.endsWith("999999999")); // .NET が 1GB の文字を作る
        return out;
    }

    private static List<Double> doubles() {
        List<Double> out = new ArrayList<>(List.of(0.0, -0.0, 1.0, -1.0, 0.5, 1.5, 2.5, 0.05, 0.25, 0.125, 0.375, 0.005, 1.005, 2.675, 0.12345, 9.5, 99.5, 999.5,
                9.995, 999.995, 999999.5, 0.0005, -0.001, -0.004, -0.005, 1234565.0, 1234575.0, 1e15, 1e16, 1e17, 1e21, 1e22, 1e23, 123456789.125, 1e-5, 0.0001, 0.00012345,
                Double.MIN_VALUE, Double.MIN_NORMAL, Double.MAX_VALUE, -Double.MAX_VALUE, Math.PI, Math.E, 1.0 / 3, 2.0 / 3, 0.1, 0.2, 0.3, 4.35, 1.45,
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 2147483647.0, -2147483648.0, 9007199254740993.0));
        Random r = new Random(6);
        for (int i = 0; i < 60; i++) out.add(Double.longBitsToDouble(r.nextLong()));
        for (int i = 0; i < 60; i++) out.add((r.nextInt(200001) - 100000) / 8.0);
        for (int i = 0; i < 60; i++) out.add((r.nextInt(2000001) - 1000000) / 1000.0);
        return out;
    }

    private static List<Integer> ints() {
        List<Integer> out = new ArrayList<>(List.of(0, 1, -1, 5, 9, 10, 15, 25, 99, 100, 999, 1000, -1000, 1234565, 1234575, -1234565, 9999995, 255, 256, -255,
                Integer.MAX_VALUE, Integer.MIN_VALUE, 1000000));
        Random r = new Random(7);
        for (int i = 0; i < 40; i++) out.add(r.nextInt());
        return out;
    }

    private static List<String> random(long seed, String alphabet, int count, int max) {
        Random r = new Random(seed);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            StringBuilder sb = new StringBuilder();
            int n = r.nextInt(max + 1);
            for (int k = 0; k < n; k++) sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
            out.add(sb.toString());
        }
        return out;
    }

    private static List<String> numbers() {
        List<String> out = new ArrayList<>(List.of("", " ", "0", "-0", "+0", "5", " 5 ", "+5", "- 5", "5-", "5\0", "5\0\0", "5\0 ", "5 \0", "\u00a05", "5\u3000", "\t\n5\u000b\f\r", "\u00855",
                "2147483647", "2147483648", "-2147483648", "-2147483649", "99999999999999999999", "99999999999999999999x", "-99999999999999999999 ", "00000000000000000005",
                "0x1F", "1,000", "1,,2", ",1", "1,", "-1,234.5", "1.,5", "1.5,", "5.0", "5.", ".5", ".", "-.", "-.5e-1", "\u0665", "\u22125", "(5)", "$5", "5%", "1_000",
                "1e5", "1E+5", "1e-5", "1e", "1e+", "e5", "1 e5", "1e 5", "1e5.5", "1e999", "-1e999", "1e-999", "-1e-999", "1e99999999999", "1e-99999999999", "0e99999999999", "1,2e3",
                "NaN", "nan", "-NaN", "+NaN", "NaNx", "Infinity", "infinity", "-Infinity", "+INFINITY", "- Infinity", " Infinity ", "\u00a0Infinity\u3000", "Infinity\0", "Inf", "\u221e", "-\u221e",
                "\u0131nfinity", "\u0130nfinity", "\u2212Infinity", "+-1", "--1", "1.2.3", "1d", "1f", "true",
                "9007199254740993", "9007199254740992.9999999999", "0.1", "0.30000000000000004", "1.7976931348623157e308", "1.7976931348623159e308", "4.9e-324", "2.4703282292062327e-324",
                "2.4703282292062328e-324", "2.2250738585072011e-308", "123456789012345678901234567890", "0." + "0".repeat(400) + "1e400", "1" + "0".repeat(400) + "e-400", "0".repeat(900) + "7"));
        out.addAll(random(8, " +-0123456789.,eE\0", 4000, 7));
        out.addAll(random(9, "0123456789", 300, 24));
        Random r = new Random(10);
        for (int i = 0; i < 600; i++) out.add(Double.toString(Double.longBitsToDouble(r.nextLong())));
        return out;
    }

    private static List<String> composites() {
        List<String> out = new ArrayList<>(List.of("", "x", "{0}", "{0}{1}{2}", "{0:F1}", "{{{0:F1}}}", "{0,10}|", "{0,-10}|", "{0,10:N0}|", "{1,5}|{1,-5}|{2,3}|", "{1:F1}{2:F1}", "{{", "}}", "{{}}", "{", "}",
                "{}", "{0", "{0 }", "{ 0}", "{0 , 5 }|", "{0, -5}|", "{0,- 5}", "{0,-}", "{0,}", "{0:}", "{3}", "{99999}", "{999999}", "{1000000}", "{-1}", "{0:{}", "{0:{{}", "{0:F1}}", "{0:F1}}}", "{0:F1", "{a}", "{0,5 F}",
                "{0,1000000}", "{0:D}", "{0:Q}", "{00}", "{01}|", "{0,05}|", "{\t0}", "{0\t}", "{0;F1}", "{1:Q}", "{0:e2}"));
        out.addAll(random(11, "{}{}0123,,:-F5 x", 6000, 9));
        return out;
    }

    private static String lunex(java.util.function.Supplier<String> f) {
        try {
            return f.get();
        } catch (ScriptError e) {
            return switch (e.code()) {
                case INVALID_FORMAT, COMPOSITE_FORMAT, FORMAT_INDEX, INVALID_NUMBER -> "format";
                case OVERFLOW -> "overflow";
                case FORMAT_NOT_SUPPORTED -> "unsupported";
                default -> throw e;
            };
        }
    }

    private static String status(NumberParser.Status s, String value) {
        return switch (s) {
            case OK -> value;
            case FORMAT -> "format";
            case OVERFLOW -> "overflow";
        };
    }

    @Test
    void everyResultIsTheSameAsDotNet() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        List<String> cases = new ArrayList<>();
        List<String> actual = new ArrayList<>();
        List<String> shown = new ArrayList<>();
        for (String f : formats()) {
            for (double d : doubles()) {
                cases.add("double " + Double.doubleToRawLongBits(d) + " " + hex(f));
                actual.add(lunex(() -> hex(Formats.number(d, f))));
                shown.add(d + " " + f);
            }
            for (int n : ints()) {
                cases.add("int " + n + " " + hex(f));
                actual.add(lunex(() -> hex(Formats.number(n, f))));
                shown.add(n + " " + f);
            }
        }
        for (String s : numbers()) {
            int[] n = new int[1];
            cases.add("parse-int " + hex(s));
            actual.add(status(NumberParser.parseInt(s, n), "=" + n[0]));
            double[] d = new double[1];
            cases.add("parse-double " + hex(s));
            NumberParser.Status st = NumberParser.parseDouble(s, d);
            actual.add(status(st, "=" + (Double.isNaN(d[0]) ? "NaN" : String.valueOf(Double.doubleToRawLongBits(d[0])))));
            shown.add("int [" + s + "]");
            shown.add("double [" + s + "]");
        }
        for (String s : composites()) {
            cases.add("format " + hex(s));
            actual.add(lunex(() -> hex(Formats.composite(s, new Object[]{1234.5, "ab", null}, 1 << 22))));
            shown.add("Format [" + s + "]");
        }

        var dir = DotNet.workDir("numbers");
        DotNet.Result built = DotNet.build(dir, "Exe", Map.of("Program.cs", READER));
        assertTrue(built.ok(), () -> String.join("\n", built.errors()));
        Files.write(dir.resolve("cases.txt"), cases);
        DotNet.Result ran = DotNet.run(dir);
        assertTrue(ran.ok(), ran.output());
        List<String> expected = Files.readAllLines(dir.resolve("results.txt"));
        assertEquals(cases.size(), expected.size());
        List<String> wrong = new ArrayList<>();
        int unsupported = 0;
        for (int i = 0; i < cases.size(); i++) {
            if (actual.get(i).equals("unsupported")) {
                unsupported++;
                continue;
            }
            if (!expected.get(i).equals(actual.get(i))) wrong.add(shown.get(i) + ": .NET " + text(expected.get(i)) + " / Lunex " + text(actual.get(i)));
        }
        assertEquals(List.of(), wrong.stream().limit(60).toList(), wrong.size() + " / " + cases.size());
        assertTrue(cases.size() - unsupported > 40_000, cases.size() + " - " + unsupported);
    }

    private static String text(String r) {
        if (!r.startsWith("=") || r.length() % 4 != 1) return r;
        try {
            return "[" + new String(java.util.HexFormat.of().parseHex(r.substring(1)), StandardCharsets.UTF_16BE) + "]";
        } catch (IllegalArgumentException e) {
            return r;
        }
    }
}
