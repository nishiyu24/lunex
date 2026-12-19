# モブの個別プログラムのガイド（Lunex Script）

ビヘイビア `mechanical` を持つ BioMob は、**Lunex Script（`.cs`）の個別プログラム**で動きます。ビヘイビアの表示名は「プログラム制御」（Program Control）です。

- この文書は、個別プログラムの書き方・動かし方のガイドです。
- 言語の規則は [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md)、個別プログラムの実行の規則は [§5.7](SCRIPT_LANGUAGE.md#pl6b-rules) にあります。API の一覧はエディタの補完と説明で見られます。
- 1 体ずつの手順（掘る・運ぶ・燃料を足す）は個別プログラム、群れで同じ判断をさせる AI（戦う・付き添う・働く）は[共有 AI](AI_GUIDE.md)で書きます。個別プログラムから共有 AI を載せ替え、命令を送れます（[3.3](#33-共有-ai-を載せて命令を送る)）。
- この文書の `lunex` の例は、すべて試験（台帳の型検査・書式化・ブロック表示・コンパイル）を通ります。

| 章 | 内容 |
| :--- | :--- |
| [1](#1-動かし方) | 動かし方（プログラムの選び方・起動・保存） |
| [2](#2-書き方の要点) | 書き方の要点（入口・グリッドの動作・イベント・待ち） |
| [3](#3-例) | 例（トンネル掘り・イベント・共有 AI） |
| [4](#4-注意点と制約) | 注意点と制約 |

---

## 1. 動かし方

| 項目 | 規則 |
| :--- | :--- |
| 動かせるモブ | ビヘイビア `mechanical` を持つ BioMob だけ。ほかのモブで起動すると、`LastError` に理由を出して動かしません |
| 置き場所 | モブのワークスペース（設定画面の Files。既定は `biomob_<UUID の先頭 8 文字>`）。ブラウザのエンティティのページでも編集できます |
| プログラムの選び方 | 設定画面の Files でファイルを選ぶ（`set_startup`）。拡張子がなければ `.cs` を足します。新しいファイルの既定の名前は `New_File.cs` で、ひな形（`public override async Task Main(Mob mob)` を持つクラス）が入ります |
| 起動・停止 | 設定画面の Boot / Stop / Reboot。「記憶の消去」は止めて、戻せなかった実行状態も捨てます |
| 起動の検査 | 起動のたびに検査とコンパイルをします。誤りがあれば動かさず、位置付きの誤り（`行:列 文言`。最初の 5 件）を `LastError`（設定画面のダッシュボード）に出します |
| 見本 | Files の右クリックメニューの Grid Sample で `grid_miner.cs` を作ります |

`Main` が終わり、購読（`mob.on`）も待ちも残っていなければ、プログラムは終わります。グリッドのロックと `moveTo` の目的地は、終わっても残ります。止める（Stop・Reboot）と、進行中のグリッドの動作・目的地・前のプログラムの木を消します。グリッドのロックは残ります。

### 1.1 誤りの見方

- 起動の誤りと実行時の誤りは、モブの `LastError`（設定画面のダッシュボード）に書きます。起動した人にはトーストでも知らせます。
- 設定画面で DebugLog を有効にすると、`console.log` と誤りが 10 ブロック以内のプレイヤーのチャットに出ます。
- 実行時の誤りは、起きた処理（`Main` かイベントの関数）だけを止めます。購読している他の関数は動き続けます。

### 1.2 保存と読み込み

- ワールドを保存すると、動いているプログラムの**実行状態**（変数・待ち・購読）をモブの NBT（`LunexScript`）に書きます。読み込んだ後（ワールドに参加した最初の tick）は、`Main` をやり直さずに**続きから**動きます。
- 保存の時点で待っていたグリッドの動作（`await mob.forward()` など）は、読み込んだ後に `false` を返します（動作は中断されたので）。誤りにはしません。
- 続きから動かせないとき（プログラムのファイルを書き換えた・消した・保存できない値があった）は、**止めたまま**にして理由を `LastError` に出します。勝手に `Main` からやり直すと、`Main` の副作用（燃料を燃やす・アイテムを動かす）が 2 回起きるからです。起動し直すと `Main` から始まります。

---

## 2. 書き方の要点

プログラムは `MobScript` を継承するクラス 1 つで書きます（PC-1 から。C# の書き方）。入口は `public override async Task Main(Mob mob)` です。起動したときに **1 度だけ**呼ばれます。`mob` はこのプログラムを動かすモブです。

| 書くもの | 書き方 | 動き |
| :--- | :--- | :--- |
| 出力 | `console.log(値)` | DebugLog のときチャットに出す |
| グリッドの動作 | `bool moved = await mob.forward();` | 1 マス動き終わるまで待ち、成功なら `true`。失敗の理由は `mob.getLastGridError()`（`blocked`・`no_energy`・`busy`・`invalid_slot`・`nothing_to_dig`・`aborted`） |
| 方向 | `await mob.dig(1, 2, Direction.FRONT)` | `Direction` の値。相対方向（`FRONT`・`BACK`・`LEFT`・`RIGHT`）はグリッドの向きから決まる |
| スロット | `mob.getItemCount(1)` | 1 から数える。範囲外は `0`・`false`・`null` |
| 移動 | `mob.moveTo(x, y, z)` | `mechanical` の木が目的地へ歩かせる。グリッドモードを抜ける |
| イベント | `mob.on("hurt", (amount, source, attacker) => { … })`、`mob.on("click", player => { … })` | 届いたときに関数を呼ぶ。引数の型はイベントの宣言から決まる |
| 待ち | `await wait(20);` | 20 tick（1 秒）後に続きから動く |
| 共有 AI | `mob.setAi("lunex:maid")`・`mob.command("stay")`・`mob.clearAi()` | AI を載せ替え、命令を送る（[3.3](#33-共有-ai-を載せて命令を送る)） |

グリッドの動作の結果は `Task<bool>` です。`await` を忘れると `bool` に入れられないので、型の誤りになります（「待ったつもりで待っていない」ことは起きない）。

---

## 3. 例

### 3.1 トンネル掘り（グリッドの動作）

```csharp
public class Program : MobScript {
    const int TOOL = 1;
    const int LOOT = 2;

    public override async Task Main(Mob mob) {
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
}
```

1 番にツルハシ、2 番に回収先を空けておきます。`await` で 1 つずつ終わりを待つので、掘る → 進む の順が崩れません。

### 3.2 イベントと燃料の見張り

```csharp
public class Program : MobScript {
    public override async Task Main(Mob mob) {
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
}
```

`mob.on("click", …)` を購読しているあいだ、素手の右クリックはプログラムへ渡ります（スニークの右クリックはインベントリを開く）。`hurt` は実際にダメージが入ったときだけ届きます。

### 3.3 共有 AI を載せて命令を送る

```csharp
public class Program : MobScript {
    public override async Task Main(Mob mob) {
        mob.setAi("lunex:maid");
        await wait(20);
        mob.command("stay");
        mob.on("click", player => {
            mob.command("follow");
        });
    }
}
```

`mob.setAi` は共有 AI（[AI_GUIDE.md](AI_GUIDE.md)）を載せます。BioPrinter や `/lunex ai set` と同じ枠で、プログラムを止めても外れません（外すのは `mob.clearAi()`）。AI はグリッドモードでは動けないので、`setAi` はグリッドモードを抜けます。`mob.command(name)` は AI の `mob.on("command", …)` に届きます。AI が動き始める前（載せた直後）の命令は届かないので、上の例では `await wait(20)` を挟んでいます。

---

## 4. 注意点と制約

- **時間の単位は tick**です（ミリ秒ではない）。
- **1 tick の予算**: すべてのモブを合わせて 1 tick に 200,000 命令、1 体 20,000 命令、1 つの処理 5,000 命令まで（マシンとは別の予算）。使い切った処理は次の tick に続きから動きます。終わらないループがあっても、サーバーと他のモブは止まりません。
- **スクリプトは主スレッドで動きます**。ホストの関数はその場でモブを読み書きし、「主スレッドに頼んで待つ」処理はありません。代わりに、重いプログラムが多いとサーバーの tick を予算まで使います。
- グリッドの動作の結果は、動作が終わった tick のスクリプトの番に届きます（移動・旋回は 6 tick、採掘はブロックの硬さしだい）。`place` は即時に終わりますが、結果は次のスクリプトの番に届きます。
- 右クリックの購読はサーバーだけが知っています。クライアントは右クリックを使ったと予測しないので、手に持った物によってはクライアントの見た目だけ一瞬ずれることがあります。
- `mob.command` は、AI が動いていて `mob.on("command", …)` を購読しているときだけ届きます（届かなかった命令は捨てる）。
- 個別プログラムの `mob` に使えるのは、エディタの補完に出る関数だけです。共有 AI の行動（`mob.attackMelee` など）は AI のプログラムで使います。
- **1 ファイルが 1 つのプログラム**です。ほかのファイルを読み込む方法はありません。
- イベントはゲームだけが送ります（プログラムから送る関数はない）。共有 AI の変数を直接読み書きする関数もありません。AI に何かを伝えるときは `mob.command` を使います。
