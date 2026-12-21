package com.nishiyu.lunex.script.lang.run;

/** {@code System.Text.StringBuilder} の値（PC-6h）。{@code ==} は同じものかで比べる（C# と同じ）。 */
public final class ScriptBuilder {
    final StringBuilder text;

    ScriptBuilder(String text) {
        this.text = new StringBuilder(text);
    }

    @Override
    public String toString() {
        return text.toString();
    }
}
