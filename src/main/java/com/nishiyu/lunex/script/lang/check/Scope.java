package com.nishiyu.lunex.script.lang.check;

import java.util.LinkedHashMap;
import java.util.Map;

/** 名前の範囲（ブロック・関数・ループの頭・一番外側）。 */
final class Scope {

    final Scope parent;
    /** ホストの名前・一番外側の関数と const の範囲（C# のクラスのメンバーと同じく、ローカル変数で隠してよい）。 */
    final boolean global;
    final Map<String, Symbol> names = new LinkedHashMap<>();

    Scope(Scope parent, boolean global) {
        this.parent = parent;
        this.global = global;
    }

    Symbol lookup(String name) {
        for (Scope s = this; s != null; s = s.parent) {
            Symbol sym = s.names.get(name);
            if (sym != null) return sym;
        }
        return null;
    }

    /** 外側のローカル（ホストの名前・一番外側の宣言を除く）に同じ名前があるか。 */
    Symbol lookupOuterUserName(String name) {
        for (Scope s = parent; s != null && !s.global; s = s.parent) {
            Symbol sym = s.names.get(name);
            if (sym != null) return sym;
        }
        return null;
    }
}
