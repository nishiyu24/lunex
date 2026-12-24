package com.nishiyu.lunex.script.lang;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;

/**
 * 試験が使う外の道具（{@code dotnet}・{@code node}）がないときの扱い（S-5）。手元では、その試験を飛ばす。CI（環境変数 {@code CI=true}。
 * GitHub Actions がいつも設定する）では失敗させる。飛ばすと、確かめていないのに合格に見えるため。
 */
public final class ExternalTool {

    private ExternalTool() {
    }

    /** 道具が見つからないときに呼ぶ（戻らない）。 */
    public static void missing(String tool) {
        missing(tool, "true".equals(System.getenv("CI")));
    }

    static void missing(String tool, boolean ci) {
        String message = "試験に使う道具がない: " + tool;
        if (ci) Assertions.fail(message + "（CI では飛ばさない）");
        Assumptions.abort(message);
    }
}
