package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * パターンに合う値の集まり（PC-6b）。網羅・届かない腕・合う値のないパターン・null の絞り込みを、集まりの和・積・差で決める。
 *
 * <p>値は次のどれかで表す（どれを使うかは調べる値の型 {@link Domain} が決める）。
 * <ul>
 *   <li>{@code nul}: null を含むか</li>
 *   <li>{@code r}: 整数の閉区間の並び（{@code [lo0, hi0, lo1, hi1, …]}。昇順で、重ならず、隣り合わない）。
 *       bool は 0・1、int・char・enum は値、double は大小の順を保つ 64 ビットの鍵（-0.0 は 0.0 と同じ、NaN は +∞ の次）、
 *       型の場合分け（ホストの型・dynamic）は型の番号</li>
 *   <li>{@code co}・{@code strs}: 文字列。{@code co} なら {@code strs} 以外のすべて、そうでなければ {@code strs} だけ</li>
 * </ul>
 */
final class Space {

    final boolean nul;
    final long[] r;
    final boolean co;
    final Set<String> strs;

    static final Space EMPTY = new Space(false, new long[0], false, Set.of());
    static final Space NULL = new Space(true, new long[0], false, Set.of());

    Space(boolean nul, long[] r, boolean co, Set<String> strs) {
        this.nul = nul;
        this.r = r;
        this.co = co;
        this.strs = strs;
    }

    static Space range(long lo, long hi) {
        return lo > hi ? EMPTY : new Space(false, new long[]{lo, hi}, false, Set.of());
    }

    static Space point(long v) {
        return range(v, v);
    }

    static Space string(String s) {
        return new Space(false, new long[0], false, Set.of(s));
    }

    boolean isEmpty() {
        return !nul && r.length == 0 && !co && strs.isEmpty();
    }

    /** null 以外の値を含むか。 */
    boolean hasValues() {
        return r.length > 0 || co || !strs.isEmpty();
    }

    Space withoutNull() {
        return nul ? new Space(false, r, co, strs) : this;
    }

    Space union(Space o) {
        boolean c;
        Set<String> s;
        if (!co && !o.co) {
            c = false;
            s = new HashSet<>(strs);
            s.addAll(o.strs);
        } else if (co && o.co) {
            c = true;
            s = new HashSet<>(strs);
            s.retainAll(o.strs);
        } else {
            c = true;
            Set<String> except = co ? strs : o.strs;
            Set<String> has = co ? o.strs : strs;
            s = new HashSet<>(except);
            s.removeAll(has);
        }
        return new Space(nul || o.nul, unionRanges(r, o.r), c, s);
    }

    Space intersect(Space o) {
        boolean c;
        Set<String> s;
        if (!co && !o.co) {
            c = false;
            s = new HashSet<>(strs);
            s.retainAll(o.strs);
        } else if (co && o.co) {
            c = true;
            s = new HashSet<>(strs);
            s.addAll(o.strs);
        } else {
            c = false;
            Set<String> except = co ? strs : o.strs;
            s = new HashSet<>(co ? o.strs : strs);
            s.removeAll(except);
        }
        return new Space(nul && o.nul, intersectRanges(r, o.r), c, s);
    }

    Space minus(Space o) {
        // 文字列は補集合（co を反転）との積
        Space inverse = new Space(!o.nul, complementRanges(o.r), !o.co, o.strs);
        return intersect(inverse);
    }

    boolean containsAll(Space o) {
        return o.minus(this).isEmpty();
    }

    // ------------------------------------------------------------------
    // 区間
    // ------------------------------------------------------------------

    private static long[] unionRanges(long[] a, long[] b) {
        if (a.length == 0) return b;
        if (b.length == 0) return a;
        List<long[]> all = new ArrayList<>();
        for (int i = 0; i < a.length; i += 2) all.add(new long[]{a[i], a[i + 1]});
        for (int i = 0; i < b.length; i += 2) all.add(new long[]{b[i], b[i + 1]});
        all.sort((x, y) -> Long.compare(x[0], y[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] iv : all) {
            if (!out.isEmpty()) {
                long[] last = out.get(out.size() - 1);
                if (last[1] == Long.MAX_VALUE || iv[0] <= last[1] + 1) {
                    last[1] = Math.max(last[1], iv[1]);
                    continue;
                }
            }
            out.add(new long[]{iv[0], iv[1]});
        }
        return flatten(out);
    }

    private static long[] intersectRanges(long[] a, long[] b) {
        List<long[]> out = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < a.length && j < b.length) {
            long lo = Math.max(a[i], b[j]);
            long hi = Math.min(a[i + 1], b[j + 1]);
            if (lo <= hi) out.add(new long[]{lo, hi});
            if (a[i + 1] < b[j + 1]) i += 2;
            else j += 2;
        }
        return flatten(out);
    }

