package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * 共有 AI の定義の置き場所と読み込み（PE-5）。
 * <ul>
 *   <li>データパック: {@code data/<namespace>/lunex_ai/<path>.cs} → ID {@code <namespace>:<path>}。{@code /reload} で読み直す</li>
 *   <li>ワールドのフォルダ: {@code <ワールド>/lunex_ai/<path>.cs} → ID {@code world:<path>}。エディタから保存できる（OP 権限 2 だけ。
 *       {@link #saveWorldFile}）。保存・{@code /reload}・{@code /lunex ai reload} で読み直す</li>
 *   <li>補助クラス（PC-7b）: どちらも {@code lunex_ai/lib/} の中。AI の定義にはならず、同じ名前空間の定義から使える。中身を変えると、
 *       使っている定義だけを作り直す</li>
 * </ul>
 * <b>読み直しの規則</b>: すべての候補を検査・コンパイルしてから、まとめて差し替える（主スレッドの tick の間）。内容が同じ定義はそのまま
 * （版を変えない）。誤りのある定義は今の版を使い続け、誤りを記録する（{@link #problem}）。消えた定義を使っていた個体は AI を外し、
 * ビヘイビアの木だけで動く。版が変わった定義の個体は、次の tick に実行状態を作り直す（世代交代。{@link MobAi#gather}）。
 */
public final class AiDefinitions {

    /** データパックのフォルダ名、ワールドのフォルダ名、エディタのワークスペースの名前。 */
    public static final String FOLDER = "lunex_ai";
    /** ワールドのフォルダの定義の名前空間。 */
    public static final String WORLD_NAMESPACE = "world";

    private static volatile Map<String, AiDefinition> current = Map.of();
    private static volatile Map<String, String> datapack = Map.of();
    /** テストが直接置いた定義（データパック・ワールドより優先しない。同じ ID なら置き換える）。 */
    private static final Map<String, String> injected = new ConcurrentHashMap<>();
    private static final Map<String, String> problems = new ConcurrentHashMap<>();
    /** 誤りのあったソース（同じソースを読み直すたびにコンパイル・記録し直さない）。 */
    private static final Map<String, String> failedSources = new ConcurrentHashMap<>();
    private static final AtomicLong versions = new AtomicLong();
    @Nullable
    private static volatile MinecraftServer server;

    private AiDefinitions() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent e) -> e.addListener(new Listener()));
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent e) -> server = e.getServer());
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> rebuild());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> {
            server = null;
            current = Map.of();
            injected.clear();
            problems.clear();
            failedSources.clear();
        });
    }

    // ==========================================
    // 引く
    // ==========================================

    @Nullable
    public static AiDefinition get(String id) {
        return current.get(id);
    }

    /** 読み込んだ定義（ID の順）。 */
    public static Map<String, AiDefinition> all() {
        return Collections.unmodifiableMap(current);
    }

    /** 最後の読み込みで誤りのあった定義の誤り（なければ null）。 */
    @Nullable
    public static String problem(String id) {
        return problems.get(id);
    }

    public static Map<String, String> problems() {
        return Map.copyOf(problems);
    }

    // ==========================================
    // 読み直す
    // ==========================================

    /** すべての候補（データパック・ワールドのフォルダ・テスト）を読み直す（主スレッド）。 */
    public static synchronized void rebuild() {
        Map<String, String[]> texts = new TreeMap<>(); // ID → [置き場所, ソース]
        datapack.forEach((id, text) -> texts.put(id, new String[]{AiDefinition.DATAPACK, text}));
        MinecraftServer s = server;
        if (s != null) worldFiles(s).forEach((id, text) -> texts.put(id, new String[]{AiDefinition.WORLD, text}));
        injected.forEach((id, text) -> texts.put(id, new String[]{"test", text}));
        Map<String, List<Source>> libraries = new HashMap<>(); // 名前空間 → 補助クラス
        texts.forEach((id, t) -> {
            if (AiDefinition.isLibrary(id)) libraries.computeIfAbsent(namespace(id), k -> new ArrayList<>()).add(librarySource(id, t[1]));
        });
        texts.keySet().removeIf(AiDefinition::isLibrary);
        Map<String, AiDefinition> prev = current;
        Map<String, AiDefinition> next = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> e : texts.entrySet()) {
            String id = e.getKey();
            String origin = e.getValue()[0];
            String text = e.getValue()[1];
            List<Source> own = libraries.getOrDefault(namespace(id), List.of());
            String key = AiLibrary.key(text, own);
            AiDefinition old = prev.get(id);
            if (old != null && old.key().equals(key) && old.origin().equals(origin)) {
                next.put(id, old);
                problems.remove(id);
                failedSources.remove(id);
                continue;
            }
            if (key.equals(failedSources.get(id))) {
                if (old != null) next.put(id, old);
                continue;
            }
            AiLibrary.Compiled c = AiLibrary.get().compile(id, origin, text, own, versions.incrementAndGet());
            if (c.ok()) {
                next.put(id, c.definition());
                problems.remove(id);
                failedSources.remove(id);
            } else {
                problems.put(id, c.problem());
                failedSources.put(id, key);
                Lunex.LOGGER.error("[BioMob AI] {} を読み込めません（{}）: {}", id, old != null ? "今の版を使い続けます" : "この AI は使えません", c.problem());
                if (old != null) next.put(id, old);
            }
        }
        for (String id : prev.keySet()) {
            if (!texts.containsKey(id)) {
                Lunex.LOGGER.warn("[BioMob AI] {} が消えました。使っていたモブはビヘイビアの木だけで動きます", id);
            }
        }
        problems.keySet().retainAll(texts.keySet());
        failedSources.keySet().retainAll(texts.keySet());
        current = Collections.unmodifiableMap(next);
    }

    private static String namespace(String id) {
        return id.substring(0, id.indexOf(':'));
    }

    /** 補助クラスのファイル（名前は {@code lib/target_rules.cs}）。 */
    private static Source librarySource(String id, String text) {
        return new Source(id.substring(id.indexOf(':') + 1) + LunexScript.FILE_EXTENSION, text);
    }

    /** テスト用: 定義を置いて読み直す（{@code text} が null なら外す）。 */
    public static void putForTest(String id, @Nullable String text) {
        if (text == null) injected.remove(id);
        else injected.put(id, text);
        rebuild();
    }

    // ==========================================
    // データパック
    // ==========================================

    private static final class Listener extends SimplePreparableReloadListener<Map<String, String>> {
        @Override
        protected Map<String, String> prepare(ResourceManager manager, ProfilerFiller profiler) {
            Map<String, String> out = new TreeMap<>();
            for (Map.Entry<ResourceLocation, Resource> e : manager.listResources(FOLDER, p -> p.getPath().endsWith(LunexScript.FILE_EXTENSION)).entrySet()) {
                ResourceLocation file = e.getKey();
                String path = file.getPath().substring(FOLDER.length() + 1, file.getPath().length() - LunexScript.FILE_EXTENSION.length());
                try (InputStream in = e.getValue().open()) {
                    out.put(file.getNamespace() + ":" + path, new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException ex) {
                    Lunex.LOGGER.error("[BioMob AI] {} を読めません: {}", file, ex.toString());
                }
            }
            return out;
        }

        @Override
        protected void apply(Map<String, String> files, ResourceManager manager, ProfilerFiller profiler) {
            datapack = Map.copyOf(files);
            if (server != null) rebuild(); // 起動時は ServerStartedEvent でワールドのフォルダと合わせて読む
        }
    }

    // ==========================================
    // ワールドのフォルダ
    // ==========================================

    /** ワールドのフォルダ（{@code <ワールド>/lunex_ai}）。 */
    public static Path worldFolder(MinecraftServer s) {
        return s.getWorldPath(LevelResource.ROOT).resolve(FOLDER);
    }

    private static Map<String, String> worldFiles(MinecraftServer s) {
        Map<String, String> out = new TreeMap<>();
        Path root = worldFolder(s);
        if (!Files.isDirectory(root)) return out;
        try (Stream<Path> files = Files.walk(root, 8)) {
            files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(LunexScript.FILE_EXTENSION)).forEach(p -> {
                String rel = root.relativize(p).toString().replace('\\', '/');
                String id = idOfWorldFile(rel);
                if (id == null) {
                    Lunex.LOGGER.warn("[BioMob AI] {} は AI の名前に使えない文字を含むので読みません（小文字・数字・_ - . / だけ）", p);
                    return;
                }
                try {
                    out.put(id, Files.readString(p, StandardCharsets.UTF_8));
                } catch (IOException ex) {
                    Lunex.LOGGER.error("[BioMob AI] {} を読めません: {}", p, ex.toString());
                }
            });
        } catch (IOException ex) {
            Lunex.LOGGER.error("[BioMob AI] {} を読めません: {}", root, ex.toString());
        }
        return out;
    }

    /** ワールドのフォルダの中の名前（{@code guards/maid.cs}）から ID（{@code world:guards/maid}）。使えない名前なら null。 */
    @Nullable
    public static String idOfWorldFile(String name) {
        if (!ProgramFiles.isValidProgram(name) || !name.endsWith(LunexScript.FILE_EXTENSION)) return null;
        String path = name.substring(0, name.length() - LunexScript.FILE_EXTENSION.length());
        return ResourceLocation.isValidPath(path) && !path.isEmpty() ? WORLD_NAMESPACE + ":" + path : null;
    }

    /** ワールドのフォルダのファイルを読む（ないファイル・使えない名前は空文字）。 */
    public static String readWorldFile(MinecraftServer s, String name) {
        if (idOfWorldFile(name) == null) return "";
        Path p = worldFolder(s).resolve(name);
        try {
            return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    /** ワールドのフォルダのすべてのファイル（名前の順。エディタが補助クラスを探すのに使う。PC-7b）。 */
    public static List<Source> worldSources(MinecraftServer s) {
        return worldFiles(s).entrySet().stream().map(e -> librarySource(e.getKey(), e.getValue())).toList();
    }

    /** 保存の結果（{@code status} は {@code saved}・{@code conflict}・{@code rejected}）。 */
    public record SaveResult(String status, String revision, String reason) {
    }

    /**
     * ワールドのフォルダへ保存して読み直す（主スレッド。権限は呼ぶ側が確かめる）。{@code baseRevision} が null でなければ、
     * 今の内容の版と同じときだけ書く。誤りのある定義は保存しない（{@code reason = "errors"}）。
     */
    public static SaveResult saveWorldFile(MinecraftServer s, String name, String text, @Nullable String baseRevision) {
        SaveResult r = saveWorldFiles(s, List.of(new ProgramSync.Change(name, text, baseRevision)));
        if (r.status().equals("saved")) return new SaveResult("saved", ProgramFiles.revision(text), "");
        return r.status().equals("conflict") ? new SaveResult("conflict", r.revision(), "conflict") : r;
    }

    /**
     * 複数のファイルをまとめて保存して 1 度だけ読み直す（ファイルをまたぐ名前の変更。PC-7b）。版が 1 つでも違うか、書く定義・補助クラスの
     * 1 つにでも誤りがあれば、どれも書かない。補助クラスは、それ自身に誤りがなければ保存する（使っている定義の誤りは
     * {@link #problem} に出て、その定義は今の版を使い続ける）。
     */
    public static SaveResult saveWorldFiles(MinecraftServer s, List<ProgramSync.Change> changes) {
        Map<String, String> after = worldFiles(s);
        Map<String, String> before = new LinkedHashMap<>();
        for (ProgramSync.Change c : changes) {
            String id = idOfWorldFile(c.name());
            if (id == null) return new SaveResult("rejected", "", "bad_name");
            String text = readWorldFile(s, c.name());
            String now = ProgramFiles.revision(text);
            if (c.baseRevision() != null && !now.equals(c.baseRevision())) return new SaveResult("conflict", now, "conflict:" + c.name());
            before.put(c.name(), Files.isRegularFile(worldFolder(s).resolve(c.name())) ? text : null);
            after.put(id, c.code());
        }
        List<Source> libraries = after.entrySet().stream().filter(e -> AiDefinition.isLibrary(e.getKey()))
                .map(e -> librarySource(e.getKey(), e.getValue())).toList();
        for (ProgramSync.Change c : changes) {
            String id = idOfWorldFile(c.name());
            boolean ok = AiDefinition.isLibrary(id) ? AiLibrary.get().libraryProblem(librarySource(id, c.code()), libraries).isEmpty()
                    : AiLibrary.get().compile(id, AiDefinition.WORLD, c.code(), libraries, 0).ok();
            if (!ok) return new SaveResult("rejected", "", "errors");
        }
        try {
            for (ProgramSync.Change c : changes) write(s, c.name(), c.code());
        } catch (IOException e) {
            for (Map.Entry<String, String> b : before.entrySet()) { // 途中で書けなかった: 元に戻す
                try {
                    if (b.getValue() == null) Files.deleteIfExists(worldFolder(s).resolve(b.getKey()));
                    else write(s, b.getKey(), b.getValue());
                } catch (IOException ignored) {
                }
            }
            return new SaveResult("rejected", "", "io_error");
        }
        rebuild();
        return new SaveResult("saved", "", "");
    }

    private static void write(MinecraftServer s, String name, String text) throws IOException {
        Path p = worldFolder(s).resolve(name);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text, StandardCharsets.UTF_8);
    }

    /** ワールドのフォルダのファイルを消して読み直す。 */
    public static boolean deleteWorldFile(MinecraftServer s, String name) {
        if (idOfWorldFile(name) == null) return false;
        try {
            Files.deleteIfExists(worldFolder(s).resolve(name));
        } catch (IOException e) {
            return false;
        }
        rebuild();
        return true;
    }
}
