package com.nishiyu.lunex.script.editor.ide;

import java.util.Locale;

/** IDE の画面の文言（PI-1。ゲームの言語が日本語なら日本語、ほかは英語）。{@code %s} に値が入る。 */
enum IdeText {
    TITLE("Lunex IDE", "Lunex IDE"),
    SAVE("Save", "保存"),
    UNDO("Undo", "元に戻す"),
    REDO("Redo", "やり直す"),
    NEW("New", "新規"),
    DELETE("Delete", "削除"),
    BLOCKS("Blocks (browser)", "ブロック（ブラウザ）"),
    CLOSE("Close", "閉じる"),
    REFRESH("Refresh", "更新"),
    CREATE("Create", "作る"),
    CANCEL("Cancel", "やめる"),
    PROBLEMS("Problems", "問題"),
    NO_PROBLEMS("No problems.", "問題はありません。"),
    CHECKING("Checking…", "調べています…"),
    NOT_CHECKED("This kind of file is not checked.", "この種類のファイルは検査しません。"),
    PLACE_MACHINE("This machine", "このマシン"),
    PLACE_MOB("This mob", "このモブ"),
    PLACE_AI("Shared AI", "共有 AI"),
    HOST_MACHINE("Machine program", "マシンのプログラム"),
    HOST_SCREEN("Screen", "画面"),
    HOST_MOB("Mob program", "モブのプログラム"),
    HOST_AI("AI definition", "AI の定義"),
    HOST_TEXT("Text", "文字"),
    HOST_LIBRARY("Helper class", "補助クラス"),
    NEW_NAME("File name (lib/Name.cs for a helper class)", "ファイルの名前（補助クラスは lib/Name.cs）"),
    NEW_KIND("Kind of .cs file", ".cs の種類"),
    NO_FILE("Choose a file on the left, or make a new one.", "左からファイルを選ぶか、新しく作ってください。"),
    NO_FILES("No files yet.", "ファイルはまだありません。"),
    POSITION("Ln %s, Col %s", "%s 行 %s 列"),
    LOADING("Opening %s…", "%s を開いています…"),
    OPENED("Opened %s.", "%s を開きました。"),
    NEW_FILE("%s is new. It is stored when you save it.", "%s は新しいファイルです。保存すると作られます。"),
    EXISTS("%s already exists. Opened it.", "%s はもうあります。開きました。"),
    SAVING("Saving…", "保存しています…"),
    SAVED("Saved %s.", "%s を保存しました。"),
    DELETED("Deleted %s.", "%s を消しました。"),
    DRAFT("Restored your unsaved changes to %s.", "%s の保存していない変更を戻しました。"),
    DRAFT_STALE("Restored your unsaved changes to %s. The saved file was changed elsewhere since then.",
            "%s の保存していない変更を戻しました。その後、保存されている内容はほかで変わっています。"),
    DISCARD("Discard them", "変更を捨てる"),
    KEEP("Keep", "残す"),
    CONFLICT("%s was saved from somewhere else after you opened it.", "%s は、開いた後にほかで保存されました。"),
    OVERWRITE("Replace it with mine", "自分の内容で上書き"),
    LOAD_THEIRS("Load the saved one", "保存されている内容を読む"),
    CONFIRM_DELETE("Delete %s? This cannot be undone.", "%s を消しますか？ 元に戻せません。"),
    AFFECTED("Programs that use this helper class restart from Main (their saved state is lost):",
            "この補助クラスを使うプログラムは、保存した実行状態を失い、Main から始まります:"),
    SAVE_FIRST("Save the file first. The browser shows the saved file.", "先に保存してください。ブラウザには保存した内容が出ます。"),
    IN_BROWSER("Opened in the browser. Save on one side at a time.", "ブラウザで開きました。保存は片方ずつ行ってください。"),
    NO_BROWSER("The browser editor is turned off (enableWebServer in the config).", "ブラウザのエディタは止めてあります（設定の enableWebServer）。"),
    DRAFTS_KEPT("[Lunex] Unsaved changes are kept until you quit the game.", "[Lunex] 保存していない変更は、ゲームを終えるまで残ります。"),
    // 保存・読み込みを拒んだ理由
    R_SYNTAX("Not saved: fix the syntax errors first.", "保存していません。先に構文の誤りを直してください。"),
    R_ERRORS("Not saved: fix the errors first.", "保存していません。先に誤りを直してください。"),
    R_UNKNOWN("No reply from the server. It may or may not have been done. Open the file again to check.",
            "サーバーから応答がありません。反映されたかは分かりません。ファイルを開き直して確かめてください。"),
    R_BUSY("Still working on the previous request.", "前の操作がまだ終わっていません。"),
    R_PERMISSION("You cannot edit these files. Open the machine or the mob in the game first.",
            "このファイルは編集できません。先にゲームの中でマシンかモブを開いてください。"),
    R_PERMISSION_AI("Only operators can change AI definitions.", "AI の定義を変えられるのは OP だけです。"),
    R_BAD_NAME("This name cannot be used.", "この名前は使えません。"),
    R_BAD_AI_NAME("AI definitions need a lowercase name such as guard.cs (a-z, 0-9, _, -, ., /).",
            "AI の定義の名前は guard.cs のように小文字にしてください（a-z・0-9・_・-・.・/）。"),
    R_LOAD_FAILED("Could not read it from the server.", "サーバーから読めませんでした。"),
    R_IO_ERROR("The server could not write the file.", "サーバーがファイルを書けませんでした。"),
    R_TOO_LARGE("The file is too large.", "ファイルが大きすぎます。"),
    R_OTHER("Not done (%s).", "できませんでした（%s）。");

    private final String en;
    private final String ja;

    IdeText(String en, String ja) {
        this.en = en;
        this.ja = ja;
    }

    String get(Locale locale, Object... args) {
        String s = locale.getLanguage().equals("ja") ? ja : en;
        return args.length == 0 ? s : String.format(Locale.ROOT, s, args);
    }

    /** 拒んだ理由の文。 */
    static String reason(Locale locale, String reason, boolean ai) {
        return switch (reason) {
            case "syntax" -> R_SYNTAX.get(locale);
            case "errors" -> R_ERRORS.get(locale);
            case "unknown" -> R_UNKNOWN.get(locale);
            case "busy" -> R_BUSY.get(locale);
            case "permission" -> (ai ? R_PERMISSION_AI : R_PERMISSION).get(locale);
            case "bad_name" -> R_BAD_NAME.get(locale);
            case "load_failed" -> R_LOAD_FAILED.get(locale);
            case "io_error" -> R_IO_ERROR.get(locale);
            case "too_large" -> R_TOO_LARGE.get(locale);
            default -> R_OTHER.get(locale, reason);
        };
    }
}
