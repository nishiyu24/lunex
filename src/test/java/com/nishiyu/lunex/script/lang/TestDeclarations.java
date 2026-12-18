package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.types.Declarations;

/**
 * PL-1 の試験用の型宣言（SCRIPT_LANGUAGE.md §3 の 2 つの例が使う API）。PL-3 で宣言台帳から作る宣言に置き換える。
 * ここに書いた名前・型は提案で、現行の MOD の API ではない。
 */
final class TestDeclarations {

    private TestDeclarations() {
    }

    /** BioMob の共有 AI（§3.1）。入口は {@code Node main(Mob mob)}。 */
    static final Declarations AI = Declarations.standard()
            .opaque("Entity")
            .member("Entity", "health", "double")
            .opaque("Player", "Entity")
            .opaque("Mob", "Entity")
            .opaque("Node")
            .opaque("Act")
            .member("Mob", "sense", "void (string group, { int radius; string? filter; } options, "
                    + "{ Action<Entity>? found; Action<Entity>? lost; } handlers)")
            .member("Mob", "on", "void (\"command\" event, Action<string> handler)")
            .member("Mob", "on", "void (\"hurt\" event, Action<Entity?, double> handler)")
            .member("Mob", "idle", "Act ()")
            .member("Mob", "attack", "Act (Entity target, { int? timeout; }? options = null)")
            .namespace("bt")
            .member("bt", "priority", "Node (params Node[] children)")
            .member("bt", "when", "Node (observe Func<bool> condition, Node child)")
            .member("bt", "check", "Node (observe Func<bool> condition)")
            .member("bt", "run", "Node (Func<Act> action)")
            .member("bt", "behavior", "Node (string id)")
            // 試験だけで使う補助
            .global("pick", "Entity? ()")
            .global("use", "void (Entity target)")
            .global("later", "void (Action callback)")
            .global("tick", "void ()")
            .entry("Node (Mob mob)")
            .build();

    /** マシンのイベントと HTTP（§3.2）。入口は {@code void main()}。 */
    static final Declarations MACHINE = Declarations.standard()
            .opaque("Direction")
            .alias("HttpResponse", "{ bool ok; int status; string body; string error; }")
            .namespace("http")
            .member("http", "get", "Task<HttpResponse> (string url)")
            .global("on", "void (\"redstone\" event, Action<Direction, int> handler)")
            .entry("void ()")
            .build();

    /** 入口を求めない宣言（関数や文を切り出して調べる試験）。 */
    static final Declarations AI_SNIPPET = AI.withoutEntry();
    static final Declarations MACHINE_SNIPPET = MACHINE.withoutEntry();

    static Declarations forExample(String code) {
        return code.contains("Mob mob") ? AI : MACHINE;
    }
}
