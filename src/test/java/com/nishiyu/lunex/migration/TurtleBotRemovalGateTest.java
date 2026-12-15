package com.nishiyu.lunex.migration;

import com.nishiyu.lunex.common.Lunex;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * COMPILATION_SPEC.md §10.5 P0 の完了条件 / §10.4 廃止台帳のゲート:
 * TurtleBot 関連のコード・登録・アセット・退避物が 0 件であること。
 */
class TurtleBotRemovalGateTest {

    /** 旧タートル一式を指す識別子。BioMob の "turtle" 外観プリセット（bio_turtle）は対象外。 */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "TurtleBot|turtle_bot|TURTLE_BOT|TURTLE_SETTINGS|TurtleCore|TurtleTaskManager|TurtleServerLuaVM|TurtleAPI"
                    + "|TurtleSettings|turtle_ide|turtle_inventory|error_turtle_only|menu\\.turtle|machine\\.turtle|server\\.turtle"
                    + "|\"turtle_\"");

    private static final List<String> SCANNED_ROOTS = List.of(
            "src/main/java", "src/main/resources", "src/generated/resources", "src/enderframe-parked");

    private static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
        assertNotNull(dir, "プロジェクトルートが見つからない");
        return dir;
    }

    @Test
    void noTurtleBotSourcesOrAssetsRemain() throws IOException {
        Path root = projectRoot();
        List<String> offenders = new ArrayList<>();
        for (String rel : SCANNED_ROOTS) {
            Path base = root.resolve(rel);
            if (!Files.isDirectory(base)) continue;
            try (Stream<Path> files = Files.walk(base)) {
                for (Path p : files.filter(Files::isRegularFile).toList()) {
                    String name = p.getFileName().toString();
                    if (FORBIDDEN.matcher(name).find() || name.startsWith("turtle_")) {
                        offenders.add(root.relativize(p) + " (file name)");
                        continue;
                    }
                    if (!isText(name)) continue;
                    String content;
                    try {
                        content = Files.readString(p, StandardCharsets.UTF_8);
                    } catch (MalformedInputException e) {
                        continue;
                    }
                    var m = FORBIDDEN.matcher(content);
                    if (m.find()) offenders.add(root.relativize(p) + " -> " + m.group());
                }
            }
        }
        assertTrue(offenders.isEmpty(), "TurtleBot の残骸:\n" + String.join("\n", offenders));
    }

    @Test
    void turtlePackagesAreGone() {
        Path java = projectRoot().resolve("src/main/java/com/nishiyu/lunex");
        assertFalse(Files.exists(java.resolve("machine/turtle")));
        assertFalse(Files.exists(java.resolve("program/server/turtle")));
        assertFalse(Files.exists(java.resolve("menu/turtle")));
        assertFalse(Files.exists(projectRoot().resolve("src/enderframe-parked/java/com/nishiyu/lunex/menu/turtle")));
    }

    @Test
    void turtleBotIsNotRegistered() {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "turtle_bot_block");
        assertFalse(BuiltInRegistries.BLOCK.containsKey(id), "ブロック登録が残っている");
        assertFalse(BuiltInRegistries.ITEM.containsKey(id), "アイテム登録が残っている");
        assertFalse(BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(id), "BlockEntityType 登録が残っている");
        assertFalse(BuiltInRegistries.MENU.containsKey(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "turtle_bot_menu")));
        assertFalse(BuiltInRegistries.MENU.containsKey(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "turtle_settings_menu")));
    }

    @Test
    void bioMobRegistrationsStillPresent() {
        // 削除が BioMob 側へ波及していないこと（レジストリが実際にロードされていることの確認も兼ねる）
        assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "custom_bio_mob")));
        assertTrue(BuiltInRegistries.BLOCK.containsKey(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "simple_machine")));
    }

    @Test
    void turtleAppearanceAssetsExist() {
        Path assets = projectRoot().resolve("src/main/resources/assets/lunex");
        assertTrue(Files.exists(assets.resolve("models/entity/bio_turtle.json")));
        assertTrue(Files.exists(assets.resolve("textures/block/bio_turtle.png")));
    }

    private static boolean isText(String name) {
        return name.endsWith(".java") || name.endsWith(".json") || name.endsWith(".html") || name.endsWith(".lua")
                || name.endsWith(".js") || name.endsWith(".css") || name.endsWith(".toml") || name.endsWith(".mcmeta")
                || name.endsWith(".txt") || name.endsWith(".md");
    }
}
