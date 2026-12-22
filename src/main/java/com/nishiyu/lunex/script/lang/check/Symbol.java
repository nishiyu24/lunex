package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Type;

/** 名前 1 つの宣言（変数・引数・関数・ホストの名前）。名前解決の結果として {@link CheckResult} に残る。 */
public final class Symbol {

    public enum Kind {
        /** {@code var x}・{@code int x} のローカル変数。 */
        LOCAL, CONST, PARAM, FUNCTION, GLOBAL,
        /** クラスの中で宣言した型（{@code enum State { … }}。PC-6a）。型は {@link Type.TypeName}。 */
        TYPE,
        /** プログラムの record の項目（{@code record Waypoint(int X, int Z)} の X。PC-6d）。宣言は {@link Ast.Param}。 */
        PROPERTY;

        public boolean assignable() {
            return this == LOCAL || this == PARAM;
        }
    }

    final String name;
    final Kind kind;
    /** 宣言したノード（ホストの名前は null）。 */
    final Ast.Node declaration;
    /** 宣言した関数の文脈（ホストの名前は null）。 */
    final Checker.FnCtx owner;
    /** 型。初期化の検査が済むまでは null（関数宣言は遅延して決める）。 */
    Type type;
    /** 宣言の文を検査し終えた（それより前の参照は初期化前の参照）。 */
    boolean initialized;
    /** 宣言の後で代入される（されなければ絞り込みを内側の関数へ持ち込める。C# の「実質的に final」）。 */
    boolean reassigned;
    /** 関数宣言の検査の状態（0: 未、1: 検査中、2: 済）と、それを検査する範囲。 */
    int functionState;
    Scope functionScope;
    /** クラスのメンバー（フィールド・const・メソッド。PC-1）。 */
    boolean member;
    /** static のメソッド・フィールド・プロパティ。 */
    boolean isStatic;
    /** 自動プロパティ（値はフィールドと同じモジュールの枠に入る。PC-6i）。 */
    boolean autoProperty;
    /** readonly のフィールドと {@code { get; }} のプロパティ（初期値のほかでは代入できない）。 */
    boolean readonlyField;
    /** foreach の変数（C# と同じく代入できない）。 */
    boolean iterationVariable;
    /** const の値（{@link Checker} の定数の計算。int は Long、double は Double）。分からなければ null。 */
    Object constant;
    /** パターンの変数（{@code e is Mob m} の {@code m}。PC-6b）。宣言は {@link Ast.TypePattern}。 */
    boolean patternVariable;
    /** record の項目・メソッドなら、その record（PC-6d）。クラスのメンバーなどは null。 */
    Ast.RecordDecl record;
    /** 宣言したファイルの検査器（ホストの名前は null。PC-7）。 */
    Checker home;
    /** クラスのメンバーの修飾子（ほかのファイルから見えるか。PC-7）。 */
    java.util.List<Ast.Mod> modifiers = java.util.List.of();

    Symbol(String name, Kind kind, Ast.Node declaration, Checker.FnCtx owner) {
        this.name = name;
        this.kind = kind;
        this.declaration = declaration;
        this.owner = owner;
    }

    public String name() {
        return name;
    }

    public Kind kind() {
        return kind;
    }

    public Ast.Node declaration() {
        return declaration;
    }

    public Type type() {
        return type;
    }

    /** 宣言の後で代入される（関数の本体と内側の関数のどこかで。PL-5 の関数への切り出しで使う）。 */
    public boolean reassigned() {
        return reassigned;
    }

    /** パターンの変数（{@code e is Mob m} の {@code m}。PC-6b）。 */
    public boolean patternVariable() {
        return patternVariable;
    }

    /** record の項目・メソッドなら、その record の宣言（PC-6d）。違えば null。 */
    public Ast.RecordDecl record() {
        return record;
    }

    /** 補助クラスの中で宣言したものなら、その補助クラスの名前（PC-7）。プログラムのものなら null。 */
    public String library() {
        return home == null ? null : home.library();
    }

    /** クラスのメンバー（フィールド・const・メソッド）。 */
    public boolean member() {
        return member;
    }

    /** 式のプロパティ（{@code int Total => a + b;}。PC-6i）。種類は {@link Kind#FUNCTION}（引数のない関数）で、読むと呼ばれる。 */
    public boolean computed() {
        return declaration instanceof Ast.FunctionDecl f && f.property;
    }

    /** クラスのプロパティ（自動プロパティと式のプロパティ。PC-6i）。 */
    public boolean property() {
        return autoProperty || computed();
    }

    /** 名前を読んだときの値の型（式のプロパティなら結果の型）。 */
    public Type valueType() {
        return computed() && type instanceof Type.Function f ? f.result() : type;
    }

    /**
     * インスタンスのメンバー（static でないフィールド・プロパティ・メソッド。フィールドの初期値・static のメソッドからは使えない）。
     * ホストの名前のうち API の入れ物でないもの（{@code Wait}・{@code Fetch}・イベントの {@code Tick}）も、ホストの基底クラスから
     * 継承したインスタンスのメンバーとして扱う（PC-3。C# の基底クラスのメソッド・イベントと同じ）。
     */
    public boolean instanceMember() {
        if (kind == Kind.GLOBAL) return !(type instanceof Type.Opaque o && o.isNamespace()) && !(type instanceof Type.TypeName);
        return member && !isStatic && (kind == Kind.LOCAL || kind == Kind.FUNCTION);
    }

    /** クラスのメンバー（フィールド・const・メソッド）かホストの名前。どのメソッドからも引数なしで参照できる。 */
    public boolean topLevel() {
        return owner == null || (owner.parent == null && !owner.isFunction);
    }

    @Override
    public String toString() {
        return kind + " " + name;
    }
}
