# モブの個別プログラムのガイド（Lunex Script）

ビヘイビア `mechanical` を持つ BioMob は、**Lunex Script（`.lx`）の個別プログラム**で動きます。PL-6b から Lua のプログラム（`.lua`）は動きません。

- この文書は、個別プログラムの書き方・動かし方と、Lua のプログラムからの移行ガイドです。
- 言語の規則は [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md)、個別プログラムの実行の規則は [§5.7](SCRIPT_LANGUAGE.md#pl6b-rules)、API の一覧と Lua からの対応は [SCRIPT_API_MIGRATION.md](SCRIPT_API_MIGRATION.md#biomobentity) にあります。
- 1 体ずつの手順（掘る・運ぶ・燃料を足す）は個別プログラム、群れで同じ判断をさせる AI（戦う・付き添う・働く）は[共有 AI](AI_GUIDE.md)で書きます。個別プログラムから共有 AI を載せ替え、命令を送れます（[3.3](#33-共有-ai-を載せて命令を送る)）。
- この文書の `lunex` の例は、すべて試験（台帳の型検査・書式化・ブロック表示・コンパイル）を通ります。

| 章 | 内容 |
| :--- | :--- |
| [1](#1-動かし方) | 動かし方（プログラムの選び方・起動・保存） |
| [2](#2-書き方の要点) | 書き方の要点（入口・グリッドの動作・イベント・待ち） |
| [3](#3-例) | 例（トンネル掘り・イベント・共有 AI） |
| [4](#4-lua-のプログラムからの移行) | Lua のプログラムからの移行 |
| [5](#5-注意点と制約) | 注意点と制約 |

---

## 1. 動かし方

| 項目 | 規則 |
| :--- | :--- |
| 動かせるモブ | ビヘイビア `mechanical` を持つ BioMob だけ。ほかのモブで起動すると、`LastError` に理由を出して動かしません |
| 置き場所 | モブのワークスペース（設定画面の Files。既定は `biomob_<UUID の先頭 8 文字>`）。ブラウザのエンティティのページでも編集できます |
| プログラムの選び方 | 設定画面の Files でファイルを選ぶ（`set_startup`）。拡張子がなければ `.lx` を足します。新しいファイルの既定の名前は `New_File.lx` で、ひな形（`async Task main(Mob mob)`）が入ります |
| 起動・停止 | 設定画面の Boot / Stop / Reboot。「記憶の消去」は止めて、戻せなかった実行状態も捨てます |
| 起動の検査 | 起動のたびに検査とコンパイルをします。誤りがあれば動かさず、位置付きの誤り（`行:列 文言`。最初の 5 件）を `LastError`（設定画面のダッシュボード）に出します |
| 見本 | Files の右クリックメニューの Grid Sample で `grid_miner.lx` を作ります |

`main` が終わり、購読（`mob.on`）も待ちも残っていなければ、プログラムは終わります。グリッドのロックと `moveTo` の目的地は、終わっても残ります（Lua の版と同じ）。止める（Stop・Reboot）と、進行中のグリッドの動作・目的地・前のプログラムの木を消します。グリッドのロックは残ります。

### 1.1 誤りの見方

- 起動の誤りと実行時の誤りは、モブの `LastError`（設定画面のダッシュボード）に書きます。起動した人にはトーストでも知らせます。
- 設定画面で DebugLog を有効にすると、`console.log` と誤りが 10 ブロック以内のプレイヤーのチャットに出ます。
- 実行時の誤りは、起きた処理（`main` かイベントの関数）だけを止めます。購読している他の関数は動き続けます。

### 1.2 保存と読み込み

- ワールドを保存すると、動いているプログラムの**実行状態**（変数・待ち・購読）をモブの NBT（`LunexScript`）に書きます。読み込んだ後（ワールドに参加した最初の tick）は、`main` をやり直さずに**続きから**動きます。
- 保存の時点で待っていたグリッドの動作（`await mob.forward()` など）は、読み込んだ後に `false` を返します（動作は中断されたので）。誤りにはしません。
- 続きから動かせないとき（プログラムのファイルを書き換えた・消した・保存できない値があった）は、**止めたまま**にして理由を `LastError` に出します。勝手に `main` からやり直すと、`main` の副作用（燃料を燃やす・アイテムを動かす）が 2 回起きるからです。起動し直すと `main` から始まります。

---

## 2. 書き方の要点

入口は `async Task main(Mob mob)` です。起動したときに **1 度だけ**呼ばれます。`mob` はこのプログラムを動かすモブです。

| 書くもの | 書き方 | 動き |
| :--- | :--- | :--- |
| 出力 | `console.log(値)` | DebugLog のときチャットに出す（Lua の `print`） |
| グリッドの動作 | `bool moved = await mob.forward();` | 1 マス動き終わるまで待ち、成功なら `true`。失敗の理由は `mob.getLastGridError()`（`blocked`・`no_energy`・`busy`・`invalid_slot`・`nothing_to_dig`・`aborted`） |
| 方向 | `await mob.dig(1, 2, Direction.FRONT)` | `Direction` の値。相対方向（`FRONT`・`BACK`・`LEFT`・`RIGHT`）はグリッドの向きから決まる |
| スロット | `mob.getItemCount(1)` | 1 から数える（Lua と同じ）。範囲外は `0`・`false`・`null` |
| 移動 | `mob.moveTo(x, y, z)` | `mechanical` の木が目的地へ歩かせる。グリッドモードを抜ける |
| イベント | `mob.on("hurt", (amount, source, attacker) => { … })`、`mob.on("click", player => { … })` | 届いたときに関数を呼ぶ。引数の型はイベントの宣言から決まる |
| 待ち | `await wait(20);` | 20 tick（1 秒）後に続きから動く |
| 共有 AI | `mob.setAi("lunex:maid")`・`mob.command("stay")`・`mob.clearAi()` | AI を載せ替え、命令を送る（[3.3](#33-共有-ai-を載せて命令を送る)） |

グリッドの動作の結果は `Task<bool>` です。`await` を忘れると `bool` に入れられないので、型の誤りになります（Lua の版のように「待ったつもりで待っていない」ことは起きない）。

---

## 3. 例

### 3.1 トンネル掘り（グリッドの動作）

```lunex
const int TOOL = 1;
const int LOOT = 2;

async Task main(Mob mob) {
    for (int i = 0; i < 8; i++) {
        await mob.dig(TOOL, LOOT, Direction.FRONT);
        if (!await mob.forward()) {
            console.log($"止まった: {mob.getLastGridError()}");
            return;
        }
    }
    await mob.turnRight();
    await mob.turnRight();
    console.log("戻ります");
}
```

1 番にツルハシ、2 番に回収先を空けておきます。`await` で 1 つずつ終わりを待つので、掘る → 進む の順が崩れません。

### 3.2 イベントと燃料の見張り

```lunex
async Task main(Mob mob) {
    int clicks = 0;
    mob.on("click", player => {
        clicks++;
        system.chat($"{clicks} 回目");
    });
    mob.on("hurt", (amount, source, attacker) => {
        if (attacker != null) {
            console.log($"{attacker.type} から {amount}");
        }
    });
    while (true) {
        if (mob.getEnergy() < 1000) {
            mob.refuel(3);
        }
        await wait(100);
    }
}
```

`mob.on("click", …)` を購読しているあいだ、素手の右クリックはプログラムへ渡ります（スニークの右クリックはインベントリを開く）。`hurt` は実際にダメージが入ったときだけ届きます。

### 3.3 共有 AI を載せて命令を送る

```lunex
async Task main(Mob mob) {
    mob.setAi("lunex:maid");
    await wait(20);
    mob.command("stay");
    mob.on("click", player => {
        mob.command("follow");
    });
}
```

`mob.setAi` は共有 AI（[AI_GUIDE.md](AI_GUIDE.md)）を載せます。BioPrinter や `/lunex ai set` と同じ枠で、プログラムを止めても外れません（外すのは `mob.clearAi()`）。AI はグリッドモードでは動けないので、`setAi` はグリッドモードを抜けます。`mob.command(name)` は AI の `mob.on("command", …)` に届きます。AI が動き始める前（載せた直後）の命令は届かないので、上の例では `await wait(20)` を挟んでいます。

---

## 4. Lua のプログラムからの移行

### 4.1 古いプログラムの扱い

- Lua のプログラムは**動かしません**。選んだプログラムが `.lua` のとき、または `.lx` がなく同じ名前の `.lua` があるときは、`LastError` に書き直しの案内を出して止めたままにします。
- Lua の版で動いていたモブ（NBT の `WasRunning`）は、読み込んだ後の最初の tick に 1 度だけ起動を試み、`.lua` なら案内を出します。次の保存からは `WasRunning` を書きません。
- **元のファイルはそのまま残ります**（消さない・書き換えない・自動で変換しない）。
- Lua の VM の変数（`memoryBuffer`）はワールドに保存していなかったので、引き継ぐものはありません。

### 4.2 対応表

| Lua | Lunex Script |
| :--- | :--- |
| ファイルの一番外側の処理、グローバルの `mob` | `async Task main(Mob mob) { … }` の中。`mob` は入口の引数 |
| `print(x)` | `console.log(x)` |
| `mob.forward()`（戻るまで止まる） | `await mob.forward()`（`Task<bool>`） |
| `mob.dig(1, 2, "front")`・`mob.place(1, "up")` | `await mob.dig(1, 2, Direction.FRONT)`・`await mob.place(1, Direction.UP)` |
| `mob.getFacing() == "east"` | `mob.getFacing() == Direction.EAST` |
| `mob.transferTo(3, 5)`（個数を省くとスタック全体） | `mob.transferTo(3, 5, 64)`（個数は省けない） |
| `function on_hurt(amount, source) … end`・`mob.on("hurt", f)` | `mob.on("hurt", (amount, source, attacker) => { … });`（`source` は損傷の種類の ID。攻撃した相手も受け取る） |
| `function on_click() … end` | `mob.on("click", player => { … });`（押した人を受け取る） |
| `system.sleep(1000)` | `await wait(20);`（1 秒 = 20 tick） |
| `system.startTimer(500, "fn")` | `while (true) { fn(); await wait(10); }` |
| `mob.setTree(bt.…)`・`mob.clearTree()` | `mob.setAi("ID")`・`mob.clearAi()`（木は共有 AI のプログラムに書く。[AI_GUIDE.md](AI_GUIDE.md)） |
| `mob.setBlackboard("key", v)` | `mob.command("名前")`（AI は `mob.on("command", …)` で受け、自分の変数に入れる） |
| `mob.getBlackboard("key")` | なし（AI の状態は AI のプログラムの変数） |
| `mob.dispatchEvent(…)` | なし（イベントはゲームだけが送る） |
| `system.loadProgram`・`require` | なし（1 ファイルが 1 つのプログラム） |

全項目の対応（同等・変更・廃止と理由）は [SCRIPT_API_MIGRATION.md](SCRIPT_API_MIGRATION.md#biomobentity) にあります。

---

## 5. 注意点と制約

- **時間の単位は tick**です（Lua はミリ秒）。
- **1 tick の予算**: すべてのモブを合わせて 1 tick に 200,000 命令、1 体 20,000 命令、1 つの処理 5,000 命令まで（マシンとは別の予算）。使い切った処理は次の tick に続きから動きます。終わらないループがあっても、サーバーと他のモブは止まりません。
- **スクリプトは主スレッドで動きます**（Lua の版は 1 体に 1 本の仮想スレッド）。ホストの関数はその場でモブを読み書きし、「主スレッドに頼んで待つ」処理はありません。代わりに、重いプログラムが多いとサーバーの tick を予算まで使います。
- グリッドの動作の結果は、動作が終わった tick のスクリプトの番に届きます（移動・旋回は 6 tick、採掘はブロックの硬さしだい）。`place` は即時に終わりますが、結果は次のスクリプトの番に届きます。
- 右クリックの購読はサーバーだけが知っています。クライアントは右クリックを使ったと予測しないので、手に持った物によってはクライアントの見た目だけ一瞬ずれることがあります。
- `mob.command` は、AI が動いていて `mob.on("command", …)` を購読しているときだけ届きます（届かなかった命令は捨てる）。
- 個別プログラムの `mob` に使えるのは、このガイドと対応表にある関数だけです。共有 AI の行動（`mob.attackMelee` など）は AI のプログラムで使います。
