package com.nishiyu.lunex.script.lang.run;

/**
 * 言語の標準の関数（{@code console}・{@code JSON}・{@code Math}・{@code wait}）。宣言は {@code StandardLibrary}。
 *
 * <p>C# との違い: 丸め（{@code floor}・{@code ceil}・{@code round}・{@code trunc}）は int を返し、int の範囲外は端の値に丸める。
 * {@code round} は C# の {@code Math.Round} と同じく偶数への丸め（2.5 → 2）。{@code randomInt(min, max)} は {@code max} を含まない。
 */
final class StandardNatives {

    private StandardNatives() {
    }

    static void install(Natives.Builder b) {
        b.function("console", "log", c -> {
            c.log(Values.display(c.arg(0)));
            return null;
        });
        b.function("JSON", "parse", c -> {
            String text = c.stringArg(0);
            c.charge(text.length() / 32);
            return Json.parse(text, c.instance().limits());
        });
        b.function("JSON", "stringify", c -> {
            String s = Values.toJsonText(c.arg(0));
            c.charge(s.length() / 32);
            c.instance().checkString(s);
            return s;
        });
        b.property("Math", "PI", c -> Math.PI);
        b.function("Math", "abs", c -> {
            if (c.arg(0) instanceof Integer i) {
                if (i == Integer.MIN_VALUE) throw new ScriptError(RuntimeCode.OVERFLOW, "Math.abs");
                return Math.abs(i);
            }
            return Math.abs(c.doubleArg(0));
        });
        b.function("Math", "sign", c -> c.arg(0) instanceof Integer i ? Integer.signum(i) : (int) Math.signum(c.doubleArg(0)));
        b.function("Math", "min", c -> c.arg(0) instanceof Integer x && c.arg(1) instanceof Integer y
                ? (Object) Math.min(x, y) : (Object) Math.min(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "max", c -> c.arg(0) instanceof Integer x && c.arg(1) instanceof Integer y
                ? (Object) Math.max(x, y) : (Object) Math.max(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "floor", c -> toInt(Math.floor(c.doubleArg(0))));
        b.function("Math", "ceil", c -> toInt(Math.ceil(c.doubleArg(0))));
        b.function("Math", "round", c -> toInt(Math.rint(c.doubleArg(0))));
        b.function("Math", "trunc", c -> toInt(c.doubleArg(0)));
        b.function("Math", "sqrt", c -> Math.sqrt(c.doubleArg(0)));
        b.function("Math", "sin", c -> Math.sin(c.doubleArg(0)));
        b.function("Math", "cos", c -> Math.cos(c.doubleArg(0)));
        b.function("Math", "tan", c -> Math.tan(c.doubleArg(0)));
        b.function("Math", "atan2", c -> Math.atan2(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "pow", c -> Math.pow(c.doubleArg(0), c.doubleArg(1)));
        b.function("Math", "random", c -> c.random());
        b.function("Math", "randomInt", c -> {
            int min = c.intArg(0);
            int max = c.intArg(1);
            if (max < min) throw new ScriptError(RuntimeCode.HOST_ERROR, "Math.randomInt", "max < min");
            if (max == min) return min;
            return (int) (min + (long) Math.floor(c.random() * ((long) max - min)));
        });
        // 宣言から外したホスト（AI は await を使わない）では結び付けない
        if (b.declaresGlobal("wait")) b.global("wait", c -> {
            int ticks = c.intArg(0);
            if (ticks < 1) throw new ScriptError(RuntimeCode.WAIT_NOT_POSITIVE, ticks);
            return c.timer(ticks);
        });
    }

    /** double を int に（小数点以下を切り捨て。範囲外は端の値、NaN は 0）。 */
    static int toInt(double d) {
        return (int) d;
    }
}
