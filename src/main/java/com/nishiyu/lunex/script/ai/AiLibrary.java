package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.types.Declarations;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI のホストの宣言と関数の結び付け（PE-5）。台帳から 1 度だけ作り、すべての定義・個体で共有する。
 * 宣言はエディタ（ホスト {@code ai}）と同じ条件（{@link ScriptLedger#full}。AI の項目に機能・権限の制限はない）で作るので、
 * エディタで誤りのない定義はそのまま読み込める。
 */
public final class AiLibrary {

    private static volatile AiLibrary current;

    private final Declarations declarations;
    private final Natives natives;

    private AiLibrary(ScriptLedger ledger, Map<ResourceLocation, com.nishiyu.lunex.bio.entity.bt.BtNodeSpec> nodes) {
        ScriptLedger.Context ctx = ledger.full(HostKind.AI);
        this.declarations = ledger.declarations(ctx);
        this.natives = ledger.natives(ctx, new AiNatives(nodes));
    }

    /** レジストリから作ったもの（初回に作る。レジストリは起動時に固まるので作り直さない）。 */
    public static AiLibrary get() {
        AiLibrary lib = current;
        if (lib != null) return lib;
        synchronized (AiLibrary.class) {
            if (current == null) {
                Map<ResourceLocation, com.nishiyu.lunex.bio.entity.bt.BtNodeSpec> nodes = new LinkedHashMap<>();
                for (var e : ModRegistries.BT_NODE_REGISTRY.entrySet()) nodes.put(e.getKey().location(), e.getValue());
                current = new AiLibrary(ScriptLedger.fromRegistries(), nodes);
            }
            return current;
        }
    }

    public Declarations declarations() {
        return declarations;
    }

    public Natives natives() {
        return natives;
    }

    /** コンパイルの結果。{@code definition} が null なら {@code problem} に誤りの要約がある。 */
    public record Compiled(AiDefinition definition, List<Diagnostic> diagnostics, String problem) {
        public boolean ok() {
            return definition != null;
        }
    }

    /** 誤りの要約（ログ用。最初の 5 件。{@code 行:列 code: 文言}）。 */
    private static String summary(Source source, List<Diagnostic> diagnostics) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Diagnostic d : diagnostics) {
            if (!d.isError()) continue;
            if (n++ == 5) {
                sb.append(" ...");
                break;
            }
            if (!sb.isEmpty()) sb.append("; ");
            sb.append(d.describe(source));
        }
        return sb.toString();
    }

    /** 検査してコンパイルする（純粋な計算。どのスレッドからでもよい）。 */
    public Compiled compile(String id, String origin, String text, long version) {
        Source source = Source.of(text);
        LunexScript.Analysis a = LunexScript.analyze(source, declarations);
        if (a.hasErrors()) return new Compiled(null, a.diagnostics(), summary(source, a.diagnostics()));
        try {
            return new Compiled(new AiDefinition(id, origin, text, Compiler.compile(a), natives, version), a.diagnostics(), "");
        } catch (Compiler.CompileException e) {
            return new Compiled(null, a.diagnostics(), e.getMessage());
        }
    }
}