    private static long[] complementRanges(long[] a) {
        List<long[]> out = new ArrayList<>();
        long next = Long.MIN_VALUE;
        boolean open = true;
        for (int i = 0; i < a.length; i += 2) {
            if (a[i] > next) out.add(new long[]{next, a[i] - 1});
            if (a[i + 1] == Long.MAX_VALUE) {
                open = false;
                break;
            }
            next = a[i + 1] + 1;
        }
        if (open) out.add(new long[]{next, Long.MAX_VALUE});
        return flatten(out);
    }

    private static long[] flatten(List<long[]> list) {
        long[] out = new long[list.size() * 2];
        for (int i = 0; i < list.size(); i++) {
            out[2 * i] = list.get(i)[0];
            out[2 * i + 1] = list.get(i)[1];
        }
        return out;
    }

    // ==================================================================
    // 調べる値の型
    // ==================================================================

    /** 調べる値の型ごとの、値の表し方と全体（null を含むのは参照型か null になりうる型）。 */
    static final class Domain {
        enum Kind { BOOL, INT, CHAR, ENUM, DOUBLE, STRING, ATOMS }

        static final long NAN_KEY = key(Double.POSITIVE_INFINITY) + 1;

        final Kind kind;
        /** null を除いた型。 */
        final Type type;
        /** null になりうる型。 */
        final boolean nullable;
        /** 網羅に null が要るか（型が null になりうり、流れの解析でも null でないと分からないとき）。 */
        final boolean requireNull;
        /** dynamic（型のパターンは int・double・bool・string だけ。定数・関係のパターンは使えない）。 */
        final boolean dynamic;
        /** ATOMS の型の並び（番号が区間の値）。dynamic の最後はそれ以外の値。 */
        final List<Type> atoms;
        final Space universe;

        private Domain(Kind kind, Type type, boolean nullable, boolean dynamic, List<Type> atoms, Space values) {
            this.kind = kind;
            this.type = type;
            this.nullable = nullable;
            this.dynamic = dynamic;
            this.atoms = atoms;
            boolean nul = nullable || !Types.isValueType(type);
            this.universe = nul ? values.union(Space.NULL) : values;
            this.requireNull = nullable;
        }

        private Domain(Domain d, boolean requireNull) {
            this.kind = d.kind;
            this.type = d.type;
            this.nullable = d.nullable;
            this.dynamic = d.dynamic;
            this.atoms = d.atoms;
            this.universe = d.universe;
            this.requireNull = requireNull;
        }

        /**
         * 型は宣言の型（{@code int? n = 3;} の {@code n is null} も書ける。C# と同じ）、網羅に null が要るかは流れの解析の型
         * （{@code if (s != null)} の中の {@code s switch} は null の腕が要らない。C# の null 許容の解析と同じ）。
         */
        Domain withFlow(Type flow) {
            boolean req = nullable && Types.isNullable(Types.widen(flow));
            return req == requireNull ? this : new Domain(this, req);
        }

        static Domain of(Type input, Map<String, Type> namedTypes) {
            Type t = Types.widen(input);
            boolean nullable = Types.isNullable(t);
            Type nn = Types.nonNull(t);
            if (nn == Types.BOOL) return new Domain(Kind.BOOL, nn, nullable, false, List.of(), range(0, 1));
            if (nn == Types.INT) return new Domain(Kind.INT, nn, nullable, false, List.of(), range(Integer.MIN_VALUE, Integer.MAX_VALUE));
            if (nn == Types.CHAR) return new Domain(Kind.CHAR, nn, nullable, false, List.of(), range(Character.MIN_VALUE, Character.MAX_VALUE));
            if (nn instanceof Type.EnumType) {
                return new Domain(Kind.ENUM, nn, nullable, false, List.of(), range(Integer.MIN_VALUE, Integer.MAX_VALUE));
            }
            if (nn == Types.DOUBLE) {
                Space values = range(key(Double.NEGATIVE_INFINITY), key(-Double.MIN_VALUE))
                        .union(range(0, key(Double.POSITIVE_INFINITY))).union(point(NAN_KEY));
                return new Domain(Kind.DOUBLE, nn, nullable, false, List.of(), values);
            }
            if (nn == Types.STRING) return new Domain(Kind.STRING, nn, nullable, false, List.of(), new Space(false, new long[0], true, Set.of()));
            if (nn == Types.JSON) {
                List<Type> atoms = List.of(Types.INT, Types.DOUBLE, Types.BOOL, Types.STRING, Types.JSON);
                return new Domain(Kind.ATOMS, nn, nullable, true, atoms, range(0, atoms.size() - 1));
            }
            List<Type> atoms = new ArrayList<>();
            atoms.add(nn);
            if (nn instanceof Type.Opaque o) {
                List<Type.Opaque> subs = new ArrayList<>();
                for (Type named : namedTypes.values()) {
                    if (named instanceof Type.Opaque sub && sub != o && !sub.isNamespace() && sub.isSubtypeOf(o)) subs.add(sub);
                }
                subs.sort(java.util.Comparator.comparing(Type.Opaque::name));
                atoms.addAll(subs);
            }
            return new Domain(Kind.ATOMS, nn, nullable, false, List.copyOf(atoms), range(0, atoms.size() - 1));
        }

