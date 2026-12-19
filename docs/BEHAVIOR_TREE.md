# BioMob のビヘイビアツリー（BT）のしくみ

BioMob（`lunex:custom_bio_mob`）の AI は、**1 体につき 1 本のビヘイビアツリー（BT）**で動きます。この文書は、その木がどう評価され、どんなノードがあるかのリファレンスです。

- **木を書くには** [AI_GUIDE.md](AI_GUIDE.md) の共有 AI（Lunex Script）を使います。モブごとのプログラムから載せるには [MOB_PROGRAM_GUIDE.md](MOB_PROGRAM_GUIDE.md) の `mob.setAi` です。
- ノードとビヘイビアを Java で足す方法は [8 章](#8-java-で拡張するアドオン)、全ノードの引数は [6 章](#6-命令セットノード一覧)。

---

## 1. 全体像

```
BehaviorTreeRunner（モブの唯一の移動・視線の Goal。毎 tick MobBrain.tick を呼ぶ）
└─ MobBrain（モブ 1 体の木・記憶。評価するかどうかは BtRunner が決める）
   ├─ root = priority ─────────────── 評価のたびに上の段から評価し直す
   │   ├─ SCRIPT    … Java から載せた木（アドオン・試験用）
   │   ├─ AI        … 共有 AI（Lunex Script）の木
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
- グリッドモード（個別プログラムの `mob.forward()` など）の間は、モブの AI 自体が止まります。`mob.setAi`・`mob.moveTo` を呼ぶとグリッドモードを抜けます。

### 1.1 Unity / Unreal の BT との違い

| 観点 | Lunex | 補足 |
| :--- | :--- | :--- |
| 評価のしかた | **イベント駆動**。センサーの変化・通知・予約した時刻・行動の完了のときだけ根から評価する。結果は毎 tick 根から評価する方式（Unity の Behavior Designer と同じ型。PT までの Lunex）と同じになるよう作っている | Unreal の Observer Abort に近いが、割り込みの規則は `priority`（上を評価し直す）と `guard`（条件を見張る）のまま。条件ごとに Abort の種類を選ぶ仕組みはない |
| 記憶 | `sequence` / `selector` は実行中の子から再開する（記憶あり） | 毎回先頭から評価したいときは `priority` |
| Service（定期的な周辺把握） | 専用ノードはない | Lunex Script の AI では `mob.sense` で見つけた・見失ったを受けて変数に入れる（[AI_GUIDE.md](AI_GUIDE.md)） |
| Blackboard | 「記憶」と呼んでいる。型付き。ビヘイビアの木と Java の葉が使う（Lunex Script の AI は記憶ではなく変数を使う） | 読むキーを誰も書かない木は、載せる前に誤りになる |
| 並行 | `parallel`（all / any）と AMBIENT 段 | 移動・採掘は資源の持ち主だけが片付ける（[2.3](#23-資源移動採掘の取り合い)） |

---

## 2. ノードの実行モデル

### 2.1 状態と呼び出しの順

ノードは評価のたびに、`SUCCESS`（成功）・`FAILURE`（失敗）・`RUNNING`（実行中）のどれかを返します。

- 呼び出しの順は必ず **start → update（RUNNING の間くり返す）→ stop**。
- `stop` は、終わったときにも、親に中断（halt）されたときにも必ず 1 回呼ばれます。経路・採掘の進み具合などの片付けはここで行います。
- 条件ノードは 1 tick で `SUCCESS` か `FAILURE` を返します（`RUNNING` にならない）。記憶への書き込み以外の副作用を持ちません。
- 葉が例外を投げると、その tick は `FAILURE` として扱い、木は動き続けます。ログは葉ごと・例外の種類ごとに初回だけ出ます。
- `RUNNING` を返した葉は**タスク**（開始済みの行動）になります。評価の間も、タスクは毎 tick 木の順に進みます。終わったタスクの結果は葉が覚えておき、同じ tick の評価で親に返します。
- タスクの結末は、成功・失敗・中断のどれかを理由付きで 1 度だけ通知します（`TaskResult`）。中断の理由は `preempted`（`priority` の上の子が成り立った）、`guard_failed`、`timeout`、`parallel_done`、`halted`（木の差し替え・停止）。葉が `fail("理由")` で失敗の理由を渡すこともできます（技の `out_of_range` など）。

### 2.2 組み立て・修飾ノードの細かい動き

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

### 2.3 資源（移動・採掘）の取り合い

移動（MOVE）と採掘（MINE）は「持ち主」を記録します。上の枝が移動を始めた直後に、中断された下の枝の `stop` が経路を消してしまわないよう、片付けは持ち主のノードだけが行います。

### 2.4 いつ見直すか（イベント駆動の評価）

木の評価（根からたどる判断）は、次のときだけ行います（PE-4）。それ以外の tick は、実行中のタスクを進めるだけです。

| 理由 | いつ | 例 |
| :--- | :--- | :--- |
| 初回・再開 | 木を組んだ・差し替えた・止めた後の最初の tick。tick されなかった間の後 | 読み込み直後、共有 AI の載せ替え、Goal の停止からの復帰 |
| 通知 | 被害・プレイヤーのクリック・命令（`mob.command`・`mob.moveTo`・`mob.stop`） | 攻撃されたら次の tick に逃げ始める |
| センサー | 前回の評価で条件が読んだ値が変わった（センサーごとの間隔で見回る。[5 章](#5-感知探索の範囲頻度)） | 敵が見えた、記憶の値が変わった、明るさが境界を越えた |
| 時刻 | 冷却が明ける・期限が来る・`chance` が当たる tick（評価のときに予約する） | `cooldown(20, …)`、`timeout`、`loop` / `retry` の次の回 |
| 完了 | タスクが成功・失敗で終わった（同じ tick に評価し直す） | 移動が着いたので次の行動へ |
| 依存先が不明 | 依存先を宣言せずに終わった葉・続きから動いて終わったノードがあった（次の tick にも評価する） | 即時の行動（`pick_up` など）、Java のアドオンの葉 |

- 条件の結果は、ノードごとのセンサーの値だけから決まります。そのため、変化の無い tick に評価を省いても結果は変わりません。単体テストでは、乱数で作った 400 本の木を、同じセンサーの入力・乱数・時刻で毎 tick 評価とイベント駆動の両方で動かし、tick ごとの行動（開始・進行・中断）が一致することを確かめています（`BtRunnerTest`）。
- `chance` は、毎 tick 試したときに初めて当たる tick（幾何分布）を先に引き、その tick に評価を予約します。分布は毎 tick 試すのと同じです。乱数を引く時刻は PT と違うため、同じ種でも PT と同じ当たり方にはなりません。
- 評価の最中に届いた通知は、次の tick の評価に回します。
- **毎 tick 評価との違い（既知）**: (1) 完了したタスクがその tick に記憶を書いたとき、上の枝の条件は同じ tick の評価で新しい値を読みます（毎 tick 評価なら次の tick）。(2) 間隔が 2 tick 以上のセンサー（視線・明るさ・時刻・容器）は、変化に気付くのが最大で間隔ぶん遅れます。(3) 間引き（`bioSensorThrottle`）を有効にすると、遠いモブはさらに遅れます。
- 設定 `bioBrainEventDriven = false`（`lunex-common.toml`）で、PT と同じ毎 tick 評価に戻せます。比較・不具合の切り分け用です。

---

## 3. 段（Stage）

| 段 | 意味 | 組み込みのビヘイビア |
| :--- | :--- | :--- |
| `SCRIPT` | Java から載せた木（`MobBrain.setScriptTree`。アドオン・試験用） | — |
| `AI` | 共有 AI（Lunex Script）の木（BioPrinter・`/lunex ai set`・個別プログラムの `mob.setAi`） | — |
| `SURVIVAL` | 身を守る（逃げる・消火） | timid |
| `COMBAT` | 戦う | hostile・fighter・loyal・berserker・archer・swordsman・hit_and_run・kamikaze |
| `WORK` | 仕事 | farming・collector・lumberjack・breeder・fisher・mechanical |
| `FOLLOW` | プレイヤーに付いて行く | follower |
| `IDLE` | 手が空いたとき | wander・autonomous |
| `AMBIENT` | 根の外で毎 tick 並行に動く（移動・採掘を使わない行動だけ） | torch_placing |

`wait` は木を持ちません（何もしない）。

---

## 4. 記憶（Blackboard）

行動の間で値を受け渡す、名前付き・型付きの値です。モブ 1 体に 1 つ。旧方式の「全 Goal で 1 つのターゲット欄を共有する」作りを置き換えます。

| 型 | 中身 | 主に書くノード |
| :--- | :--- | :--- |
| `entity` | エンティティ | `entity_near` / `hurt_by` / `owner_threat` の `store` |
| `block` | ブロック位置 | `find_block` / `find_water` の `store`、`mob.moveTo` の `destination` |
| `number` / `string` / `bool` | 数値・文字列・真偽値 | Java（アドオン）から |
| `target`（読むときだけ） | `entity` か `block` | `move_to` / `near` / `look_at` などが読む |
| `any`（読むときだけ） | 何でもよい | `has` / `clear` が読む |

- **構築時の検証**: 葉は読むキー・書くキーを宣言しています。木を載せるとき、「読むキーを木の中の誰かが書いているか」と「型が合うか」を確かめ、合わなければ誤りにします。木の外から入れるキーは Java の `BehaviorTree.validate(tree, inputs)` に渡して宣言します。`destination` は宣言なしで読めます（`mob.moveTo` が書くため）。
- 消えた・死んだエンティティは「値が無い」として扱います（読んだ時点で取り除く）。
- 記憶と木は保存しません。ワールドの読み込み時にビヘイビアから組み直します。共有 AI の扱いは [AI_GUIDE.md](AI_GUIDE.md)。個別プログラムの停止・再起動では、SCRIPT 段の木と記憶を消し、ビヘイビアの木は残します。

---

## 5. 感知（探索の範囲・頻度）

- `radius = 0` は「感知範囲」（特性で決まる）。指定しても感知範囲で頭打ちになります。ブロックの探索（`block_near` / `find_block`）は最大 16。
- `near` / `move_to` の `distance = 0` は「操作可能距離」（特性で決まる）。
- `entity_near` の `type` は、エンティティ ID（`minecraft:zombie`）か、まとまり `@monster` / `@animal` / `@player` / `@item` / `@living`（BioMob を除く生物）。
- `entity_near` の `filter`: `attackable`（攻撃してよい: 生きていて、創造・観戦モードのプレイヤーではない）、`breedable`（繁殖できる大人の動物）、`pickable`（インベントリに入るアイテム）。
- 視線判定は近い順に最大 8 体まで。見えていない相手は対象外です。
- 周辺の探索は 20 tick ごと（`owner_threat` は 10 tick ごと）で、間は前回の結果を使います。探索の時刻はモブごとにずらしてあり（エンティティ ID で位相を決める）、同時に読み込まれたモブがそろって探索することはありません。そのため、出現直後の初回の探索は最大 19 tick 遅れます。
- 条件はセンサー（レジストリ `lunex:sensor`）を通して値を読みます。センサーは評価の間も見回られ、値が変わったときだけ木を評価し直します（[2.4](#24-いつ見直すかイベント駆動の評価)）。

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

## 6. 命令セット（ノード一覧）

表の名前はノードの完全な名前で、Java の木とエラーの文に出ます。Lunex Script の AI での呼び方はノードの宣言から決まります（組み立て・修飾は `bt.sequence(…)`、条件は `mob.healthBelow(50)` のような値を読む関数、行動は `bt.run(() => mob.attackMelee(target))`。全部の名前はエディタの補完と [AI_GUIDE.md](AI_GUIDE.md)）。型は Lunex Script の型です。表の「記憶を読む / 記憶に書く」は、その引数が記憶の名前であることを表します（Lunex Script の AI では値を渡す）。`bt.behavior(id)` の `id` に使えるビヘイビアは [7 章](#7-組み込みのビヘイビア)。

<!-- BT_NODES:BEGIN -->
### 6.1 組み立て（5）

| ノード | 子 | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- | :--- |
| `bt.behavior` | — | `id`: string（必須） | ビヘイビア（lunex:follower など）の木をここに展開する |
| `bt.parallel` | 1 個以上 | `policy`: string = `"all"` | 子を同時に実行する（all: 全部の成功で成功、any: 1 つの成功で成功） |
| `bt.priority` | 1 個以上 | — | 毎 tick 上の子から評価し直す。上の子が成り立てば、実行中の下の子を中断する |
| `bt.selector` | 1 個以上 | — | 子を上から試し、最初に成功した子で成功する（実行中の子から再開する） |
| `bt.sequence` | 1 個以上 | — | 子を順に実行し、1 つでも失敗したら失敗する（実行中の子から再開する） |

### 6.2 修飾（7）

| ノード | 子 | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- | :--- |
| `bt.cooldown` | 1 個 | `ticks`: int（必須） | 子が終わってから ticks の間は、子を動かさずに失敗する |
| `bt.guard` | 2 個 | — | 毎 tick 1 つ目の子（条件）を評価し、成り立たなければ 2 つ目の子を中断して失敗する |
| `bt.invert` | 1 個 | — | 子の成功と失敗を入れ替える |
| `bt.loop` | 1 個 | `times`: int = `0` | 子の成功を times 回くり返す（0 で無限）。子が失敗したら失敗する（仕様の repeat。名前は loop） |
| `bt.retry` | 1 個 | `times`: int = `3` | 子が失敗したら、合わせて times 回まで試す |
| `bt.succeed` | 1 個 | — | 子が失敗しても成功を返す |
| `bt.timeout` | 1 個 | `ticks`: int（必須） | 子が ticks を超えて実行中なら中断して失敗する |

### 6.3 条件（`bt.cond.*`）（20）

| ノード | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- |
| `bt.cond.attacked` | `ticks`: int = `100` | ticks 以内に何かに攻撃された（相手を問わない） |
| `bt.cond.block_near` | `block`: string（必須）<br>`radius`: int = `0` | radius 以内（0 で感知範囲・上限 16）に block がある（探索は数 tick に分けて進み、結果は 20 tick ごとに更新） |
| `bt.cond.burning` | — | 燃えている |
| `bt.cond.can_see` | `key`: string（必須）・記憶を読む（entity） | key のエンティティが見えている |
| `bt.cond.chance` | `p`: double（必須） | 評価のたびに確率 p（0〜1）で成功する（当たる時刻を先に引いて予約する。毎 tick 評価したときと同じ分布） |
| `bt.cond.container_has` | `key`: string（必須）・記憶を読む（block）<br>`item`: string（必須）<br>`count`: int = `1` | key の位置の容器（チェスト等）に item が count 個以上ある |
| `bt.cond.dark` | `light`: int = `8` | 足元の明るさが light 未満 |
| `bt.cond.daytime` | — | 昼間である |
| `bt.cond.entity_near` | `type`: string（必須）<br>`radius`: int = `0`<br>`store`: string = `""`・記憶に書く（entity）<br>`filter`: string = `""` | radius 以内（0 で感知範囲）に見えている type（ID か @monster / @animal / @player / @item / @living）がいる。最も近いものを store に書く。filter: attackable / breedable / pickable |
| `bt.cond.has` | `key`: string（必須）・記憶を読む（any） | 記憶に key の値がある（消えた・死んだエンティティは無いものとする） |
| `bt.cond.has_effect` | `effect`: string（必須） | effect（ポーション効果の ID）を受けている |
| `bt.cond.has_item` | `item`: string（必須）<br>`count`: int = `1` | インベントリに item を count 個以上持っている |
| `bt.cond.health_below` | `percent`: double（必須） | 体力が percent % 以下 |
| `bt.cond.hurt_by` | `store`: string = `""`・記憶に書く（entity）<br>`ticks`: int = `100` | ticks 以内に攻撃された（攻撃してよい相手のとき）。相手を store に書く |
| `bt.cond.in_water` | — | 水中にいる |
| `bt.cond.is_type` | `key`: string（必須）・記憶を読む（target）<br>`type`: string（必須） | key のエンティティ・ブロックが type（ID か @monster 等）である |
| `bt.cond.near` | `key`: string（必須）・記憶を読む（target）<br>`distance`: double = `0.0` | key のエンティティ・ブロックまでが distance 以内（0 で操作可能距離） |
| `bt.cond.on_ground` | — | 地面に足がついている |
| `bt.cond.owner_threat` | `radius`: int = `16`<br>`store`: string = `""`・記憶に書く（entity）<br>`ticks`: int = `200` | radius 以内の最寄りのプレイヤーを ticks 以内に攻撃した相手、またはそのプレイヤーが攻撃した相手がいる。相手を store に書く |
| `bt.cond.time_between` | `from`: int（必須）<br>`to`: int（必須） | 1 日の時刻（0〜24000 の tick。0 は朝 6 時、6000 は正午、12000 は夕方 6 時、18000 は真夜中）が from 以上 to 未満。from が to より大きければ日付をまたぐ（22000〜2000 など）。from と to が同じなら成功しない |

### 6.4 行動（`bt.action.*`）（25）

| ノード | 引数（位置引数の順） | 説明 |
| :--- | :--- | :--- |
| `bt.action.attack_melee` | `key`: string（必須）・記憶を読む（entity）<br>`speed`: double = `1.2`<br>`cooldown`: int = `20`<br>`hits`: int = `0` | key の相手を追いかけて殴る。相手が倒れたら成功（hits > 0 なら hits 回当てたら成功） |
| `bt.action.breed` | `key`: string（必須）・記憶を読む（entity） | 操作可能距離にある key の動物に、インベントリの餌を与えて繁殖させる |
| `bt.action.clear` | `key`: string（必須）・記憶を読む（any） | 記憶の key を消す |
| `bt.action.container_take` | `key`: string（必須）・記憶を読む（block）<br>`item`: string（必須）<br>`count`: int = `1` | key の容器（チェスト等）から item を count 個まで取り出す |
| `bt.action.craft` | `result`: string（必須）<br>`count`: int = `1`<br>`ingredients`: string（必須） | インベントリの材料（"ID*個数,…"）を使って result を count 個作る |
| `bt.action.explode` | `key`: string（必須）・記憶を読む（target）<br>`distance`: double = `3.0`<br>`fuse`: int = `30`<br>`power`: double = `3.0` | key が distance 以内にある間 fuse tick 導火線を燃やし、自爆する（離れたら失敗） |
| `bt.action.find_block` | `block`: string（必須）<br>`radius`: int = `0`<br>`store`: string（必須）・記憶に書く（block）<br>`interval`: int = `20` | radius 以内（0 で感知範囲・上限 16）で見えている最も近い block を探して store に書く（探索中は実行中。見つからなければ interval の間は探し直さずに失敗する。初回と探し直しの時刻は、同時に読み込まれたモブが重ならないようモブごとに最大 19 tick ずらす） |
| `bt.action.find_water` | `radius`: int = `8`<br>`store`: string（必須）・記憶に書く（block）<br>`interval`: int = `40` | radius 以内の最も近い水源を探して store に書く |
| `bt.action.fish` | `key`: string（必須）・記憶を読む（block）<br>`min_wait`: int = `200`<br>`max_wait`: int = `600` | key の水辺（4 ブロック以内）で min_wait〜max_wait tick 待ち、釣りのルートテーブルから獲物を得る |
| `bt.action.furnace_put` | `key`: string（必須）・記憶を読む（block）<br>`item`: string（必須）<br>`count`: int = `1`<br>`slot`: string = `"input"` | key のかまどの slot（input / fuel）にインベントリの item を count 個まで入れる |
| `bt.action.interact` | `key`: string（必須）・記憶を読む（block） | key のブロックを右クリック（操作）する |
| `bt.action.look_around` | — | ランダムな方向を 1〜2 秒見回す |
| `bt.action.look_at` | `key`: string（必須）・記憶を読む（target）<br>`ticks`: int = `40` | key のエンティティ・ブロックの方を ticks の間見る（0 で 1 tick） |
| `bt.action.mine` | `key`: string（必須）・記憶を読む（block） | key のブロックを掘る（壊れたら成功し、key を消す。中断すると掘りかけは元に戻る） |
| `bt.action.move_away` | `key`: string（必須）・記憶を読む（target）<br>`distance`: double = `8.0`<br>`speed`: double = `1.5` | key のエンティティ・ブロックから distance 以上離れる |
| `bt.action.move_to` | `key`: string（必須）・記憶を読む（target）<br>`distance`: double = `0.0`<br>`speed`: double = `1.0` | key のエンティティ・ブロックへ distance 以内（0 で操作可能距離）まで近づく。距離が縮まらなくなったら失敗する |
| `bt.action.panic` | `speed`: double = `1.25` | 近くの適当な場所へ走って逃げる（燃えていれば水を目指す） |
| `bt.action.pick_up` | `key`: string（必須）・記憶を読む（entity） | 操作可能距離にある key のアイテムを拾う |
| `bt.action.place_block` | `key`: string（必須）・記憶を読む（block）<br>`block`: string（必須） | インベントリの block を 1 つ使い、key の位置に置く |
| `bt.action.place_torch` | `light`: int = `8` | 足元の明るさが light 未満なら、インベントリの松明を 1 本使って足元に置く |
| `bt.action.shoot` | `key`: string（必須）・記憶を読む（entity）<br>`speed`: double = `1.0`<br>`range`: double = `12.0`<br>`cooldown`: int = `30`<br>`consume`: bool = `false` | key の相手と range 以内の距離を保ち、見えていれば矢を撃つ。相手が倒れたら成功（consume なら矢を消費し、無ければ失敗） |
| `bt.action.skill` | `id`: string（必須）<br>`key`: string = `""`・記憶を読む（entity） | 技 id（レジストリ lunex:skill。lunex:slam / lunex:dash / lunex:heal など）を使う。溜めの間は立ち止まって key の相手を見る。相手を取る技は、始めるときに相手が範囲外なら失敗する |
| `bt.action.stop_moving` | — | 移動を止める |
| `bt.action.wait` | `ticks`: int = `20` | ticks の間待つ（0 で終わらない） |
| `bt.action.wander` | `speed`: double = `1.0`<br>`radius`: int = `10` | radius 以内の陸地の適当な場所へ歩く（着いたら成功） |

<!-- BT_NODES:END -->

### 6.5 `entity_near` の `type` と `filter`

| 値 | 意味 |
| :--- | :--- |
| `@monster` | 敵対モブ（`Enemy`） |
| `@animal` | 動物 |
| `@player` | プレイヤー |
| `@item` | 落ちているアイテム |
| `@living` | 生物全般（BioMob どうしは除く） |
| `minecraft:zombie` など | エンティティ ID（未登録なら木を載せるときに誤り） |
| `filter = "attackable"` | 攻撃してよい相手だけ（生きていて、創造・観戦モードのプレイヤーではない） |
| `filter = "breedable"` | 繁殖できる大人の動物だけ |
| `filter = "pickable"` | インベントリに入るアイテムだけ |

---

## 7. 組み込みのビヘイビア

Lunex Script の AI の `bt.behavior("lunex:<名前>")`（Java の木では `bt.behavior` ノード）で、木の中にそのまま展開できます。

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
| `lunex:mechanical` | WORK | 記憶の `destination`（`mob.moveTo`）があればそこへ向かう。個別プログラムで動く（単独でしか選べない） | シンプルマシン ×1 以上・機械ポイント 15% 以上 |

戦闘のビヘイビアは、戦う相手を記憶の `enemy` で共有します。

---

## 8. Java で拡張する（アドオン）

ノードもビヘイビアも、宣言（Spec）をレジストリへ 1 行登録するだけで追加できます（決定 LJ）。Lunex Script の AI での呼び方・補完・起動時の検証は、レジストリから自動で作られます。実例は `src/gametest/java/com/nishiyu/lunex/gametest/addon/GameTestAddon.java`。

```java
private static final DeferredRegister<BtNodeSpec> NODES = DeferredRegister.create(ModRegistries.BT_NODE_KEY, MODID);

// Lunex Script の AI からは bt.run(() => mob.spin({ degrees: 15.0 }))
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
- 引数の型は Lunex Script の型名です（`Param.STRING`・`Param.INT`・`Param.DOUBLE`・`Param.BOOL`。`script.lang.decl.Param`）。型は Lunex Script の AI での呼び方と、引数の誤りの文言（`double 型`）に使われます。回数・tick・半径・個数は `INT`、距離・速さ・割合は `DOUBLE` にします。
- 記憶を使う引数は `.reads(引数, 型)` / `.writes(引数, 型)` で宣言します（構築時の検証に使われる）。子の数は `.children(最小, 最大)`。
- Lunex Script の AI での呼び方は、ノードの宣言から自動で決まります（`ScriptLedger`。[SCRIPT_LANGUAGE.md §7.4](SCRIPT_LANGUAGE.md#pl3-rules)）。条件の葉は `mob.名前()`（camelCase の値を読む関数）、行動の葉は `bt.run(() => mob.名前(…))` で使い、記憶のキーの代わりに値を渡します。記憶へ書く葉は自動では決まらないので、`ModRegistries.SCRIPT_MODULE_KEY` に `ScriptModuleSpec` を登録して呼び方を宣言し、`coversNodes` にノードの名前を載せます（載せなければ起動時に警告し、Lunex Script からは使えません）。
- 移動・採掘を使う葉は、`ctx.claim(Resource.MOVE, this)` で使い始めを記録し、`stop` で `ctx.release(…)` が true のときだけ片付けます。経路は `navigation.moveTo` を直接呼ばず、`PathBudget.request(mob, this, …)` で要求すると予算（[5 章](#5-感知探索の範囲頻度)）に従います。
- **依存先の宣言（PE-4）**: 木はイベント駆動で評価されます（[2.4](#24-いつ見直すかイベント駆動の評価)）。条件の葉は、結果を左右する値を `ctx.sense(センサー)` で読むと、値が変わったときだけ評価し直されます。時刻で結果が変わるなら `ctx.wakeAt(tick)` で評価を予約します。何も宣言せずに `SUCCESS` / `FAILURE` で終わった葉は、次の tick にも評価されます。PT と同じく毎 tick 評価されるので正しく動きますが、評価は減りません。`RUNNING` を返す葉（タスク）は、評価の間も毎 tick `update` が呼ばれるので、宣言は要りません。

```java
// センサーはノードごとに 1 つ作る（状態を持ってよい）。Sensor.of(種類, 間隔, 値) か、Sensor を継承する
Sensor wet = Sensor.of("mymod:wet", 1, ctx -> ctx.mob().isInWaterOrRain());
return new BtNode.Condition(ctx -> Boolean.TRUE.equals(ctx.sense(wet)));
```

- **技を足す（PE-3）**: `DeferredRegister.create(ModRegistries.SKILL_KEY, MODID)` に `SkillSpec.builder().timing(溜め, 発動, 硬直).target(範囲).effect(…).describe(ja, en).build()` を登録すると、Lunex Script の AI では `bt.run(() => mob.skill("mymod:名前", { target: enemy }))`、Java の木では `BtActions.SKILL.with("id", "mymod:名前", "key", "enemy")` で使えます。効果は `activate(use)`（発動の tick に 1 回）と `during(use, tick)`（発動中の毎 tick）。見本は `bio/entity/bt/ModSkills.java`（`lunex:slam` / `lunex:dash` / `lunex:heal`）。
- **センサーの種類を足す**: `ModRegistries.SENSOR_KEY` に `SensorSpec.of(間隔, 往復を抑えるか, ja, en)` を登録し、`new Sensor(参照) { … }` で使います。
- ノードの名前の重複、予約名（`cond` / `action` / `named`）、全ビヘイビアの木の誤りは、起動時の台帳検証（`DeclarationLedger`）で見つかります（開発環境では起動を止める）。

---

## 9. 性能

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

## 10. 注意点・既知の制限

- **割り込みはセンサーの変化で行う**: `priority` の上の枝の条件は、読んだセンサーの値が変わったときに評価し直されます（[2.4](#24-いつ見直すかイベント駆動の評価)）。見回りは毎 tick なので、重い条件（広い範囲の探索など）は 20 tick ごとの探索結果を使う既存の条件で書いてください。
- **依存先を宣言しない葉は毎 tick 評価される**: 即時に終わる行動（`pick_up` など）や Java のアドオンの葉が木の先頭で毎回終わると、その木は毎 tick 評価に近づきます（結果は正しい）。
- **戦闘は相手を倒すか見失うまで続く**: `attack_melee` は相手が倒れるまで実行中です。攻撃力の低いモブが硬い敵に張り付かないよう、Lunex Script の AI では `bt.timeout` と `bt.cooldown` で打ち切ってください。組み込みの戦闘ビヘイビアには打ち切りがありません。
- **`move_to` は距離が縮まらなくなったら失敗する**: 届かない場所（高所の原木など）では失敗をくり返すので、`bt.cooldown` で間を空けると足踏みしません。
- **明るさは空の明るさを含む**: [5 章](#5-感知探索の範囲頻度)。
- **記憶は保存しない**: [4 章](#4-記憶blackboard)。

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
| `script/ai/MobAi.java` / `AiAgent.java` | Lunex Script の共有 AI が返した木をノードにして AI 段に載せる |

（パスは `src/main/java/com/nishiyu/lunex/` から）

## 付録 B. この文書の作り直し

6 章の表はノード台帳から作っています。ノードを足した・説明を変えたときは、次で作り直してください（`BehaviorTreeDocTest` が表を台帳から作って比べます）。

```sh
LUNEX_UPDATE_SNAPSHOTS=true ./gradlew test --tests '*BehaviorTreeDocTest*'   # 6.1〜6.4 を書き換える
```
