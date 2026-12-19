# BioMob のビヘイビアツリー（BT）

BioMob（`lunex:custom_bio_mob`）の AI は、**1 体につき 1 本のビヘイビアツリー（BT）**で動きます。Lua の `mob.setTree` で、その木を自分で組めます（以前の `mob.addGoal` / `mob.buildGoal` / `GoalAction` / `GoalCondition` は廃止しました）。

- **PL-6b（2026-12-19）から Lua の個別プログラムは動きません。** この文書の Lua の `mob.setTree` の例も、ゲームの中ではもう動きません。木は [AI_GUIDE.md](AI_GUIDE.md) の共有 AI（Lunex Script）で書き、個別プログラム（[MOB_PROGRAM_GUIDE.md](MOB_PROGRAM_GUIDE.md)）から `mob.setAi` で載せてください。ノードの考え方とリファレンス（第 2 部）は今も共有 AI に当てはまります。
- **これから木を組む人は、第 1 部（1〜7 章）を順に読んでください。** 考え方・組む手順・つまずきやすい点をまとめています。
- 第 2 部（8 章以降）はリファレンスです。全ノードの引数は [14 章 命令セット](#14-命令セットノード一覧)。
- **Lunex Script の共有 AI**: 同じ判断を Lunex Script の定義 1 つで書き、多くのモブで共有できます（PE-5・PE-6）。書き方、同梱の見本（ボス・NPC・メイド）、この文書の Lua の木からの移行は [AI_GUIDE.md](AI_GUIDE.md) にあります。この文書は Lua の `mob.setTree` の書き方です（Lua の木は PL-7 で撤去する予定。計画は [COMPILATION_SPEC.md §10.3](COMPILATION_SPEC.md#plan-roadmap)）。ノードの一覧（[14 章](#14-命令セットノード一覧)）は両方で同じです。
- 実例: `run/lunex_programs/pt_test/pt_test.lua`（戦う・待つ・拾う・切る・付いて来るを、モードの切り替えなしでこなす「相棒」）。

---

# 第 1 部 組み方ガイド

## 1. BT とは：状況が変わるたびに見直す「優先順位つきのやることリスト」

BT は、次のようなリストだと考えてください。

```
1. 燃えていたら        → 走り回る
2. 敵が近くにいたら    → 戦う
3. 近くに原木があったら → 切る
4. プレイヤーが遠ければ → 付いて行く
5. どれでもなければ    → 辺りを見回す
```

モブは **このリストを上から見直し、最初に当てはまった行をやります**。見直すのは、敵が見えた・攻撃された・行動が終わった・待ち時間が来たなど、状況が変わったときだけです。結果は毎 tick（1 秒に 20 回）見直した場合と同じになるように作ってあります（[9.4](#94-いつ見直すかイベント駆動の評価)）。

- 原木を切っている途中でも、敵が来れば 2 が当てはまるので、切るのをやめて戦います。敵を倒すと、また 3 に戻ります。
- 「戦闘モード」「作業モード」のような**モードを切り替える必要はありません**。状況が変われば、当てはまる行が勝手に変わります。

木を組むことは、**この「もし〜なら → 〜する」の行を作り、大事な順に並べること**です。

---

## 2. 部品は 3 種類、結果は 3 つ

### 2.1 部品

| 種類 | 役割 | 例 |
| :--- | :--- | :--- |
| **条件**（`bt.cond.*`） | 「〜なら」。その場で はい / いいえ を答える | `entity_near`（近くに〜がいる）・`near`（〜まで近い）・`health_below`（体力が少ない） |
| **行動**（`bt.action.*`） | 「〜する」。終わるまで何 tick もかかることが多い | `move_to`（近づく）・`attack_melee`（殴る）・`mine`（掘る） |
| **組み立て・修飾**（`bt.*`） | 条件と行動をつなぐ | 下の 3 つ ＋ `timeout`・`cooldown`・`guard` など |

### 2.2 結果

どの部品も、毎 tick 次のどれかを返します。

| 結果 | 意味 |
| :--- | :--- |
| 成功 | できた・はい |
| 失敗 | できなかった・いいえ |
| 実行中 | まだやっている（次の tick も続ける） |

### 2.3 まず覚える 3 つの組み立て

| 組み立て | 読み方 | 動き |
| :--- | :--- | :--- |
| `bt.sequence(A, B, C)` | 「A して、B して、C する」 | 順に実行する。**1 つでも失敗したら、そこでやめて失敗** |
| `bt.selector(A, B, C)` | 「A、だめなら B、だめなら C」 | 上から試し、**最初に成功したもので成功** |
| `bt.priority(A, B, C)` | 「毎 tick、上から見直す」 | **1 章のリストそのもの**。上の行が当てはまれば、下で実行中の行動を止めて上をやる |

1 章のリストの 1 行は「条件 → 行動」なので `sequence` で書き、行を並べたリストは `priority` で書きます。**ほとんどの木は「`priority` の中に `sequence` を並べる」形になります。**

```lua
local tree = bt.priority(
  bt.sequence(bt.cond.burning(), bt.action.panic()),          -- 1. 燃えていたら走り回る
  bt.action.look_around())                                     -- 2. どれでもなければ見回す

mob.setTree(tree, { replace = true })
```

### 2.4 記憶：部品どうしの値の受け渡し

条件と行動は、直接やり取りできません。たとえば「近くに敵がいる？」を調べた条件が、**どの敵を見つけたか**を次の「殴る」に伝えるには、間で覚えておく場所が要ります。それがモブの**記憶**です。モブ 1 体に 1 つあり、「名前 → 値」の組で覚えておけます。

```
  bt.cond.entity_near{ …, store = "enemy" }  ── 書く ──▶ ┌ 記憶（モブ 1 体に 1 つ）──────┐
                                                        │ enemy   = ゾンビ               │
  bt.action.attack_melee{ key = "enemy" }    ◀── 読む ── │ leader  = プレイヤー Dev       │
                                                        │ log     = 原木の位置 (10,64,-3) │
  Lua: mob.setBlackboard("stay_at", {…})     ── 書く ──▶ │ stay_at = 待つ場所 (5,64,2)     │
                                                        └───────────────────────────────┘
```

#### 書く（`store`）と読む（`key`）

| 引数 | 意味 | 例 |
| :--- | :--- | :--- |
| `store = "名前"` | 見つけたものを、その名前で記憶する | `bt.cond.entity_near{ type = "@monster", store = "enemy" }` |
| `key = "名前"` | その名前で記憶しているものを使う | `bt.action.attack_melee{ key = "enemy" }` |

- **名前は自分で決めてかまいません。** `enemy` は決まった言葉ではなく、`teki` でも動きます。大事なのは、書く側の `store` と読む側の `key` を**同じ名前にそろえること**だけです。
- 14 章の表で「記憶に書く」「記憶を読む」と付いている引数が、これに当たります。

#### 動きを追うと

```lua
bt.sequence(
  bt.cond.entity_near{ type = "@monster", radius = 10, store = "enemy" },   -- ① 一番近い敵を探し、enemy として記憶する
  bt.action.attack_melee{ key = "enemy" })                                  -- ② enemy として記憶している敵を殴る
```

1. ① が近くのゾンビを見つけ、「enemy = そのゾンビ」と記憶して成功する
2. ② が記憶の `enemy` を見て、そのゾンビを追いかけて殴る（倒れるまで実行中）
3. ゾンビが倒れると、記憶の `enemy` は自動で消え、② は成功する

#### 記憶できるもの

| 種類 | 書くもの | 読むもの（例） |
| :--- | :--- | :--- |
| エンティティ（生き物・アイテム） | `entity_near` / `hurt_by` / `owner_threat` の `store` | `attack_melee` / `pick_up` / `move_to` / `near` |
| ブロックの位置 | `find_block` / `find_water` の `store`、Lua の `{x, y, z}` | `mine` / `move_to` / `near` |
| 数値・文字列・真偽値 | Lua の `mob.setBlackboard` だけ | `has`（あるかどうか） |

種類が合わない組み合わせ（`find_block` が書いた位置を `attack_melee` で読む、など）は、`mob.setTree` のときにエラーになります。

#### 覚えておくこと

- **同じ名前に書くと上書きされます。** 戦う相手（`enemy`）と付いて行く相手（`leader`）のように、役割ごとに別の名前を使ってください。
- **見つからなかったときは書き換えません。** 前の値がそのまま残ります（死んだ・消えたエンティティだけは自動で消える）。消したいときは `bt.action.clear{ key = "名前" }`。
- **読むより先に書かれている必要があります。** 同じ `sequence` の前のほうで書くか、`priority` の上の行で書きます（[3.3](#33-仕事をする周りを見る行と-guard) の「周りを見る行」）。
- **誰も書かない名前を読むと、`mob.setTree` がエラーになります**（打ち間違いを見つけるため）。Lua から書く名前は、`mob.setTree(tree, { inputs = { "stay_at" } })` のように `inputs` に並べます。
- **Lua から読み書きできます**（関数名は `mob.getBlackboard` / `mob.setBlackboard`）。`mob.getBlackboard("enemy")` で中身を見たり、`mob.setBlackboard("stay_at", {x = …, y = …, z = …})` で命令を伝えたりできます（[3.4](#34-命令を聞く木は替えず記憶を書き換える)）。
- **保存されません。** プログラムを止める・再起動すると空になります。

```lua
-- 記憶の中身を見る（エンティティなら name と座標、ブロック位置なら座標が入っている）
local e = mob.getBlackboard("enemy")
if e then
  system.chat("敵: " .. tostring(e.name) .. " (" .. math.floor(e.x) .. ", " .. math.floor(e.y) .. ", " .. math.floor(e.z) .. ")")
else
  system.chat("敵: なし")
end
```

---

## 3. 組み方の手順（例：「相棒」を 4 段階で作る）

小さく作って、1 段ずつ足していくのがコツです。各段階のコードは、そのまま `mob.setTree` まで動きます。

### 3.1 付いて来る

まず「プレイヤーに付いて来る・暇なら見回す」だけを作ります。

```lua
local follow = bt.named("follow", bt.sequence(
  bt.cond.entity_near{ type = "@player", radius = 16, store = "leader" },   -- 16 ブロック以内にプレイヤーがいて
  bt.invert(bt.cond.near{ key = "leader", distance = 4 }),                -- 4 ブロックより離れていたら
  bt.action.move_to{ key = "leader", distance = 2 }))                     -- 2 ブロックまで近づく

local idle = bt.named("idle", bt.action.look_around())

mob.setTree(bt.priority(follow, idle), { replace = true })
```

ここで使っている考え方は 3 つです。

- **記憶で受け渡す**: `entity_near` は見つけたプレイヤーを `leader` として記憶し（`store`）、`near` と `move_to` はそれを読みます（`key`）。記憶については [2.4](#24-記憶部品どうしの値の受け渡し)。
- **条件の反対は `bt.invert`**: 「近くない」は `bt.invert(bt.cond.near{…})` と書きます。
- **名前を付ける**: `bt.named("follow", …)` の名前は、設定画面の「AI: …」と `mob.getRunningPath()` に出ます。動きを確かめるときに、どの行が動いているか一目で分かります。

`replace = true` は、BioPrinter で選んだビヘイビア（wander など）を使わず、この木だけで動かす指定です。

### 3.2 敵と戦う（大事な行を上に足す）

戦闘は付いて来ることより大事なので、`follow` の**上に**足します。

```lua
local fight = bt.named("fight", bt.sequence(
  bt.cond.entity_near{ type = "@monster", radius = 10, store = "enemy", filter = "attackable" },
  bt.timeout{ ticks = 300, bt.action.attack_melee{ key = "enemy" } }))     -- 15 秒で倒せなければあきらめる

local follow = bt.named("follow", bt.sequence(
  bt.cond.entity_near{ type = "@player", radius = 16, store = "leader" },
  bt.invert(bt.cond.near{ key = "leader", distance = 4 }),
  bt.action.move_to{ key = "leader", distance = 2 }))

local idle = bt.named("idle", bt.action.look_around())

mob.setTree(bt.priority(fight, follow, idle), { replace = true })
```

- `priority` は毎 tick `fight` から見直すので、付いて来ている途中でも敵が来れば戦い始めます。
- `attack_melee` は相手が倒れるまで終わりません。攻撃力が低いと硬い敵にいつまでも張り付くので、**`bt.timeout` で打ち切り時間を決めておきます**。

### 3.3 仕事をする（「周りを見る行」と `guard`）

次に「プレイヤーの近くにいる間は、原木を切る」を足します。ここで 2 つ工夫が要ります。

```lua
-- 周りを見る行: 記憶の leader を毎 tick 更新するだけで、必ず次の行へ進む
local sense = bt.invert(bt.succeed(
  bt.cond.entity_near{ type = "@player", radius = 24, store = "leader" }))

local fight = bt.named("fight", bt.sequence(
  bt.cond.entity_near{ type = "@monster", radius = 10, store = "enemy", filter = "attackable" },
  bt.timeout{ ticks = 300, bt.action.attack_melee{ key = "enemy" } }))

-- プレイヤーが 10 ブロック以内にいる間だけ切る。離れたら、切っている途中でもやめる
local work = bt.named("work", bt.guard(
  bt.cond.near{ key = "leader", distance = 10 },
  bt.cooldown{ ticks = 20, bt.sequence(
    bt.action.find_block{ block = "minecraft:oak_log", radius = 8, store = "log" },
    bt.action.move_to{ key = "log", distance = 2 },
    bt.action.mine{ key = "log" }) }))

local follow = bt.named("follow", bt.sequence(
  bt.cond.has{ key = "leader" },
  bt.invert(bt.cond.near{ key = "leader", distance = 4 }),
  bt.action.move_to{ key = "leader", distance = 2 }))

local idle = bt.named("idle", bt.action.look_around())

mob.setTree(bt.priority(sense, fight, work, follow, idle), { replace = true })
```

- **周りを見る行（`sense`）を一番上に置く**: `work` も `follow` もプレイヤー（`leader`）を使います。プレイヤーを探す条件を `follow` の中に置いたままだと、`work` が動いている間は `follow` まで順番が回らず、`leader` が古いままになります。そこで、プレイヤーを探すだけの行を一番上に置きます。`bt.succeed` で「いつも成功」にし、`bt.invert` で「いつも失敗」に変えているので、この行は**記憶を書き換えたら必ず次の行へ譲ります**（Unreal の Service に当たる書き方）。
- **途中でやめさせたい条件は `bt.guard` で包む**: `sequence` の先頭の条件は、**始めるときに 1 回しか見ません**。`bt.sequence(bt.cond.near{…}, 切る)` と書くと、切り始めた後にプレイヤーが離れても切り続けます。`bt.guard(条件, 行動)` は条件を毎 tick 見直し、成り立たなくなったら行動を止めます（掘りかけは元に戻ります）。
- **失敗をくり返す行動には `bt.cooldown`**: 届かない高さの原木があると、`move_to` は失敗をくり返し、その場で足踏みします。`cooldown` で、1 回終わったら 1 秒は試さないようにします。

### 3.4 命令を聞く（木は替えず、記憶を書き換える）

右クリックで「待て」⇔「ついて来い」を切り替えます。**木は替えません。** 待つ場所（`stay_at`）を記憶させるか消すかだけで、木の振る舞いが変わります。

```lua
local sense = bt.invert(bt.succeed(
  bt.cond.entity_near{ type = "@player", radius = 24, store = "leader" }))

local fight = bt.named("fight", bt.sequence(
  bt.cond.entity_near{ type = "@monster", radius = 10, store = "enemy", filter = "attackable" },
  bt.timeout{ ticks = 300, bt.action.attack_melee{ key = "enemy" } }))

-- 待つ場所があれば、そこへ戻って待つ（戦闘より下なので、敵が来れば戦ってから戻る）
local stay = bt.named("stay", bt.sequence(
  bt.cond.has{ key = "stay_at" },
  bt.selector(
    bt.sequence(
      bt.invert(bt.cond.near{ key = "stay_at", distance = 2 }),
      bt.action.move_to{ key = "stay_at", distance = 1 }),
    bt.action.look_around())))

local follow = bt.named("follow", bt.sequence(
  bt.cond.has{ key = "leader" },
  bt.invert(bt.cond.near{ key = "leader", distance = 4 }),
  bt.action.move_to{ key = "leader", distance = 2 }))

local idle = bt.named("idle", bt.action.look_around())

-- stay_at は木の外（Lua）から書くので inputs で知らせる
mob.setTree(bt.priority(sense, fight, stay, follow, idle), { replace = true, inputs = { "stay_at" } })

function on_click()
  if mob.getBlackboard("stay_at") then
    mob.setBlackboard("stay_at", nil)                                -- ついて来い
  else
    local leader = mob.getBlackboard("leader")
    if leader then
      mob.setBlackboard("stay_at", { x = leader.x, y = leader.y, z = leader.z })   -- ここで待て
    end
  end
end
```

- 木の中で誰も書かないキー（ここでは `stay_at`）を読むと、`mob.setTree` は誤りになります（打ち間違いを見つけるため）。Lua から書くキーは `inputs` に並べます。
- プログラムは `mob.setTree` の後に終わってもかまいません。動いている間は `on_click` が呼ばれます。

---

## 4. 組むときに意識すること

| # | 意識すること | なぜ |
| :--- | :--- | :--- |
| 1 | **「モード」ではなく「状況 → 行動」の行で考える** | 状況が変われば当てはまる行が変わる。切り替えの処理を書かなくてよい |
| 2 | **行は「中断してでも優先したい順」に並べる** | `priority` の上の行は、下の行の実行中でも割り込む。目安は「命を守る → 戦う → 命令 → 仕事 → 移動 → 暇つぶし」 |
| 3 | **行は条件から始める** | 条件のない行動を上に置くと、その行がいつも動き、下の行に順番が回らない |
| 4 | **一番下に「いつでも動く行」（見回すなど）を置く** | 何も当てはまらない時間がなくなり、「AI: …」の表示で今の状態がいつでも分かる |
| 5 | **途中でやめさせたい条件は `bt.guard` で包む** | `sequence` の先頭の条件は始めるときに 1 回しか見ない |
| 6 | **終わらない行動には `bt.timeout`、失敗をくり返す行動には `bt.cooldown`** | 硬い敵に張り付く・届かない場所の前で足踏みする、を防ぐ |
| 7 | **記憶は「見つける（`store`）→ 使う（`key`）」。名前は役割ごとに 1 つ** | 戦う相手は `enemy`、付いて行く相手は `leader` のように分ける。同じキーを別の役割で使うと、行どうしが値を上書きし合う |
| 8 | **複数の行で使う値は、一番上の「周りを見る行」で更新する** | 下の行の中で探すと、上の行が動いている間は更新されない |
| 9 | **命令や状態は記憶で渡し、木は替えない** | 木を載せ直すと実行中の行動が全部止まる。記憶を書き換えるだけなら、木は続きから自然に切り替わる |
| 10 | **行には `bt.named` で名前を付ける** | 「AI: …」の表示が `SCRIPT > companion > work > mine` のように読める |

---

## 5. うまく動かないとき

| 症状 | よくある原因 | 直し方 |
| :--- | :--- | :--- |
| 下の行がまったく動かない | 上の行がいつも成功か実行中になっている（条件がない・いつも成り立つ） | 上の行を条件から始める（4 章 #3）。周りを見る行は `bt.invert(bt.succeed(…))` で包む |
| 状況が変わったのに、今の行動をやめない | `sequence` の先頭の条件は、始めた後は見直されない | 条件と行動を `bt.guard(条件, 行動)` にする |
| 敵や的にいつまでも張り付く | `attack_melee` は相手が倒れるまで終わらない | `bt.timeout{ ticks = …, … }` で打ち切る。続けて `bt.cooldown` で少し休ませる |
| その場で足踏みする・同じことを何度も試す | 届かない場所への `move_to` などが、失敗をくり返している | `bt.cooldown{ ticks = 20, … }` で間を空ける。探す範囲（`radius`）を狭める |
| 遠くへ行ったプレイヤーをまだ追いかける | `entity_near` は見つからなかったとき、前に記憶した値を消さない | 追う条件に距離を足す（`bt.cond.near{ key = "leader", distance = 24 }`）か、`bt.action.clear{ key = "leader" }` で消す |
| `mob.setTree` が「書くノードが木にない」で失敗する | 読むキーを、木の中の誰も書いていない（打ち間違い・Lua から書くキーの宣言漏れ） | キー名を見直す。Lua から書くキーは `inputs = { … }` に並べる |
| 「AI: …」が空のまま | どの行も当てはまっていない | 一番下に `bt.action.look_around()` などを置く（4 章 #4） |
| 夜なのに松明を置かない | 明るさは空の明るさを含む。`/time set night`（13000）の屋外はまだ 9 | 真夜中（`/time set midnight`）で確かめる。早く置かせたいなら `light` を 10 にする |
| 敵が近くにいるのに戦わない | 見えていない（壁越し）・`filter = "attackable"` で除かれた（創造モードのプレイヤーなど） | 見通しのよい場所で確かめる。`filter` を外して試す |

---

## 6. 動かして確かめる

1. **`pcall` で載せる**: 木の誤り（引数名の打ち間違い・型違い・未登録の ID・キーの書き漏れ）は、`mob.setTree` などがその場でノード名と引数名入りのエラーにします。

   ```lua
   local ok, err = pcall(mob.setTree, bt.action.look_around(), { replace = true })
   if not ok then system.chat("木を載せられません: " .. tostring(err)) end
   ```

2. **今どの行が動いているか見る**: 設定画面の「AI: …」か、`mob.getRunningPath()`（例 `SCRIPT > companion > work > sequence > mine`）。条件は一瞬で終わるので表示には出ず、実行中の行動までの道筋が出ます。

   ```lua
   system.startTimer(5000, "report")
   function report() system.chat("[AI] " .. mob.getRunningPath()) end
   ```

3. **記憶の中身を見る**: `mob.getBlackboard("enemy")` はエンティティなら `{kind="entity", name, x, y, z, …}`、ブロック位置なら `{kind="block", x, y, z, …}`、無ければ `nil`。

4. **1 行ずつ足す**: 行を一度に全部入れず、1 行足すごとに動きを確かめると、どの行が原因か分かりやすくなります（3 章の進め方）。

---

## 7. ひな形

コピーして、`-- ここに` の行を自分の行に置き換えて使ってください。

```lua
-- 周りを見る（複数の行で使う値を、毎 tick 更新する）
local sense = bt.invert(bt.succeed(
  bt.cond.entity_near{ type = "@player", radius = 24, store = "leader" }))

-- 1. 命を守る
local survive = bt.named("survive", bt.sequence(bt.cond.burning(), bt.action.panic()))

-- 2. 戦う（打ち切りと休みを付ける）
local fight = bt.named("fight", bt.sequence(
  bt.cond.entity_near{ type = "@monster", radius = 10, store = "enemy", filter = "attackable" },
  bt.cooldown{ ticks = 60, bt.timeout{ ticks = 300, bt.action.attack_melee{ key = "enemy" } } }))

-- 3. 仕事（条件が崩れたら guard で止める。失敗をくり返さないよう cooldown）
local work = bt.named("work", bt.guard(
  bt.cond.near{ key = "leader", distance = 10 },
  bt.cooldown{ ticks = 20, bt.sequence(
    bt.action.find_block{ block = "minecraft:oak_log", radius = 8, store = "log" },   -- ここに: 探す
    bt.action.move_to{ key = "log", distance = 2 },                                  -- ここに: 近づく
    bt.action.mine{ key = "log" }) }))                                               -- ここに: やる

-- 4. 付いて行く
local follow = bt.named("follow", bt.sequence(
  bt.cond.has{ key = "leader" },
  bt.invert(bt.cond.near{ key = "leader", distance = 4 }),
  bt.action.move_to{ key = "leader", distance = 2, speed = 1.2 }))

-- 5. 暇つぶし（一番下。いつでも動く）
local idle = bt.named("idle", bt.selector(
  bt.sequence(bt.cond.chance{ p = 0.05 }, bt.action.wander{ radius = 4 }),
  bt.action.look_around()))

local ok, err = pcall(mob.setTree,
  bt.named("my_mob", bt.priority(sense, survive, fight, work, follow, idle)),
  { replace = true })
if not ok then system.chat("木を載せられません: " .. tostring(err)) end
```

BioPrinter で選んだビヘイビアも生かしたいときは、`replace = true` を外します。木はビヘイビアより優先する段（SCRIPT）に載り、**木のどの行も当てはまらないときだけ**ビヘイビアが動きます。そのため、この場合は一番下の「いつでも動く行」（`idle`）を入れないでください（入れるとビヘイビアに順番が回りません）。ビヘイビアの木を自分の木の中に入れることもできます（`bt.behavior("lunex:lumberjack")`。[15 章](#15-組み込みのビヘイビア)）。

---

# 第 2 部 リファレンス

## 8. 全体像

```
BehaviorTreeRunner（モブの唯一の移動・視線の Goal。毎 tick MobBrain.tick を呼ぶ）
└─ MobBrain（モブ 1 体の木・記憶。評価するかどうかは BtRunner が決める）
   ├─ root = priority ─────────────── 評価のたびに上の段から評価し直す
   │   ├─ SCRIPT    … mob.setTree の木
   │   ├─ SURVIVAL  … 逃げる（timid）
   │   ├─ COMBAT    … 戦う（fighter・archer・loyal …）
   │   ├─ WORK      … 仕事（lumberjack・collector・farming … / mechanical の moveTo）
   │   ├─ FOLLOW    … 付いて行く（follower）
   │   └─ IDLE      … 手が空いたとき（wander・autonomous）
   └─ AMBIENT（根の外で、根と同じ評価のときに並行に動く。torch_placing）
```

- バニラの GoalSelector が持つのは、水に浮く `FloatGoal` と `BehaviorTreeRunner` の 2 つだけです。攻撃対象の選択（旧 targetSelector）も木の葉（`entity_near` / `hurt_by` など）が行います。
- 根は段の順の `priority` です。上の段が成り立つと、下の段で実行中の行動を中断します。例: 敵が来たら伐採を中断して戦い、倒したら伐採に戻る（掘りかけのひびは中断時に元に戻る）。
- 段の中に複数のビヘイビアがあれば、BioPrinter で選んだ順に優先します（同時に選べるのは 3 つまで。`mechanical` は単独）。
- グリッドモード（`mob.forward()` など）の間は、モブの AI 自体が止まります。`mob.setTree` を呼ぶとグリッドモードを抜けます。

### 8.1 Unity / Unreal の BT との違い

| 観点 | Lunex | 補足 |
| :--- | :--- | :--- |
| 評価のしかた | **イベント駆動**。センサーの変化・通知・予約した時刻・行動の完了のときだけ根から評価する。結果は毎 tick 根から評価する方式（Unity の Behavior Designer と同じ型。PT までの Lunex）と同じになるよう作っている | Unreal の Observer Abort に近いが、割り込みの規則は `priority`（上を評価し直す）と `guard`（条件を見張る）のまま。条件ごとに Abort の種類を選ぶ仕組みはない |
| 記憶 | `sequence` / `selector` は実行中の子から再開する（記憶あり） | 毎回先頭から評価したいときは `priority` |
| Service（定期的な周辺把握） | 専用ノードはない | `bt.invert(bt.succeed(bt.cond.entity_near{…, store = "x"}))` を `priority` の先頭に置くと、記憶を書くだけで必ず次へ進む（[3.3](#33-仕事をする周りを見る行と-guard)） |
| Blackboard | 「記憶」と呼んでいる。型付き・木の外から読み書き可（Lua） | 読むキーを誰も書かない木は、載せる前に誤りになる |
| 並行 | `parallel`（all / any）と AMBIENT 段 | 移動・採掘は資源の持ち主だけが片付ける（[9.3](#93-資源移動採掘の取り合い)） |

---

## 9. ノードの実行モデル

### 9.1 状態と呼び出しの順

ノードは評価のたびに、`SUCCESS`（成功）・`FAILURE`（失敗）・`RUNNING`（実行中）のどれかを返します。

- 呼び出しの順は必ず **start → update（RUNNING の間くり返す）→ stop**。
- `stop` は、終わったときにも、親に中断（halt）されたときにも必ず 1 回呼ばれます。経路・採掘の進み具合などの片付けはここで行います。
- 条件ノードは 1 tick で `SUCCESS` か `FAILURE` を返します（`RUNNING` にならない）。記憶への書き込み以外の副作用を持ちません。
- 葉が例外を投げると、その tick は `FAILURE` として扱い、木は動き続けます。ログは葉ごと・例外の種類ごとに初回だけ出ます。
- `RUNNING` を返した葉は**タスク**（開始済みの行動）になります。評価の間も、タスクは毎 tick 木の順に進みます。終わったタスクの結果は葉が覚えておき、同じ tick の評価で親に返します。
- タスクの結末は、成功・失敗・中断のどれかを理由付きで 1 度だけ通知します（`TaskResult`）。中断の理由は `preempted`（`priority` の上の子が成り立った）、`guard_failed`、`timeout`、`parallel_done`、`halted`（木の差し替え・停止）。葉が `fail("理由")` で失敗の理由を渡すこともできます（技の `out_of_range` など）。

### 9.2 組み立て・修飾ノードの細かい動き

| ノード | 動き |
| :--- | :--- |
| `sequence` | 子を順に実行し、失敗で打ち切る。実行中の子があれば次の tick はそこから再開する |
| `selector` | 子を上から試し、最初の成功で成功する。実行中の子から再開する |
| `priority` | 評価のたびに先頭の子から評価する。失敗でない（成功か実行中の）子が見つかったら、それより下の子をすべて中断する |
| `parallel` | 終わっていない子を全部動かす。`all`: 1 つの失敗で失敗・全部の成功で成功。`any`: 1 つの成功で成功・全部の失敗で失敗。決着したら残りの子を中断する |
| `invert` / `succeed` | 子の結果を入れ替える / 失敗を成功にする（実行中はそのまま） |
| `loop` | 子が成功するたびに数え、`times` 回で成功（0 は終わらない）。子の失敗で失敗。回の間は実行中 |
| `retry` | 子が失敗したら次の tick にやり直し、合わせて `times` 回失敗したら失敗（1 tick に 1 回まで） |
| `cooldown` | 子が終わった（成功・失敗とも）後 `ticks` の間は、子を動かさずに失敗する。子の実行中は待たない。明ける tick に評価を予約する |
| `timeout` | 子が `ticks` を超えて実行中なら、子を中断して失敗する。期限の tick に評価を予約する |
| `guard` | 評価のたびに 1 つ目の子（条件）を評価し、成り立たなければ 2 つ目の子を中断して失敗する（Unreal の Decorator の Abort Self に相当）。条件のセンサーが変われば評価し直すので、毎 tick 見張るのと同じ |
| `behavior` | ビヘイビアの木を、その場に展開する（`bt.behavior("lunex:follower")`）。展開は 8 段まで。循環は誤り |

### 9.3 資源（移動・採掘）の取り合い

移動（MOVE）と採掘（MINE）は「持ち主」を記録します。上の枝が移動を始めた直後に、中断された下の枝の `stop` が経路を消してしまわないよう、片付けは持ち主のノードだけが行います。

### 9.4 いつ見直すか（イベント駆動の評価）

木の評価（根からたどる判断）は、次のときだけ行います（PE-4）。それ以外の tick は、実行中のタスクを進めるだけです。

| 理由 | いつ | 例 |
| :--- | :--- | :--- |
| 初回・再開 | 木を組んだ・差し替えた・止めた後の最初の tick。tick されなかった間の後 | 読み込み直後、`mob.setTree`、Goal の停止からの復帰 |
| 通知 | 被害・プレイヤーのクリック・命令（Lua の `mob.setBlackboard` / `mob.moveTo` / `mob.stop`） | 攻撃されたら次の tick に逃げ始める |
| センサー | 前回の評価で条件が読んだ値が変わった（センサーごとの間隔で見回る。[12 章](#12-感知探索の範囲頻度)） | 敵が見えた、記憶の値が変わった、明るさが境界を越えた |
| 時刻 | 冷却が明ける・期限が来る・`chance` が当たる tick（評価のときに予約する） | `cooldown(20, …)`、`timeout`、`loop` / `retry` の次の回 |
| 完了 | タスクが成功・失敗で終わった（同じ tick に評価し直す） | 移動が着いたので次の行動へ |
| 依存先が不明 | 依存先を宣言せずに終わった葉・続きから動いて終わったノードがあった（次の tick にも評価する） | 即時の行動（`pick_up` など）、Java のアドオンの葉 |

- 条件の結果は、ノードごとのセンサーの値だけから決まります。そのため、変化の無い tick に評価を省いても結果は変わりません。単体テストでは、乱数で作った 400 本の木を、同じセンサーの入力・乱数・時刻で毎 tick 評価とイベント駆動の両方で動かし、tick ごとの行動（開始・進行・中断）が一致することを確かめています（`BtRunnerTest`）。
- `chance` は、毎 tick 試したときに初めて当たる tick（幾何分布）を先に引き、その tick に評価を予約します。分布は毎 tick 試すのと同じです。乱数を引く時刻は PT と違うため、同じ種でも PT と同じ当たり方にはなりません。
- 評価の最中に届いた通知は、次の tick の評価に回します。
- **毎 tick 評価との違い（既知）**: (1) 完了したタスクがその tick に記憶を書いたとき、上の枝の条件は同じ tick の評価で新しい値を読みます（毎 tick 評価なら次の tick）。(2) 間隔が 2 tick 以上のセンサー（視線・明るさ・時刻・容器）は、変化に気付くのが最大で間隔ぶん遅れます。(3) 間引き（`bioSensorThrottle`）を有効にすると、遠いモブはさらに遅れます。
- 設定 `bioBrainEventDriven = false`（`lunex-common.toml`）で、PT と同じ毎 tick 評価に戻せます。比較・不具合の切り分け用です。

---

## 10. 段（Stage）

| 段 | 意味 | 組み込みのビヘイビア |
| :--- | :--- | :--- |
| `SCRIPT` | Lua の `mob.setTree` で載せた木 | — |
| `SURVIVAL` | 身を守る（逃げる・消火） | timid |
| `COMBAT` | 戦う | hostile・fighter・loyal・berserker・archer・swordsman・hit_and_run・kamikaze |
| `WORK` | 仕事 | farming・collector・lumberjack・breeder・fisher・mechanical |
| `FOLLOW` | プレイヤーに付いて行く | follower |
| `IDLE` | 手が空いたとき | wander・autonomous |
| `AMBIENT` | 根の外で毎 tick 並行に動く（移動・採掘を使わない行動だけ） | torch_placing |

`wait` は木を持ちません（何もしない）。

---

## 11. 記憶（Blackboard）

行動の間で値を受け渡す、名前付き・型付きの値です。モブ 1 体に 1 つ。旧方式の「全 Goal で 1 つのターゲット欄を共有する」作りを置き換えます。

| 型 | 中身 | 主に書くノード |
| :--- | :--- | :--- |
| `entity` | エンティティ | `entity_near` / `hurt_by` / `owner_threat` の `store` |
| `block` | ブロック位置 | `find_block` / `find_water` の `store`、`mob.moveTo` の `destination` |
| `number` / `string` / `bool` | 数値・文字列・真偽値 | Lua の `mob.setBlackboard` |
| `target`（読むときだけ） | `entity` か `block` | `move_to` / `near` / `look_at` などが読む |
| `any`（読むときだけ） | 何でもよい | `has` / `clear` が読む |

- **構築時の検証**: 葉は読むキー・書くキーを宣言しています。木を載せるとき、「読むキーを木の中の誰かが書いているか」と「型が合うか」を確かめ、合わなければ誤りにします。木の外（Lua）から入れるキーは `mob.setTree(tree, { inputs = { "home" } })` で宣言します。`destination` は宣言なしで読めます（`mob.moveTo` が書くため）。
- 消えた・死んだエンティティは「値が無い」として扱います（読んだ時点で取り除く）。
- 記憶と木は保存しません。ワールドの読み込み時にビヘイビアから組み直し、Lua の木は自動で再開したプログラムが載せ直します。プログラムの停止・再起動では、Lua の木と記憶を消し、ビヘイビアの木は残します。

---

## 12. 感知（探索の範囲・頻度）

- `radius = 0` は「感知範囲」（特性で決まる）。指定しても感知範囲で頭打ちになります。ブロックの探索（`block_near` / `find_block`）は最大 16。
- `near` / `move_to` の `distance = 0` は「操作可能距離」（特性で決まる）。
- `entity_near` の `type` は、エンティティ ID（`minecraft:zombie`）か、まとまり `@monster` / `@animal` / `@player` / `@item` / `@living`（BioMob を除く生物）。
- `entity_near` の `filter`: `attackable`（攻撃してよい: 生きていて、創造・観戦モードのプレイヤーではない）、`breedable`（繁殖できる大人の動物）、`pickable`（インベントリに入るアイテム）。
- 視線判定は近い順に最大 8 体まで。見えていない相手は対象外です。
- 周辺の探索は 20 tick ごと（`owner_threat` は 10 tick ごと）で、間は前回の結果を使います。探索の時刻はモブごとにずらしてあり（エンティティ ID で位相を決める）、同時に読み込まれたモブがそろって探索することはありません。そのため、出現直後の初回の探索は最大 19 tick 遅れます。
- 条件はセンサー（レジストリ `lunex:sensor`）を通して値を読みます。センサーは評価の間も見回られ、値が変わったときだけ木を評価し直します（[9.4](#94-いつ見直すかイベント駆動の評価)）。

| センサー | 使う条件 | 見回りの間隔 | 境界の往復を抑える幅 |
| :--- | :--- | :--- | :--- |
| `lunex:memory` | `has` | 1 tick | — |
| `lunex:entity` | `entity_near` | 1 tick（探索は 20 tick ごと。間は前回の相手がまだ有効かだけ） | — |
| `lunex:threat` | `owner_threat` | 1 tick（確認は 10 tick ごと） | — |
| `lunex:hurt` | `hurt_by` / `attacked` | 1 tick | — |
| `lunex:distance` | `near` | 1 tick | 境界の 0.5 ブロック外まで「近い」のまま |
| `lunex:sight` | `can_see` | 5 tick | — |
| `lunex:health` | `health_below` | 1 tick | 境界の 2% 上まで「下回っている」のまま |
| `lunex:state` | `in_water` / `on_ground` / `burning` / `has_effect` | 1 tick | — |
| `lunex:inventory` | `has_item` | 1 tick | — |
| `lunex:light` | `dark` | 5 tick | 境界の 1 段上まで「暗い」のまま |
| `lunex:time` | `daytime` / `time_between` | 20 tick | — |
| `lunex:block` | `block_near` | 1 tick（探索は数 tick に分けて進み、20 tick ごとに更新） | — |
| `lunex:container` | `container_has` | 10 tick | — |
| `lunex:target` | `is_type` | 1 tick | — |

- 評価のときは、間隔によらず今の値を読みます。見回りの時刻もモブごとにずらしてあります。
- 境界の往復を抑える幅は PT には無かった挙動です。例: `follower` の `near{distance = 3}` は、3 ブロック以内に入ったら 3.5 ブロックを超えるまで「近い」のままです。
- 設定 `bioSensorThrottle = true` で、最寄りのプレイヤーから 32 ブロックより遠いモブの見回りを 2 倍、64 ブロックより遠い（またはプレイヤーがいない）モブを 4 倍の間隔にします。プレイヤーが近づいて倍率が下がったときは、次の tick にすべてのセンサーを読み直します（再同期）。既定は無効です。
- 経路計算（バニラの `PathNavigation`）は、1 つのディメンションで 1 tick に始める数を `bioPathStartsPerTick`（既定 8）までにしています（PE-1）。超えた要求は順番待ちになり、プレイヤーに近いモブを先に、待った tick 数に応じて遠いモブも繰り上げて始めます。同じ行動の新しい要求は古い要求を置き換え、行動の終了・中断・モブの除去で取り消します。順番待ちの間、`move_to` は「距離が縮まらない」を失敗に数えません。
- `dark` / `place_torch` の明るさは空の明るさを含みます。`/time set night`（13000）の屋外はまだ 9 あり、`light = 8` では「暗い」になりません。真夜中（18000）で 4 です。

---

## 13. Lua から使う

### 13.1 `bt` テーブルで木を組む

```lua
local tree = bt.priority(
  bt.sequence(bt.cond.hurt_by{ store = "enemy" }, bt.action.attack_melee{ key = "enemy" }),
  bt.behavior("lunex:follower"))
mob.setTree(tree)
```

- 組み立て・修飾は `bt.<名前>`、条件は `bt.cond.<名前>`、行動は `bt.action.<名前>`。
- 引数は名前付きのテーブル（`bt.action.move_to{ key = "leader", distance = 2 }`）か、宣言順の位置引数（`bt.action.move_to("leader", 2)`）。宣言順は 14 章の表の順です。
- 子ノードは位置引数にも、テーブルの配列部分にも書けます（`bt.loop(child, 3)` / `bt.loop{ child, times = 3 }`）。
- `bt.named(名前, ノード)` で、実行中の枝の表示名を付けます。
- `tostring(node)` は `bt:` で始まる宣言の文字列を返します。
- `bt.*` は木の宣言を作るだけで、ワールドには触れません。Lua のスレッドからメインスレッドへは、この宣言だけを渡します。

### 13.2 誤りはその場で LuaError になる

次の誤りは、呼んだその場でノード名・引数名入りの `LuaError` になり、`pcall` で捕まえられます。黙って無視されることはありません。

| 誤り | 見つかる時点 | メッセージの例 |
| :--- | :--- | :--- |
| 未知の引数名 | `bt.*` の呼び出し | `bt.action.move_to: 未知の引数 distanse（引数: [key, distance, speed]）` |
| 型違い | `bt.*` の呼び出し | `bt.cond.health_below: 引数 percent は double 型（渡された値: abc）` |
| 必須引数の欠落・子の数 | `bt.*` の呼び出し | `bt.invert: 子が 0 個（1 個以上必要）` |
| 未登録のビヘイビア | `bt.behavior` の呼び出し | `bt.behavior: 展開先がない（{id=lunex:no_such_behavior}）` |
| 未登録のエンティティ・ブロック・アイテムの ID | `mob.setTree` | `bt.cond.entity_near: 引数 type のエンティティ種別 minecraft:zombi が登録されていない（…）` |
| 誰も書かない記憶の名前を読む・型違い | `mob.setTree` | `bt.action.attack_melee: … nobody（引数 key）を書くノードが木にない（…）` |
| 木ではない値 | `mob.setTree` | `mob.setTree の引数 が bt のノードではない（string）` |

数値の引数には数値の文字列（`"50"`）も渡せます。

### 13.3 `mob.*`（BT 関連）

| 関数 | 説明 |
| :--- | :--- |
| `mob.setTree(tree, options)` | 木を載せる。既定ではビヘイビアの木より優先する SCRIPT 段に載る。`options.replace = true` で木全体（AMBIENT 段も含む）を置き換える。`options.inputs = { "key", … }` は木の外（Lua）から記憶させる名前 |
| `mob.clearTree()` | `setTree` の木を外し、ビヘイビアの木だけに戻す |
| `mob.getRunningPath()` | 実行中の枝（例 `root > COMBAT > fighter > engage > attack_melee`。何もしていなければ空文字列） |
| `mob.getBlackboard(key)` | 記憶している値の写し。エンティティは `{kind="entity", type, uuid, name, x, y, z}`、ブロック位置は `{kind="block", block, x, y, z}`。無ければ `nil` |
| `mob.setBlackboard(key, value)` | 数値・文字列・真偽値、`{x, y, z}` のテーブル（ブロック位置）を入れる。`nil` で消す |
| `mob.moveTo(x, y, z)` | `destination` として記憶させる。`mechanical` の木がそこへ向かう（`mob.stop()` まで保持） |
| `mob.stop()` | `destination` を消し、移動を止める |

### 13.4 実行中の枝

`mob.getRunningPath()` と設定画面の「AI: …」は、根から実行中の葉までの表示名を ` > ` でつないだものです。

- 段は段の名前（`SCRIPT` / `COMBAT` …）、ビヘイビアの木はビヘイビアの名前（`fighter`）、`bt.named` を付けたノードはその名前、それ以外はノードの名前（`sequence` / `move_to`）。
- `setTree` の木は `root > SCRIPT > <名前> > …`（名前を付けていなければ `script`）。`replace = true` のときは根が SCRIPT 段になり、`SCRIPT > <名前> > …` です。
- 文字列は枝が変わったときだけ作り直し、4 tick ごとに設定画面へ同期します。

イベントと組み合わせる例・よく使う形は [3 章](#3-組み方の手順例相棒を-4-段階で作る) と [7 章](#7-ひな形)。

---

## 14. 命令セット（ノード一覧）

`bt.behavior(id)` の `id` に使えるビヘイビアは [15 章](#15-組み込みのビヘイビア)。表の「記憶を読む / 記憶に書く」は、その引数が記憶の名前であることを表します。

<!-- BT_NODES:BEGIN -->
### 14.1 組み立て（5）

| ノード | 子 | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- | :--- |
| `bt.behavior` | — | `id`: str（必須） | ビヘイビア（lunex:follower など）の木をここに展開する |
| `bt.parallel` | 1 個以上 | `policy`: str = `"all"` | 子を同時に実行する（all: 全部の成功で成功、any: 1 つの成功で成功） |
| `bt.priority` | 1 個以上 | — | 毎 tick 上の子から評価し直す。上の子が成り立てば、実行中の下の子を中断する |
| `bt.selector` | 1 個以上 | — | 子を上から試し、最初に成功した子で成功する（実行中の子から再開する） |
| `bt.sequence` | 1 個以上 | — | 子を順に実行し、1 つでも失敗したら失敗する（実行中の子から再開する） |

### 14.2 修飾（7）

| ノード | 子 | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- | :--- |
| `bt.cooldown` | 1 個 | `ticks`: num（必須） | 子が終わってから ticks の間は、子を動かさずに失敗する |
| `bt.guard` | 2 個 | — | 毎 tick 1 つ目の子（条件）を評価し、成り立たなければ 2 つ目の子を中断して失敗する |
| `bt.invert` | 1 個 | — | 子の成功と失敗を入れ替える |
| `bt.loop` | 1 個 | `times`: num = `0` | 子の成功を times 回くり返す（0 で無限）。子が失敗したら失敗する（仕様の repeat。Lua の予約語のため loop） |
| `bt.retry` | 1 個 | `times`: num = `3` | 子が失敗したら、合わせて times 回まで試す |
| `bt.succeed` | 1 個 | — | 子が失敗しても成功を返す |
| `bt.timeout` | 1 個 | `ticks`: num（必須） | 子が ticks を超えて実行中なら中断して失敗する |

### 14.3 条件（`bt.cond.*`）（20）

| ノード | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- |
| `bt.cond.attacked` | `ticks`: num = `100` | ticks 以内に何かに攻撃された（相手を問わない） |
| `bt.cond.block_near` | `block`: str（必須）<br>`radius`: num = `0` | radius 以内（0 で感知範囲・上限 16）に block がある（探索は数 tick に分けて進み、結果は 20 tick ごとに更新） |
| `bt.cond.burning` | — | 燃えている |
| `bt.cond.can_see` | `key`: str（必須）・記憶を読む（entity） | key のエンティティが見えている |
| `bt.cond.chance` | `p`: num（必須） | 評価のたびに確率 p（0〜1）で成功する（当たる時刻を先に引いて予約する。毎 tick 評価したときと同じ分布） |
| `bt.cond.container_has` | `key`: str（必須）・記憶を読む（block）<br>`item`: str（必須）<br>`count`: num = `1` | key の位置の容器（チェスト等）に item が count 個以上ある |
| `bt.cond.dark` | `light`: num = `8` | 足元の明るさが light 未満 |
| `bt.cond.daytime` | — | 昼間である |
| `bt.cond.entity_near` | `type`: str（必須）<br>`radius`: num = `0`<br>`store`: str = `""`・記憶に書く（entity）<br>`filter`: str = `""` | radius 以内（0 で感知範囲）に見えている type（ID か @monster / @animal / @player / @item / @living）がいる。最も近いものを store に書く。filter: attackable / breedable / pickable |
| `bt.cond.has` | `key`: str（必須）・記憶を読む（any） | 記憶に key の値がある（消えた・死んだエンティティは無いものとする） |
| `bt.cond.has_effect` | `effect`: str（必須） | effect（ポーション効果の ID）を受けている |
| `bt.cond.has_item` | `item`: str（必須）<br>`count`: num = `1` | インベントリに item を count 個以上持っている |
| `bt.cond.health_below` | `percent`: num（必須） | 体力が percent % 以下 |
| `bt.cond.hurt_by` | `store`: str = `""`・記憶に書く（entity）<br>`ticks`: num = `100` | ticks 以内に攻撃された（攻撃してよい相手のとき）。相手を store に書く |
| `bt.cond.in_water` | — | 水中にいる |
| `bt.cond.is_type` | `key`: str（必須）・記憶を読む（target）<br>`type`: str（必須） | key のエンティティ・ブロックが type（ID か @monster 等）である |
| `bt.cond.near` | `key`: str（必須）・記憶を読む（target）<br>`distance`: num = `0` | key のエンティティ・ブロックまでが distance 以内（0 で操作可能距離） |
| `bt.cond.on_ground` | — | 地面に足がついている |
| `bt.cond.owner_threat` | `radius`: num = `16`<br>`store`: str = `""`・記憶に書く（entity）<br>`ticks`: num = `200` | radius 以内の最寄りのプレイヤーを ticks 以内に攻撃した相手、またはそのプレイヤーが攻撃した相手がいる。相手を store に書く |
| `bt.cond.time_between` | `from`: num（必須）<br>`to`: num（必須） | 1 日の時刻（0〜24000 の tick。0 は朝 6 時、6000 は正午、12000 は夕方 6 時、18000 は真夜中）が from 以上 to 未満。from が to より大きければ日付をまたぐ（22000〜2000 など）。from と to が同じなら成功しない |

### 14.4 行動（`bt.action.*`）（25）

| ノード | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- |
| `bt.action.attack_melee` | `key`: str（必須）・記憶を読む（entity）<br>`speed`: num = `1.2`<br>`cooldown`: num = `20`<br>`hits`: num = `0` | key の相手を追いかけて殴る。相手が倒れたら成功（hits > 0 なら hits 回当てたら成功） |
| `bt.action.breed` | `key`: str（必須）・記憶を読む（entity） | 操作可能距離にある key の動物に、インベントリの餌を与えて繁殖させる |
| `bt.action.clear` | `key`: str（必須）・記憶を読む（any） | 記憶の key を消す |
| `bt.action.container_take` | `key`: str（必須）・記憶を読む（block）<br>`item`: str（必須）<br>`count`: num = `1` | key の容器（チェスト等）から item を count 個まで取り出す |
| `bt.action.craft` | `result`: str（必須）<br>`count`: num = `1`<br>`ingredients`: str（必須） | インベントリの材料（"ID*個数,…"）を使って result を count 個作る |
| `bt.action.explode` | `key`: str（必須）・記憶を読む（target）<br>`distance`: num = `3`<br>`fuse`: num = `30`<br>`power`: num = `3` | key が distance 以内にある間 fuse tick 導火線を燃やし、自爆する（離れたら失敗） |
| `bt.action.find_block` | `block`: str（必須）<br>`radius`: num = `0`<br>`store`: str（必須）・記憶に書く（block）<br>`interval`: num = `20` | radius 以内（0 で感知範囲・上限 16）で見えている最も近い block を探して store に書く（探索中は実行中。見つからなければ interval の間は探し直さずに失敗する。初回と探し直しの時刻は、同時に読み込まれたモブが重ならないようモブごとに最大 19 tick ずらす） |
| `bt.action.find_water` | `radius`: num = `8`<br>`store`: str（必須）・記憶に書く（block）<br>`interval`: num = `40` | radius 以内の最も近い水源を探して store に書く |
| `bt.action.fish` | `key`: str（必須）・記憶を読む（block）<br>`min_wait`: num = `200`<br>`max_wait`: num = `600` | key の水辺（4 ブロック以内）で min_wait〜max_wait tick 待ち、釣りのルートテーブルから獲物を得る |
| `bt.action.furnace_put` | `key`: str（必須）・記憶を読む（block）<br>`item`: str（必須）<br>`count`: num = `1`<br>`slot`: str = `"input"` | key のかまどの slot（input / fuel）にインベントリの item を count 個まで入れる |
| `bt.action.interact` | `key`: str（必須）・記憶を読む（block） | key のブロックを右クリック（操作）する |
| `bt.action.look_around` | — | ランダムな方向を 1〜2 秒見回す |
| `bt.action.look_at` | `key`: str（必須）・記憶を読む（target）<br>`ticks`: num = `40` | key のエンティティ・ブロックの方を ticks の間見る（0 で 1 tick） |
| `bt.action.mine` | `key`: str（必須）・記憶を読む（block） | key のブロックを掘る（壊れたら成功し、key を消す。中断すると掘りかけは元に戻る） |
| `bt.action.move_away` | `key`: str（必須）・記憶を読む（target）<br>`distance`: num = `8`<br>`speed`: num = `1.5` | key のエンティティ・ブロックから distance 以上離れる |
| `bt.action.move_to` | `key`: str（必須）・記憶を読む（target）<br>`distance`: num = `0`<br>`speed`: num = `1` | key のエンティティ・ブロックへ distance 以内（0 で操作可能距離）まで近づく。距離が縮まらなくなったら失敗する |
| `bt.action.panic` | `speed`: num = `1.25` | 近くの適当な場所へ走って逃げる（燃えていれば水を目指す） |
| `bt.action.pick_up` | `key`: str（必須）・記憶を読む（entity） | 操作可能距離にある key のアイテムを拾う |
| `bt.action.place_block` | `key`: str（必須）・記憶を読む（block）<br>`block`: str（必須） | インベントリの block を 1 つ使い、key の位置に置く |
| `bt.action.place_torch` | `light`: num = `8` | 足元の明るさが light 未満なら、インベントリの松明を 1 本使って足元に置く |
| `bt.action.shoot` | `key`: str（必須）・記憶を読む（entity）<br>`speed`: num = `1`<br>`range`: num = `12`<br>`cooldown`: num = `30`<br>`consume`: bool = `false` | key の相手と range 以内の距離を保ち、見えていれば矢を撃つ。相手が倒れたら成功（consume なら矢を消費し、無ければ失敗） |
| `bt.action.skill` | `id`: str（必須）<br>`key`: str = `""`・記憶を読む（entity） | 技 id（レジストリ lunex:skill。lunex:slam / lunex:dash / lunex:heal など）を使う。溜めの間は立ち止まって key の相手を見る。相手を取る技は、始めるときに相手が範囲外なら失敗する |
| `bt.action.stop_moving` | — | 移動を止める |
| `bt.action.wait` | `ticks`: num = `20` | ticks の間待つ（0 で終わらない） |
| `bt.action.wander` | `speed`: num = `1`<br>`radius`: num = `10` | radius 以内の陸地の適当な場所へ歩く（着いたら成功） |
<!-- BT_NODES:END -->

### 14.5 `entity_near` の `type` と `filter`

| 値 | 意味 |
| :--- | :--- |
| `@monster` | 敵対モブ（`Enemy`） |
| `@animal` | 動物 |
| `@player` | プレイヤー |
| `@item` | 落ちているアイテム |
| `@living` | 生物全般（BioMob どうしは除く） |
| `minecraft:zombie` など | エンティティ ID（未登録なら `mob.setTree` で誤り） |
| `filter = "attackable"` | 攻撃してよい相手だけ（生きていて、創造・観戦モードのプレイヤーではない） |
| `filter = "breedable"` | 繁殖できる大人の動物だけ |
| `filter = "pickable"` | インベントリに入るアイテムだけ |

---

## 15. 組み込みのビヘイビア

`bt.behavior("lunex:<名前>")` で、Lua の木の中にそのまま展開できます。

| ID | 段 | 木の中身 | 解放 |
| :--- | :--- | :--- | :--- |
| `lunex:follower` | FOLLOW | 10 ブロック以内のプレイヤー（`leader`）が 3 ブロックより離れたら、2.5 ブロックまで近づく | 最初から |
| `lunex:wait` | — | 何もしない（木なし） | 最初から |
| `lunex:wander` | IDLE | 平均 120 tick に 1 回歩き出す（`stroll`）。それ以外はプレイヤーを見る・ときどき見回す | 最初から |
| `lunex:autonomous` | IDLE | プレイヤーを見る・ときどき見回す | 最初から |
| `lunex:hostile` | COMBAT | 見えているプレイヤーを殴る | 最初から |
| `lunex:fighter` | COMBAT | 攻撃してきた相手に反撃（`retaliate`）。いなければ見えている敵対モブを殴る（`engage`） | 最初から |
| `lunex:timid` | SURVIVAL | 攻撃されて 5 秒の間・燃えている間は走って逃げる | 最初から |
| `lunex:loyal` | COMBAT | 近くのプレイヤーを攻撃した相手・プレイヤーが攻撃した相手を殴る | リード ×5 |
| `lunex:berserker` | COMBAT | 見えている生物（BioMob 以外）を殴る | レッドストーンブロック ×3 |
| `lunex:archer` | COMBAT | fighter と同じ相手を弓で撃つ | 弓 ×5 |
| `lunex:swordsman` | COMBAT | fighter と同じ相手へ速く（1.5）近づいて殴る | 盾 ×3 |
| `lunex:hit_and_run` | COMBAT | 1 撃当てたら 2 秒（または 8 ブロック離れるまで）離れ、また近づく | ウサギの足 ×2 |
| `lunex:kamikaze` | COMBAT | 敵対モブに近づき、3 ブロック以内で 1.5 秒の導火線ののち自爆 | TNT ×10 |
| `lunex:torch_placing` | AMBIENT | 1 秒ごとに足元を確かめ、明るさ 8 未満なら松明を置く | 松明 ×5 |
| `lunex:farming` | WORK | 16 ブロック以内の小麦を探し、近づいて壊す（収穫。植え直しはしない） | 鉄のクワ ×1 |
| `lunex:collector` | WORK | 8 ブロック以内の拾えるアイテムへ行って拾う | ホッパー ×3 |
| `lunex:lumberjack` | WORK | 16 ブロック以内のオークの原木を探し、近づいて壊す | 鉄の斧 ×3 |
| `lunex:breeder` | WORK | 小麦を持っていれば、10 ブロック以内の繁殖できる牛へ行って繁殖させる | 小麦 ×20 |
| `lunex:fisher` | WORK | 8 ブロック以内の水源を探し、近づいて釣る | 釣り竿 ×3 |
| `lunex:mechanical` | WORK | 記憶の `destination`（`mob.moveTo`）があればそこへ向かう。Lua 制御（単独でしか選べない） | シンプルマシン ×1 以上・機械ポイント 15% 以上 |

戦闘のビヘイビアは、戦う相手を記憶の `enemy` で共有します。

---

## 16. Java で拡張する（アドオン）

ノードもビヘイビアも、宣言（Spec）をレジストリへ 1 行登録するだけで追加できます（決定 LJ）。Lua の `bt.*`・補完・ツリーエディタの一覧・起動時の検証は、レジストリから自動で作られます。実例は `src/gametest/java/com/nishiyu/lunex/gametest/addon/GameTestAddon.java`。

```java
private static final DeferredRegister<BtNodeSpec> NODES = DeferredRegister.create(ModRegistries.BT_NODE_KEY, MODID);

// Lua からは bt.action.spin{ degrees = 15 }、Lunex Script の AI からは mob.spin({ degrees: 15.0 })
public static final BtNodeSpec.Ref SPIN = BtNodeSpec.register(NODES, BtNodeSpec.action("spin")
        .param("degrees", Param.DOUBLE, 15.0)           // 名前・型（Param.STRING / INT / DOUBLE / BOOL）・既定値（省略で必須）
        .describe("向きを回し続ける", "Keeps spinning in place")
        .create((p, children) -> {
            float degrees = (float) p.num("degrees");
            return new BtNode() {
                @Override
                protected Status update(Context ctx) {
                    ctx.mob().setYRot(ctx.mob().getYRot() + degrees);
                    return Status.RUNNING;
                }
            };
        }));

// ビヘイビアは段ごとに木を宣言する
public static final DeferredHolder<BehaviorSpec, BehaviorSpec> IDLE_SPIN = BEHAVIORS.register("idle_spin",
        () -> BehaviorSpec.builder()
                .name("Idle Spin", "その場で回転")
                .describe("Spins in place.", "その場で回り続けます。")
                .unlockedByDefault()
                .tree(Stage.IDLE, BtNodes.sequence(BtConditions.ON_GROUND.with(), SPIN.with()))
                .build());
```

- 種類は `BtNodeSpec.action` / `condition` / `decorator` / `composite`。名前は snake_case。ID は `<modid>:<種類>/<名前>`（例 `lunex:action/move_to`）。
- 引数の型は Lunex Script の型名です（`Param.STRING`・`Param.INT`・`Param.DOUBLE`・`Param.BOOL`。`script.lang.decl.Param`）。Lua からの呼び方は変わりません（`int` の引数に小数を渡すと、これまでどおり切り捨てて使います）。型は Lunex Script の AI での呼び方と、引数の誤りの文言（`double 型`）に使われます。回数・tick・半径・個数は `INT`、距離・速さ・割合は `DOUBLE` にします（PL-3 で `LuaType` から変えた。[COMPILATION_SPEC 付録](COMPILATION_SPEC.md#pl3-history)）。
- 記憶を使う引数は `.reads(引数, 型)` / `.writes(引数, 型)` で宣言します（構築時の検証に使われる）。子の数は `.children(最小, 最大)`。
- Lunex Script の AI での呼び方は、ノードの宣言から自動で決まります（`ScriptLedger`。[SCRIPT_LANGUAGE.md §7.4](SCRIPT_LANGUAGE.md#pl3-rules)）。条件の葉は `mob.名前()`（camelCase の値を読む関数）、行動の葉は `bt.run(() => mob.名前(…))` で使い、記憶のキーの代わりに値を渡します。記憶へ書く葉は自動では決まらないので、`ModRegistries.SCRIPT_MODULE_KEY` に `ScriptModuleSpec` を登録して移行先を書きます（書かなければ起動時に警告）。
- 移動・採掘を使う葉は、`ctx.claim(Resource.MOVE, this)` で使い始めを記録し、`stop` で `ctx.release(…)` が true のときだけ片付けます。経路は `navigation.moveTo` を直接呼ばず、`PathBudget.request(mob, this, …)` で要求すると予算（[12 章](#12-感知探索の範囲頻度)）に従います。
- **依存先の宣言（PE-4）**: 木はイベント駆動で評価されます（[9.4](#94-いつ見直すかイベント駆動の評価)）。条件の葉は、結果を左右する値を `ctx.sense(センサー)` で読むと、値が変わったときだけ評価し直されます。時刻で結果が変わるなら `ctx.wakeAt(tick)` で評価を予約します。何も宣言せずに `SUCCESS` / `FAILURE` で終わった葉は、次の tick にも評価されます。PT と同じく毎 tick 評価されるので正しく動きますが、評価は減りません。`RUNNING` を返す葉（タスク）は、評価の間も毎 tick `update` が呼ばれるので、宣言は要りません。

```java
// センサーはノードごとに 1 つ作る（状態を持ってよい）。Sensor.of(種類, 間隔, 値) か、Sensor を継承する
Sensor wet = Sensor.of("mymod:wet", 1, ctx -> ctx.mob().isInWaterOrRain());
return new BtNode.Condition(ctx -> Boolean.TRUE.equals(ctx.sense(wet)));
```

- **技を足す（PE-3）**: `DeferredRegister.create(ModRegistries.SKILL_KEY, MODID)` に `SkillSpec.builder().timing(溜め, 発動, 硬直).target(範囲).effect(…).describe(ja, en).build()` を登録すると、`bt.action.skill{id = "mymod:名前", key = "enemy"}` で使えます。効果は `activate(use)`（発動の tick に 1 回）と `during(use, tick)`（発動中の毎 tick）。見本は `bio/entity/bt/ModSkills.java`（`lunex:slam` / `lunex:dash` / `lunex:heal`）。
- **センサーの種類を足す**: `ModRegistries.SENSOR_KEY` に `SensorSpec.of(間隔, 往復を抑えるか, ja, en)` を登録し、`new Sensor(参照) { … }` で使います。
- Lua 名の重複、予約名（`cond` / `action` / `named`）、全ビヘイビアの木の誤りは、起動時の台帳検証（`DeclarationLedger`）で見つかります（開発環境では起動を止める）。

---

## 17. ツリーエディタ

Web エディタのノードエディタ（`src/main/resources/web/js/node-editor.js`）は、ツリーエディタです。

- 左のパレット（14 章のノード）から木を組み、右のインスペクタで引数を編集します。エディタの中でも、引数・子の数・記憶の名前を検証します。
- 出力は `local tree = bt…` と `mob.setTree(tree, {…})` の Lua で、末尾の `--[==[@BT_TREE_DATA …]==]` に木の JSON を残して読み戻せるようにします。
- 旧ノードエディタのファイル（`@NODE_GRAPH_DATA`）は開けません（移行の案内を表示します）。

---

## 18. 性能

64×64 の床で 600 tick 計った値です（`LUNEX_BENCH=true ./gradlew runGameTestServer`。GameTest サーバーでの値で、spark ではない。3 回の平均）。条件と PT との比較は [COMPILATION_SPEC の PE の実装結果](COMPILATION_SPEC.md#pe-results) にあります。

| 構成 | AI の 1 tick 合計（平均 / p95 / p99） | うち経路計算 | 木の評価回数 ／ tick |
| :--- | :--- | :--- | :--- |
| 待機 500 体（`wander`） | 0.74 / 1.67 / 2.48 ms | 0.59 ms | 26.6（毎 tick 評価なら 500） |
| 待機 500 体（防衛＋伐採＋追従） | 0.35 / 0.46 / 0.55 ms | 0 | 25.0（同 500） |
| 行動中 100 体（追従・戦闘） | 0.12 / 0.40 / 0.85 ms | 0.12 ms | 0.4（同 100） |

- 時間の大半は経路計算（バニラの `PathNavigation`）です。1 回の経路計算は最長で 3.5〜5.8 ms かかることがあり、開始数の上限（1 tick 8 件）では 1 tick の時間を保証できません。
- イベント駆動で評価回数は大きく減りましたが、PT の時点で木の評価が既に軽かったため（1 回 0.3〜0.8 µs）、AI 全体の時間は 0〜3 割しか減っていません（`wander` は同じ版の毎 tick 評価とほぼ同じ）。
- 反応: 攻撃されてから逃げ始めるまで 1 tick。敵が現れてから戦い始めるまでは平均 10 tick・最大 20 tick で、ほぼすべてが 20 tick ごとの探索で気付くまでの時間です。

---

## 19. 注意点・既知の制限

- **割り込みはセンサーの変化で行う**: `priority` の上の枝の条件は、読んだセンサーの値が変わったときに評価し直されます（[9.4](#94-いつ見直すかイベント駆動の評価)）。見回りは毎 tick なので、重い条件（広い範囲の探索など）は 20 tick ごとの探索結果を使う既存の条件で書いてください。
- **依存先を宣言しない葉は毎 tick 評価される**: 即時に終わる行動（`pick_up` など）や Java のアドオンの葉が木の先頭で毎回終わると、その木は毎 tick 評価に近づきます（結果は正しい）。
- **戦闘は相手を倒すか見失うまで続く**: `attack_melee` は相手が倒れるまで実行中です。攻撃力の低いモブが硬い敵に張り付かないよう、Lua の木では `bt.timeout` と `bt.cooldown` で打ち切ってください（[3.2](#32-敵と戦う大事な行を上に足す)）。組み込みの戦闘ビヘイビアには打ち切りがありません。
- **`move_to` は距離が縮まらなくなったら失敗する**: 届かない場所（高所の原木など）では失敗をくり返すので、`bt.cooldown` で間を空けると足踏みしません。
- **明るさは空の明るさを含む**: [12 章](#12-感知探索の範囲頻度)。
- **記憶・Lua の木は保存しない**: [11 章](#11-記憶blackboard)。

---

## 付録 A. 主なソース

| 場所 | 中身 |
| :--- | :--- |
| `bio/entity/bt/BtNode.java` | ノードの実行モデル（状態・start / update / stop・halt・タスク） |
| `bio/entity/bt/BtRunner.java` | イベント駆動の評価器（評価の契機・センサーの見回り・タスクの進行。参照実装の毎 tick 評価も持つ） |
| `bio/entity/bt/Sensor.java` / `SensorSpec.java` / `ModSensors.java` | センサーとその種類（`lunex:sensor`） |
| `bio/entity/bt/SkillSpec.java` / `ModSkills.java` | 技（`lunex:skill`） |
| `bio/entity/bt/MobEvent.java` / `TaskResult.java` | 通知・タスクの結末 |
| `bio/entity/bt/PathBudget.java` | 経路計算の予算と順番待ち |
| `bio/entity/bt/BrainMetrics.java` | 計測（`LUNEX_BENCH=true` の GameTest だけが有効にする） |
| `bio/entity/bt/BtComposites.java` | 組み立て・修飾ノード |
| `bio/entity/bt/BtConditions.java` / `BtActions.java` / `BtNodes.java` | 条件・行動・組み立ての宣言 |
| `bio/entity/bt/BtSensing.java` | 探索・視線・攻撃してよい相手の判定・探索の位相 |
| `bio/entity/bt/Blackboard.java` | 記憶 |
| `bio/entity/bt/BehaviorTree.java` | 構築時の検証・組み立て |
| `bio/entity/bt/MobBrain.java` / `BehaviorTreeRunner.java` / `Stage.java` | モブ 1 体の木（`BtRunner` を継承）・段・Goal |
| `bio/entity/ModBehaviors.java` | 組み込みのビヘイビアの木 |
| `api/bio/BehaviorTreeAPI.java` / `MobEntityAPI.java` | Lua の `bt` テーブル・`mob.*` |

（パスは `src/main/java/com/nishiyu/lunex/` から）

## 付録 B. この文書の作り直し

14 章の表はノード台帳から作っています。ノードを足した・説明を変えたときは、次で作り直してください。

```sh
LUNEX_DUMP_CATALOG=true ./gradlew test --tests '*TreeEditorOutputTest*'   # build/editor_catalog_entity.json を書き出す
node src/test/js/gen_bt_reference.mjs build/editor_catalog_entity.json docs/BEHAVIOR_TREE.md   # 14.1〜14.4 を書き換える
```

`BehaviorTreeDocTest` が、登録されている全ノードの Lua 名がこの文書に載っているかを確かめます。
