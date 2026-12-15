package com.nishiyu.lunex.network.mcnet;

/**
 * スクリーン1面ぶんの表示セッション（仮置き）。
 * <p>
 * Enderframe から切り離している間は描画を行わず、ロードされた内容とサイズを保持するだけ。
 * UI フレームワーク再統合時に、ここを実際の DOM セッションに差し替える。
 */
public class ScreenSession {
    private final String sessionId;
    private int width;
    private int height;

    private String source = "";
    private String css = "";
    private String script = "";

    public ScreenSession(String sessionId, int width, int height) {
        this.sessionId = sessionId;
        this.width = width;
        this.height = height;
    }

    public String getSessionId() { return sessionId; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public String getSource() { return source; }
    public String getCss() { return css; }
    public String getScript() { return script; }

    public void updateSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public void load(String source, String css, String script) {
        this.source = source != null ? source : "";
        this.css = css != null ? css : "";
        this.script = script != null ? script : "";
    }

    /** 直前の内容を再読み込みする。描画がない間は何もしない。 */
    public void reload() {}

    public void clear() {
        this.source = "";
        this.css = "";
        this.script = "";
    }
}
