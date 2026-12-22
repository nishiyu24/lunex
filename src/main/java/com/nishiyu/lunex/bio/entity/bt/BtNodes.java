package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.bt.BtComposites.*;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Builder;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Ref;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;


/**
 * 組み立てノード・修飾ノード・ビヘイビアの展開ノードの宣言（レジストリ {@code lunex:bt_node}。COMPILATION_SPEC §10.5 PT）。
 * 葉は {@link BtConditions}（条件）と {@link BtActions}（行動）に宣言する。
 * <p>
 * 名前は {@code bt.<名前>}。くり返しの修飾は {@code bt.loop}（§10.5 PT の {@code repeat}）。
 */
public final class BtNodes {

    private BtNodes() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスと葉の宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
        ModSensors.bootstrap();
        ModSkills.bootstrap();
        BtConditions.bootstrap();
        BtActions.bootstrap();
    }

    static Ref register(Builder builder) {
        return BtNodeSpec.register(ModRegistries.BT_NODES, builder);
    }

    // ==========================================
    // 組み立て
    // ==========================================

    public static final Ref SEQUENCE = register(BtNodeSpec.composite("sequence")
            .describe("子を順に実行し、1 つでも失敗したら失敗する（実行中の子から再開する）",
                    "Runs children in order; fails as soon as one fails (resumes at the running child)")
            .block("上から順に実行する {children}", "run in order {children}")
            .create((p, c) -> new Sequence(c)));

    public static final Ref SELECTOR = register(BtNodeSpec.composite("selector")
            .describe("子を上から試し、最初に成功した子で成功する（実行中の子から再開する）",
                    "Tries children in order and succeeds with the first that succeeds (resumes at the running child)")
                    .block("成功するまで上から順に試す {children}", "try in order until one succeeds {children}")
            .create((p, c) -> new Selector(c)));

    public static final Ref PRIORITY = register(BtNodeSpec.composite("priority")
            .describe("毎 tick 上の子から評価し直す。上の子が成り立てば、実行中の下の子を中断する",
                    "Re-evaluates children from the top every tick; a higher child that applies interrupts a running lower one")
                    .block("上にあるものを優先して行う {children}", "do by priority, the top first {children}")
            .create((p, c) -> new Priority(c)));

    public static final Ref PARALLEL = register(BtNodeSpec.composite("parallel")
            .param("policy", Param.STRING, "all")
            .describe("子を同時に実行する（all: 全部の成功で成功、any: 1 つの成功で成功）",
                    "Runs children together (all: succeeds when all succeed, any: when one succeeds)")
                    .block("同時に行う（成功の決め方 {policy}）{children}", "do together (success policy {policy}) {children}")
            .create((p, c) -> new Parallel(policy(p), c)));

    private static Policy policy(BtNodeSpec.Params p) {
        String s = p.str("policy");
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "all" -> Policy.ALL;
            case "any" -> Policy.ANY;
            default -> throw new IllegalArgumentException(p.owner() + ": 引数 policy は all か any（渡された値: " + s + "）");
        };
    }

    // ==========================================
    // 修飾
    // ==========================================

    public static final Ref INVERT = register(BtNodeSpec.decorator("invert")
            .describe("子の成功と失敗を入れ替える", "Swaps the child's success and failure")
            .block("成功と失敗を入れ替える {child}", "swap success and failure of {child}")
            .create((p, c) -> new Invert(c.get(0))));

    public static final Ref SUCCEED = register(BtNodeSpec.decorator("succeed")
            .describe("子が失敗しても成功を返す", "Succeeds even if the child fails")
            .block("失敗しても成功にする {child}", "count as success even if it fails {child}")
            .create((p, c) -> new Succeed(c.get(0))));

    public static final Ref LOOP = register(BtNodeSpec.decorator("loop")
            .param("times", Param.INT, 0)
            .describe("子の成功を times 回くり返す（0 で無限）。子が失敗したら失敗する（仕様の repeat。名前は loop）",
                    "Repeats the child times times on success (0 = forever); fails when the child fails")
                    .block("くり返す（回数 {times}、0 はずっと）{child}", "repeat (times {times}, 0 is forever) {child}")
            .create((p, c) -> new Loop(c.get(0), p.integer("times"))));

    public static final Ref RETRY = register(BtNodeSpec.decorator("retry")
            .param("times", Param.INT, 3)
            .describe("子が失敗したら、合わせて times 回まで試す", "Tries the child up to times times while it fails")
            .block("失敗したら合わせて {times} 回まで試す {child}", "try up to {times} times {child}")
            .create((p, c) -> new Retry(c.get(0), p.integer("times"))));

    public static final Ref COOLDOWN = register(BtNodeSpec.decorator("cooldown")
            .param("ticks", Param.INT)
            .describe("子が終わってから ticks の間は、子を動かさずに失敗する", "Fails without running the child for ticks after it finishes")
            .block("終わったら {ticks} tick の間は行わない {child}", "after it ends, rest {ticks} ticks {child}")
            .create((p, c) -> new Cooldown(c.get(0), p.integer("ticks"))));

    public static final Ref TIMEOUT = register(BtNodeSpec.decorator("timeout")
            .param("ticks", Param.INT)
            .describe("子が ticks を超えて実行中なら中断して失敗する", "Interrupts the child and fails when it runs longer than ticks")
            .block("{ticks} tick を超えたらやめる {child}", "give up after {ticks} ticks {child}")
            .create((p, c) -> new Timeout(c.get(0), p.integer("ticks"))));

    public static final Ref GUARD = register(BtNodeSpec.decorator("guard")
            .children(2, 2)
            .describe("毎 tick 1 つ目の子（条件）を評価し、成り立たなければ 2 つ目の子を中断して失敗する",
                    "Checks the first child (condition) every tick and interrupts the second when it no longer holds")
            .create((p, c) -> new Guard(c.get(0), c.get(1))));

    // ==========================================
    // ビヘイビアの展開
    // ==========================================

    public static final Ref BEHAVIOR = register(BtNodeSpec.composite("behavior")
            .children(0, 0)
            .param("id", Param.STRING)
            .describe("ビヘイビア（lunex:follower など）の木をここに展開する", "Expands a behavior's tree (e.g. lunex:follower) here")
            .block("ビヘイビア {id} の木を使う", "use the tree of behavior {id}")
            .expand(p -> {
                ResourceLocation id = ModRegistries.parseId(p.str("id"));
                BehaviorSpec spec = BehaviorSpec.get(id);
                return spec == null ? null : spec.combinedTree(id);
            }));

    // ==========================================
    // Java から木を書くための短縮
    // ==========================================

    public static TreeSpec sequence(TreeSpec... children) {
        return SEQUENCE.of(children);
    }

    public static TreeSpec selector(TreeSpec... children) {
        return SELECTOR.of(children);
    }

    public static TreeSpec priority(TreeSpec... children) {
        return PRIORITY.of(children);
    }

    public static TreeSpec priority(List<TreeSpec> children) {
        return PRIORITY.of(children.toArray(TreeSpec[]::new));
    }

    public static TreeSpec invert(TreeSpec child) {
        return INVERT.of(child);
    }

    public static TreeSpec loop(int times, TreeSpec child) {
        return new TreeSpec(LOOP.id(), Map.of("times", times), List.of(child), "");
    }

    public static TreeSpec cooldown(int ticks, TreeSpec child) {
        return new TreeSpec(COOLDOWN.id(), Map.of("ticks", ticks), List.of(child), "");
    }

    public static TreeSpec timeout(int ticks, TreeSpec child) {
        return new TreeSpec(TIMEOUT.id(), Map.of("ticks", ticks), List.of(child), "");
    }

    public static TreeSpec guard(TreeSpec condition, TreeSpec body) {
        return GUARD.of(condition, body);
    }

    public static TreeSpec behavior(ResourceLocation id) {
        return BEHAVIOR.with("id", id.toString());
    }

    /** 組み立て・修飾ノードの Ref 一覧（宣言順）。 */
    public static List<Ref> structural() {
        return Arrays.asList(SEQUENCE, SELECTOR, PRIORITY, PARALLEL, INVERT, SUCCEED, LOOP, RETRY, COOLDOWN, TIMEOUT, GUARD, BEHAVIOR);
    }
}
