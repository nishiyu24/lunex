package com.nishiyu.lunex.script.lang.compile;

/**
 * 命令列の命令（PL-2）。スタック型で、1 命令は「命令番号 + 決まった数の整数の引数」。
 * {@link #MAKE_CLOSURE}・{@link #NEW_OBJECT}・{@link #ARRANGE}・{@link #WITH} だけは引数の数が可変（最初の引数で決まる）。
 *
 * <p>命令の番号と引数の形を変えたら {@link CompiledProgram#BYTECODE_VERSION} を上げる（保存した実行状態の命令位置が変わるため）。
 */
public final class Op {

    private Op() {
    }

    // ---- 値 ----
    /** 定数表の値を積む。引数: 定数の番号。 */
    public static final int CONST = 0;
    public static final int NULL = 1;
    public static final int TRUE = 2;
    public static final int FALSE = 3;
    /** int を積む。引数: 値。 */
    public static final int INT = 4;
    public static final int POP = 5;
    public static final int DUP = 6;

    // ---- 変数 ----
    /** 引数: 枠の番号。 */
    public static final int LOAD_LOCAL = 7;
    public static final int STORE_LOCAL = 8;
    /** 捕捉される変数の格納場所を新しく作る（ブロックに入るたび・foreach の反復ごと）。引数: 枠の番号。 */
    public static final int NEW_CELL = 9;
    /** 捕捉される引数を格納場所に入れ替える。引数: 枠の番号。 */
    public static final int BOX_LOCAL = 10;
    public static final int LOAD_CELL = 11;
    public static final int STORE_CELL = 12;
    /** 関数が捕捉した格納場所。引数: 捕捉の番号。 */
    public static final int LOAD_CAPTURE = 13;
    public static final int STORE_CAPTURE = 14;
    /** 一番外側の関数・const。引数: 番号。 */
    public static final int LOAD_MODULE = 15;
    public static final int STORE_MODULE = 16;
    /** ホストと標準の名前。引数: 名前表の番号。 */
    public static final int LOAD_GLOBAL = 17;
    /** 関数の値を作る。引数: 関数の番号、捕捉の数 n、続いて n 組の（0: 枠の格納場所 / 1: 自分の捕捉, 番号）。 */
    public static final int MAKE_CLOSURE = 18;

    // ---- 分岐（飛び先は命令列の絶対位置） ----
    public static final int JUMP = 19;
    /** 取り出して偽なら飛ぶ。 */
    public static final int JUMP_IF_FALSE = 20;
    public static final int JUMP_IF_TRUE = 21;
    /** 一番上が null なら残したまま飛ぶ（{@code ?.} の打ち切り）。 */
    public static final int JUMP_IF_NULL = 22;
    /** 一番上が null でなければ残したまま飛ぶ。null なら取り除いて進む（{@code ??}）。 */
    public static final int JUMP_IF_NOT_NULL = 23;
    /** 省略できる引数が渡されていれば飛ぶ。引数: 枠の番号、飛び先。 */
    public static final int JUMP_IF_PRESENT = 24;

    // ---- 演算（int と double は型から選ぶ） ----
    public static final int ADD_I = 25;
    public static final int SUB_I = 26;
    public static final int MUL_I = 27;
    public static final int DIV_I = 28;
    public static final int MOD_I = 29;
    public static final int ADD_D = 30;
    public static final int SUB_D = 31;
    public static final int MUL_D = 32;
    public static final int DIV_D = 33;
    public static final int MOD_D = 34;
    public static final int NEG_I = 35;
    public static final int NEG_D = 36;
    public static final int BAND = 37;
    public static final int BOR = 38;
    public static final int BXOR = 39;
    public static final int SHL = 40;
    public static final int SHR = 41;
    public static final int BNOT = 42;
    public static final int NOT = 43;
    public static final int LT_I = 44;
    public static final int LE_I = 45;
    public static final int GT_I = 46;
    public static final int GE_I = 47;
    public static final int LT_D = 48;
    public static final int LE_D = 49;
    public static final int GT_D = 50;
    public static final int GE_D = 51;
    public static final int EQ = 52;
    public static final int NE = 53;
    /** 片方が文字列の {@code +}。 */
    public static final int CONCAT = 54;
    /** {@code $"…"}。引数: 部分の数。 */
    public static final int INTERP = 55;
    /** int を double に（それ以外はそのまま）。 */
    public static final int I2D = 56;
    /** {@code (int)x}（小数点以下を切り捨て）。 */
    public static final int D2I = 57;
    /** json の値を型の決まった場所へ渡す境界の検査。引数: 型表の番号、経路の番号。 */
    public static final int CHECK_TYPE = 58;

