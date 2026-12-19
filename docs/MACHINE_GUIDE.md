# マシンのプログラムのガイド（Lunex Script）

マシン（シンプルマシンとメインフレーム）は、**Lunex Script（`.lx`）のプログラム**で動きます。PL-6 から Lua のプログラム（`.lua`）は動きません。

- この文書は、マシンのプログラムの書き方・動かし方と、Lua のプログラムからの移行ガイドです。
- 言語の規則は [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md)、マシンの実行の規則は [§5.6](SCRIPT_LANGUAGE.md#pl6-rules)、API の一覧と Lua からの対応は [SCRIPT_API_MIGRATION.md](SCRIPT_API_MIGRATION.md) にあります。
- この文書の `lunex` の例は、すべて試験（台帳の型検査・書式化・ブロック表示・コンパイル）を通ります。

| 章 | 内容 |
| :--- | :--- |
| [1](#1-動かし方) | 動かし方（起動プログラム・端末・保存・エディタ） |
| [2](#2-書き方の要点) | 書き方の要点（入口・イベント・待ち・対象の文字列・方向） |
| [3](#3-例) | 例（倉庫の監視・赤石・ネットワーク・HTTP・画面のスクリプト） |
| [4](#4-lua-のプログラムからの移行) | Lua のプログラムからの移行 |
| [5](#5-使える-api-と権限) | 使える API と権限 |
| [6](#6-注意点と制約) | 注意点と制約 |

---

## 1. 動かし方

### 1.1 起動プログラム

| 項目 | 規則 |
| :--- | :--- |
| 置き場所 | マシンのワークスペース（`<ゲーム>/<workspaceDir>/<ワークスペース ID>/`）。ブラウザのエディタ（端末の `/edit`。[1.4](#14-ブラウザのエディタ)）・ディスク・`fs.saveFile` で書く |
| 起動プログラム | マシンの設定 `BootProgram`（`machine.setBootProgram` でも変えられる）。拡張子がなければ `.lx` を足す。空なら `startup.lx` |
| 起動・停止 | メインフレームの画面の Start / Stop、遠隔の `boot`・`stop`・`reboot`、スクリプトの `machine.reboot`・`machine.shutdown`・`machine.runRemoteProgram` |
| 起動の検査 | 起動のたびに検査とコンパイルをします。誤りがあれば動かさず、位置付きの誤り（`行:列 文言`。最初の 5 件）を端末に出します |
| ディスク | プログラムディスクをマシンに入れると、拡張子のない名前は `.lx` としてワークスペースに入ります |

`main` が終わり、購読（`on`）も待ちも残っていなければ、プログラムは終わります（端末に「終わりました」と出て止まる）。イベントを受けるプログラムは、`on` で購読している間ずっと動きます。

### 1.2 端末

マシンの端末の 1 行は、Lunex Script の **1 つの文か式**として動きます。

| 入力 | 動き |
| :--- | :--- |
| `1 + 2` | 式なら値を出す（`console.log(1 + 2)` と同じ）。→ `3` |
| `machine.setLabel("miner")` | 文ならそのまま動かす。文末の `;` は省けます |
| `int a = 1;` の次に `a` | 誤り。**行ごとに別のプログラム**なので、変数は次の行に残りません |
| `/help`・`/clear`・`/wipe`・`/assemble`・`/exit` | 端末の命令（`/wipe` は動いているプログラムと行を止めて端末を消す） |
| `/edit`・`/edit miner` | ブラウザのエディタをこのマシンに結び付けて開く（[1.4](#14-ブラウザのエディタ)）。名前を省くと起動プログラム |

- 動かせた行は、書き出し（プリンターのディスク）で `void main() { … }` にまとめたプログラムになります。
- 購読（`on`）や待ちを残した行は動き続けます。同時に動かせる行は 4 つまでです。
- 補完の候補は、このマシンで使える関数です（台帳から作る）。

### 1.3 保存と読み込み

- ワールドを保存すると、動いているプログラムの**実行状態**（変数・待ち・購読）をマシンの NBT に書きます。読み込んだ後は、`main` をやり直さずに**続きから**動きます。
- 続きから動かせないとき（プログラムのファイルを書き換えた・消した・保存できない値があった）は、**止めたまま**にして理由を端末に出します。勝手に `main` からやり直すと、`main` の副作用（アイテムを動かすなど）が 2 回起きるからです。起動し直すと `main` から始まります。戻せなかったデータは、次に起動するまで NBT に残ります。
- 動いている間の HTTP の待ちは、読み込んだ後に失敗として返ります（`Interrupt`）。

### 1.4 ブラウザのエディタ

端末で `/edit` と打つと、ブラウザのエディタ（マシンのページ）がこのマシンに結び付いて開きます（PL-6c）。組み立てたメインフレームは、全体画面の右上の「Edit」ボタンで同じことができます。

| 項目 | 規則 |
| :--- | :--- |
| 編集する場所 | このマシンのワークスペース。まだなければマシンの ID で作る |
| 補完と検査 | このマシンの機能（部品）と権限で使える名前だけを出す。結び付ける前のページは、仮にすべての機能・権限を持つものとして補完する（起動の検査が最終の判定） |
| 新しいファイル | 既定は Lunex Script。拡張子のない名前には `.lx` を足す（`.lua` の名前はそのまま読み書きできるが、動かない）。ひな形（Templates）は Lunex Script |
| 読み書きできる人 | OP（権限 2 以上）、1 人用のワールドの持ち主、**ゲームの中でそのマシンの画面を開いた人**（サーバーが動いている間だけ覚える）。他人の個人用（Private）のマシンは、画面を開いても読み書きできない |

マルチプレイで OP でない人は、サーバーを再起動した後に一度ゲームの中でマシンの画面を開かないと、ブラウザから読み書きできません（「You cannot edit this workspace」と出る）。

---

## 2. 書き方の要点

入口は `void main()` です。起動したときに **1 度だけ**呼ばれます。

| 書くもの | 書き方 | 動き |
| :--- | :--- | :--- |
| 出力 | `console.log(値)` | 端末に 1 行出す（Lua の `print`） |
| イベント | `on("tick", () => { … })`、`on("net_receive", (ip, port, data) => { … })` | 届いたときに関数を呼ぶ。引数の型はイベントの宣言から決まる |
| 待ち | `async Task` の関数の中で `await wait(20);` | 20 tick（1 秒）後に続きから動く。`void main()` の中では待てない |
| 繰り返し | `async Task` の関数で `while (true) { …; await wait(n); }` | Lua の `setInterval`・`sleep` の代わり |
| HTTP | `var res = await http.get(url);` | 終わるまで tick を止めずに待つ。失敗は `res.ok` が偽、`res.error` に理由 |
| JSON | `var data = JSON.parse(text); int n = data.count;` | 型を書いた変数に入れるときに確かめる（違えば位置付きの誤り） |

### 2.1 対象の文字列

ほとんどの関数は、最初の引数に **対象**（`target`）の文字列を取ります。規則は Lua と同じです。

| 書き方 | 指すもの |
| :--- | :--- |
| `"self"`・`"localhost"` | このマシン |
| `"miner"` | メインフレームの部品のうち、ネットワークタグが `miner` のもの |
| `"self:east"`・`"miner:up"` | そのブロックの隣（`up`・`down`・`north`・`south`・`east`・`west`） |
| プローブのタグ | プローブの、有効にした最初の面の先 |

見つからない対象は誤りにせず、失敗の値（`false`・`0`・`"empty"`・空の配列）を返します。

### 2.2 方向

プローブの面は `Direction` 型で渡します（`Direction.NORTH` など）。Lua の文字列（`"north"`）は使えません。プローブの面に使えるのはワールドの 6 方向だけで、`FRONT`・`BACK`・`LEFT`・`RIGHT` を渡すと位置付きの誤りになります。

---

## 3. 例

### 3.1 倉庫の監視（待ちと繰り返し）

東のチェストの丸石が 64 個を超えたら、マシンの中へ引き取ります。

```lunex
void main() {
    console.log("監視を始めます");
    watch();
}

async Task watch() {
    while (true) {
        var found = inventory.searchItem("self:east", "minecraft:cobblestone");
        foreach (var slot in found) {
            if (slot.count > 64) {
                inventory.pullItem("self:east", slot.slot, slot.count - 64);
            }
        }
        await wait(20);
    }
}
```

### 3.2 赤石（プローブの面の変化）

メインフレームにプローブを組み込むと、面の赤石の入力が変わったときに `redstone` が届きます。読み込みの直後は基準を取るだけで、届くのは次の変化からです。

```lunex
void main() {
    on("redstone", (side, power) => {
        if (side == Direction.EAST && power > 0) {
            console.log($"東の入力: {power}");
            rs.setRedstoneOutput("self:west", 15);
        }
    });
}
```

### 3.3 ネットワーク

```lunex
void main() {
    net.setConfig("10.0.0.2", "255.255.255.0", "10.0.0.1");
    on("net_receive", (senderIp, port, data) => {
        if (port == 80) {
            console.log($"{senderIp} から: {data}");
            net.send(senderIp, 81, "ok");
        }
    });
}
```

`net.send` が届くのは、同じルーターにつながった、プログラムが動いているマシンです。`127.0.0.1` と自分の IP は自分に届きます。別のサブネット（WAN）の宛先はありません。Lua の版でも WAN の IP を割り当てる処理と届け先の登録がなく、届いたことがなかったので、PL-6c でイベント `net_wan_receive` と `router.getWanIp` を宣言から外しました。

### 3.4 HTTP と JSON

設定 `enableHttpApi` が真のマシンだけが `http` を使えます（偽なら `http` の名前がなく、起動の検査で誤りになる）。

```lunex
void main() {
    on("tick", async () => {
        if (machine.getEnergy("self") < 1000) {
            return;
        }
        var res = await http.get("https://api.example.com/price");
        if (!res.ok) {
            console.log(res.error);
            return;
        }
        var data = JSON.parse(res.body);
        int price = data.price;
        console.log($"価格: {price}");
    });
}
```

この例は毎 tick に HTTP を送ります。実際には `async Task` の関数と `await wait(…)` で間隔を空けてください。

---

### 3.5 画面のスクリプト（クライアント）

スクリーンに表示する画面のスクリプト（マシンの `screen.load(target, html, css, script)` の `script`）は、プレイヤーのクライアントで動く **Lunex Script**（ホスト `screen`）です（PL-6c。以前はクライアントの Lua）。入口は `void main()`、使える名前は `fetch`・`on`・`Direction` と言語の標準（`console`・`JSON`・`Math`・`wait`）です。

```lunex
void main() {
    on("action", (name, value) => {
        if (name == "refresh") {
            refresh();
        }
    });
    on("server_event", (name, json) => {
        console.log($"{name}: {json}");
    });
    refresh();
}

async Task refresh() {
    string status = await fetch("status");
    console.log($"status: {status}");
}
```

| 名前 | 働き |
| :--- | :--- |
| `await fetch(endpoint)` | サーバーのマシンへ要求を送り、応答の文字列を待つ。マシンは `on("fetch_request", …)` で受け、`screen.sendFetchResponse(requestId, json)` で返す。応答がなければ待ち続ける（画面を閉じると捨てる） |
| `on("action", (name, value) => …)` | 画面の操作（ボタンなど）。Lua の版は操作の名前の関数を呼んだ |
| `on("server_event", (name, json) => …)` | マシンの `screen.broadcastEvent` で届いたイベント |

- 出力（`console.log`）と誤り（位置付き）は、クライアントのログに出ます。検査で誤りがあれば動かしません。Lua らしい内容なら書き直しを案内します。
- 実行はクライアントの tick の終わり（クライアントの主スレッド）。保存はしません（画面を開き直すと最初から）。
- **今のビルドでは、画面のスクリプトを読み込む所がありません。** 画面の HTML を描く Enderframe の連携を退避しているためです（`src/enderframe-parked`）。連携を戻すと、`ClientScreenScripts.loadClientScript` から動きます。

## 4. Lua のプログラムからの移行

### 4.1 古いプログラムの扱い

- Lua のプログラムは**動かしません**。起動プログラムが `.lua` のとき、または `startup.lx` がなく `startup.lua` があるときは、端末に書き直しの案内を出して止めたままにします。
- **元のファイルはそのまま残ります**（消さない・書き換えない・自動で変換しない）。エディタで開いて、隣に `.lx` を書いてください。
- Lua の VM の状態（変数）はもともとワールドに保存していなかったので、引き継ぐものはありません。

### 4.2 対応表

| Lua | Lunex Script |
| :--- | :--- |
| ファイルの一番外側の処理 | `void main() { … }` の中 |
| `print(x)`・`system.print(x)` | `console.log(x)` |
| `function on_tick() … end` | `on("tick", () => { … });` |
| `function on_net_receive(ip, port, data) … end` | `on("net_receive", (ip, port, data) => { … });` |
| `system.addEventListener("x", "fn")` | `on("x", 関数);` |
| `system.sleep(1000)` | `await wait(20);`（`async Task` の関数の中。1 秒 = 20 tick） |
| `system.setInterval("fn", 500)` | `while (true) { fn(); await wait(10); }` |
| `http.get(url)` の戻り値の表 | `var res = await http.get(url);`（`res.ok`・`res.status`・`res.body`・`res.error`） |
| `http.requestAsync(…, "callback")` | `await http.request(url, method, body, headers)` |
| `fs.readFile(path)`（JSON を自動で表にした） | `string? text = fs.readFile(path);` の後で `JSON.parse(text)` |
| `system.parseJson(s)` | `JSON.parse(s)` |
| `tostring(x)`・`tonumber(s)` | `$"{x}"`・`JSON.parse(s)` を `int`・`double` の変数に入れる |
| `probe.getRedstone("p", "north")` | `probe.getRedstone("p", Direction.NORTH)` |
| `device.get(…)` の表 | 各 API の関数に対象の文字列を渡す（`inventory.listItems("chest")`） |
| `machine.execRemoteCode(target, code)` | なし。`machine.runRemoteProgram(target, "name")` でワークスペースのプログラムを動かす |
| `require("lib")` | なし（1 ファイルが 1 つのプログラム） |

全項目の対応（同等・変更・廃止と理由）は [SCRIPT_API_MIGRATION.md](SCRIPT_API_MIGRATION.md#マシンmachine) にあります。

### 4.3 例: Lua の監視を移す

Lua:

```lua
local count = 0
function on_tick()
  count = count + 1
  if count % 20 == 0 then
    local n = inventory.getItemCount("self:east", 1)
    print("slot1: " .. n)
  end
end
```

Lunex Script:

```lunex
void main() {
    int count = 0;
    on("tick", () => {
        count++;
        if (count % 20 == 0) {
            int n = inventory.getItemCount("self:east", 1);
            console.log($"slot1: {n}");
        }
    });
}
```

`count` は `main` の中の変数で、`on` の関数が捕まえます（一番外側には関数と `const` しか書けない）。

---

## 5. 使える API と権限

マシンで使える名前は、**部品（機能）と権限**で決まります。使えない名前は宣言にないので、起動の検査で誤りになります（動いてから失敗することはない）。

| 名前 | 条件 |
| :--- | :--- |
| `system`・`machine`・`inventory`・`database`・`net`・`printer`・`console`・`JSON`・`Math`・`wait`・`on` | いつでも |
| `probe`・`rs`、イベント `redstone` | メインフレームにプローブ（機能 `lunex:probe`） |
| `router` | ルーター（`lunex:router`） |
| `screen`、イベント `fetch_request` | スクリーン（`lunex:screen`） |
| `speaker` | スピーカー（`lunex:speaker`） |
| `fs` | 権限 `file`。マシンには**いつも**与える（読み書きは自分のワークスペースの中だけ。`..`・`:`・`.lifespan` は拒む） |
| `http` | 権限 `network`。設定 `enableHttpApi` が真のとき（ローカル・LAN の宛先は `httpAllowLocalIp` が偽なら拒む。http・https だけ。5 秒で打ち切る） |
| `commands` | 権限 `command`。コマンドのアップグレード（NBT `HasCommandUpgrade`）を載せたマシンだけ。権限 4 で動く |

メインフレームの部品を組み替えても、動いているプログラムの名前は変わりません（端末に「再起動すると使えます」と出る）。

メインフレームの全体画面には、使える名前空間（Script APIs）と権限（Permissions）が出ます（PL-6c。以前は Lua の API の一覧）。部品の説明には、その部品の機能で使えるようになる名前空間が出ます。権限 `command` を与える道具はまだありません（NBT `HasCommandUpgrade` を直接書く）。

拡張 MOD は、宣言（`ScriptModuleSpec`）に `.implement(c -> …)` で関数の実装を付けられます。マシンのホストは `c.instance().host()` が `MachineHost` です。

---

## 6. 注意点と制約

- **端末の変数は行をまたがない**。Lua の対話のように変数を貯めて試すことはできません。続けて試すときは、プログラムに書いて起動してください。
- **時間の単位は tick**です（Lua はミリ秒）。サーバーが重いと実時間では遅れます。
- **1 tick の予算**: すべてのマシンを合わせて 1 tick に 200,000 命令、1 台 20,000 命令、1 つの処理 5,000 命令まで。使い切った処理は次の tick に続きから動きます。終わらないループがあっても、サーバーと他のマシンは止まりません（そのマシンの他の処理は遅れます）。
- **実行時の誤り**は、起きた処理（`main` かイベントの関数）だけを止めます。端末に位置付きで出し、最後に操作したプレイヤーへ通知します。購読している他の関数は動き続けます。
- **ホストの関数の待ち時間はない**: Lua の版の `dig` の 1 秒のような待ちはありません。間隔が要るときは `await wait(n)` を書いてください。
- `machine.shutdown`・`machine.reboot`・`machine.runRemoteProgram` は、その tick のスクリプトが終わった後に効きます。
- ブラウザのエディタは、`/edit` で結び付けるまでは全部の機能・権限があるものとして補完します。起動の検査が最終の判定です。
- ブラウザのエディタのファイル一覧は、サーバーと同じ JVM（1 人用・LAN を開いた人）でしか出ません（以前から同じ）。
- 画面のスクリプトは、今のビルドでは読み込む所がありません（[3.5](#35-画面のスクリプトクライアント)）。
