package com.nishiyu.lunex.network;

import com.nishiyu.lunex.machine.frame.MainframeActionProviders.IMainframeActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeComponentData;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * クライアントから受ける操作の一覧（S-3。DESIGN_PLAN.md A §4.2）。ここにない操作と、長すぎる値は、対象を調べる前に捨てる。
 *
 * <p>操作を足すときは、ここに 1 行足し、{@code OperationGameTests} の見本にも足す（見本がないと試験が落ちる）。Overview の操作だけは、部品の
 * {@link IMainframeActionProvider#actions()} が一覧を持つ（拡張 MOD も足せる）。
 */
public final class ClientOperations {

    /** 操作の対象。確かめ方は、対象ごとに 1 つ（{@link OperationAccess}・{@link WorkspaceAccess}・{@code ScreenSessionManager}）。 */
    public enum Target {
        /** 組み立てたメインフレームの全体画面から、端末とエディタを開く。 */
        TERMINAL,
        /** メインフレームの全体画面の、部品ごとの操作。 */
        OVERVIEW,
        PROBE,
        BIO_PRINTER,
        /** モブの設定画面。 */
        MOB,
        /** プログラムのファイル。大きさは {@code WorkspaceFiles} が確かめる。 */
        WORKSPACE,
        /** 画面のスクリプト。 */
        SCREEN,
        /** コンピューターとアドバンスドマシンの OS の、端末・プログラム・設定。 */
        OS,
        /** コンピューターの OS の、シミュレーションのタブ。 */
        COMPRESS,
        /** 同じタブの、出入口の一覧。値の初めは、出入口の場所。 */
        PORT,
        /** アドバンスドマシンの OS の、機械の窓。 */
        ADVANCED,
        /** マシンの見た目のデータ。番号を知っている人には、だれにでも返す（{@code LookStore}）。 */
        LOOK
    }

    /** Overview の値の長さの上限。 */
    public static final int OVERVIEW_MAX = 1024;

    private static final int SHORT = 256;
    private static final int ANY = Integer.MAX_VALUE;

    /** 操作 → 値の長さの上限（文字）。 */
    private static final Map<Target, Map<String, Integer>> TABLE = new LinkedHashMap<>();

    static {
        add(Target.TERMINAL, 0, "terminal", "edit");
        add(Target.PROBE, SHORT, "toggle_visible", "toggle_face", "set_name");
        add(Target.BIO_PRINTER, SHORT, "toggle_trait", "toggle_behavior", "select_ai");
        add(Target.MOB, SHORT, "request_bio_info", "set_private", "toggle_debug", "clear_error", "label", "appearance", "open_inventory", "release_grid",
                "wipe_memory", "boot", "reboot", "stop", "sync_files", "touch", "rm", "rename", "create_grid_sample");
        add(Target.WORKSPACE, ANY, "editor_request_program", "editor_request_sources", "editor_request_files", "sync_program", "sync_programs", "delete_program");
        add(Target.SCREEN, Short.MAX_VALUE, "fetch_request");
        add(Target.OS, 0, "stop");
        add(Target.OS, SHORT, "name", "boot", "start", "edit");
        add(Target.OS, Short.MAX_VALUE, "line");
        add(Target.COMPRESS, 0, "show", "hide", "start", "fast", "slow", "stop", "compress", "undo");
        add(Target.COMPRESS, SHORT, "name");
        add(Target.PORT, SHORT, "mode", "add", "less", "remove");
        add(Target.ADVANCED, 0, "on", "off", "take");
        add(Target.ADVANCED, SHORT, "run", "redstone", "limit", "face", "auto");
        add(Target.LOOK, 64, "request");
    }

    private ClientOperations() {
    }

    private static void add(Target target, int maxLength, String... names) {
        for (String n : names) TABLE.computeIfAbsent(target, k -> new LinkedHashMap<>()).put(n, maxLength);
    }

    /** 一覧にある操作で、どの値も長すぎないか。 */
    public static boolean accepts(Target target, String name, String... values) {
        Integer max = TABLE.getOrDefault(target, Map.of()).get(name);
        return max != null && fits(max, values);
    }

    /** Overview の操作で、部品が受けるものか。 */
    public static boolean acceptsOverview(Set<String> actions, String name, String value) {
        return actions.contains(name) && fits(OVERVIEW_MAX, value);
    }

    private static boolean fits(int max, String... values) {
        for (String v : values) if (v != null && v.length() > max) return false;
        return true;
    }

    /** すべての操作（{@code 対象/名前}。Overview は {@code OVERVIEW/部品のブロック/名前}）。 */
    public static Set<String> all() {
        Set<String> out = new TreeSet<>();
        TABLE.forEach((target, names) -> names.keySet().forEach(n -> out.add(target + "/" + n)));
        for (var e : MainframeComponentRegistry.getAll().entrySet()) {
            MainframeComponentData data = e.getValue();
            if (data.getActionProvider() == null) continue;
            for (String n : data.getActionProvider().actions()) out.add(Target.OVERVIEW + "/" + BuiltInRegistries.BLOCK.getKey(e.getKey()) + "/" + n);
        }
        return out;
    }
}
