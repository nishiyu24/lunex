package com.nishiyu.lunex.gametest;

import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GlobalTestReporter;
import net.minecraft.gametest.framework.JUnitLikeTestReporter;
import net.minecraft.gametest.framework.LogTestReporter;
import net.minecraft.gametest.framework.TestReporter;

import javax.xml.parsers.ParserConfigurationException;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

/**
 * GameTest の結果を、ログのほかに JUnit と同じ形の XML にも書く（S-5）。登録の誤りで 1 件も動かなくても、サーバーは成功に見える形で終わることが
 * あるので、本当に動いた件数を {@code gradle/test-counts.gradle} がこのファイルから数えて、下限と比べる。
 */
final class GameTestReport implements TestReporter {

    /** 書く場所。{@code build.gradle} の gameTestServer だけが渡す（ほかの起動では書かない）。 */
    private static final String PROPERTY = "lunex.gametest.report";

    private final TestReporter log = new LogTestReporter();
    private final TestReporter xml;

    private GameTestReport(File file) throws ParserConfigurationException {
        this.xml = new JUnitLikeTestReporter(file);
    }

    static void install() {
        String path = System.getProperty(PROPERTY);
        if (path == null) return;
        File file = new File(path);
        try {
            Files.createDirectories(file.getParentFile().toPath());
            GlobalTestReporter.replaceWith(new GameTestReport(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void onTestFailed(GameTestInfo test) {
        log.onTestFailed(test);
        xml.onTestFailed(test);
    }

    @Override
    public void onTestSuccess(GameTestInfo test) {
        log.onTestSuccess(test);
        xml.onTestSuccess(test);
    }

    @Override
    public void finish() {
        log.finish();
        xml.finish();
    }
}