    // ---- 項目・添字・呼び出し ----
    /** 文字列・配列・Map・数・ホストの値・API の入れ物の項目（関数なら値として取り出す）。引数: 名前表の番号。 */
    public static final int GET_MEMBER = 59;
    /** オブジェクト・json の項目に入れる。[obj, value] → [value]。引数: 名前表の番号。 */
    public static final int SET_MEMBER = 60;
    public static final int GET_INDEX = 61;
    /** [obj, index, value] → [value]。 */
    public static final int SET_INDEX = 62;
    /** [fn, 引数…] → [結果]。引数: 引数の数。 */
    public static final int CALL = 63;
    /** [obj, 引数…] → [結果]。引数: 名前表の番号、引数の数。 */
    public static final int CALL_METHOD = 64;
    public static final int RETURN = 65;
    /** 引数: 要素の数。 */
    public static final int NEW_ARRAY = 66;
    /** 引数: 項目の数 n、record の名前の名前表の番号、続いて n 個の項目の名前の名前表の番号。 */
    public static final int NEW_OBJECT = 67;
    public static final int NEW_MAP = 68;
    public static final int AWAIT = 69;
    /** foreach の対象の長さ（配列でなければ実行時の誤り）。 */
    public static final int ARRAY_LEN = 70;
    /** オブジェクト・dynamic の項目を読む（dynamic で項目がなければ null）。引数: 名前表の番号。 */
    public static final int GET_FIELD = 71;

    // ---- PC-2: Dictionary・List・IEnumerable ----
    /** {@code Dictionary} の添字を読む。[dict, key] → [value]。鍵がなければ実行時の誤り（C# の KeyNotFoundException）。 */
    public static final int GET_ITEM = 72;
    /** {@code Dictionary} の添字に入れる（なければ足す）。[dict, key, value] → [value]。 */
    public static final int SET_ITEM = 73;
    /** {@code List} の添字に入れる（版を進める）。[list, index, value] → [value]。 */
    public static final int SET_LIST_ITEM = 74;
    /** {@code List}・{@code IEnumerable} の foreach を始める。[src] → [読む並び, 版]。辞書と、辞書の Keys・Values は今の鍵の写しを読む。 */
    public static final int ITER_START = 75;
    /**
     * foreach の次の要素。引数: 元・読む並び・版・位置の局所変数の番号と、終わりの飛び先。版が変わっていれば実行時の誤り
     * （C# の InvalidOperationException）。辞書から消えた鍵は飛ばす。次があれば要素を積み、なければ飛ぶ。
     */
    public static final int ITER_NEXT = 76;

    // ---- PC-3: 名前付き引数 ----
    /**
     * 書いた順に積んだ引数を、実行時の並び（置き場所の順）に並べ替える。引数: 積んだ数 k、並びの長さ n、続いて k 個の置き場所。
     * [v0 … vk-1] → [a0 … an-1]（置き場所のない所は「省いた」印 {@code Values.UNSET}）。
     */
    public static final int ARRANGE = 77;

    // ---- PC-6a: enum ----
    /** enum の値を int に（{@code (int)State.Idle}）。 */
    public static final int E2I = 78;
    /** int を enum の値に（{@code (State)1}）。引数: 定数表の番号（{@code Type.EnumType}）。 */
    public static final int TO_ENUM = 79;

    // ---- PC-6b: パターン ----
    /**
     * 型のパターン（{@code e is Mob}・{@code d is int}）。値を取り出し、型表の型の値なら true（null は false）。
     * ホストの型は親の型をたどって比べる。引数: 型表の番号。
     */
    public static final int IS_TYPE = 80;
    /** どの腕にも合わない {@code switch} 式（調べた値を取り出して実行時の誤り。網羅の検査を通ったプログラムでは起きない）。 */
    public static final int NO_MATCH = 81;

    // ---- PC-6d: 自分で書く record ----
    /**
     * record のメソッドを呼ぶ。[受け手, 引数…] → [結果]。メソッドは受け手を 0 番の引数に取る関数で、一番外側の格納場所にある。受け手が null なら
     * 実行時の誤り。引数: 一番外側の番号、引数の数（受け手を除く）。
     */
    public static final int CALL_MODULE = 82;
    /** {@code r with { X = 1 }}。[record, 値…] → [新しい record]。引数: 項目の数 n、続いて n 個の項目の名前の名前表の番号。 */
    public static final int WITH = 83;

