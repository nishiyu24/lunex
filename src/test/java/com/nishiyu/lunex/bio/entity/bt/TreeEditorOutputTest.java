package com.nishiyu.lunex.bio.entity.bt;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nishiyu.lunex.api.bio.BehaviorTreeAPI;
import com.nishiyu.lunex.lua.EditorCatalog;
import com.nishiyu.lunex.lua.VmKind;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ツリーエディタ（{@code web/js/node-editor.js}）が出力する Lua が、実際の {@code bt} API で木になり、サーバーの検証を通ることを確かめる（PT）。
 * <p>
 * 入力 {@code web/tree_editor_sample.lua} はエディタの生成処理そのもので作る（{@code src/test/js/tree_editor_sample.mjs}。手順はそのファイルの先頭）。
 * エディタかノード台帳を変えたら作り直す。
 */
class TreeEditorOutputTest {

    private static String sample() throws IOException {
        try (InputStream in = TreeEditorOutputTest.class.getResourceAsStream("/web/tree_editor_sample.lua")) {
            assertNotNull(in, "web/tree_editor_sample.lua");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void editorOutputBuildsAValidTreeWithTheRealApi() throws IOException {
        Globals g = JsePlatform.standardGlobals();
        g.set("bt", BehaviorTreeAPI.create());
        Object[] captured = new Object[2];
        LuaTable mob = new LuaTable();
        mob.set("setTree", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                captured[0] = BehaviorTreeAPI.toSpec(args.arg1(), "tree");
                captured[1] = args.arg(2);
                return NONE;
            }
        });
        g.set("mob", mob);
        g.load(sample(), "tree_editor_sample.lua").call();

        TreeSpec tree = (TreeSpec) captured[0];
        assertNotNull(tree, "mob.setTree が呼ばれる");
        LuaValue options = (LuaValue) captured[1];
        assertFalse(options.get("replace").toboolean());
        Map<String, Blackboard.Type> inputs = new HashMap<>();
        for (int i = 1; i <= options.get("inputs").length(); i++) inputs.put(options.get("inputs").get(i).tojstring(), Blackboard.Type.ANY);
        assertEquals(Map.of("home", Blackboard.Type.ANY), inputs);
        assertEquals(List.of(), BehaviorTree.validate(tree, inputs), "サーバーの検証を通る");

        assertEquals(BtNodes.PRIORITY.id(), tree.node());
        assertEquals("retaliate \"quoted\" ]==] label", tree.children().get(0).label(), "名前の引用符・長括弧の終わりも壊れない");
        assertEquals("any", tree.children().get(2).params().get("policy"));
        assertEquals(Boolean.FALSE, tree.children().get(2).children().get(0).params().get("consume"), "真偽値は真偽値のまま");
        assertEquals(40.0, tree.children().get(2).children().get(1).params().get("ticks"), "数値は数値のまま");
        assertNotNull(BehaviorTree.compile(tree), "組み立てられる");
    }

    @Test
    void editorKeepsTheTreeAsJsonInALongBracketComment() throws IOException {
        Matcher m = Pattern.compile("--\\[(=*)\\[@BT_TREE_DATA\\s*([\\s\\S]*?)\\]\\1\\]").matcher(sample());
        assertTrue(m.find(), "--[==[@BT_TREE_DATA ...]==]");
        JsonObject data = JsonParser.parseString(m.group(2)).getAsJsonObject();
        assertEquals(1, data.get("version").getAsInt());
        assertEquals("bt.priority", data.getAsJsonObject("root").get("type").getAsString());
        assertEquals(5, data.getAsJsonObject("root").getAsJsonArray("children").size());
    }

    @Test
    void catalogGivesTheEditorEverythingItNeeds() throws IOException {
        JsonObject json = EditorCatalog.toJson(VmKind.ENTITY);
        if ("true".equalsIgnoreCase(System.getenv("LUNEX_DUMP_CATALOG"))) {
            Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
            assertNotNull(root, "プロジェクトのルート");
            Path out = root.resolve("build/editor_catalog_entity.json");
            Files.createDirectories(out.getParent());
            Files.writeString(out, json.toString(), StandardCharsets.UTF_8);
        }
        assertTrue(json.getAsJsonArray("btBehaviors").toString().contains("lunex:lumberjack"), "bt.behavior の候補");
        assertTrue(json.getAsJsonArray("btEntityGroups").toString().contains("@monster"), "エンティティの群れ");
        JsonObject moveTo = null;
        for (var e : json.getAsJsonArray("btNodes")) {
            if (e.getAsJsonObject().get("lua").getAsString().equals("bt.action.move_to")) moveTo = e.getAsJsonObject();
        }
        assertNotNull(moveTo);
        assertEquals("action", moveTo.get("kind").getAsString());
        JsonObject key = moveTo.getAsJsonArray("params").get(0).getAsJsonObject();
        assertEquals("key", key.get("name").getAsString());
        assertTrue(key.get("required").getAsBoolean());
        assertEquals("read:target", key.get("key").getAsString(), "黒板の読み書きはエディタの検証に使う");
        assertEquals(0, moveTo.get("maxChildren").getAsInt());
        assertTrue(json.getAsJsonArray("btNodes").toString().contains("\"maxChildren\":-1"), "子の数に上限のないノードは -1");
    }
}
