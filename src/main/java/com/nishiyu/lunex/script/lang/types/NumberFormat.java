package com.nishiyu.lunex.script.lang.types;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * 数の書式（C# の標準の書式。InvariantCulture。PC-6f）。{@code x.ToString("F1")}・{@code $"{x:N0}"}・{@code string.Format} が使う。
 *
 * <p>使えるのは {@code F}・{@code N}・{@code P}・{@code E}（桁数 0〜99 を付けられる）と、int だけの {@code D}・{@code X}（同じく 0〜99）、
 * 桁数のない {@code G}・空の書式。小文字も同じ（{@code x} は小文字の 16 進、{@code e}・{@code g} は指数の {@code e} が小文字）。
 *
 * <p>丸めは .NET 10 と同じ: double は正確な値を丸め、ちょうど半分なら偶数の方へ。int は半分なら 0 から遠い方へ（{@code E} だけで起きる）。
 * 試験 {@code CSharpRunTest} が .NET の結果と比べる。
 */
public final class NumberFormat {

    /** 書式が使えるか。 */
    public enum Validity {
        OK,
        /** C# でも誤り（.NET の FormatException。{@code Q}、double に付けた {@code D}・{@code X}）。 */
        INVALID,
        /** C# では使えるが Lunex にはない（{@code C}・{@code B}・{@code R}・{@code G5}・{@code 0.00} のような自分で作る書式・100 桁以上）。 */
        UNSUPPORTED
    }

    private static final int MAX_DIGITS = 99;

    private NumberFormat() {
    }

    public static Validity validity(String format, boolean integer) {
        if (format.isEmpty()) return Validity.OK;
        char kind = Character.toUpperCase(format.charAt(0));
        if (format.charAt(0) > 'z' || kind < 'A' || kind > 'Z') return Validity.UNSUPPORTED;
        for (int i = 1; i < format.length(); i++) {
            if (format.charAt(i) < '0' || format.charAt(i) > '9') return Validity.UNSUPPORTED;
        }
        boolean known = "CEFGNPR".indexOf(kind) >= 0 || integer && "BDX".indexOf(kind) >= 0;
        if (!known) return Validity.INVALID;
        int digits = digits(format);
        if (digits > 999_999_999) return Validity.INVALID;
        if ("CBR".indexOf(kind) >= 0 || digits > MAX_DIGITS || kind == 'G' && format.length() > 1) return Validity.UNSUPPORTED;
        return Validity.OK;
    }

    /** 書式の桁数（なければ -1。大きすぎれば {@code Integer.MAX_VALUE}）。 */
    private static int digits(String format) {
        if (format.length() == 1) return -1;
        long n = 0;
        for (int i = 1; i < format.length(); i++) {
            n = n * 10 + (format.charAt(i) - '0');
            if (n > 999_999_999) return Integer.MAX_VALUE;
        }
        return (int) n;
    }

    /** int の文字。{@code format} は {@link #validity} で確かめたもの。 */
    public static String format(int value, String format) {
        if (format.isEmpty()) return Integer.toString(value);
        char kind = format.charAt(0);
        int digits = digits(format);
        switch (kind) {
            case 'G', 'g' -> {
                return Integer.toString(value);
            }
            case 'D', 'd' -> {
                String abs = zeros(Long.toString(Math.abs((long) value)), digits);
                return value < 0 ? "-" + abs : abs;
            }
            case 'X' -> {
                return zeros(Integer.toHexString(value).toUpperCase(Locale.ROOT), digits);
            }
            case 'x' -> {
                return zeros(Integer.toHexString(value), digits);
            }
            default -> {
                return format(new BigDecimal(value).abs(), value < 0, kind, digits, RoundingMode.HALF_UP);
            }
        }
    }

    /** double の文字。{@code plain} は書式のない文字（往復できる最短の桁）。 */
    public static String format(double value, String format, String plain) {
        if (format.isEmpty() || Double.isNaN(value) || Double.isInfinite(value)) return plain;
        char kind = format.charAt(0);
        if (kind == 'G') return plain;
        if (kind == 'g') return plain.replace('E', 'e');
        // 0 に丸まっても負の符号を残す（(-0.001).ToString("F2") は "-0.00"。.NET Core 3.0 以降）
        boolean negative = value < 0 || (value == 0 && 1 / value < 0);
        return format(new BigDecimal(value).abs(), negative, kind, digits(format), RoundingMode.HALF_EVEN);
    }

    private static String format(BigDecimal abs, boolean negative, char kind, int digits, RoundingMode rounding) {
        String s = switch (kind) {
            case 'F', 'f' -> abs.setScale(digits < 0 ? 2 : digits, rounding).toPlainString();
            case 'N', 'n' -> group(abs.setScale(digits < 0 ? 2 : digits, rounding).toPlainString());
            // 100 倍は丸める前に（C# と同じ。0.12345 の P1 は 12.3 %）
            case 'P', 'p' -> group(abs.movePointRight(2).setScale(digits < 0 ? 2 : digits, rounding).toPlainString()) + " %";
            case 'E', 'e' -> exponential(abs, kind, digits < 0 ? 6 : digits, rounding);
            default -> throw new IllegalArgumentException(String.valueOf(kind));
        };
        return negative ? "-" + s : s;
    }

    /** {@code 1.234560E+003}（指数は 3 桁以上）。 */
    private static String exponential(BigDecimal abs, char e, int digits, RoundingMode rounding) {
        String mantissa;
        int exponent;
        if (abs.signum() == 0) {
            mantissa = "0".repeat(digits + 1);
            exponent = 0;
        } else {
            BigDecimal r = abs.round(new MathContext(digits + 1, rounding));
            exponent = r.precision() - r.scale() - 1;
            BigInteger unscaled = r.unscaledValue();
            mantissa = unscaled.toString();
            mantissa = mantissa + "0".repeat(digits + 1 - mantissa.length());
        }
        String point = digits == 0 ? "" : "." + mantissa.substring(1);
        String exp = zeros(Integer.toString(Math.abs(exponent)), 3);
        return mantissa.charAt(0) + point + e + (exponent < 0 ? "-" : "+") + exp;
    }

    /** 整数の部分を 3 桁ごとに {@code ,} で区切る。 */
    private static String group(String s) {
        int point = s.indexOf('.');
        int end = point < 0 ? s.length() : point;
        StringBuilder sb = new StringBuilder(s.length() + end / 3);
        for (int i = 0; i < end; i++) {
            if (i > 0 && (end - i) % 3 == 0) sb.append(',');
            sb.append(s.charAt(i));
        }
        return sb.append(s, end, s.length()).toString();
    }

    private static String zeros(String s, int width) {
        return s.length() >= width ? s : "0".repeat(width - s.length()) + s;
    }

    /** 幅 {@code width} まで空白を足す（正なら右寄せ、負なら左寄せ。{@code $"{x,5}"}）。 */
    public static String align(String s, int width) {
        int pad = Math.abs(width) - s.length();
        if (pad <= 0) return s;
        return width > 0 ? " ".repeat(pad) + s : s + " ".repeat(pad);
    }
}
