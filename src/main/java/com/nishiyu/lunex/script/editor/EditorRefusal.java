package com.nishiyu.lunex.script.editor;

/** エディタの要求を拒む理由付きの中断（{@code bad_name}・{@code locked}・{@code too_large} など。B §8.3）。 */
public final class EditorRefusal extends RuntimeException {
    final String docId;
    final String reason;

    EditorRefusal(String docId, String reason, String detail) {
        super(detail, null, false, false);
        this.docId = docId;
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
