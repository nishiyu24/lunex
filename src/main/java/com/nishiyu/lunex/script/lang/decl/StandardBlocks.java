package com.nishiyu.lunex.script.lang.decl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 言語の標準（{@code Console}・{@code Math}・{@code Wait} など）のブロックのラベル（PK-1。DESIGN_PLAN.md B §8.7）。
 * 標準の宣言（{@link com.nishiyu.lunex.script.lang.types.StandardLibrary}）は台帳の外にあり {@code .block} を書く所がないので、ここに置く。
 * 書式は台帳と同じ（{@link BlockLabel}）。過不足がないこと・引数の名前が宣言と合うことは試験で確かめる。
 *
 * <p>値の項目（{@code text.Length}・{@code list.Add(x)}・LINQ）にはラベルを付けない。コードの形で見せる。
 */
public final class StandardBlocks {

    /** {@code 入れ物.名前}（一番外側なら名前だけ） → 呼び方ごとの形。引数の名前が同じ呼び方（{@code int} と {@code double}）は 1 つにまとめる。 */
    public static final Map<String, List<BlockForm>> FORMS = forms();

    private static Map<String, List<BlockForm>> forms() {
        Map<String, List<BlockForm>> m = new LinkedHashMap<>();
        add(m, "Wait", "Task (int ticks)", "{ticks} tick 待つ", "wait {ticks} ticks");

        add(m, "Console.WriteLine", "void ()", "記録を改行する", "end the line in the log");
        add(m, "Console.WriteLine", "void (string value)", "記録に {value} と出す", "write {value} to the log");
        add(m, "Console.Write", "void (string value)", "記録に {value} と出す（改行しない）", "write {value} to the log without a new line");

        add(m, "Json.Parse", "dynamic (string json)", "JSON の {json} を読んだ値", "value read from JSON {json}");
        add(m, "Json.Stringify", "string (dynamic value)", "{value} を JSON にした文字", "{value} as JSON text");

        add(m, "Math.PI", "double", "円周率", "pi");
        add(m, "Math.E", "double", "自然対数の底", "Euler's number");
        add(m, "Math.Abs", "double (double value)", "{value} の絶対値", "absolute value of {value}");
        add(m, "Math.Sign", "int (double value)", "{value} の符号（-1・0・1）", "sign of {value} (-1, 0 or 1)");
        add(m, "Math.Min", "double (double val1, double val2)", "{val1} と {val2} の小さい方", "smaller of {val1} and {val2}");
        add(m, "Math.Max", "double (double val1, double val2)", "{val1} と {val2} の大きい方", "larger of {val1} and {val2}");
        add(m, "Math.Clamp", "double (double value, double min, double max)", "{value} を {min} から {max} の間に収めた値", "{value} kept between {min} and {max}");
        add(m, "Math.Floor", "double (double d)", "{d} の小数を切り捨てた値", "{d} rounded down");
        add(m, "Math.Ceiling", "double (double d)", "{d} の小数を切り上げた値", "{d} rounded up");
        add(m, "Math.Round", "double (double d)", "{d} に最も近い整数（ちょうど半分なら偶数）", "{d} rounded (halves go to the even number)");
        add(m, "Math.Truncate", "double (double d)", "{d} の小数を取り除いた値", "{d} without its decimals");
        add(m, "Math.Sqrt", "double (double d)", "{d} の平方根", "square root of {d}");
        add(m, "Math.Sin", "double (double d)", "{d} の sin（ラジアン）", "sine of {d} (radians)");
        add(m, "Math.Cos", "double (double d)", "{d} の cos（ラジアン）", "cosine of {d} (radians)");
        add(m, "Math.Tan", "double (double d)", "{d} の tan（ラジアン）", "tangent of {d} (radians)");
        add(m, "Math.Asin", "double (double d)", "{d} の逆 sin（ラジアン）", "arcsine of {d} (radians)");
        add(m, "Math.Acos", "double (double d)", "{d} の逆 cos（ラジアン）", "arccosine of {d} (radians)");
        add(m, "Math.Atan", "double (double d)", "{d} の逆 tan（ラジアン）", "arctangent of {d} (radians)");
        add(m, "Math.Atan2", "double (double y, double x)", "Y {y}・X {x} の方向の角度（ラジアン）", "angle towards Y {y}, X {x} (radians)");
        add(m, "Math.Exp", "double (double d)", "自然対数の底の {d} 乗", "Euler's number to the power {d}");
        add(m, "Math.Log", "double (double d)", "{d} の自然対数", "natural logarithm of {d}");
        add(m, "Math.Log10", "double (double d)", "{d} の常用対数", "base 10 logarithm of {d}");
        add(m, "Math.Pow", "double (double x, double y)", "{x} の {y} 乗", "{x} to the power {y}");

        add(m, "Random.Shared", "Random", "乱数", "random numbers");
        add(m, "Random.Next", "int ()", "0 以上の整数の乱数", "random integer from 0");
        add(m, "Random.Next", "int (int maxValue)", "0 から {maxValue} の手前までの整数の乱数", "random integer from 0 up to but not including {maxValue}");
        add(m, "Random.Next", "int (int minValue, int maxValue)", "{minValue} から {maxValue} の手前までの整数の乱数",
                "random integer from {minValue} up to but not including {maxValue}");
        add(m, "Random.NextDouble", "double ()", "0 から 1 の手前までの小数の乱数", "random decimal from 0 up to but not including 1");

        add(m, "Array.IndexOf", "int (T[] array, T value)", "{array} の中の {value} の位置（なければ -1）", "position of {value} in {array} (-1 if missing)");
        add(m, "Array.Exists", "bool (T[] array, Predicate<T> match)", "{array} に {match} に合うものがある", "{array} has an element matching {match}");
        add(m, "Array.TrueForAll", "bool (T[] array, Predicate<T> match)", "{array} のすべてが {match} に合う", "every element of {array} matches {match}");
        add(m, "Array.FindIndex", "int (T[] array, Predicate<T> match)", "{array} の中で {match} に合う最初の位置（なければ -1）",
                "first position in {array} matching {match} (-1 if none)");
        add(m, "Array.FindAll", "T[] (T[] array, Predicate<T> match)", "{array} のうち {match} に合うもの", "elements of {array} matching {match}");
        add(m, "Array.ConvertAll", "U[] (T[] array, Converter<T, U> converter)", "{array} のそれぞれを {converter} で変えた配列", "{array} with each element converted by {converter}");
        add(m, "Array.ForEach", "void (T[] array, Action<T> action)", "{array} のそれぞれに行う {action}", "for each element of {array} do {action}");

        add(m, "string.Join", "string (string? separator, IEnumerable<string> values)", "{values} を {separator} でつないだ文字", "{values} joined with {separator}");
        add(m, "string.IsNullOrEmpty", "bool (string? value)", "{value} が空か null", "{value} is empty or null");
        add(m, "string.Format", "string (string format, params string[] args)", "書式 {format} に {args} を入れた文字", "format {format} filled with {args}");

        add(m, "int.Parse", "int (string s)", "{s} を整数として読んだ値", "{s} read as an integer");
        add(m, "int.TryParse", "bool (string? s, int result)", "{s} を整数として読めた（{result}）", "{s} can be read as an integer ({result})");
        add(m, "double.Parse", "double (string s)", "{s} を小数として読んだ値", "{s} read as a decimal number");
        add(m, "double.TryParse", "bool (string? s, double result)", "{s} を小数として読めた（{result}）", "{s} can be read as a decimal number ({result})");
        add(m, "int.MaxValue", "int", "int の最大の値", "largest int");
        add(m, "int.MinValue", "int", "int の最小の値", "smallest int");
        add(m, "double.MaxValue", "double", "double の最大の値", "largest double");
        add(m, "double.MinValue", "double", "double の最小の値", "smallest double");
        add(m, "double.NaN", "double", "数でない値（NaN）", "not a number (NaN)");
        add(m, "double.PositiveInfinity", "double", "正の無限大", "positive infinity");
        add(m, "double.NegativeInfinity", "double", "負の無限大", "negative infinity");
        add(m, "double.IsNaN", "bool (double d)", "{d} が数でない（NaN）", "{d} is not a number (NaN)");
        add(m, "double.IsInfinity", "bool (double d)", "{d} が無限大", "{d} is infinite");
        add(m, "double.IsFinite", "bool (double d)", "{d} が有限の数", "{d} is a finite number");

        add(m, "char.IsDigit", "bool (char c)", "{c} が数字", "{c} is a digit");
        add(m, "char.IsLetter", "bool (char c)", "{c} が文字（数字・記号でない）", "{c} is a letter");
        add(m, "char.IsLetterOrDigit", "bool (char c)", "{c} が文字か数字", "{c} is a letter or digit");
        add(m, "char.IsWhiteSpace", "bool (char c)", "{c} が空白", "{c} is white space");
        add(m, "char.IsUpper", "bool (char c)", "{c} が大文字", "{c} is upper case");
        add(m, "char.IsLower", "bool (char c)", "{c} が小文字", "{c} is lower case");
        add(m, "char.ToUpper", "char (char c)", "{c} の大文字", "{c} in upper case");
        add(m, "char.ToLower", "char (char c)", "{c} の小文字", "{c} in lower case");

        add(m, "Exception.Message", "string", "誤りの文", "error message");
        add(m, "Exception.InnerException", "Exception?", "元の誤り", "original error");
        m.replaceAll((k, v) -> List.copyOf(v));
        return java.util.Collections.unmodifiableMap(m);
    }

    private static void add(Map<String, List<BlockForm>> m, String name, String signature, String ja, String en) {
        List<String> problems = new ArrayList<>();
        BlockForm f = BlockForm.ofMember(Doc.of(ja, en), signature, problems);
        if (f == null) throw new IllegalStateException(name + " " + signature + ": " + problems);
        m.computeIfAbsent(name, k -> new ArrayList<>()).add(f);
    }

    private StandardBlocks() {
    }
}
