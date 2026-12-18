package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.compile.FunctionProto;

/** スクリプトの関数の値（命令列と、捕捉した格納場所）。 */
public final class Closure {
    final FunctionProto proto;
    final Cell[] captures;

    Closure(FunctionProto proto, Cell[] captures) {
        this.proto = proto;
        this.captures = captures;
    }

    public boolean isAsync() {
        return proto.async;
    }

    @Override
    public String toString() {
        return "<function " + proto.name + ">";
    }
}