        /** null 以外のすべての値。 */
        Space values() {
            return universe.withoutNull();
        }

        /** 網羅に要る値（null は null になりうる型のときだけ。C# の null 許容の解析と同じ）。 */
        Space required() {
            return requireNull ? universe : values();
        }

        /** 型 {@code t} の値（ATOMS の型の番号の集まり）。どれも当たらなければ空。 */
        Space atomsOf(java.util.function.Predicate<Type> matches) {
            Space s = EMPTY;
            for (int i = 0; i < atoms.size(); i++) if (matches.test(atoms.get(i))) s = s.union(point(i));
            return s;
        }

        /** {@code op}（{@code < <= > >=}）と定数の値で合う値。int・char・enum は値、double は {@link #key} の鍵。 */
        Space relational(String op, long c) {
            Space values = values();
            if (kind == Kind.DOUBLE) values = values.minus(point(NAN_KEY)); // NaN はどの比較にも合わない
            Space side = switch (op) {
                case "<" -> c == Long.MIN_VALUE ? EMPTY : range(Long.MIN_VALUE, c - 1);
                case "<=" -> range(Long.MIN_VALUE, c);
                case ">" -> c == Long.MAX_VALUE ? EMPTY : range(c + 1, Long.MAX_VALUE);
                default -> range(c, Long.MAX_VALUE);
            };
            return values.intersect(side);
        }

        /** 誤りの文に出す、集まりの中の値の例（null より値を先に）。 */
        String example(Space s) {
            if (s.r.length > 0) {
                long v = s.r[0];
                return switch (kind) {
                    case BOOL -> v == 0 ? "false" : "true";
                    case INT -> Long.toString(v);
                    case CHAR -> com.nishiyu.lunex.script.lang.syntax.Formatter.quote((char) v);
                    case ENUM -> {
                        Type.EnumType et = (Type.EnumType) type;
                        // 項目のある値を先に
                        for (int i = 0; i < s.r.length; i += 2) {
                            for (Map.Entry<String, Integer> e : et.members().entrySet()) {
                                if (e.getValue() >= s.r[i] && e.getValue() <= s.r[i + 1]) yield et.name() + "." + e.getKey();
                            }
                        }
                        yield "(" + et.name() + ")" + v;
                    }
                    case DOUBLE -> doubleText(value(v));
                    case STRING -> "?";
                    case ATOMS -> {
                        Type a = atoms.get((int) v);
                        yield dynamic && a == Types.JSON ? "dynamic" : Types.display(a);
                    }
                };
            }
            if (s.co) {
                for (String c : List.of("", "a", "b", "c", "x", "y", "z")) if (!s.strs.contains(c)) return "\"" + c + "\"";
                return "\"…\"";
            }
            if (!s.strs.isEmpty()) return "\"" + s.strs.iterator().next() + "\"";
            return "null";
        }

        private static String doubleText(double d) {
            if (Double.isNaN(d)) return "double.NaN";
            if (d == Double.POSITIVE_INFINITY) return "double.PositiveInfinity";
            if (d == Double.NEGATIVE_INFINITY) return "double.NegativeInfinity";
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d) + ".0";
            return Double.toString(d);
        }

        /** 大小の順を保つ double の鍵（-0.0 は 0.0 と同じ。NaN は {@link #NAN_KEY}）。 */
        static long key(double d) {
            if (Double.isNaN(d)) return NAN_KEY;
            if (d == 0) d = 0.0;
            long bits = Double.doubleToLongBits(d);
            return bits >= 0 ? bits : bits ^ Long.MAX_VALUE;
        }

        static double value(long key) {
            if (key == NAN_KEY) return Double.NaN;
            long bits = key >= 0 ? key : key ^ Long.MAX_VALUE;
            return Double.longBitsToDouble(bits);
        }
    }
}
