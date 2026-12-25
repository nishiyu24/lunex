package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.common.util.WorkspaceFiles;

import java.util.Locale;

/** IDE の画面の文言（PI-1。ゲームの言語が日本語なら日本語、ほかは英語）。{@code %s} に値が入る。 */
enum IdeText {
    TITLE("Lunex IDE", "Lunex IDE"),
    SAVE("Save", "保存"),
    UNDO("Undo", "元に戻す"),
    REDO("Redo", "やり直す"),
    NEW("New", "新規"),
    DELETE("Delete", "削除"),
    BROWSER("Open in browser", "ブラウザで開く"),
    MODE_TEXT("Text", "文字"),
    MODE_BOTH("Both", "並べる"),
    MODE_BLOCKS("Blocks", "ブロック"),
    CLOSE("Close", "閉じる"),
    WIDEN("Widen", "広げる"),
    NARROW("Shrink", "縮める"),
    REFRESH("Refresh", "更新"),
    CREATE("Create", "作る"),
    CANCEL("Cancel", "やめる"),
    PROBLEMS("Problems", "問題"),
    NO_PROBLEMS("No problems.", "問題はありません。"),
    CHECKING("Checking…", "調べています…"),
    NOT_CHECKED("This kind of file is not checked.", "この種類のファイルは検査しません。"),
    PLACE_COMPUTER("This computer", "このコンピューター"),
    PLACE_MOB("This mob", "このモブ"),
    PLACE_AI("Shared AI", "共有 AI"),
    HOST_COMPUTER("Computer program", "コンピューターのプログラム"),
    HOST_SCREEN("Screen", "画面"),
    HOST_MOB("Mob program", "モブのプログラム"),
    HOST_AI("AI definition", "AI の定義"),
    HOST_TEXT("Text", "文字"),
    HOST_LIBRARY("Helper class", "補助クラス"),
    NEW_NAME("File name (lib/Name.cs for a helper class)", "ファイルの名前（補助クラスは lib/Name.cs）"),
    NEW_KIND("Kind of .cs file", ".cs の種類"),
    NO_FILE("Choose a file on the left, or make a new one.", "左からファイルを選ぶか、新しく作ってください。"),
    NO_FILES("No files yet.", "ファイルはまだありません。"),
    UNREADABLE("(not text)", "（読めない）"),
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
    // ブロックの面（PI-2）
    B_AS_CODE("Show as code", "コードで表示"),
    B_AS_WORDS("Show as words", "言葉で表示"),
    B_TIDY("Tidy", "整頓"),
    B_EXTRACT("Extract function", "関数に切り出す"),
    B_HINT("Double-click: edit / Shift+click: select a range / Ctrl+drag: copy", "ダブルクリック: 書き換え　Shift+クリック: 範囲　Ctrl+ドラッグ: 写す"),
    B_FIND("Search blocks", "ブロックを探す"),
    B_NO_MATCH("Nothing matches.", "当てはまるものがありません。"),
    B_PALETTE_HELP("Drag a block onto the surface. Drop a block here to delete it.", "ブロックを面へ運んで置きます。ここへ運んだブロックは消えます。"),
    B_BROKEN("The text has a syntax error. The blocks show the last correct text and cannot be changed.",
            "文字に構文の誤りがあります。ブロックは最後に正しかった内容で、直すまで操作できません。"),
    B_FOLDED("… %s blocks", "… ブロック %s 個"),
    B_OMITTED("Omitted (default values):", "省いた引数（既定値）:"),
    B_ADD_HERE("Add a block here", "ここにブロックを足す"),
    B_CHOOSE("Choose a value", "値を選ぶ"),
    B_EDIT("Edit as text", "文字で書き換える"),
    B_RENAME("New name", "新しい名前"),
    B_RENAME_OTHERS("Other files use this name (%s). Rename it there too and save them all?", "ほかのファイルでも使っている名前です（%s）。そこでも変えて、すべて保存しますか？"),
    B_RENAME_ALL("Rename and save", "変えて保存"),
    B_EXTRACT_NAME("Name of the new function", "新しい関数の名前"),
    B_DELETES("Delete", "消す"),
    B_VANISHES("Removed if dropped here", "ここで離すと消えます"),
    B_NOTHING("Nothing is added here", "ここでは何も足しません"),
    B_NEW_ROOT("Adds a new member here", "ここに新しく作ります"),
    B_REMOVED("Removed. You can undo it.", "消しました。元に戻せます。"),
    B_ONE_AT_A_TIME("Only one block can be deleted at a time.", "消せるのは 1 つずつです。"),
    X_SYNTAX("That would break the syntax.", "その場所では構文が成り立ちません。"),
    X_TYPE("The type does not fit there.", "その場所とは型が合いません。"),
    X_SCOPE("The variable cannot be used there.", "その場所では、この変数を使えません。"),
    X_SHADOWED("Another variable with the same name is used there.", "その場所では、同じ名前の別の変数を指してしまいます。"),
    X_NEEDED("This place cannot be left empty. Drop another block on it.", "この場所は空にできません。別のブロックを重ねて替えてください。"),
    X_NOT_MOVABLE("This cannot be moved.", "これは動かせません。"),
    X_WRONG_PLACE("That does not fit there.", "その場所に置ける形ではありません。"),
    X_INTO_ITSELF("A block cannot be moved into itself.", "自分の中へは動かせません。"),
    X_NOT_EDITABLE("This cannot be edited here.", "ここは書き換えられません。"),
    X_STALE("The text has changed. Try again after the blocks are updated.", "文字が変わりました。ブロックが新しくなってから、もう一度試してください。"),
    X_ASSIGNS_OUTER("Cannot extract: it assigns to an outer variable.", "外側の変数へ代入しているので切り出せません。"),
    X_USED_AFTER("Cannot extract: a name declared there is used later.", "範囲で宣言した名前を後で使っているので切り出せません。"),
    X_RETURN("Cannot extract: it contains return.", "return があるので切り出せません。"),
    X_JUMP("Cannot extract: break or continue leaves the range.", "範囲の外へ抜ける break・continue があるので切り出せません。"),
    X_LOCAL_FUNCTION("Cannot extract: it uses an outer local function.", "外側のローカル関数を使っているので切り出せません。"),
    X_REASSIGNED("Cannot extract: an outer variable that changes later is read by a lambda or after await.",
            "後で変わる外側の変数を、ラムダか await の後で読んでいるので切り出せません。"),
    X_UNNAMED_TYPE("Cannot extract: a parameter type cannot be written.", "引数の型を書けないので切り出せません。"),
    X_TYPE_CHANGED("Cannot do this: the result would not type-check.", "行うと型の誤りが出るので、できません。"),
    X_TOP_LEVEL("Declarations cannot be extracted.", "宣言は切り出せません。"),
    X_HAS_ERRORS("Fix the errors first.", "先に誤りを直してください。"),
    X_NAME_IN_USE("That name is already used.", "その名前はもう使われています。"),
    X_CAPTURED("Another variable with that name would be hidden.", "同じ名前の別の変数を隠す（隠される）ので変えられません。"),
    X_OTHER_SYNTAX("Another file has a syntax error. Fix it first.", "ほかのファイルに構文の誤りがあります。先に直してください。"),
    X_UNSAVED("Save this file first.", "先にこのファイルを保存してください。"),
    X_NOT_RENAMABLE("This name cannot be changed.", "この名前は変えられません。"),
    // 保存・読み込みを拒んだ理由
    R_SYNTAX("Not saved: fix the syntax errors first.", "保存していません。先に構文の誤りを直してください。"),
    R_ERRORS("Not saved: fix the errors first.", "保存していません。先に誤りを直してください。"),
    R_UNKNOWN("No reply from the server. It may or may not have been done. Open the file again to check.",
            "サーバーから応答がありません。反映されたかは分かりません。ファイルを開き直して確かめてください。"),
    R_BUSY("Still working on the previous request.", "前の操作がまだ終わっていません。"),
    R_PERMISSION("You cannot edit these files. Open the computer or the mob in the game first.",
            "このファイルは編集できません。先にゲームの中でコンピューターかモブを開いてください。"),
    R_PERMISSION_AI("Only operators can change AI definitions.", "AI の定義を変えられるのは OP だけです。"),
    R_BAD_NAME("This name cannot be used.", "この名前は使えません。"),
    R_BAD_AI_NAME("AI definitions need a lowercase name such as guard.cs (a-z, 0-9, _, -, ., /).",
            "AI の定義の名前は guard.cs のように小文字にしてください（a-z・0-9・_・-・.・/）。"),
    R_LOAD_FAILED("Could not read it from the server.", "サーバーから読めませんでした。"),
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

