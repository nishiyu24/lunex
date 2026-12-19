package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.EnumMap;
import java.util.Map;

/**
 * 宣言台帳（{@link ScriptLedger}。PL-3）から作るホストの宣言。文書の例はこちらで検査する（試験用の {@link TestDeclarations} は言語の試験だけに使う）。
 * 機能・権限はすべて持つものとする。
 */
final class LedgerDeclarations {

    private static final Map<HostKind, Declarations> CACHE = new EnumMap<>(HostKind.class);

    private LedgerDeclarations() {
    }

    static synchronized Declarations of(HostKind host) {
        return CACHE.computeIfAbsent(host, h -> {
            ScriptLedger ledger = ScriptLedger.fromRegistries();
            return ledger.declarations(ledger.full(h));
        });
    }

    /**
     * 例の入口の形からホストを選ぶ（{@code Node main(Mob mob)} は AI、{@code Task main(Mob mob)} は個別プログラム、{@code fetch(} を使う例は画面
     * （PL-6c。{@code fetch} は画面にだけある）、ほかはマシン）。
     */
    static HostKind hostOf(String code) {
        if (code.contains("Node main(Mob mob)")) return HostKind.AI;
        if (code.contains("main(Mob mob)")) return HostKind.MOB;
        if (code.contains(" fetch(")) return HostKind.SCREEN;
        return HostKind.MACHINE;
    }

    static Declarations forExample(String code) {
        return of(hostOf(code));
    }
}
