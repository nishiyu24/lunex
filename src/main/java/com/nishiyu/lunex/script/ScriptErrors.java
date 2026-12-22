package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.run.ScriptError;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 起動できない誤りと実行時の誤りの、画面・端末に出す文字（どのホストでも同じ形）。補助クラスの中の位置にはファイルの名前が付く（PC-7b）。 */
public final class ScriptErrors {

    private static final int SHOWN = 5;

    private ScriptErrors() {
    }

    /** 誤り（{@code 行:列 文言}。最初の 5 件）。 */
    public static List<String> of(LunexScript.Analysis a, Locale locale) {
        // 補助クラスのファイルを起動しようとした: 基底や入口がないという誤りの並びより、使い方を伝える
        if (LunexScript.isLibrary(a.syntax()) && !a.syntax().hasErrors()) {
            String name = a.syntax().program().classDecl().name.name;
            return List.of(locale.getLanguage().equals("ja") ? name + " は補助クラスなので、それだけでは動きません。使うプログラムを動かします"
                    : name + " is a helper class and does not run by itself; run a program that uses it");
        }
        List<String> out = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) {
            if (!d.isError()) continue;
            if (out.size() == SHOWN) {
                out.add("...");
                break;
            }
            out.add(a.source().locate(d.span().start()) + " " + d.message(locale));
        }
        return out;
    }

    /** 実行時の誤りの位置（{@code 行:列 }。分からなければ空）。 */
    public static String position(ScriptError error, Source source) {
        return error.span() != null && source != null && error.span().start() <= source.text().length()
                ? source.locate(error.span().start()) + " " : "";
    }
}
