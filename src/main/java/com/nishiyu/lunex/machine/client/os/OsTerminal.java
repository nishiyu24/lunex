package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.lunex.Lunex;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 端末の、打つ側の仕事: 前に打った行・続けて打つ行（Shift+Enter）・Tab で補う候補。 */
final class OsTerminal {

    private static final int MAX_TYPED = 300;
    /** 言語の標準の名前。コンピューターで使える関数は、サーバーが送る（台帳から作る）。 */
    private static final List<String> STANDARD = List.of("Console.WriteLine(\"\")", "Json.Parse(\"\")", "Json.Stringify()", "Math.Floor()", "Random.Shared.Next()");

    /** 前に打った行。どのコンピューターでも同じ物を使い、ゲームを終えても残す。 */
    private static final List<String> TYPED = new ArrayList<>();
    private static boolean loaded;

    private final List<String> commands;
    private final List<String> pending = new ArrayList<>();
    private int back;
    private String candidate = "";

    OsTerminal(List<String> commands) {
        this.commands = commands;
        load();
        back = TYPED.size();
    }

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("lunex_history.txt");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) TYPED.addAll(Files.readAllLines(file()));
        } catch (IOException e) {
            Lunex.LOGGER.warn("The terminal history cannot be read: {}", e.toString());
        }
    }

    private static void save() {
        try {
            Files.write(file(), TYPED);
        } catch (IOException e) {
            Lunex.LOGGER.warn("The terminal history cannot be written: {}", e.toString());
        }
    }

    /** Enter を押した。 @return 動かす行（続けて打った行も合わせて）。空なら {@code null} */
    @Nullable String enter(String text) {
        if (pending.isEmpty() && text.isBlank()) return null;
        pending.add(text);
        String line = String.join("\n", pending);
        pending.clear();
        candidate = "";
        if (TYPED.isEmpty() || !TYPED.getLast().equals(line)) {
            TYPED.add(line);
            while (TYPED.size() > MAX_TYPED) TYPED.removeFirst();
            save();
        }
        back = TYPED.size();
        return line;
    }

    /** Shift+Enter を押した。 */
    void more(String text) {
        pending.add(text);
    }

    List<String> pending() {
        return List.copyOf(pending);
    }

    void forget() {
        TYPED.clear();
        pending.clear();
        back = 0;
        save();
    }

    /** 前（{@code up}）か次に打った行。 @return 欄に入れる文字。動けなければ {@code null} */
    @Nullable String recall(boolean up) {
        int to = back + (up ? -1 : 1);
        if (to < 0 || to > TYPED.size()) return null;
        back = to;
        pending.clear();
        if (to == TYPED.size()) return "";
        List<String> lines = TYPED.get(to).lines().toList();
        if (lines.isEmpty()) return "";
        pending.addAll(lines.subList(0, lines.size() - 1));
        return lines.getLast();
    }

    /** 最後の語で始まる名前。名前空間（{@code Computer.}）までしか打っていなければ、そこまで。なければ空。 */
    String suggest(String text, List<String> functions) {
        candidate = "";
        String word = word(text);
        if (word.isEmpty()) return "";
        for (List<String> all : List.of(STANDARD, commands, functions)) for (String s : all) {
            if (s.length() <= word.length() || !s.toLowerCase(Locale.ROOT).startsWith(word.toLowerCase(Locale.ROOT))) continue;
            candidate = !word.contains(".") && s.contains(".") ? s.substring(0, s.indexOf('.') + 1) : s;
            return candidate;
        }
        return "";
    }

    /** Tab を押した。 @return 欄に入れる文字 */
    String complete(String text) {
        return candidate.isEmpty() ? text : text.substring(0, text.length() - word(text).length()) + candidate;
    }

    private static String word(String text) {
        int at = text.length();
        while (at > 0 && !Character.isWhitespace(text.charAt(at - 1))) at--;
        return text.substring(at);
    }
}