    // ---- PC-6e: タプル ----
    /** タプルを作る。[v0 … vn-1] → [タプル]。引数: 要素の数。 */
    public static final int NEW_TUPLE = 84;
    /** タプル・{@code KeyValuePair} の要素を読む。引数: 要素の番号（0 から。{@code Key} は 0、{@code Value} は 1）。 */
    public static final int TUPLE_ITEM = 85;
    /** タプルの int の要素を、型表の型が double の所だけ double にする（{@code (int, int)} の値を {@code (double, double)} に入れる）。引数: 型表の番号。 */
    public static final int CONVERT_TUPLE = 86;

    // ---- PC-6f: 書式 ----
    /** 補間の置換 1 つを書式と幅で文字にする。[値, 幅（なければ 0）] → [文字]。引数: 書式の名前の番号（なければ -1）。 */
    public static final int FORMAT = 87;

    // ---- PC-6g: 例外 ----
    /** 例外を投げる。[例外] → 。誤りの位置はこの命令になる。 */
    public static final int THROW = 88;
    /** catch で受けた例外を投げ直す（{@code throw;}。誤りの位置は変えない）。[例外] → 。 */
    public static final int RETHROW = 89;
    /** catch の {@code when} の条件の終わり。[bool] → 。true ならその catch へ巻き戻し、false なら次を探す。 */
    public static final int END_FILTER = 90;
    /** finally の終わり。引数: どう終わったかの局所変数の番号。巻き戻しの途中なら続け、そうでなければ次の命令へ。 */
    public static final int END_FINALLY = 91;
    /**
     * 例外を作る。[引数…] → [例外]。引数: 型の名前の番号、引数の役割（下位から 2 ビットずつ: 1 = message、2 = paramName、
     * 3 = innerException）。
     */
    public static final int NEW_EXCEPTION = 92;
    /** {@code List} の添字を読む（範囲外は、C# と同じく配列と違う ArgumentOutOfRangeException）。 */
    public static final int GET_LIST_ITEM = 93;

    // ---- PC-6h: char・位置の添字・新しい集まり ----
    /** char を int に（ほかの値と null はそのまま）。 */
    public static final int C2I = 94;
    /** int を char に（{@code (char)n}。下位の 16 ビット。ほかの値と null はそのまま）。 */
    public static final int I2C = 95;
    /** {@code xs[^n]} の添字。[配列・List・文字列, n] → [長さ - n]。長さは n を計算した後で読む（C# と同じ）。 */
    public static final int FROM_END = 96;
    /**
     * {@code xs[a..b]}（写し）。[元, 書いた端…] → [写し]。引数: 形（{@link #SLICE_START} などの和）。
     */
    public static final int SLICE = 97;
    /** 空の集まりを作る。引数: 0 = HashSet、1 = Queue、2 = Stack。{@link #NEW_BUILDER} は [最初の文字列か null] → [StringBuilder]。 */
    public static final int NEW_COLL = 98;
    /** record の項目を読む（{@link #GET_FIELD} との違いは、受け手が null のとき C# と同じ NullReferenceException になること）。引数: 名前表の番号。 */
    public static final int GET_PROPERTY = 99;
    /** 配列・文字列の添字を読む（{@link #GET_INDEX} は dynamic だけ。null のときの例外が違う）。 */
    public static final int GET_ELEMENT = 100;
    /** 配列の添字に入れる（{@link #SET_INDEX} は dynamic だけ）。[array, index, value] → [value]。 */
    public static final int SET_ELEMENT = 101;

    /** {@link #SLICE} の形: 始まりがある・始まりが {@code ^}・終わりがある・終わりが {@code ^}・元が List・元が文字列。 */
    public static final int SLICE_START = 1, SLICE_START_FROM_END = 2, SLICE_END = 4, SLICE_END_FROM_END = 8, SLICE_LIST = 16, SLICE_STRING = 32;
    /** {@link #NEW_COLL} の引数: StringBuilder。 */
    public static final int NEW_BUILDER = 3;

    public static final int COUNT = 102;