    /** ブロックの操作を拒んだ理由の文（PI-2）。 */
    static String blockReason(Locale locale, String reason, boolean ai) {
        return switch (reason) {
            case "syntax" -> X_SYNTAX.get(locale);
            case "type_mismatch" -> X_TYPE.get(locale);
            case "out_of_scope" -> X_SCOPE.get(locale);
            case "shadowed" -> X_SHADOWED.get(locale);
            case "needed" -> X_NEEDED.get(locale);
            case "not_movable" -> X_NOT_MOVABLE.get(locale);
            case "wrong_place", "bad_code", "not_statement" -> X_WRONG_PLACE.get(locale);
            case "bad_target" -> X_INTO_ITSELF.get(locale);
            case "not_editable" -> X_NOT_EDITABLE.get(locale);
            case "stale", "stale_view", "unknown_node", "unknown_list", "bad_index" -> X_STALE.get(locale);
            case "assigns_outer" -> X_ASSIGNS_OUTER.get(locale);
            case "used_after" -> X_USED_AFTER.get(locale);
            case "return" -> X_RETURN.get(locale);
            case "jump" -> X_JUMP.get(locale);
            case "local_function" -> X_LOCAL_FUNCTION.get(locale);
            case "reassigned_outer" -> X_REASSIGNED.get(locale);
            case "unnamed_type" -> X_UNNAMED_TYPE.get(locale);
            case "type_changed" -> X_TYPE_CHANGED.get(locale);
            case "top_level" -> X_TOP_LEVEL.get(locale);
            case "has_errors" -> X_HAS_ERRORS.get(locale);
            case "name_in_use" -> X_NAME_IN_USE.get(locale);
            case "captured" -> X_CAPTURED.get(locale);
            case "other_file_syntax" -> X_OTHER_SYNTAX.get(locale);
            case "unsaved" -> X_UNSAVED.get(locale);
            case "not_renamable" -> X_NOT_RENAMABLE.get(locale);
            default -> reason(locale, reason, ai);
        };
    }

    /** 保存・読み込みを拒んだ理由の文。 */
    static String reason(Locale locale, String reason, boolean ai) {
        return switch (reason) {
            case "syntax" -> R_SYNTAX.get(locale);
            case "errors" -> R_ERRORS.get(locale);
            case "unknown" -> R_UNKNOWN.get(locale);
            case "busy" -> R_BUSY.get(locale);
            case "permission" -> (ai ? R_PERMISSION_AI : R_PERMISSION).get(locale);
            case "bad_name" -> R_BAD_NAME.get(locale);
            case "load_failed" -> R_LOAD_FAILED.get(locale);
            case "too_large" -> R_TOO_LARGE.get(locale);
            default -> {
                WorkspaceFiles.Status status = WorkspaceFiles.Status.of(reason); // io_error・unreadable など
                yield status == null ? R_OTHER.get(locale, reason) : status.message(locale.getLanguage().equals("ja"));
            }
        };
    }
}
