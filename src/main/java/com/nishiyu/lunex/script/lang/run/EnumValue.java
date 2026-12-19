package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.Type;

/**
 * enum の値（PC-6a）。型（{@link Type.EnumType}）と int の値を持つ。{@code ==} は同じ型で同じ値なら等しい（C# と同じ）。
 * 文字は項目の名前、定義にない値なら数（C# の {@code Enum.ToString}）。台帳の enum（{@code Direction}）もこの値で、ホストの
 * 関数は {@link #name()} で項目を見分ける。保存では型の名前と値だけを書く。
 */
public record EnumValue(Type.EnumType type, int value) {

    /** 項目の名前（定義にない値なら null）。 */
    public String name() {
        return type.nameOf(value);
    }

    /** 型が {@code typeName} の、名前が {@code member} の値か。 */
    public boolean is(String typeName, String member) {
        return type.name().equals(typeName) && member.equals(name());
    }

    /** C# の {@code ToString()}（項目の名前、定義にない値なら数）。 */
    public String text() {
        String n = name();
        return n != null ? n : Integer.toString(value);
    }

    /** 命令列の定数の鍵と ID に使う（項目の並びと値まで含める）。 */
    @Override
    public String toString() {
        return type.describe() + " #" + value;
    }
}
