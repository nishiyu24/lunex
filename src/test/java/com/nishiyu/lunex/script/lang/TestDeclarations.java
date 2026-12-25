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
            .member("Entity", "Health", "double")
            .opaque("Player", "Entity")
            .opaque("Mob", "Entity")
            .opaque("Node")
            .opaque("Act")
            .alias("Pos", "{ int X; int Y; int Z; }")
            .member("Mob", "Sense", "void (string group, int? radius = null, string? filter = null, "
                    + "Action<Entity>? found = null, Action<Entity>? lost = null)")
            .event("Mob", "Command", "Action<string>")
            .event("Mob", "Hurt", "Action<Entity?, double>")
            .member("Mob", "Idle", "Act ()")
            .member("Mob", "Attack", "Act (Entity target, int? timeout = null)")
            .member("Mob", "MoveTo", "Act (Entity target, double speed = 1.0, double distance = 2.0)")
            .member("Mob", "MoveTo", "Act (Pos target, double speed = 1.0)")
            .namespace("Bt")
            .member("Bt", "Priority", "Node (params Node[] children)")
            .member("Bt", "When", "Node (observe Func<bool> condition, Node child)")
            .member("Bt", "Check", "Node (observe Func<bool> condition)")
            .member("Bt", "Run", "Node (Func<Act> action)")
            .member("Bt", "Behavior", "Node (string id)")
            // 試験だけで使う補助
            .global("pick", "Entity? ()")
            .global("use", "void (Entity target)")
            .global("later", "void (Action callback)")
            .global("tick", "void ()")
            .entry("Node (Mob mob)", "AiScript")
            .shared()
            .build();

    /** コンピューターのイベントと HTTP（§3.2）。入口は {@code public override void Main()}（基底 ComputerScript）。 */
    static final Declarations COMPUTER = Declarations.standard()
            .opaque("Direction")
            .alias("HttpResponse", "{ bool Ok; int Status; string Body; string Error; }")
            .namespace("Http")
            .member("Http", "Get", "Task<HttpResponse> (string url)")
            .event(null, "RedstoneChanged", "Action<Direction, int>")
            .entry("void ()", "ComputerScript")
            .build();

    /** 入口を求めない宣言（関数や文を切り出して調べる試験）。 */
    static final Declarations AI_SNIPPET = AI.withoutEntry();
    static final Declarations COMPUTER_SNIPPET = COMPUTER.withoutEntry();
}
