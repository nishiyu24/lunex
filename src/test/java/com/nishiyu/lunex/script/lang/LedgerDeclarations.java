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

    /** 例のクラスの基底からホストを選ぶ（PC-1。{@code : AiScript} は AI、{@code : MobScript} は個別プログラムなど。なければコンピューター）。 */
    static HostKind hostOf(String code) {
        for (HostKind h : HostKind.values()) if (code.contains(": " + h.baseClass() + " {")) return h;
        return HostKind.COMPUTER;
    }

    static Declarations forExample(String code) {
        return of(hostOf(code));
    }
}
