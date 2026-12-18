package com.nishiyu.lunex.script.lang.run;

/** 内側の関数が捕捉する変数の格納場所。同じ変数を捕捉した関数どうしで共有する（保存しても共有は保たれる）。 */
public final class Cell {
    Object value;

    Cell(Object value) {
        this.value = value;
    }
}
