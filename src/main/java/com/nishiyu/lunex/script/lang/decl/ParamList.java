package com.nishiyu.lunex.script.lang.decl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 引数の並び（順序付き・名前は一意。PL-3 で {@code LuaSchema.ParamSchema} から分けた）。
 */
public record ParamList(List<Param> params) {

    public static final ParamList EMPTY = new ParamList(List.of());

    public ParamList {
        params = List.copyOf(params);
        Set<String> seen = new HashSet<>();
        for (Param p : params) {
            if (!seen.add(p.name())) throw new IllegalArgumentException("引数名の重複: " + p.name());
        }
    }

    public static ParamList of(Param... params) {
        return new ParamList(Arrays.asList(params));
    }

    public Optional<Param> get(String name) {
        for (Param p : params) if (p.name().equals(name)) return Optional.of(p);
        return Optional.empty();
    }

    public List<String> names() {
        return params.stream().map(Param::name).toList();
    }

    /**
     * 名前付きの引数の値を検証する（決定 LH）。未知の引数・型違い・必須引数の欠落を、{@code owner}（ノード名など）と引数名を含む文で列挙する。
     *
     * @param values 名前 → 値（String / Number / Boolean）
     */
    public List<String> check(String owner, Map<String, ?> values) {
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, ?> e : values.entrySet()) {
            Optional<Param> p = get(e.getKey());
            if (p.isEmpty()) {
                problems.add(owner + ": 未知の引数 " + e.getKey() + "（引数: " + names() + "）");
            } else if (!p.get().accepts(e.getValue())) {
                problems.add(owner + ": 引数 " + e.getKey() + " は " + p.get().type() + " 型（渡された値: " + e.getValue() + "）");
            }
        }
        for (Param p : params) {
            if (p.isRequired() && !values.containsKey(p.name())) problems.add(owner + ": 必須引数 " + p.name() + " がない");
        }
        return problems;
    }
}
