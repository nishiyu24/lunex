package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayList;
import java.util.List;

/**
 * プログラムと、それが使う補助クラスを 1 つの文字にまとめる（PC-7b）。画面のスクリプトは、コンピューターが文字で渡してクライアントで動くので、
 * コンピューターのワークスペースにある補助クラスを一緒に送る。使うものがなければプログラムの文字のまま。
 *
 * <p>形: {@code //#lunex-files 数}、補助クラスごとに名前の行・文字数の行・中身、最後にプログラム。
 */
public final class ScriptBundle {

    private static final String HEAD = "//#lunex-files ";

    /** 分けた結果。 */
    public record Unpacked(String program, List<Source> files) {
    }

    private ScriptBundle() {
    }

    /** {@code files}（同じワークスペースのファイル）のうち、{@code program} が使うものだけをまとめる。 */
    public static String pack(String program, List<Source> files) {
        if (program.isBlank() || files.isEmpty()) return program;
        List<Source> used = LunexScript.usedFiles(Parser.parse(Source.of(program)), files);
        if (used.isEmpty()) return program;
        StringBuilder sb = new StringBuilder(HEAD).append(used.size()).append('\n');
        for (Source f : used) sb.append(f.name()).append('\n').append(f.text().length()).append('\n').append(f.text());
        return sb.append(program).toString();
    }

    /** {@link #pack} の逆。まとめたものでなければ（形が壊れていても）、全体をプログラムとして返す。 */
    public static Unpacked unpack(String text) {
        Unpacked plain = new Unpacked(text, List.of());
        if (!text.startsWith(HEAD)) return plain;
        try {
            int at = text.indexOf('\n');
            int count = Integer.parseInt(text.substring(HEAD.length(), at));
            at++;
            List<Source> files = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int name = text.indexOf('\n', at);
                int size = text.indexOf('\n', name + 1);
                int length = Integer.parseInt(text.substring(name + 1, size));
                files.add(new Source(text.substring(at, name), text.substring(size + 1, size + 1 + length)));
                at = size + 1 + length;
            }
            return new Unpacked(text.substring(at), List.copyOf(files));
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            return plain;
        }
    }
}