    private static final String[] NAMES = {
            "CONST", "NULL", "TRUE", "FALSE", "INT", "POP", "DUP",
            "LOAD_LOCAL", "STORE_LOCAL", "NEW_CELL", "BOX_LOCAL", "LOAD_CELL", "STORE_CELL", "LOAD_CAPTURE", "STORE_CAPTURE",
            "LOAD_MODULE", "STORE_MODULE", "LOAD_GLOBAL", "MAKE_CLOSURE",
            "JUMP", "JUMP_IF_FALSE", "JUMP_IF_TRUE", "JUMP_IF_NULL", "JUMP_IF_NOT_NULL", "JUMP_IF_PRESENT",
            "ADD_I", "SUB_I", "MUL_I", "DIV_I", "MOD_I", "ADD_D", "SUB_D", "MUL_D", "DIV_D", "MOD_D", "NEG_I", "NEG_D",
            "BAND", "BOR", "BXOR", "SHL", "SHR", "BNOT", "NOT",
            "LT_I", "LE_I", "GT_I", "GE_I", "LT_D", "LE_D", "GT_D", "GE_D", "EQ", "NE", "CONCAT", "INTERP", "I2D", "D2I", "CHECK_TYPE",
            "GET_MEMBER", "SET_MEMBER", "GET_INDEX", "SET_INDEX", "CALL", "CALL_METHOD", "RETURN",
            "NEW_ARRAY", "NEW_OBJECT", "NEW_MAP", "AWAIT", "ARRAY_LEN", "GET_FIELD",
            "GET_ITEM", "SET_ITEM", "SET_LIST_ITEM", "ITER_START", "ITER_NEXT",
            "ARRANGE",
            "E2I", "TO_ENUM",
            "IS_TYPE", "NO_MATCH",
            "CALL_MODULE", "WITH",
            "NEW_TUPLE", "TUPLE_ITEM", "CONVERT_TUPLE",
            "FORMAT",
            "THROW", "RETHROW", "END_FILTER", "END_FINALLY", "NEW_EXCEPTION", "GET_LIST_ITEM",
            "C2I", "I2C", "FROM_END", "SLICE", "NEW_COLL", "GET_PROPERTY", "GET_ELEMENT", "SET_ELEMENT",
    };

    /** 決まった引数の数（{@link #MAKE_CLOSURE}・{@link #NEW_OBJECT}・{@link #ARRANGE}・{@link #WITH} は先頭の固定部分だけ）。 */
    private static final int[] OPERANDS = new int[COUNT];

    static {
        if (NAMES.length != COUNT) throw new AssertionError("Op names");
        for (int op : new int[]{CONST, INT, LOAD_LOCAL, STORE_LOCAL, NEW_CELL, BOX_LOCAL, LOAD_CELL, STORE_CELL, LOAD_CAPTURE,
                STORE_CAPTURE, LOAD_MODULE, STORE_MODULE, LOAD_GLOBAL, JUMP, JUMP_IF_FALSE, JUMP_IF_TRUE, JUMP_IF_NULL,
                JUMP_IF_NOT_NULL, INTERP, GET_MEMBER, SET_MEMBER, CALL, NEW_ARRAY, GET_FIELD, TO_ENUM, IS_TYPE, WITH, NEW_TUPLE,
                TUPLE_ITEM, CONVERT_TUPLE, FORMAT, END_FINALLY, SLICE, NEW_COLL, GET_PROPERTY}) {
            OPERANDS[op] = 1;
        }
        for (int op : new int[]{MAKE_CLOSURE, JUMP_IF_PRESENT, CHECK_TYPE, CALL_METHOD, CALL_MODULE, NEW_EXCEPTION}) OPERANDS[op] = 2;
        OPERANDS[NEW_OBJECT] = 2;
        OPERANDS[ARRANGE] = 2;
        OPERANDS[ITER_NEXT] = 5;
    }

    public static String name(int op) {
        return op >= 0 && op < COUNT ? NAMES[op] : "?" + op;
    }

    /** {@code pc} の命令の長さ（引数を含む）。 */
    public static int length(int[] code, int pc) {
        int op = code[pc];
        return switch (op) {
            case MAKE_CLOSURE -> 3 + 2 * code[pc + 2];
            case NEW_OBJECT -> 3 + code[pc + 1];
            case ARRANGE -> 3 + code[pc + 1];
            case WITH -> 2 + code[pc + 1];
            default -> 1 + OPERANDS[op];
        };
    }

    /** 試験・診断用の逆アセンブル。 */
    public static String disassemble(int[] code) {
        StringBuilder sb = new StringBuilder();
        for (int pc = 0; pc < code.length; pc += length(code, pc)) {
            sb.append(pc).append(": ").append(name(code[pc]));
            for (int i = 1; i < length(code, pc); i++) sb.append(' ').append(code[pc + i]);
            sb.append('\n');
        }
        return sb.toString();
    }
}
