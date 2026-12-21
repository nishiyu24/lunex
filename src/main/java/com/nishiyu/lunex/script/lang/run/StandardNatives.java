package com.nishiyu.lunex.script.lang.run;

/**
 * 言語の標準の関数（{@code Console}・{@code Json}・{@code Math}・{@code Random}・{@code Array}・{@code string}・{@code Wait}）。
 * 宣言は {@code StandardLibrary}。PC-2 から C# と同じ名前・結果（{@code Math.Floor} は double、{@code Math.Round} は偶数への丸め）。
 *
 * <p>{@code Array} のうち関数を要素ごとに呼ぶもの（{@code Exists}・{@code ConvertAll} など）は、途中で予算が切れても続きから動かせるよう
 * 実行器が枠（{@link Fiber.LoopFrame}）で動かす。ここでは名前だけを結び付ける（宣言の過不足の検査のため）。
 */
final class StandardNatives {

    /** 実行器が枠で動かす {@code Array} の関数。 */
    static final java.util.Set<String> ARRAY_LOOPS = java.util.Set.of("Exists", "TrueForAll", "FindIndex", "FindAll", "ConvertAll", "ForEach");

    private StandardNatives() {
    }

    static void install(Natives.Builder b) {
        b.function("Console", "WriteLine", c -> {
            c.instance().writeLine(c.argCount() == 0 ? "" : Values.text(c.arg(0)));
            return null;
        });
        b.function("Console", "Write", c -> {
            c.instance().write(Values.text(c.arg(0)));
            return null;
        });
        b.function("Json", "Parse", c -> {
            String text = c.stringArg(0);
            c.charge(text.length() / 32);
            return Json.parse(text, c.instance().limits());
        });
        b.function("Json", "Stringify", c -> {
            String s = Values.toJsonText(c.arg(0));
            c.charge(s.length() / 32);
            c.instance().checkString(s);
            return s;
        });
        b.property("Math", "PI", c -> Math.PI);
        b.property("Math", "E", c -> Math.E);
        b.function("Math", "Abs", c -> {
            if (c.arg(0) instanceof Integer i) {
                if (i == Integer.MIN_VALUE) throw new ScriptError(RuntimeCode.OVERFLOW, "Math.Abs");
                return Math.abs(i);
            }
            return Math.abs(c.doubleArg(0));
        });
        b.function("Math", "Sign", c -> {
            if (c.arg(0) instanceof Integer i) return Integer.signum(i);
            double d = c.doubleArg(0);
            // C# の Math.Sign(double.NaN) は ArithmeticException
            if (Double.isNaN(d)) throw new ScriptError(RuntimeCode.INVALID_ARGUMENT, "Math.Sign", "NaN has no sign").as("ArithmeticException");
            return (int) Math.signum(d);
        });
        b.function("Math", "Min", c -> c.arg(0) instanceof Integer x && c.arg(1) instanceof Integer y
                ? (Object) Math.min(x, y) : (Object) Math.min(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "Max", c -> c.arg(0) instanceof Integer x && c.arg(1) instanceof Integer y
                ? (Object) Math.max(x, y) : (Object) Math.max(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "Clamp", c -> {
            if (c.arg(0) instanceof Integer v && c.arg(1) instanceof Integer min && c.arg(2) instanceof Integer max) {
                if (min > max) throw new ScriptError(RuntimeCode.INVALID_ARGUMENT, "Math.Clamp", min + " > " + max);
                return Math.max(min, Math.min(max, v));
            }
            double v = c.doubleArg(0), min = c.doubleArg(1), max = c.doubleArg(2);
            if (min > max) throw new ScriptError(RuntimeCode.INVALID_ARGUMENT, "Math.Clamp", Values.formatDouble(min) + " > " + Values.formatDouble(max));
            if (Double.isNaN(v)) return v;
            return v < min ? min : v > max ? max : v;
        });
        b.function("Math", "Floor", c -> Math.floor(c.doubleArg(0)));
        b.function("Math", "Ceiling", c -> Math.ceil(c.doubleArg(0)));
        b.function("Math", "Round", c -> Math.rint(c.doubleArg(0)));
        b.function("Math", "Truncate", c -> {
            double d = c.doubleArg(0);
            return d < 0 ? Math.ceil(d) : Math.floor(d);
        });
        b.function("Math", "Sqrt", c -> Math.sqrt(c.doubleArg(0)));
        b.function("Math", "Sin", c -> Math.sin(c.doubleArg(0)));
        b.function("Math", "Cos", c -> Math.cos(c.doubleArg(0)));
        b.function("Math", "Tan", c -> Math.tan(c.doubleArg(0)));
        b.function("Math", "Asin", c -> Math.asin(c.doubleArg(0)));
        b.function("Math", "Acos", c -> Math.acos(c.doubleArg(0)));
        b.function("Math", "Atan", c -> Math.atan(c.doubleArg(0)));
        b.function("Math", "Exp", c -> Math.exp(c.doubleArg(0)));
        b.function("Math", "Log", c -> Math.log(c.doubleArg(0)));
        b.function("Math", "Log10", c -> Math.log10(c.doubleArg(0)));
        b.function("Math", "Atan2", c -> Math.atan2(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "Pow", c -> pow(c.doubleArg(0), c.doubleArg(1)));

        b.property("Random", "Shared", c -> StandardRandom.SHARED);
        b.typeFunction("Random", "Next", c -> switch (c.argCount()) {
            case 0 -> (int) Math.floor(c.random() * Integer.MAX_VALUE);
            case 1 -> {
                int max = c.intArg(0);
                if (max < 0) throw new ScriptError(RuntimeCode.ARGUMENT_OUT_OF_RANGE, "Random.Next", "maxValue < 0");
                yield (int) Math.floor(c.random() * max);
            }
            default -> {
                int min = c.intArg(0);
                int max = c.intArg(1);
                if (max < min) throw new ScriptError(RuntimeCode.ARGUMENT_OUT_OF_RANGE, "Random.Next", "minValue > maxValue");
                if (max == min) yield min;
                yield (int) (min + (long) Math.floor(c.random() * ((long) max - min)));
            }
        });
        b.typeFunction("Random", "NextDouble", c -> c.random());

        b.function("Array", "IndexOf", c -> {
            ScriptArray a = (ScriptArray) c.arg(0);
            c.charge(a.items.size() / 16);
            return a.indexOf(c.arg(1));
        });
        for (String name : ARRAY_LOOPS) {
            b.function("Array", name, c -> {
                throw new IllegalStateException("Array." + name + " runs in the interpreter");
            });
        }

        b.function("string", "Join", c -> {
            String sep = Values.text(c.arg(0)); // 文字列か char。null は空（C# と同じ）
            Object values = c.arg(1);
            if (values == null) throw ScriptError.argumentNull("string.Join");
            java.util.List<Object> items = ScriptSeqs.items(values);
            c.charge(items.size() / 16);
            StringBuilder sb = new StringBuilder();
            int max = c.instance().limits().maxStringLength();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) sb.append(sep);
                sb.append(Values.text(items.get(i)));
                if (sb.length() > max) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, max);
            }
            return sb.toString();
        });
        b.function("string", "IsNullOrEmpty", c -> c.arg(0) == null || ((String) c.arg(0)).isEmpty());

        b.function("string", "Format", c -> {
            Object[] args = new Object[c.argCount() - 1];
            for (int i = 0; i < args.length; i++) args[i] = c.arg(i + 1);
            c.charge(c.stringArg(0).length() / 32);
            return Formats.composite(c.stringArg(0), args, c.instance().limits().maxStringLength());
        });

        // 数の読み取りと定数（PC-6f）。TryParse は読めた値か null を返し、out の変数へはコンパイラーの出す命令が入れる
        b.function("int", "Parse", c -> {
            String s = c.stringArg(0);
            c.charge(s.length() / 32);
            int[] v = new int[1];
            return switch (NumberParser.parseInt(s, v)) {
                case OK -> v[0];
                case FORMAT -> throw new ScriptError(RuntimeCode.INVALID_NUMBER, shorten(s), "int");
                case OVERFLOW -> throw new ScriptError(RuntimeCode.OVERFLOW, "int.Parse");
            };
        });
        b.function("int", "TryParse", c -> {
            if (c.arg(0) == null) return null;
            String s = (String) c.arg(0);
            c.charge(s.length() / 32);
            int[] v = new int[1];
            return NumberParser.parseInt(s, v) == NumberParser.Status.OK ? (Object) v[0] : null;
        });
        b.function("double", "Parse", c -> {
            String s = c.stringArg(0);
            c.charge(s.length() / 32);
            double[] v = new double[1];
            if (NumberParser.parseDouble(s, v) != NumberParser.Status.OK) throw new ScriptError(RuntimeCode.INVALID_NUMBER, shorten(s), "double");
            return v[0];
        });
        b.function("double", "TryParse", c -> {
            if (c.arg(0) == null) return null;
            String s = (String) c.arg(0);
            c.charge(s.length() / 32);
            double[] v = new double[1];
            return NumberParser.parseDouble(s, v) == NumberParser.Status.OK ? (Object) v[0] : null;
        });
        b.function("double", "IsNaN", c -> Double.isNaN(c.doubleArg(0)));
        b.function("double", "IsInfinity", c -> Double.isInfinite(c.doubleArg(0)));
        b.function("double", "IsFinite", c -> Double.isFinite(c.doubleArg(0)));
        b.property("int", "MaxValue", c -> Integer.MAX_VALUE);
        b.property("int", "MinValue", c -> Integer.MIN_VALUE);
        b.property("double", "MaxValue", c -> Double.MAX_VALUE);
        b.property("double", "MinValue", c -> -Double.MAX_VALUE);
        b.property("double", "NaN", c -> Double.NaN);
        b.property("double", "PositiveInfinity", c -> Double.POSITIVE_INFINITY);
        b.property("double", "NegativeInfinity", c -> Double.NEGATIVE_INFINITY);

        // char の静的なメソッド（PC-6h）
        b.function("char", "IsDigit", c -> Chars.isDigit((Character) c.arg(0)));
        b.function("char", "IsLetter", c -> Chars.isLetter((Character) c.arg(0)));
        b.function("char", "IsLetterOrDigit", c -> Chars.isLetter((Character) c.arg(0)) || Chars.isDigit((Character) c.arg(0)));
        b.function("char", "IsWhiteSpace", c -> Chars.isWhiteSpace((Character) c.arg(0)));
        b.function("char", "IsUpper", c -> Chars.isUpper((Character) c.arg(0)));
        b.function("char", "IsLower", c -> Chars.isLower((Character) c.arg(0)));
        b.function("char", "ToUpper", c -> Casing.upper((char) (Character) c.arg(0)));
        b.function("char", "ToLower", c -> Casing.lower((char) (Character) c.arg(0)));

        // 宣言から外したホスト（AI は await を使わない）では結び付けない
        if (b.declaresGlobal("Wait")) b.global("Wait", c -> {
            int ticks = c.intArg(0);
            if (ticks < 1) throw new ScriptError(RuntimeCode.WAIT_NOT_POSITIVE, ticks);
            return c.timer(ticks);
        });
    }

    /** 誤りの文言に入れる文字（長ければ先頭だけ）。 */
    private static String shorten(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "…";
    }

    /** C# の Math.Pow（.NET Core 3.0 以降。IEEE 754-2008 と同じく 1 の何乗も 1、-1 の無限大乗も 1）。 */
    static double pow(double x, double y) {
        if (x == 1.0) return 1.0;
        if (x == -1.0 && Double.isInfinite(y)) return 1.0;
        return Math.pow(x, y);
    }

    /** double を int に（小数点以下を切り捨て。範囲外は端の値、NaN は 0）。 */
    static int toInt(double d) {
        return (int) d;
    }
}
