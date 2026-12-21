package com.nishiyu.lunex.script.lang.compile;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.types.Type;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * 検査に通ったプログラムの不変の命令列（DESIGN_PLAN.md B §5・§6）。
 *
 * <p>{@link #id()} は実行内容のハッシュに、言語・コンパイラ・命令形式の版と、使う API の契約を組み合わせたもの。
 * コメント・空白・書式・ローカル変数の名前だけの変更では変わらない（保存した実行状態をそのまま再開できる）。
 * 実行内容が変われば別の ID になり、古い命令位置からは再開しない。
 */
public final class CompiledProgram {

    /** 言語の版（構文と意味を変えたら上げる）。 */
    public static final int LANGUAGE_VERSION = 11; // PC-6h: char・default・nameof・!・逐語的文字列・^1・範囲・HashSet・Queue・Stack・StringBuilder
    /** コンパイラの版（同じソースから違う命令列を作るようになったら上げる）。 */
    public static final int COMPILER_VERSION = 11; // PC-6h: char の変換、dynamic と型の決まった添字・項目を別の命令に、LINQ の名前に $ を付ける
    /** 命令形式の版（{@link Op} の番号・引数を変えたら上げる）。 */
    public static final int BYTECODE_VERSION = 11; // PC-6h: C2I〜SET_ELEMENT

    private final List<FunctionProto> functions;
    private final List<Object> constants;
    private final List<String> names;
    private final List<Type> checkTypes;
    private final int moduleSlots;
    private final int entrySlot;
    private final Set<String> requiredNatives;
    private final List<String> contract;
    private final List<Type.EnumType> enums;
    private final List<Type.Obj> records;
    private final Source source;
    private final String id;

    CompiledProgram(List<FunctionProto> functions, List<Object> constants, List<String> names, List<Type> checkTypes,
                    int moduleSlots, int entrySlot, Set<String> requiredNatives, List<String> contract, List<Type.EnumType> enums,
                    List<Type.Obj> records, Source source) {
        this.functions = List.copyOf(functions);
        this.constants = List.copyOf(constants);
        this.names = List.copyOf(names);
        this.checkTypes = List.copyOf(checkTypes);
        this.moduleSlots = moduleSlots;
        this.entrySlot = entrySlot;
        this.requiredNatives = Set.copyOf(requiredNatives);
        this.contract = List.copyOf(contract);
        this.enums = List.copyOf(enums);
        this.records = List.copyOf(records);
        this.source = source;
        this.id = computeId();
    }

    /** 関数の一覧。0 番は一番外側の初期化（const と関数を作る）。 */
    public List<FunctionProto> functions() {
        return functions;
    }

    public FunctionProto function(int index) {
        return functions.get(index);
    }

    public Object constant(int index) {
        return constants.get(index);
    }

    public String name(int index) {
        return names.get(index);
    }

    public Type checkType(int index) {
        return checkTypes.get(index);
    }

    /** 一番外側の関数と const の数。 */
    public int moduleSlots() {
        return moduleSlots;
    }

    /** {@code Main} が入る一番外側の番号（なければ -1）。 */
    public int entrySlot() {
        return entrySlot;
    }

    /** 使うホスト・標準の関数と項目（{@code Owner.member}、一番外側の名前は {@code .name}）。読み込むときにすべて揃っていることを確かめる。 */
    public Set<String> requiredNatives() {
        return requiredNatives;
    }

    /** 使う API の契約（名前と型の表示。ID の計算に入る）。 */
    public List<String> contract() {
        return contract;
    }

    /** プログラムのクラスで宣言した enum（保存した値を復元するときに名前で引く。PC-6a）。 */
    public List<Type.EnumType> enums() {
        return enums;
    }

    /** プログラムのクラスで宣言した record（PC-6d。形は ID に入る）。 */
    public List<Type.Obj> records() {
        return records;
    }

    /** 名前の enum（プログラムで宣言したもの。なければ null）。 */
    public Type.EnumType enumType(String name) {
        for (Type.EnumType e : enums) if (e.name().equals(name)) return e;
        return null;
    }

    /** 誤りの位置を行・列で示すためのソース。 */
    public Source source() {
        return source;
    }

    /** 実行内容と版から求めた ID（16 進の SHA-256）。 */
    public String id() {
        return id;
    }

    private String computeId() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            sb.append("lunex-script L").append(LANGUAGE_VERSION).append(" C").append(COMPILER_VERSION)
                    .append(" B").append(BYTECODE_VERSION).append('\n');
            sb.append("module ").append(moduleSlots).append(" entry ").append(entrySlot).append('\n');
            for (FunctionProto f : functions) {
                sb.append("fn ").append(f.index).append(' ').append(f.paramCount).append(' ').append(f.async)
                        .append(' ').append(f.localCount).append(' ').append(f.captureCount).append(':');
                for (int c : f.code) sb.append(' ').append(c);
                sb.append('\n');
                for (FunctionProto.Handler h : f.handlers) sb.append(h).append('\n');
            }
            for (Object c : constants) sb.append("const ").append(c.getClass().getSimpleName()).append(' ').append(c).append('\n');
            for (String n : names) sb.append("name ").append(n).append('\n');
            for (Type t : checkTypes) sb.append("type ").append(com.nishiyu.lunex.script.lang.types.Types.display(t)).append('\n');
            for (String c : contract) sb.append("api ").append(c).append('\n');
            for (Type.EnumType e : enums) sb.append(e.describe()).append('\n');
            for (Type.Obj r : records) sb.append(r.describe()).append('\n');
            return HexFormat.of().formatHex(md.digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 試験・診断用の逆アセンブル。 */
    public String disassemble() {
        StringBuilder sb = new StringBuilder();
        for (FunctionProto f : functions) {
            sb.append(f).append('\n').append(Op.disassemble(f.code));
            for (FunctionProto.Handler h : f.handlers) sb.append(h).append('\n');
        }
        return sb.toString();
    }
}
