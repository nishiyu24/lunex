package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.api.bio.BehaviorTreeAPI;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code docs/BEHAVIOR_TREE.md} がノード台帳と食い違っていないことを確かめる（PT）。
 * <ul>
 *   <li>Lunex 本体の全ノードが 7 章の表に載っていて、表に載っているノードはすべて登録されている
 *       （表は {@code src/test/js/gen_bt_reference.mjs} で作り直す）</li>
 *   <li>文書の Lua の例が、実際の {@code bt} API で木になり、{@code mob.setTree} と同じ検証を通る</li>
 * </ul>
 */
class BehaviorTreeDocTest {

    private static String doc() throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertNotNull(root, "プロジェクトのルート");
        // autocrlf の取り出しでも同じに読めるよう、改行をそろえる
        return Files.readString(root.resolve("docs/BEHAVIOR_TREE.md"), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static List<BtNodeSpec> lunexNodes() {
        return BtNodeSpec.all().stream()
                .filter(n -> Lunex.MODID.equals(BtNodeSpec.idOf(n).getNamespace()))
                .toList();
    }

    @Test
    void everyNodeIsInTheReferenceTable() throws IOException {
        String doc = doc();
        int begin = doc.indexOf("<!-- BT_NODES:BEGIN -->");
        int end = doc.indexOf("<!-- BT_NODES:END -->");
        assertTrue(begin >= 0 && end > begin, "ノード一覧の目印");
        String table = doc.substring(begin, end);

        Set<String> listed = new TreeSet<>();
        Matcher m = Pattern.compile("^\\| `(bt\\.[a-z_.]+)` \\|", Pattern.MULTILINE).matcher(table);
        while (m.find()) listed.add(m.group(1));

        Set<String> registered = new TreeSet<>();
        for (BtNodeSpec n : lunexNodes()) registered.add(n.luaName());

        Set<String> missing = new TreeSet<>(registered);
        missing.removeAll(listed);
        Set<String> unknown = new TreeSet<>(listed);
        unknown.removeAll(registered);
        assertTrue(missing.isEmpty() && unknown.isEmpty(),
                "docs/BEHAVIOR_TREE.md の 7 章を gen_bt_reference.mjs で作り直す。載っていない: " + missing + " / 登録されていない: " + unknown);
    }

    @Test
    void luaExamplesBuildValidTrees() throws IOException {
        Matcher m = Pattern.compile("```lua\\n(.*?)```", Pattern.DOTALL).matcher(doc());
        int examples = 0;
        int trees = 0;
        while (m.find()) {
            examples++;
            List<TreeSpec> set = new ArrayList<>();
            Globals g = JsePlatform.standardGlobals();
            g.set("bt", BehaviorTreeAPI.create());
            g.set("mob", fakeMob(set));
            g.set("system", fakeSystem());
            String code = m.group(1);
            try {
                g.load(code, "BEHAVIOR_TREE.md の例 " + examples).call();
            } catch (LuaError e) {
                fail("文書の Lua の例 " + examples + " が動かない: " + e.getMessage() + "\n" + code);
            }
            trees += set.size();
        }
        assertTrue(examples >= 8, "Lua の例: " + examples);
        assertTrue(trees >= 7, "mob.setTree まで進んだ例: " + trees);
    }

    /** 例が使う {@code system.*}（チャット・タイマー）は何もしない。 */
    private static LuaTable fakeSystem() {
        LuaTable system = new LuaTable();
        VarArgFunction nothing = new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs a) {
                return NONE;
            }
        };
        system.set("chat", nothing);
        system.set("startTimer", nothing);
        return system;
    }

    /** {@code mob.setTree} は MobEntityAPI と同じ検証を行い、黒板は空とみなす。 */
    private static LuaTable fakeMob(List<TreeSpec> set) {
        LuaTable mob = new LuaTable();
        mob.set("setTree", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs a) {
                TreeSpec spec = BehaviorTreeAPI.toSpec(a.arg1(), "mob.setTree の引数");
                Map<String, Blackboard.Type> inputs = new HashMap<>();
                LuaValue in = a.arg(2).istable() ? a.arg(2).get("inputs") : NIL;
                if (in.istable()) {
                    for (int i = 1; i <= in.length(); i++) inputs.put(in.get(i).checkjstring(), Blackboard.Type.ANY);
                }
                List<String> problems = BehaviorTree.validate(spec, inputs);
                if (!problems.isEmpty()) throw new LuaError("mob.setTree: " + String.join("; ", problems));
                set.add(spec);
                return NONE;
            }
        });
        mob.set("getBlackboard", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs a) {
                return NIL;
            }
        });
        mob.set("setBlackboard", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs a) {
                return NONE;
            }
        });
        return mob;
    }
}
