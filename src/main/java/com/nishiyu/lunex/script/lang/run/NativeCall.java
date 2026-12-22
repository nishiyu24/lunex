package com.nishiyu.lunex.script.lang.run;

/**
 * ホストの関数 1 回の呼び出し。引数・受け手と、実行器への要求（時間待ち・外部の処理・購読・費用）を持つ。
 * 呼び出しの間だけ有効で、保持してはいけない（外部の処理の完了には {@link HostOp} を使う）。
 */
public final class NativeCall {

    private final ScriptInstance instance;
    private final Interpreter.Budget budget;
    private final String name;
    private final Object receiver;
    private final Object[] args;

    NativeCall(ScriptInstance instance, Interpreter.Budget budget, String name, Object receiver, Object[] args) {
        this.instance = instance;
        this.budget = budget;
        this.name = name;
        this.receiver = receiver;
        this.args = args;
    }

    public ScriptInstance instance() {
        return instance;
    }

    /** 呼ばれた名前（{@code Mob.attack}・{@code .wait}）。 */
    public String name() {
        return name;
    }

    /** 受け手（ホストの値・API の入れ物。一番外側の関数なら null）。 */
    public Object receiver() {
        return receiver;
    }

    public int argCount() {
        return args.length;
    }

    /** 渡された引数か（省ける引数を省いたら false）。 */
    public boolean has(int i) {
        return i < args.length && args[i] != Values.UNSET;
    }

    /** 引数（省かれたら null）。 */
    public Object arg(int i) {
        return has(i) ? args[i] : null;
    }

    public int intArg(int i) {
        return ((Number) arg(i)).intValue();
    }

    public double doubleArg(int i) {
        return ((Number) arg(i)).doubleValue();
    }

    public String stringArg(int i) {
        return (String) arg(i);
    }

    public boolean boolArg(int i) {
        return (Boolean) arg(i);
    }

    /** 量に応じた費用を命令数で足す（大きな文字列・配列を扱う処理）。 */
    public void charge(long units) {
        if (units > 0 && budget != null) budget.remaining -= units;
    }

    /** ホストの tick で数えた時刻。 */
    public long tick() {
        return instance.clock();
    }

    /** {@code ticks} 後に完了する処理（{@code wait}）。 */
    public ScriptTask timer(int ticks) {
        return instance.timer(ticks);
    }

    /** {@code Wait(ticks)}（引数は 1 つ、1 以上）。ホストの {@code Server.Wait}（補助クラスからも使える。PC-7）も同じ処理。 */
    public ScriptTask waitTicks() {
        int ticks = intArg(0);
        if (ticks < 1) throw new ScriptError(RuntimeCode.WAIT_NOT_POSITIVE, ticks);
        return timer(ticks);
    }

    /** 外部の処理を始める。完了はスクリプトの tick の開始時に受け取る（{@link HostOp#complete} は他のスレッドからでもよい）。 */
    public HostOp beginHostOp(String kind, String payload) {
        HostOp op = instance.beginHostOp(kind, payload);
        op.task().nativeKey = name;
        return op;
    }

    /** {@link ScriptInstance#dispatch} で通知するイベントの購読（関数は保存・復元される）。 */
    public long subscribe(String event, Object function) {
        return instance.subscribe(event, function);
    }

    /** {@link #subscribe} した関数を外す（C# の {@code -=}: 同じ関数の最後の 1 つ。なければ何もしない）。外したら true。 */
    public boolean unsubscribe(String event, Object function) {
        return instance.unsubscribe(event, function);
    }

    public void log(String text) {
        instance.log(text);
    }

    /** 個体ごとの乱数（状態は保存される）。 */
    public double random() {
        return instance.nextRandom();
    }
}
