package com.nishiyu.lunex.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * ワークスペースのプログラムの名前と版（PL-4）。エディタ（クライアントの WebSocket）とサーバーのパケット処理の両方で同じ規則を使う。
 *
 * <ul>
 *   <li>名前: {@code /} で区切った相対パス。空の区切り・{@code .}・{@code ..}・{@code .} で始まる区切り（隠しファイル）、
 *       {@code \}・{@code :}・制御文字などを含む名前、絶対パスは拒む（ワークスペースの外へ書けないようにする）</li>
 *   <li>拡張子: {@code .lx}・{@code .lua}・{@code .html}・{@code .css}・{@code .json}・{@code .txt}。ほかは {@code .lx} を足す。
 *       PL-4 で {@code .lx} を知っている拡張子に足し（以前は {@code a.lx} が {@code a.lx.lua} になった）、PL-6c で足す拡張子を {@code .lua} から
 *       {@code .lx} にした（Lua のプログラムはもう動かない。{@code .lua} の名前はそのまま読み書きできる）</li>
 *   <li>版: 保存されている内容の SHA-256（16 進）。保存時に基準の版と比べて、他の編集を上書きしない</li>
 * </ul>
 */
public final class ProgramFiles {

    /** 拡張子を足さずに保存する種類。 */
    public static final List<String> KNOWN_EXTENSIONS = List.of(".lx", ".lua", ".html", ".css", ".json", ".txt");
    public static final int MAX_NAME_LENGTH = 255;
    public static final int MAX_WORKSPACE_LENGTH = 128;

    private ProgramFiles() {
    }

    /** ワークスペースの ID として使えるか（英数字・{@code _}・{@code -}・{@code .}。{@code .} で始まらない）。 */
    public static boolean isValidWorkspace(String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_WORKSPACE_LENGTH || id.startsWith(".")) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '-' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    /**
     * ワークスペースの中の名前として使えるか。末尾の {@code /} はフォルダー（区切りの規則は同じ）。
     */
    public static boolean isValidProgram(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH || name.startsWith("/")) return false;
        String body = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        if (body.isEmpty()) return false;
        for (String part : body.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.startsWith(".")) return false;
            if (part.endsWith(" ") || part.endsWith(".")) return false; // Windows で別の名前と同じになる
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < 0x20 || c == 0x7f || "\\:*?\"<>|".indexOf(c) >= 0) return false;
            }
        }
        return true;
    }

    /** 拡張子を足さない名前に足す拡張子（PL-6c から Lunex Script）。 */
    public static final String DEFAULT_EXTENSION = ".lx";

    /** 知っている拡張子がなければ {@link #DEFAULT_EXTENSION} を足す（フォルダーはそのまま）。 */
    public static String withKnownExtension(String name) {
        if (name == null || name.isEmpty() || name.endsWith("/")) return name;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : KNOWN_EXTENSIONS) if (lower.endsWith(ext)) return name;
        return name + DEFAULT_EXTENSION;
    }

    public static boolean isLunexScript(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".lx");
    }

    /** 内容の版（SHA-256 の 16 進。ないファイルは空の内容と同じ版）。 */
    public static String revision(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * {@code ワークスペース/名前} を分ける。どちらかが規則に合わなければ null。
     */
    public static String[] split(String fullName) {
        if (fullName == null) return null;
        int slash = fullName.indexOf('/');
        if (slash <= 0) return null;
        String ws = fullName.substring(0, slash);
        String name = fullName.substring(slash + 1);
        if (!isValidWorkspace(ws) || !isValidProgram(name)) return null;
        return new String[]{ws, name};
    }
}
