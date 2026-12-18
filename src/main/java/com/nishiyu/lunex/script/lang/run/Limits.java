package com.nishiyu.lunex.script.lang.run;

/**
 * 実行の上限（SCRIPT_LANGUAGE.md §5.3）。単位は命令数（ホストの関数は宣言した費用）。
 *
 * @param tickBudget        tick ごとの全体の予算（全個体の合計）。使い切ったら残りの個体は次の tick に先に回す
 * @param instanceBudget    tick ごとの 1 個体（ホスト）の予算
 * @param taskBudget        tick ごとの 1 タスクの予算。超えたら次の tick に続きから動かす（無限ループでも他のタスクと停止要求が進む）
 * @param syncBudget        同期の呼び出し（AI の初期化・条件・判断）1 回の上限。超えたら誤り
 * @param maxFrames         1 タスクの呼び出しの深さ
 * @param maxTasks          1 個体で同時に動くタスクの数
 * @param maxQueuedEvents   1 個体の受け付け待ちのイベントと完了の数
 * @param maxStringLength   文字列の長さ
 * @param maxCollectionSize 配列・Map・オブジェクトの要素数
 * @param maxSnapshotBytes  保存した実行状態の大きさ
 * @param maxSnapshotObjects 保存する値（配列・格納場所・関数など）の数
 */
public record Limits(long tickBudget, long instanceBudget, long taskBudget, long syncBudget, int maxFrames, int maxTasks,
                     int maxQueuedEvents, int maxStringLength, int maxCollectionSize, int maxSnapshotBytes,
                     int maxSnapshotObjects) {

    /**
     * 既定値。命令の単価は PL-2 の計測（{@code ScriptBenchTest}、開発機）で 1 命令 約 6〜8 ns。
     * tick の全体予算 200,000 命令は 1 tick（50 ms）の約 1.2〜1.6 ms に当たる。値は PE-6 の性能目標と照合して決め直す。
     */
    public static final Limits DEFAULT = new Limits(200_000, 20_000, 5_000, 10_000, 200, 256, 1024,
            1 << 20, 100_000, 1 << 22, 200_000);

    public Limits {
        if (tickBudget <= 0 || instanceBudget <= 0 || taskBudget <= 0 || syncBudget <= 0 || maxFrames <= 0 || maxTasks <= 0
                || maxQueuedEvents <= 0 || maxStringLength <= 0 || maxCollectionSize <= 0 || maxSnapshotBytes <= 0
                || maxSnapshotObjects <= 0) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }

    public Limits withTickBudget(long v) {
        return new Limits(v, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withInstanceBudget(long v) {
        return new Limits(tickBudget, v, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withTaskBudget(long v) {
        return new Limits(tickBudget, instanceBudget, v, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withSyncBudget(long v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, v, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxFrames(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, v, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxTasks(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, v, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxQueuedEvents(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, v, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxStringLength(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, v,
                maxCollectionSize, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxCollectionSize(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                v, maxSnapshotBytes, maxSnapshotObjects);
    }

    public Limits withMaxSnapshotBytes(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, v, maxSnapshotObjects);
    }

    public Limits withMaxSnapshotObjects(int v) {
        return new Limits(tickBudget, instanceBudget, taskBudget, syncBudget, maxFrames, maxTasks, maxQueuedEvents, maxStringLength,
                maxCollectionSize, maxSnapshotBytes, v);
    }
}
