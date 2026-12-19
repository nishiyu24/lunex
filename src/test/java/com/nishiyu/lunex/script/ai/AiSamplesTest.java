package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同梱の共有 AI の見本（PE-6。{@code data/lunex/lunex_ai/} の boss・npc・maid）をワールドなしで確かめる。
 * <ul>
 *   <li>台帳の宣言で診断 0 件・正規形・コンパイルできる。ブロックで文を足して消すと元の文字に戻る（文字とブロックの両方で編集できる）</li>
 *   <li>移行ガイド（{@code docs/guide/shared-ai.html}）に同じ文字のまま載っている</li>
 *   <li>ボスは体力 50% 以下で第 2 段階に移り、回復しても戻らない。NPC は時刻で予定を変える。メイドは命令で仕事を切り替え、
 *       敵が去ると覚えていた作業（同じカボチャ）に戻る</li>
 * </ul>
 * ワールドでの動き（移動・採掘・技）は {@code AiSamplesGameTests}。
 */
class AiSamplesTest {

    static final List<String> SAMPLES = List.of("boss", "npc", "maid");

    static String sample(String name) {
        try (InputStream in = AiSamplesTest.class.getResourceAsStream("/data/lunex/lunex_ai/" + name + ".cs")) {
            assertNotNull(in, "見本 " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static List<String> describe(LunexScript.Analysis a) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) out.add(d.describe(a.syntax().source()));
        return out;
    }

    private static AiAgent start(String name) {
        AiDefinition def = AiAgentTest.define("lunex:" + name, sample(name));
        AiAgent a = AiAgentTest.agent(def, 1);
        AiAgentTest.pass(a);
        assertEquals(AiAgent.State.ACTIVE, a.state(), a.failure());
        return a;
    }

    /** 観測の要求に値を渡す（{@code spec} の末尾が一致する要求すべて）。 */
    private static void observe(AiAgent a, List<AiAgent.ObsRequest> seen, String spec, Map<String, Object> params, boolean value) {
        seen.addAll(a.takeObservationRequests());
        boolean any = false;
        for (AiAgent.ObsRequest r : seen) {
            if (!r.spec().endsWith(spec)) continue;
            boolean match = true;
            for (Map.Entry<String, Object> p : params.entrySet()) {
                match &= r.params().get(p.getKey()) instanceof Number n && n.doubleValue() == ((Number) p.getValue()).doubleValue();
            }
            if (!match) continue;
            a.setObservation(r.key(), value);
            any = true;
        }
        assertTrue(any, "観測 " + spec + params + " を求めていない: " + seen);
    }

    // ==========================================
    // 文字とブロック
    // ==========================================

    @Test
    void samplesTypeCheckAreCanonicalAndCompile() {
        for (String name : SAMPLES) {
            String text = sample(name);
            LunexScript.Analysis a = LunexScript.analyze(text, AiLibrary.get().declarations());
            assertEquals(List.of(), describe(a), name + " の診断（警告を含む）");
            assertEquals(text, Formatter.format(a.syntax().program()), name + " は正規形で置く");
            AiLibrary.Compiled c = AiLibrary.get().compile("lunex:" + name, AiDefinition.DATAPACK, text, 1);
            assertTrue(c.ok(), name + ": " + c.problem());
        }
    }

    @Test
    void samplesCanBeEditedAsBlocks() {
        for (String name : SAMPLES) {
            String text = sample(name);
            LunexScript.Analysis a = LunexScript.analyze(text, AiLibrary.get().declarations());
            BlockTree t = BlockTree.of(a.syntax());
            BlockView.View root = BlockView.build(t, a.check());
            assertNotNull(root, name);
            // main の本体（return を含む一番長い並び）の先頭にブロックで文を足す
            BlockTree.StmtList body = t.lists().stream()
                    .filter(l -> l.items().stream().anyMatch(s -> s instanceof Ast.Return))
                    .max(Comparator.comparingInt(l -> l.items().size())).orElseThrow();
            BlockEdit.Result added = BlockEdit.apply(t, new BlockEdit.Insert(body.ref(), 0, "var visits = 0;"));
            assertTrue(added.ok(), name + ": " + added.reason() + " " + added.detail());
            assertTrue(added.text().contains("var visits = 0;"), added.text());
            LunexScript.Analysis b = LunexScript.analyze(added.text(), AiLibrary.get().declarations());
            assertFalse(b.hasErrors(), name + " に足した後の診断: " + describe(b));
            assertTrue(AiLibrary.get().compile("lunex:" + name, "test", added.text(), 2).ok());
            // 足した文をブロックで消すと、元の文字に戻る
            BlockTree t2 = BlockTree.of(b.syntax());
            BlockTree.StmtList body2 = t2.list(body.ref()); // 並びの名前は持ち主の ID（前順）なので、中に足しても変わらない
            assertNotNull(body2, name + ": 並び " + body.ref());
            assertEquals(body.items().size() + 1, body2.items().size());
            BlockEdit.Result removed = BlockEdit.apply(t2, new BlockEdit.Delete(t2.id(body2.items().get(0))));
            assertEquals(text, removed.text(), name + ": 足して消すと元に戻る");
        }
    }

    @Test
    void samplesAreQuotedVerbatimInTheGuide() throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertNotNull(root);
        String guide = Files.readString(root.resolve("docs/guide/shared-ai.html"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        for (String name : SAMPLES) {
            String code = sample(name).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            assertTrue(guide.contains("<pre><code class=\"language-csharp\">" + code + "</code></pre>"),
                    "docs/guide/shared-ai.html に " + name + ".cs をそのまま載せる");
        }
    }

    // ==========================================
    // ボス: 体力 50% で段階を変える
    // ==========================================

    @Test
    void bossEntersPhaseTwoAtHalfHealthAndStaysThere() {
        AiAgent a = start("boss");
        AiTree tree = a.takeTree();
        assertEquals("enraged", tree.children().get(0).label());
        assertEquals("fight", tree.children().get(1).label());
        assertEquals("guard", tree.children().get(2).label());
        int enraged = 0;
        int fight = 1;
        assertFalse(a.condition(fight));
        List<AiAgent.ObsRequest> seen = new ArrayList<>();

        EntityRef husk = a.handle("33333333-0000-0000-0000-000000000000", "Entity");
        a.post("hurt", 6.0, "mob", husk);
        AiAgentTest.pass(a);
        assertTrue(a.needsWork(), "体力の観測を待つ（誤りにしない）");
        observe(a, seen, "health_below", Map.of("percent", 50), false);
        AiAgentTest.pass(a);
        assertTrue(a.condition(fight), "攻撃してきた相手と戦う");
        assertFalse(a.condition(enraged), "体力が 50% より上なら第 1 段階");

        a.post("hurt", 6.0, "mob", husk);
        observe(a, seen, "health_below", Map.of("percent", 50), true);
        AiAgentTest.pass(a);
        assertTrue(a.condition(enraged), "50% 以下で第 2 段階");

        // 回復しても戻らない（段階は変数に持つ）
        observe(a, seen, "health_below", Map.of("percent", 50), false);
        a.post("hurt", 1.0, "mob", husk);
        AiAgentTest.pass(a);
        assertTrue(a.condition(enraged), "回復しても第 2 段階のまま");

        // 第 2 段階の行動: 近づく → 叩きつけ → 突進（技の ID と相手は値で渡す）
        long move = a.requestRun(0);
        long slam = a.requestRun(1);
        long dash = a.requestRun(2);
        AiAgentTest.pass(a);
        List<AiAgent.ActResult> acts = a.takeActs();
        assertEquals(List.of(move, slam, dash), acts.stream().map(AiAgent.ActResult::requestId).toList());
        assertEquals("lunex:action/move_to", acts.get(0).act().spec());
        assertEquals("lunex:action/skill", acts.get(1).act().spec());
        assertEquals("lunex:slam", acts.get(1).act().params().get("id"));
        assertSame(husk, acts.get(1).act().target());
        assertEquals("lunex:dash", acts.get(2).act().params().get("id"));
    }

    // ==========================================
    // NPC: 時刻で予定を変える
    // ==========================================

    @Test
    void npcFollowsTheClock() {
        AiAgent a = start("npc");
        AiTree tree = a.takeTree();
        assertEquals(List.of("sleep", "work", "free"), tree.children().stream().map(AiTree::label).toList());
        int sleep = 0;
        int work = 1;
        List<AiAgent.ObsRequest> seen = new ArrayList<>();
        // 朝（2000）: 夜の範囲は偽、仕事の範囲は真
        observe(a, seen, "time_between", Map.of("from", 12000, "to", 1000), false);
        observe(a, seen, "time_between", Map.of("from", 1000, "to", 9000), true);
        AiAgentTest.pass(a);
        assertFalse(a.condition(sleep));
        assertTrue(a.condition(work), "朝は仕事");
        // 夕方（10000）: どちらも偽（歩き回る）
        observe(a, seen, "time_between", Map.of("from", 1000, "to", 9000), false);
        AiAgentTest.pass(a);
        assertFalse(a.condition(work));
        assertFalse(a.condition(sleep));
        // 夜（13000）
        observe(a, seen, "time_between", Map.of("from", 12000, "to", 1000), true);
        AiAgentTest.pass(a);
        assertTrue(a.condition(sleep), "夜は休む");

        // 休む: ベッドを探し、見つけた位置へ向かう
        long find = a.requestRun(0);
        AiAgentTest.pass(a);
        AiAgent.Act act = a.takeActs().get(0).act();
        assertEquals("lunex:action/find_block", act.spec());
        assertEquals("minecraft:red_bed", act.params().get("block"));
        a.found(0, act.callback(), 4, 2, 7);
        a.requestRun(1);
        AiAgentTest.pass(a);
        AiAgent.Act go = a.takeActs().get(0).act();
        assertEquals("lunex:action/move_to", go.spec());
        assertArrayEquals(new int[]{4, 2, 7}, AiValues.posOf(go.target()), "見つけた位置へ向かう");
        assertTrue(find > 0);
    }

    @Test
    void timeBetweenWrapsPastMidnight() {
        assertTrue(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(13000, 12000, 1000));
        assertTrue(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(500, 12000, 1000));
        assertFalse(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(1000, 12000, 1000), "to は含まない");
        assertTrue(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(12000, 12000, 1000), "from は含む");
        assertFalse(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(5000, 12000, 1000));
        assertTrue(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(24000L * 7 + 2000, 1000, 9000), "日数を含む時刻");
        assertFalse(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(9000, 1000, 9000));
        assertFalse(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(3000, 4000, 4000), "同じ値は成功しない");
        assertTrue(com.nishiyu.lunex.bio.entity.bt.BtConditions.timeBetween(0, 0, 24000), "1 日中");
    }

    // ==========================================
    // メイド: 命令と割り込みの後に作業へ戻る
    // ==========================================

    @Test
    void maidSwitchesOnCommandsAndResumesItsWorkAfterAnInterruption() {
        AiAgent a = start("maid");
        AiTree tree = a.takeTree();
        assertEquals(List.of("defend", "stay", "follow", "work", "rest"), tree.children().stream().map(AiTree::label).toList());
        int defend = 0, stay = 1, follow = 2, work = 3;
        AiAgentTest.pass(a);
        assertTrue(a.condition(work), "初めは仕事");

        // 仕事: カボチャを探して向かう
        a.requestRun(3);
        AiAgentTest.pass(a);
        AiAgent.Act find = a.takeActs().get(0).act();
        assertEquals("minecraft:pumpkin", find.params().get("block"));
        a.found(3, find.callback(), 6, 2, 3);
        a.requestRun(4);
        AiAgentTest.pass(a);
        assertArrayEquals(new int[]{6, 2, 3}, AiValues.posOf(a.takeActs().get(0).act().target()));

        // 命令: 待機 → 付き添い（相手がいなければ付き添わない）→ 仕事
        a.post("command", "stay");
        AiAgentTest.pass(a);
        assertTrue(a.condition(stay));
        assertFalse(a.condition(work));
        a.post("command", "follow");
        AiAgentTest.pass(a);
        assertFalse(a.condition(follow), "右クリックした相手がいない");
        EntityRef player = a.handle("44444444-0000-0000-0000-000000000000", "Player");
        a.post("click", player);
        AiAgentTest.pass(a);
        assertTrue(a.condition(follow));
        a.requestRun(2);
        AiAgentTest.pass(a);
        AiAgent.Act escort = a.takeActs().get(0).act();
        assertEquals("lunex:action/move_to", escort.spec());
        assertSame(player, escort.target());
        a.post("command", "work");
        AiAgentTest.pass(a);
        assertTrue(a.condition(work));

        // 割り込み: 敵が来れば戦う（仕事の条件は真のまま。優先度で上の枝が勝つ）
        EntityRef zombie = a.handle("55555555-0000-0000-0000-000000000000", "Entity");
        a.sensed(0, true, zombie);
        AiAgentTest.pass(a);
        assertTrue(a.condition(defend));
        assertTrue(a.condition(work));
        a.requestRun(0);
        AiAgentTest.pass(a);
        assertSame(zombie, a.takeActs().get(0).act().target());
        a.sensed(0, false, zombie);
        AiAgentTest.pass(a);
        assertFalse(a.condition(defend), "敵が去った");

        // 作業へ戻る: 覚えていたカボチャを掘る（探し直さなくても位置を持っている）
        a.requestRun(5);
        AiAgentTest.pass(a);
        AiAgent.Act mine = a.takeActs().get(0).act();
        assertEquals("lunex:action/mine", mine.spec());
        assertArrayEquals(new int[]{6, 2, 3}, AiValues.posOf(mine.target()), "中断の前の作業の続き");
    }
}
