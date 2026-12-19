package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.types.Declarations;

/**
 * 言語の試験用の型宣言（PL-1 で §3 の例に合わせて作った仮の API と、試験だけで使う補助の関数）。
 * 実際の API の宣言は PL-3 から宣言台帳（{@code ScriptLedger}）が作り、文書の例はそちらで検査する（{@link LedgerDeclarations}）。
 * ここに書いた名前・型は言語の規則を確かめるためのもので、MOD の API ではない。
 */
final class TestDeclarations {

    private TestDeclarations() {
    }

    /** BioMob の共有 AI（§3.1）。入口は {@code public override Node Main(Mob mob)}（基底 AiScript）。 */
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
            .entry("Node (Mob mob)", "AiScript")
            .build();

    /** マシンのイベントと HTTP（§3.2）。入口は {@code public override void Main()}（基底 MachineScript）。 */
    static final Declarations MACHINE = Declarations.standard()
            .opaque("Direction")
            .alias("HttpResponse", "{ bool ok; int status; string body; string error; }")
            .namespace("http")
            .member("http", "get", "Task<HttpResponse> (string url)")
            .global("on", "void (\"redstone\" event, Action<Direction, int> handler)")
            .entry("void ()", "MachineScript")
            .build();

    /** 入口を求めない宣言（関数や文を切り出して調べる試験）。 */
    static final Declarations AI_SNIPPET = AI.withoutEntry();
    static final Declarations MACHINE_SNIPPET = MACHINE.withoutEntry();
}
