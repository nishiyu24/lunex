# Lua から Lunex Script への API 対応表

<!-- 生成物: ScriptLedgerTest が宣言台帳から作る。手で直さず、LUNEX_UPDATE_SNAPSHOTS=true で再生成する -->

[SCRIPT_LANGUAGE.md §7](SCRIPT_LANGUAGE.md#language) の対応表。現行の Lua の公開項目（`@LuaFunction` のほか、前処理の関数・`bt`・定数・イベント・予約名）を、宣言台帳（`lunex:script_module` と BT のノード台帳）から数えて分類した。移行先の `ホスト:名前` のホストは `machine`（マシン）・`mob`（モブの個別プログラム）・`ai`（BioMob の AI）・`screen`（画面）。

| 分類 | 件数 |
| --- | ---: |
| 同等 | 128 |
| 変更 | 152 |
| 廃止 | 159 |
| 計 | 439 |

確かめる試験はすべて `ScriptLedgerTest`。同等は名前・引数の数と型・戻り値が Lua と合うこと、変更は移行先が宣言にあること、廃止は理由があることを確かめる。BT のノードから導いた項目（`btNodesAreDerived`）は、ノードの引数・子の数から作る。

## 画面（client）

| 現行 | 引数 → 戻り値 | 機能 | 分類 | 移行先 | 理由・代わりの手段 | 試験 |
| --- | --- | --- | --- | --- | --- | --- |
| `fn:fetch` | (str:endpoint, val:callback) |  | 変更 | `screen:fetch` | コールバックではなく await で応答を待つ | changedItemsPointToDeclaredNames |
| `fn:global.print` | (any:message) |  | 変更 | `screen:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `fn:global.tonumber` | (any:value) → num:result |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `fn:global.tostring` | (any:value) → str:result |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `fn:global.type` | (any:value) → str:type |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `fn:table.insert` | (table:tbl, any:value) |  | 変更 | — | 配列の項目にした。代わり: list.push(value) | changedItemsPointToDeclaredNames |
| `fn:table.remove` | (table:tbl, num:index) → any:removedValue |  | 変更 | — | 配列の項目にした。代わり: list.pop()（途中を消すときは slice で作り直す） | changedItemsPointToDeclaredNames |
| `global:_G` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:_VERSION` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:assert` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:bit32` |  |  | 変更 | — | ビット演算は int の演算子にした。代わり: & \| ^ ~ << >> | changedItemsPointToDeclaredNames |
| `global:collectgarbage` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:coroutine` |  |  | 変更 | — | コルーチンは async と await にした。代わり: async の関数と await | changedItemsPointToDeclaredNames |
| `global:debug` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:dofile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:error` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:fetch` |  |  | 同等 | `screen:fetch` |  | globalNamesExistInTheHost |
| `global:getmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:io` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:ipairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:load` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadfile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadstring` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:luajava` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:math` |  |  | 変更 | `screen:Math` | 言語の標準の Math にした（名前は JS と同じ） | changedItemsPointToDeclaredNames |
| `global:next` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:os` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:pairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:pcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:print` |  |  | 変更 | `screen:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `global:rawequal` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawget` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawlen` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawset` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:select` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:setmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:string` |  |  | 変更 | — | 文字列は型の項目で扱う。代わり: s.length・s.slice・s.split・s.indexOf など文字列の項目 | changedItemsPointToDeclaredNames |
| `global:table` |  |  | 変更 | — | 配列と Map で扱う。代わり: 配列（push・pop・join・slice）と Map<K, V> | changedItemsPointToDeclaredNames |
| `global:tonumber` |  |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `global:tostring` |  |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `global:type` |  |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `global:unpack` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:xpcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |

## BioMob（entity）

| 現行 | 引数 → 戻り値 | 機能 | 分類 | 移行先 | 理由・代わりの手段 | 試験 |
| --- | --- | --- | --- | --- | --- | --- |
| `const:Direction.BACK` |  |  | 変更 | `mob:Direction.BACK` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.DOWN` |  |  | 変更 | `mob:Direction.DOWN` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.EAST` |  |  | 変更 | `mob:Direction.EAST` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.FRONT` |  |  | 変更 | `mob:Direction.FRONT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.LEFT` |  |  | 変更 | `mob:Direction.LEFT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.NORTH` |  |  | 変更 | `mob:Direction.NORTH` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.RIGHT` |  |  | 変更 | `mob:Direction.RIGHT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.SOUTH` |  |  | 変更 | `mob:Direction.SOUTH` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.UP` |  |  | 変更 | `mob:Direction.UP` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.WEST` |  |  | 変更 | `mob:Direction.WEST` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `event:hurt` | (num:amount, str:source) |  | 変更 | `mob:Mob.on("hurt")` | 攻撃した相手も受け取る。mob.on("hurt", …) で受ける | changedItemsPointToDeclaredNames |
| `event:on_click` | () |  | 変更 | `mob:Mob.on("click")` | on_ で始まる関数名から mob.on("click") にし、押した人を受け取る | changedItemsPointToDeclaredNames |
| `event:on_init` | () |  | 廃止 | — | 入口の関数 main を読み込み時に 1 回呼ぶ。代わり: void main() { … } | removedItemsGiveAReason |
| `fn:bt.action.attack_melee` | (str:key, num:speed, num:cooldown, num:hits) → val:node |  | 変更 | `ai:Mob.attackMelee` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.breed` | (str:key) → val:node |  | 変更 | `ai:Mob.breed` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.clear` | (str:key) → val:node |  | 廃止 | — | 記憶は AI のプログラムの変数にした。代わり: 変数に null を入れる | removedItemsGiveAReason |
| `fn:bt.action.container_take` | (str:key, str:item, num:count) → val:node |  | 変更 | `ai:Mob.containerTake` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.craft` | (str:result, num:count, str:ingredients) → val:node |  | 変更 | `ai:Mob.craft` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.explode` | (str:key, num:distance, num:fuse, num:power) → val:node |  | 変更 | `ai:Mob.explode` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.find_block` | (str:block, num:radius, str:store, num:interval) → val:node |  | 変更 | `ai:Mob.findBlock` | 見つけた位置を記憶へ書かず、関数で受ける | changedItemsPointToDeclaredNames |
| `fn:bt.action.find_water` | (num:radius, str:store, num:interval) → val:node |  | 変更 | `ai:Mob.findWater` | 見つけた位置を記憶へ書かず、関数で受ける | changedItemsPointToDeclaredNames |
| `fn:bt.action.fish` | (str:key, num:min_wait, num:max_wait) → val:node |  | 変更 | `ai:Mob.fish` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.furnace_put` | (str:key, str:item, num:count, str:slot) → val:node |  | 変更 | `ai:Mob.furnacePut` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.interact` | (str:key) → val:node |  | 変更 | `ai:Mob.interact` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.look_around` | () → val:node |  | 変更 | `ai:Mob.lookAround` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.look_at` | (str:key, num:ticks) → val:node |  | 変更 | `ai:Mob.lookAt` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.mine` | (str:key) → val:node |  | 変更 | `ai:Mob.mine` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.move_away` | (str:key, num:distance, num:speed) → val:node |  | 変更 | `ai:Mob.moveAway` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.move_to` | (str:key, num:distance, num:speed) → val:node |  | 変更 | `ai:Mob.moveTo` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.panic` | (num:speed) → val:node |  | 変更 | `ai:Mob.panic` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.pick_up` | (str:key) → val:node |  | 変更 | `ai:Mob.pickUp` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.place_block` | (str:key, str:block) → val:node |  | 変更 | `ai:Mob.placeBlock` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.place_torch` | (num:light) → val:node |  | 変更 | `ai:Mob.placeTorch` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.shoot` | (str:key, num:speed, num:range, num:cooldown, bool:consume) → val:node |  | 変更 | `ai:Mob.shoot` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.skill` | (str:id, str:key) → val:node |  | 変更 | `ai:Mob.skill` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.stop_moving` | () → val:node |  | 変更 | `ai:Mob.stopMoving` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.wait` | (num:ticks) → val:node |  | 変更 | `ai:Mob.wait` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.action.wander` | (num:speed, num:radius) → val:node |  | 変更 | `ai:Mob.wander` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.behavior` | (str:id) → val:node |  | 同等 | `ai:bt.behavior` |  | btNodesAreDerived |
| `fn:bt.cond.attacked` | (num:ticks) → val:node |  | 変更 | `ai:Mob.attacked` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.block_near` | (str:block, num:radius) → val:node |  | 変更 | `ai:Mob.blockNear` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.burning` | () → val:node |  | 変更 | `ai:Mob.burning` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.can_see` | (str:key) → val:node |  | 変更 | `ai:Mob.canSee` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.chance` | (num:p) → val:node |  | 変更 | `ai:bt.chance` | 確率は値の観測ではないので、条件の関数ではなくノードにした | changedItemsPointToDeclaredNames |
| `fn:bt.cond.container_has` | (str:key, str:item, num:count) → val:node |  | 変更 | `ai:Mob.containerHas` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.dark` | (num:light) → val:node |  | 変更 | `ai:Mob.dark` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.daytime` | () → val:node |  | 変更 | `ai:Mob.daytime` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.entity_near` | (str:type, num:radius, str:store, str:filter) → val:node |  | 変更 | `ai:Mob.sense` | 見つけた相手を記憶へ書かず、関数で受けて変数に入れる | changedItemsPointToDeclaredNames |
| `fn:bt.cond.has` | (str:key) → val:node |  | 廃止 | — | 記憶は AI のプログラムの変数にした。代わり: 変数が null かを比べる | removedItemsGiveAReason |
| `fn:bt.cond.has_effect` | (str:effect) → val:node |  | 変更 | `ai:Mob.hasEffect` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.has_item` | (str:item, num:count) → val:node |  | 変更 | `ai:Mob.hasItem` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.health_below` | (num:percent) → val:node |  | 変更 | `ai:Mob.healthBelow` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.hurt_by` | (str:store, num:ticks) → val:node |  | 変更 | `ai:Mob.on("hurt")` | 条件のノードから、受けた相手を変数に入れるイベントにした | changedItemsPointToDeclaredNames |
| `fn:bt.cond.in_water` | () → val:node |  | 変更 | `ai:Mob.inWater` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.is_type` | (str:key, str:type) → val:node |  | 変更 | `ai:Mob.isType` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.near` | (str:key, num:distance) → val:node |  | 変更 | `ai:Mob.near` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.on_ground` | () → val:node |  | 変更 | `ai:Mob.onGround` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cond.owner_threat` | (num:radius, str:store, num:ticks) → val:node |  | 変更 | `ai:Mob.on("threat")` | 条件のノードから、相手を受け取るイベントにした | changedItemsPointToDeclaredNames |
| `fn:bt.cond.time_between` | (num:from, num:to) → val:node |  | 変更 | `ai:Mob.timeBetween` | 記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う） | btNodesAreDerived |
| `fn:bt.cooldown` | (num:ticks) → val:node |  | 同等 | `ai:bt.cooldown` |  | btNodesAreDerived |
| `fn:bt.guard` | () → val:node |  | 変更 | `ai:bt.when` | 条件をノードではなく値を読むだけの関数で書く | changedItemsPointToDeclaredNames |
| `fn:bt.invert` | () → val:node |  | 同等 | `ai:bt.invert` |  | btNodesAreDerived |
| `fn:bt.loop` | (num:times) → val:node |  | 同等 | `ai:bt.loop` |  | btNodesAreDerived |
| `fn:bt.named` | (str:label, val:node) → val:node |  | 同等 | `ai:bt.named` |  | sameItemsKeepTheirShape |
| `fn:bt.parallel` | (str:policy) → val:node |  | 同等 | `ai:bt.parallel` |  | btNodesAreDerived |
| `fn:bt.priority` | () → val:node |  | 同等 | `ai:bt.priority` |  | btNodesAreDerived |
| `fn:bt.retry` | (num:times) → val:node |  | 同等 | `ai:bt.retry` |  | btNodesAreDerived |
| `fn:bt.selector` | () → val:node |  | 同等 | `ai:bt.selector` |  | btNodesAreDerived |
| `fn:bt.sequence` | () → val:node |  | 同等 | `ai:bt.sequence` |  | btNodesAreDerived |
| `fn:bt.succeed` | () → val:node |  | 同等 | `ai:bt.succeed` |  | btNodesAreDerived |
| `fn:bt.timeout` | (num:ticks) → val:node |  | 同等 | `ai:bt.timeout` |  | btNodesAreDerived |
| `fn:global.print` | (any:message) |  | 変更 | `mob:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `fn:global.require` | (str:module_path) → any:module |  | 廃止 | — | 1 ファイルが 1 つのプログラム（ほかのファイルの読み込みは v1 にない） | removedItemsGiveAReason |
| `fn:global.tonumber` | (any:value) → num:result |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `fn:global.tostring` | (any:value) → str:result |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `fn:global.type` | (any:value) → str:type |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `fn:mob.addEventListener` | (str:eventName, val:callback) |  | 変更 | `mob:Mob.on` | イベントは mob.on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `fn:mob.back` | () → bool:success |  | 変更 | `mob:Mob.back` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:mob.clearTree` | () |  | 変更 | `mob:Mob.clearAi` | setAi に合わせて名前を変えた | changedItemsPointToDeclaredNames |
| `fn:mob.dig` | (num:toolSlot, num:recoverySlot, str:direction) → bool:success |  | 変更 | `mob:Mob.dig` | 動き終わるまで await で待ち、方向を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:mob.dispatchEvent` | (str:eventName, table:argsTable) |  | 廃止 | — | イベントはゲームだけが送る。代わり: mob.command(name) | removedItemsGiveAReason |
| `fn:mob.down` | () → bool:success |  | 変更 | `mob:Mob.down` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:mob.forward` | () → bool:success |  | 変更 | `mob:Mob.forward` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:mob.getBlackboard` | (str:key) → val:value |  | 廃止 | — | AI の状態は AI のプログラムの変数に持つ。代わり: AI の中で変数を使う | removedItemsGiveAReason |
| `fn:mob.getEnergy` | () → num:energy |  | 同等 | `mob:Mob.getEnergy` |  | sameItemsKeepTheirShape |
| `fn:mob.getFacing` | () → str:facing |  | 変更 | `mob:Mob.getFacing` | 文字列から Direction 型にした | changedItemsPointToDeclaredNames |
| `fn:mob.getInventorySize` | () → num:size |  | 同等 | `mob:Mob.getInventorySize` |  | sameItemsKeepTheirShape |
| `fn:mob.getItemCount` | (num:slot) → num:count |  | 同等 | `mob:Mob.getItemCount` |  | sameItemsKeepTheirShape |
| `fn:mob.getItemDetail` | (num:slot) → table:item |  | 同等 | `mob:Mob.getItemDetail` |  | sameItemsKeepTheirShape |
| `fn:mob.getLastGridError` | () → str:reason |  | 同等 | `mob:Mob.getLastGridError` |  | sameItemsKeepTheirShape |
| `fn:mob.getMaxEnergy` | () → num:maxEnergy |  | 同等 | `mob:Mob.getMaxEnergy` |  | sameItemsKeepTheirShape |
| `fn:mob.getRunningPath` | () → str:path |  | 同等 | `mob:Mob.getRunningPath` |  | sameItemsKeepTheirShape |
| `fn:mob.isGridLocked` | () → bool:locked |  | 同等 | `mob:Mob.isGridLocked` |  | sameItemsKeepTheirShape |
| `fn:mob.isMechanical` | () → bool:isMechanical |  | 同等 | `mob:Mob.isMechanical` |  | sameItemsKeepTheirShape |
| `fn:mob.moveTo` | (num:x, num:y, num:z) |  | 同等 | `mob:Mob.moveTo` |  | sameItemsKeepTheirShape |
| `fn:mob.on` | (str:eventName, val:callback) |  | 変更 | `mob:Mob.on` | イベントは mob.on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `fn:mob.place` | (num:slot, str:direction) → bool:success |  | 変更 | `mob:Mob.place` | 動き終わるまで await で待ち、方向を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:mob.refuel` | (num:slot, num:count) → num:gained |  | 同等 | `mob:Mob.refuel` |  | sameItemsKeepTheirShape |
| `fn:mob.releaseGrid` | () |  | 同等 | `mob:Mob.releaseGrid` |  | sameItemsKeepTheirShape |
| `fn:mob.setBlackboard` | (str:key, val:value) |  | 変更 | — | 記憶へ直接書かず、AI へ命令を送る。代わり: mob.command(name) | changedItemsPointToDeclaredNames |
| `fn:mob.setTree` | (val:tree, table:options) |  | 変更 | `mob:Mob.setAi` | Lua の木の値ではなく、AI のプログラムの ID を渡す（PE-5 で確定） | changedItemsPointToDeclaredNames |
| `fn:mob.stop` | () |  | 同等 | `mob:Mob.stop` |  | sameItemsKeepTheirShape |
| `fn:mob.transferTo` | (num:fromSlot, num:toSlot, num:count) → num:moved |  | 同等 | `mob:Mob.transferTo` |  | sameItemsKeepTheirShape |
| `fn:mob.turnLeft` | () → bool:success |  | 変更 | `mob:Mob.turnLeft` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:mob.turnRight` | () → bool:success |  | 変更 | `mob:Mob.turnRight` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:mob.up` | () → bool:success |  | 変更 | `mob:Mob.up` | 動き終わるまで await で待つ | changedItemsPointToDeclaredNames |
| `fn:parallel.waitForAll` | (val:...) |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `fn:parallel.waitForAny` | (val:...) → num:finishedIndex |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `fn:system.addEventListener` | (str:eventName, str:callbackName) |  | 変更 | `mob:Mob.on` | イベントは mob.on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `fn:system.awaitEvent` | (str:targetEvent, num:timeout) → any:eventData |  | 廃止 | — | イベントは購読で受ける。代わり: on で受けて状態の変数を変える | removedItemsGiveAReason |
| `fn:system.chat` | (str:message) |  | 同等 | `mob:system.chat` |  | sameItemsKeepTheirShape |
| `fn:system.clearInterval` | (table:timerObj) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.clearTimeout` | (table:timerObj) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.compile` | (str:code) → val:chunk |  | 廃止 | — | 実行中にソースを読み込む機能は提供しない（隔離のため） | removedItemsGiveAReason |
| `fn:system.createState` | (table:initial_table) → table:state |  | 廃止 | — | 状態は変数とオブジェクトをそのまま共有する。代わり: var state = { count: 0 }; のように書く | removedItemsGiveAReason |
| `fn:system.getTime` | () → num:timeMs |  | 同等 | `mob:system.getTime` |  | sameItemsKeepTheirShape |
| `fn:system.isJson` | (str:jsonString) → bool:isValid |  | 同等 | `mob:system.isJson` |  | sameItemsKeepTheirShape |
| `fn:system.loadProgram` | (str:programName) → val:chunk |  | 廃止 | — | 実行中にソースを読み込む機能は提供しない（隔離のため） | removedItemsGiveAReason |
| `fn:system.parseJson` | (str:jsonString) → table:data |  | 変更 | `mob:JSON.parse` | 言語の標準の JSON にした | changedItemsPointToDeclaredNames |
| `fn:system.print` | (str:message) |  | 変更 | `mob:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `fn:system.removeEventListener` | (str:eventName, str:callbackName) |  | 廃止 | — | 購読の解除は v1 にない（プログラムを止めると解除される）。代わり: 受けた関数の中で状態の変数を見て何もしない | removedItemsGiveAReason |
| `fn:system.setInterval` | (str:callbackName, num:interval) → table:timerObj |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.setTimeout` | (str:callbackName, num:delay) → table:timerObj |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.sleep` | (num:millis) |  | 変更 | `mob:wait` | ミリ秒から tick にした。代わり: async の関数の中で await wait(ticks);（1 秒 = 20 tick） | changedItemsPointToDeclaredNames |
| `fn:system.startTimeout` | (num:delay, str:callbackName) → num:timerId |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.startTimer` | (num:interval, str:callbackName) → num:timerId |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.stopTimer` | (num:timerId) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.toJson` | (table:data) → str:jsonString |  | 変更 | `mob:JSON.stringify` | 言語の標準の JSON にした | changedItemsPointToDeclaredNames |
| `fn:system.waitForChange` | (val:getter, num:timeout) → any:newValue |  | 廃止 | — | 待ち合わせはループで書く。代わり: while (!条件) { await wait(1); } | removedItemsGiveAReason |
| `fn:system.waitUntil` | (val:condition, num:timeout) → bool:success |  | 廃止 | — | 待ち合わせはループで書く。代わり: while (!条件) { await wait(1); } | removedItemsGiveAReason |
| `fn:table.insert` | (table:tbl, any:value) |  | 変更 | — | 配列の項目にした。代わり: list.push(value) | changedItemsPointToDeclaredNames |
| `fn:table.remove` | (table:tbl, num:index) → any:removedValue |  | 変更 | — | 配列の項目にした。代わり: list.pop()（途中を消すときは slice で作り直す） | changedItemsPointToDeclaredNames |
| `global:Direction` |  |  | 同等 | `mob:Direction` |  | globalNamesExistInTheHost |
| `global:_G` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:_VERSION` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:addEventListener` |  |  | 変更 | `mob:Mob.on` | イベントは mob.on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `global:assert` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:bit32` |  |  | 変更 | — | ビット演算は int の演算子にした。代わり: & \| ^ ~ << >> | changedItemsPointToDeclaredNames |
| `global:bt` |  |  | 同等 | `ai:bt` |  | globalNamesExistInTheHost |
| `global:collectgarbage` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:coroutine` |  |  | 変更 | — | コルーチンは async と await にした。代わり: async の関数と await | changedItemsPointToDeclaredNames |
| `global:debug` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:dofile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:error` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:getmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:io` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:ipairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:load` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadfile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadstring` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:luajava` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:math` |  |  | 変更 | `mob:Math` | 言語の標準の Math にした（名前は JS と同じ） | changedItemsPointToDeclaredNames |
| `global:mob` |  |  | 変更 | — | モブは入口の引数で受け取る。代わり: Task main(Mob mob) の mob | changedItemsPointToDeclaredNames |
| `global:next` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:os` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:package` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:pairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:parallel` |  |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `global:pcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:print` |  |  | 変更 | `mob:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `global:rawequal` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawget` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawlen` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawset` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:removeEventListener` |  |  | 廃止 | — | 購読の解除は v1 にない（プログラムを止めると解除される）。代わり: 受けた関数の中で状態の変数を見て何もしない | removedItemsGiveAReason |
| `global:require` |  |  | 廃止 | — | 1 ファイルが 1 つのプログラム（ほかのファイルの読み込みは v1 にない） | removedItemsGiveAReason |
| `global:select` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:setmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:string` |  |  | 変更 | — | 文字列は型の項目で扱う。代わり: s.length・s.slice・s.split・s.indexOf など文字列の項目 | changedItemsPointToDeclaredNames |
| `global:sys_isRunning` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:sys_pollEvent` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:sys_runScheduler` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:system` |  |  | 同等 | `mob:system` |  | globalNamesExistInTheHost |
| `global:table` |  |  | 変更 | — | 配列と Map で扱う。代わり: 配列（push・pop・join・slice）と Map<K, V> | changedItemsPointToDeclaredNames |
| `global:tonumber` |  |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `global:tostring` |  |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `global:type` |  |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `global:unpack` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:xpcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |

## マシン（machine）

| 現行 | 引数 → 戻り値 | 機能 | 分類 | 移行先 | 理由・代わりの手段 | 試験 |
| --- | --- | --- | --- | --- | --- | --- |
| `const:DEVICE.AR_GLASSES` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.CAMERA` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.DATABASE` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.DEFAULT` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.PORTABLE_SCREEN` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.PRINTER` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.PROBE` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.SCREEN` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.SELF` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:DEVICE.SPEAKER` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `const:Direction.BACK` |  |  | 変更 | `machine:Direction.BACK` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.DOWN` |  |  | 変更 | `machine:Direction.DOWN` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.EAST` |  |  | 変更 | `machine:Direction.EAST` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.FRONT` |  |  | 変更 | `machine:Direction.FRONT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.LEFT` |  |  | 変更 | `machine:Direction.LEFT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.NORTH` |  |  | 変更 | `machine:Direction.NORTH` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.RIGHT` |  |  | 変更 | `machine:Direction.RIGHT` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.SOUTH` |  |  | 変更 | `machine:Direction.SOUTH` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.UP` |  |  | 変更 | `machine:Direction.UP` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `const:Direction.WEST` |  |  | 変更 | `machine:Direction.WEST` | 文字列から Direction 型にした（取り違えを型で防ぐ） | changedItemsPointToDeclaredNames |
| `event:net_receive` | (str:senderIp, num:port, str:data) |  | 同等 | `machine:on("net_receive")` |  | sameItemsKeepTheirShape |
| `event:net_wan_receive` | (str:routerWanIp, num:port, str:data) |  | 廃止 | — | WAN（グローバルの IP）はない。Lua の版でも WAN の IP を割り当てる処理と届け先の登録がなく、届いたことがない（PL-6c で外した）。代わり: 同じルーターの中の機器へは net.send と on("net_receive") | removedItemsGiveAReason |
| `event:network_updated` | () |  | 同等 | `machine:on("network_updated")` |  | sameItemsKeepTheirShape |
| `event:on_fetch_request` | (str:playerName, str:requestId, str:endpoint, str:payload) |  | 変更 | `machine:on("fetch_request")` | on_ で始まる関数名から on("fetch_request") にした | changedItemsPointToDeclaredNames |
| `event:on_init` | () |  | 廃止 | — | 入口の関数 main を読み込み時に 1 回呼ぶ。代わり: void main() { … } | removedItemsGiveAReason |
| `event:on_tick` | () |  | 変更 | `machine:on("tick")` | on_ で始まる関数名から on("tick") にした | changedItemsPointToDeclaredNames |
| `event:print` | (str:message) |  | 廃止 | — | 出力は console.log に一本化した（内部のイベント）。代わり: console.log | removedItemsGiveAReason |
| `event:websocket_closed` | (str:url, str:reason) |  | 廃止 | — | 常時接続は v1 にない（PL-6 以降で型付きの購読として設計する） | removedItemsGiveAReason |
| `event:websocket_message` | (str:url, str:message) |  | 廃止 | — | 常時接続は v1 にない（PL-6 以降で型付きの購読として設計する） | removedItemsGiveAReason |
| `fn:commands.execCommand` | (str:command) → table:result |  | 同等 | `machine:commands.execCommand` |  | sameItemsKeepTheirShape |
| `fn:database.downloadProgram` | (str:target, str:programName) → str:code |  | 同等 | `machine:database.downloadProgram` |  | sameItemsKeepTheirShape |
| `fn:database.getMaxCount` | (str:target) → num:maxCount |  | 同等 | `machine:database.getMaxCount` |  | sameItemsKeepTheirShape |
| `fn:database.getResourceCapacity` | (str:target, str:resourceType) → num:max |  | 同等 | `machine:database.getResourceCapacity` |  | sameItemsKeepTheirShape |
| `fn:database.getResourceUsage` | (str:target, str:resourceType) → num:used |  | 同等 | `machine:database.getResourceUsage` |  | sameItemsKeepTheirShape |
| `fn:database.getResources` | (str:target) → table:resources |  | 同等 | `machine:database.getResources` |  | sameItemsKeepTheirShape |
| `fn:database.getUsage` | (str:target) → str:usage |  | 同等 | `machine:database.getUsage` |  | sameItemsKeepTheirShape |
| `fn:database.getUsedCount` | (str:target) → num:usedCount |  | 同等 | `machine:database.getUsedCount` |  | sameItemsKeepTheirShape |
| `fn:database.listPrograms` | (str:target) → table:programs |  | 同等 | `machine:database.listPrograms` |  | sameItemsKeepTheirShape |
| `fn:database.uploadProgram` | (str:target, str:programName, str:code) → bool:success |  | 同等 | `machine:database.uploadProgram` |  | sameItemsKeepTheirShape |
| `fn:device.get` | (str:target, str:type) → table:device |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `fn:fs.delete` | (str:path) → bool:success |  | 同等 | `machine:fs.delete` |  | sameItemsKeepTheirShape |
| `fn:fs.exists` | (str:path) → bool:exists |  | 同等 | `machine:fs.exists` |  | sameItemsKeepTheirShape |
| `fn:fs.isDir` | (str:path) → bool:isDir |  | 同等 | `machine:fs.isDir` |  | sameItemsKeepTheirShape |
| `fn:fs.list` | (str:path) → table:files |  | 同等 | `machine:fs.list` |  | sameItemsKeepTheirShape |
| `fn:fs.makeDir` | (str:path) → bool:success |  | 同等 | `machine:fs.makeDir` |  | sameItemsKeepTheirShape |
| `fn:fs.open` | (str:path, str:mode) → table:handle |  | 廃止 | — | ハンドルとコールバックの形をやめた。代わり: fs.readFile と fs.saveFile | removedItemsGiveAReason |
| `fn:fs.readAsync` | (str:path) → str:data, str:error |  | 廃止 | — | ハンドルとコールバックの形をやめた。代わり: fs.readFile と fs.saveFile | removedItemsGiveAReason |
| `fn:fs.readFile` | (str:path) → any:content |  | 変更 | `machine:fs.readFile` | JSON の自動変換をやめ、文字列で返す | changedItemsPointToDeclaredNames |
| `fn:fs.readFileAsync` | (str:path, str:callbackName) → bool:success |  | 廃止 | — | ハンドルとコールバックの形をやめた。代わり: fs.readFile と fs.saveFile | removedItemsGiveAReason |
| `fn:fs.saveFile` | (str:path, str:content) → bool:success |  | 同等 | `machine:fs.saveFile` |  | sameItemsKeepTheirShape |
| `fn:global.print` | (any:message) |  | 変更 | `machine:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `fn:global.require` | (str:module_path) → any:module |  | 廃止 | — | 1 ファイルが 1 つのプログラム（ほかのファイルの読み込みは v1 にない） | removedItemsGiveAReason |
| `fn:global.tonumber` | (any:value) → num:result |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `fn:global.tostring` | (any:value) → str:result |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `fn:global.type` | (any:value) → str:type |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `fn:http.get` | (str:url) → table:response |  | 変更 | `machine:http.get` | 完了を await で待つ（tick を止めない） | changedItemsPointToDeclaredNames |
| `fn:http.post` | (str:url, str:body) → table:response |  | 変更 | `machine:http.post` | 完了を await で待つ（tick を止めない） | changedItemsPointToDeclaredNames |
| `fn:http.request` | (str:url, str:method, str:body, table:headers) → table:response |  | 変更 | `machine:http.request` | 同期と非同期の 2 つを、await で待つ 1 つにまとめた | changedItemsPointToDeclaredNames |
| `fn:http.requestAsync` | (str:url, str:method, str:body, table:headers, str:callbackName) → bool:success |  | 廃止 | — | コールバックの名前で結果を受ける形をやめた。代わり: await http.request(…) | removedItemsGiveAReason |
| `fn:http.requestSync` | (str:url, str:method, str:body, table:headers) → table:response |  | 変更 | `machine:http.request` | 同期と非同期の 2 つを、await で待つ 1 つにまとめた | changedItemsPointToDeclaredNames |
| `fn:http.websocket` | (str:url, table:headers) → table:wsObj, str:error |  | 廃止 | — | 常時接続は v1 にない（PL-6 以降で型付きの購読として設計する） | removedItemsGiveAReason |
| `fn:http.websocketAsync` | (str:url, table:headers, str:callbackName) → bool:success |  | 廃止 | — | 常時接続は v1 にない（PL-6 以降で型付きの購読として設計する） | removedItemsGiveAReason |
| `fn:inventory.getInventorySize` | (str:target) → num:size |  | 同等 | `machine:inventory.getInventorySize` |  | sameItemsKeepTheirShape |
| `fn:inventory.getItemCount` | (str:target, num:slot) → num:count |  | 同等 | `machine:inventory.getItemCount` |  | sameItemsKeepTheirShape |
| `fn:inventory.getItemData` | (str:target, num:slot) → table:nbtData |  | 同等 | `machine:inventory.getItemData` |  | sameItemsKeepTheirShape |
| `fn:inventory.getItemName` | (str:target, num:slot) → str:itemName |  | 同等 | `machine:inventory.getItemName` |  | sameItemsKeepTheirShape |
| `fn:inventory.getMaxStackSize` | (str:target, num:slot) → num:maxStackSize |  | 同等 | `machine:inventory.getMaxStackSize` |  | sameItemsKeepTheirShape |
| `fn:inventory.getTags` | (str:target, num:slot) → str:tags |  | 同等 | `machine:inventory.getTags` |  | sameItemsKeepTheirShape |
| `fn:inventory.listItems` | (str:target) → table:items |  | 同等 | `machine:inventory.listItems` |  | sameItemsKeepTheirShape |
| `fn:inventory.moveItem` | (str:target, num:fromSlot, num:toSlot, num:amount) → bool:success |  | 同等 | `machine:inventory.moveItem` |  | sameItemsKeepTheirShape |
| `fn:inventory.pullItem` | (str:target, num:targetSlot, num:amount) → bool:success |  | 同等 | `machine:inventory.pullItem` |  | sameItemsKeepTheirShape |
| `fn:inventory.pushItem` | (str:target, num:machineSlot, num:amount) → bool:success |  | 同等 | `machine:inventory.pushItem` |  | sameItemsKeepTheirShape |
| `fn:inventory.searchItem` | (any:targetVal, str:itemName) → table:results |  | 変更 | `machine:inventory.searchItem` | 対象は 1 つの文字列だけにした（表で複数を渡す形をやめた） | changedItemsPointToDeclaredNames |
| `fn:machine.dig` | (str:target) → bool:success |  | 同等 | `machine:machine.dig` |  | sameItemsKeepTheirShape |
| `fn:machine.execRemoteCode` | (str:target, str:code) → bool:success |  | 廃止 | — | 任意のソースを遠隔で実行させない（隔離のため）。代わり: machine.runRemoteProgram で登録済みのプログラムを動かす | removedItemsGiveAReason |
| `fn:machine.getBootProgram` | () → str:programName |  | 同等 | `machine:machine.getBootProgram` |  | sameItemsKeepTheirShape |
| `fn:machine.getEnergy` | (str:target) → num:energy |  | 同等 | `machine:machine.getEnergy` |  | sameItemsKeepTheirShape |
| `fn:machine.getItemCount` | (str:target, num:slot) → num:count |  | 同等 | `machine:machine.getItemCount` |  | sameItemsKeepTheirShape |
| `fn:machine.getItemName` | (str:target, num:slot) → str:itemName |  | 同等 | `machine:machine.getItemName` |  | sameItemsKeepTheirShape |
| `fn:machine.getLabel` | () → str:label |  | 同等 | `machine:machine.getLabel` |  | sameItemsKeepTheirShape |
| `fn:machine.place` | (str:target, num:slot) → bool:success |  | 同等 | `machine:machine.place` |  | sameItemsKeepTheirShape |
| `fn:machine.reboot` | (str:target, str:programName) → bool:success |  | 同等 | `machine:machine.reboot` |  | sameItemsKeepTheirShape |
| `fn:machine.runRemoteProgram` | (str:target, str:programName) → bool:success |  | 同等 | `machine:machine.runRemoteProgram` |  | sameItemsKeepTheirShape |
| `fn:machine.setBootProgram` | (str:programName) |  | 同等 | `machine:machine.setBootProgram` |  | sameItemsKeepTheirShape |
| `fn:machine.setLabel` | (str:label) |  | 同等 | `machine:machine.setLabel` |  | sameItemsKeepTheirShape |
| `fn:machine.shutdown` | (str:target) → bool:success |  | 同等 | `machine:machine.shutdown` |  | sameItemsKeepTheirShape |
| `fn:net.getGateway` | () → str:gateway |  | 同等 | `machine:net.getGateway` |  | sameItemsKeepTheirShape |
| `fn:net.getIPsByTag` | (str:tag) → table:ips |  | 同等 | `machine:net.getIPsByTag` |  | sameItemsKeepTheirShape |
| `fn:net.getIPsByType` | (str:type) → table:ips |  | 同等 | `machine:net.getIPsByType` |  | sameItemsKeepTheirShape |
| `fn:net.getIp` | () → str:ip |  | 同等 | `machine:net.getIp` |  | sameItemsKeepTheirShape |
| `fn:net.getSubnet` | () → str:subnet |  | 同等 | `machine:net.getSubnet` |  | sameItemsKeepTheirShape |
| `fn:net.resolve` | (str:domain) → str:ip |  | 同等 | `machine:net.resolve` |  | sameItemsKeepTheirShape |
| `fn:net.scan` | () → table:devices |  | 同等 | `machine:net.scan` |  | sameItemsKeepTheirShape |
| `fn:net.send` | (str:targetIp, num:port, str:data) → bool:success |  | 同等 | `machine:net.send` |  | sameItemsKeepTheirShape |
| `fn:net.setConfig` | (str:ip, str:subnet, str:gateway) → bool:success |  | 同等 | `machine:net.setConfig` |  | sameItemsKeepTheirShape |
| `fn:net.setTag` | (str:tag) → bool:success |  | 同等 | `machine:net.setTag` |  | sameItemsKeepTheirShape |
| `fn:parallel.waitForAll` | (val:...) |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `fn:parallel.waitForAny` | (val:...) → num:finishedIndex |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `fn:printer.printBook` | (str:target, str:title, str:content) → bool:success |  | 同等 | `machine:printer.printBook` |  | sameItemsKeepTheirShape |
| `fn:printer.writeDisc` | (str:target, str:scriptName, str:code) → bool:success |  | 同等 | `machine:printer.writeDisc` |  | sameItemsKeepTheirShape |
| `fn:probe.getBlockName` | (str:target, str:face) → str:blockName | `lunex:probe` | 変更 | `machine:probe.getBlockName` | 面を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:probe.getFaceEnabled` | (str:target, str:face) → bool:enabled | `lunex:probe` | 変更 | `machine:probe.getFaceEnabled` | 面を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:probe.getRedstone` | (str:target, str:face) → num:power | `lunex:probe` | 変更 | `machine:probe.getRedstone` | 面を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:probe.setFaceEnabled` | (str:target, str:face, bool:enabled) → bool:success | `lunex:probe` | 変更 | `machine:probe.setFaceEnabled` | 面を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:probe.setRedstone` | (str:target, str:face, num:power) → bool:success | `lunex:probe` | 変更 | `machine:probe.setRedstone` | 面を Direction 型で渡す | changedItemsPointToDeclaredNames |
| `fn:router.addDNSRecord` | (str:target, str:domain, str:ip) → bool:success | `lunex:router` | 同等 | `machine:router.addDNSRecord` |  | sameItemsKeepTheirShape |
| `fn:router.addFilterRule` | (str:target, str:ip, bool:isBlocked) → bool:success | `lunex:router` | 同等 | `machine:router.addFilterRule` |  | sameItemsKeepTheirShape |
| `fn:router.addReplaceRule` | (str:target, num:port, str:targetStr, str:replaceStr) → bool:success | `lunex:router` | 同等 | `machine:router.addReplaceRule` |  | sameItemsKeepTheirShape |
| `fn:router.clearPacketLogs` | (str:target) → bool:success | `lunex:router` | 同等 | `machine:router.clearPacketLogs` |  | sameItemsKeepTheirShape |
| `fn:router.clearReplaceRules` | (str:target) → bool:success | `lunex:router` | 同等 | `machine:router.clearReplaceRules` |  | sameItemsKeepTheirShape |
| `fn:router.getPacketLogs` | (str:target) → table:logs | `lunex:router` | 同等 | `machine:router.getPacketLogs` |  | sameItemsKeepTheirShape |
| `fn:router.getWanIp` | (str:target) → str:wanIp | `lunex:router` | 廃止 | — | WAN（グローバルの IP）はない。Lua の版でも WAN の IP を割り当てる処理と届け先の登録がなく、届いたことがない（PL-6c で外した）。代わり: ルーターの中の IP は net.getIp | removedItemsGiveAReason |
| `fn:router.removePortForward` | (str:target, num:port) → bool:success | `lunex:router` | 同等 | `machine:router.removePortForward` |  | sameItemsKeepTheirShape |
| `fn:router.setPortForward` | (str:target, num:port, str:destIp) → bool:success | `lunex:router` | 同等 | `machine:router.setPortForward` |  | sameItemsKeepTheirShape |
| `fn:router.startDHCPServer` | (str:target, str:baseIp, num:startOctet, num:poolSize, str:subnet, str:gateway) → bool:success | `lunex:router` | 同等 | `machine:router.startDHCPServer` |  | sameItemsKeepTheirShape |
| `fn:router.startDNSServer` | (str:target) → bool:success | `lunex:router` | 同等 | `machine:router.startDNSServer` |  | sameItemsKeepTheirShape |
| `fn:router.stopDHCPServer` | (str:target) → bool:success | `lunex:router` | 同等 | `machine:router.stopDHCPServer` |  | sameItemsKeepTheirShape |
| `fn:rs.getAnalogRedstoneInput` | (str:target) → num:power | `lunex:probe` | 同等 | `machine:rs.getAnalogRedstoneInput` |  | sameItemsKeepTheirShape |
| `fn:rs.getRedstoneInput` | (str:target) → bool:isOn | `lunex:probe` | 同等 | `machine:rs.getRedstoneInput` |  | sameItemsKeepTheirShape |
| `fn:rs.setRedstoneOutput` | (str:target, num:power) | `lunex:probe` | 同等 | `machine:rs.setRedstoneOutput` |  | sameItemsKeepTheirShape |
| `fn:screen.broadcastEvent` | (str:targetStr, str:eventName, str:payload) | `lunex:screen` | 同等 | `machine:screen.broadcastEvent` |  | sameItemsKeepTheirShape |
| `fn:screen.clearScreen` | (str:target) | `lunex:screen` | 同等 | `machine:screen.clearScreen` |  | sameItemsKeepTheirShape |
| `fn:screen.getHeight` | (str:target) → num:height | `lunex:screen` | 同等 | `machine:screen.getHeight` |  | sameItemsKeepTheirShape |
| `fn:screen.getWidth` | (str:target) → num:width | `lunex:screen` | 同等 | `machine:screen.getWidth` |  | sameItemsKeepTheirShape |
| `fn:screen.linkSpeakers` | (str:target, table:speakers) → bool:success | `lunex:screen` | 同等 | `machine:screen.linkSpeakers` |  | sameItemsKeepTheirShape |
| `fn:screen.load` | (str:target, str:source, str:css, str:script) → bool:success | `lunex:screen` | 同等 | `machine:screen.load` |  | sameItemsKeepTheirShape |
| `fn:screen.reload` | (str:target) → bool:success | `lunex:screen` | 同等 | `machine:screen.reload` |  | sameItemsKeepTheirShape |
| `fn:screen.sendFetchResponse` | (str:requestId, str:responsePayload) | `lunex:screen` | 同等 | `machine:screen.sendFetchResponse` |  | sameItemsKeepTheirShape |
| `fn:screen.setLODColor` | (str:target, num:argbColor) | `lunex:screen` | 同等 | `machine:screen.setLODColor` |  | sameItemsKeepTheirShape |
| `fn:speaker.playSound` | (str:target, str:soundEventId, num:pitch) → bool:success | `lunex:speaker` | 同等 | `machine:speaker.playSound` |  | sameItemsKeepTheirShape |
| `fn:speaker.setMaxSoundDistance` | (str:target, num:maxDistance) → bool:success | `lunex:speaker` | 同等 | `machine:speaker.setMaxSoundDistance` |  | sameItemsKeepTheirShape |
| `fn:storage.build` | () → table:storage | `lunex:router` | 廃止 | — | 操作用の表を返す形をやめた（PL-6 で型付きの API として作り直す）。代わり: inventory の関数に target を渡す | removedItemsGiveAReason |
| `fn:system.addEventListener` | (str:eventName, str:callbackName) |  | 変更 | `machine:on` | イベントは on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `fn:system.awaitEvent` | (str:targetEvent, num:timeout) → any:eventData |  | 廃止 | — | イベントは購読で受ける。代わり: on で受けて状態の変数を変える | removedItemsGiveAReason |
| `fn:system.chat` | (str:message) |  | 同等 | `machine:system.chat` |  | sameItemsKeepTheirShape |
| `fn:system.clearInterval` | (table:timerObj) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.clearTimeout` | (table:timerObj) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.compile` | (str:code) → val:chunk |  | 廃止 | — | 実行中にソースを読み込む機能は提供しない（隔離のため） | removedItemsGiveAReason |
| `fn:system.createState` | (table:initial_table) → table:state |  | 廃止 | — | 状態は変数とオブジェクトをそのまま共有する。代わり: var state = { count: 0 }; のように書く | removedItemsGiveAReason |
| `fn:system.getTime` | () → num:timeMs |  | 同等 | `machine:system.getTime` |  | sameItemsKeepTheirShape |
| `fn:system.isJson` | (str:jsonString) → bool:isValid |  | 同等 | `machine:system.isJson` |  | sameItemsKeepTheirShape |
| `fn:system.loadProgram` | (str:programName) → val:chunk |  | 廃止 | — | 実行中にソースを読み込む機能は提供しない（隔離のため） | removedItemsGiveAReason |
| `fn:system.parseJson` | (str:jsonString) → table:data |  | 変更 | `machine:JSON.parse` | 言語の標準の JSON にした | changedItemsPointToDeclaredNames |
| `fn:system.print` | (str:message) |  | 変更 | `machine:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `fn:system.removeEventListener` | (str:eventName, str:callbackName) |  | 廃止 | — | 購読の解除は v1 にない（プログラムを止めると解除される）。代わり: 受けた関数の中で状態の変数を見て何もしない | removedItemsGiveAReason |
| `fn:system.setInterval` | (str:callbackName, num:interval) → table:timerObj |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.setTimeout` | (str:callbackName, num:delay) → table:timerObj |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.sleep` | (num:millis) |  | 変更 | `machine:wait` | ミリ秒から tick にした。代わり: async の関数の中で await wait(ticks);（1 秒 = 20 tick） | changedItemsPointToDeclaredNames |
| `fn:system.startTimeout` | (num:delay, str:callbackName) → num:timerId |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.startTimer` | (num:interval, str:callbackName) → num:timerId |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.stopTimer` | (num:timerId) |  | 廃止 | — | 時間の単位を tick にし、繰り返しはループで書く。代わり: async の関数の中で while (true) { …; await wait(ticks); } と書く | removedItemsGiveAReason |
| `fn:system.toJson` | (table:data) → str:jsonString |  | 変更 | `machine:JSON.stringify` | 言語の標準の JSON にした | changedItemsPointToDeclaredNames |
| `fn:system.waitForChange` | (val:getter, num:timeout) → any:newValue |  | 廃止 | — | 待ち合わせはループで書く。代わり: while (!条件) { await wait(1); } | removedItemsGiveAReason |
| `fn:system.waitUntil` | (val:condition, num:timeout) → bool:success |  | 廃止 | — | 待ち合わせはループで書く。代わり: while (!条件) { await wait(1); } | removedItemsGiveAReason |
| `fn:table.insert` | (table:tbl, any:value) |  | 変更 | — | 配列の項目にした。代わり: list.push(value) | changedItemsPointToDeclaredNames |
| `fn:table.remove` | (table:tbl, num:index) → any:removedValue |  | 変更 | — | 配列の項目にした。代わり: list.pop()（途中を消すときは slice で作り直す） | changedItemsPointToDeclaredNames |
| `global:DEVICE` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `global:Direction` |  |  | 同等 | `machine:Direction` |  | globalNamesExistInTheHost |
| `global:_G` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:_VERSION` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:addEventListener` |  |  | 変更 | `machine:on` | イベントは on("名前", 型付きの関数) で受ける | changedItemsPointToDeclaredNames |
| `global:assert` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:bit32` |  |  | 変更 | — | ビット演算は int の演算子にした。代わり: & \| ^ ~ << >> | changedItemsPointToDeclaredNames |
| `global:collectgarbage` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:commands` |  |  | 同等 | `machine:commands` |  | globalNamesExistInTheHost |
| `global:coroutine` |  |  | 変更 | — | コルーチンは async と await にした。代わり: async の関数と await | changedItemsPointToDeclaredNames |
| `global:database` |  |  | 同等 | `machine:database` |  | globalNamesExistInTheHost |
| `global:debug` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:device` |  |  | 廃止 | — | 型の決まらない操作用の表を返す形をやめた。代わり: inventory・screen・speaker など各 API の関数に target を渡す | removedItemsGiveAReason |
| `global:dofile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:error` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:fs` |  |  | 同等 | `machine:fs` |  | globalNamesExistInTheHost |
| `global:getmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:http` |  |  | 同等 | `machine:http` |  | globalNamesExistInTheHost |
| `global:inventory` |  |  | 同等 | `machine:inventory` |  | globalNamesExistInTheHost |
| `global:io` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:ipairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:load` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadfile` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:loadstring` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:luajava` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:machine` |  |  | 同等 | `machine:machine` |  | globalNamesExistInTheHost |
| `global:math` |  |  | 変更 | `machine:Math` | 言語の標準の Math にした（名前は JS と同じ） | changedItemsPointToDeclaredNames |
| `global:net` |  |  | 同等 | `machine:net` |  | globalNamesExistInTheHost |
| `global:next` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:os` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:package` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:pairs` |  |  | 変更 | — | 表の反復は foreach にした。代わり: foreach (var item in list) { … } | changedItemsPointToDeclaredNames |
| `global:parallel` |  |  | 廃止 | — | 並びの待ち合わせは await で書く。代わり: Task を順に await する（同時に始めてから待つ） | removedItemsGiveAReason |
| `global:pcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
| `global:print` |  |  | 変更 | `machine:console.log` | 言語の標準の出力にした | changedItemsPointToDeclaredNames |
| `global:printer` |  |  | 同等 | `machine:printer` |  | globalNamesExistInTheHost |
| `global:probe` |  | `lunex:probe` | 同等 | `machine:probe` |  | globalNamesExistInTheHost |
| `global:rawequal` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawget` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawlen` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:rawset` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:removeEventListener` |  |  | 廃止 | — | 購読の解除は v1 にない（プログラムを止めると解除される）。代わり: 受けた関数の中で状態の変数を見て何もしない | removedItemsGiveAReason |
| `global:require` |  |  | 廃止 | — | 1 ファイルが 1 つのプログラム（ほかのファイルの読み込みは v1 にない） | removedItemsGiveAReason |
| `global:router` |  | `lunex:router` | 同等 | `machine:router` |  | globalNamesExistInTheHost |
| `global:rs` |  | `lunex:probe` | 同等 | `machine:rs` |  | globalNamesExistInTheHost |
| `global:screen` |  | `lunex:screen` | 同等 | `machine:screen` |  | globalNamesExistInTheHost |
| `global:select` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:setmetatable` |  |  | 廃止 | — | Lua の実行環境に固有（隔離のため提供しない） | removedItemsGiveAReason |
| `global:speaker` |  | `lunex:speaker` | 同等 | `machine:speaker` |  | globalNamesExistInTheHost |
| `global:storage` |  | `lunex:router` | 廃止 | — | 操作用の表を返す形をやめた（PL-6 で型付きの API として作り直す）。代わり: inventory の関数に target を渡す | removedItemsGiveAReason |
| `global:string` |  |  | 変更 | — | 文字列は型の項目で扱う。代わり: s.length・s.slice・s.split・s.indexOf など文字列の項目 | changedItemsPointToDeclaredNames |
| `global:sys_isRunning` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:sys_pollEvent` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:sys_runScheduler` |  |  | 廃止 | — | スケジューラの内部の名前 | removedItemsGiveAReason |
| `global:system` |  |  | 同等 | `machine:system` |  | globalNamesExistInTheHost |
| `global:table` |  |  | 変更 | — | 配列と Map で扱う。代わり: 配列（push・pop・join・slice）と Map<K, V> | changedItemsPointToDeclaredNames |
| `global:tonumber` |  |  | 変更 | — | 数への変換は JSON の境界で行う。代わり: JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り） | changedItemsPointToDeclaredNames |
| `global:tostring` |  |  | 変更 | — | 文字列への変換は書式で書く。代わり: $"{value}" か value.toString() | changedItemsPointToDeclaredNames |
| `global:type` |  |  | 廃止 | — | 型は宣言と検査で決まる。代わり: json の値は期待する型の変数に入れて確かめる | removedItemsGiveAReason |
| `global:unpack` |  |  | 廃止 | — | 多値は配列やオブジェクトで返す。代わり: 配列の添字 | removedItemsGiveAReason |
| `global:xpcall` |  |  | 廃止 | — | 例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）。代わり: 失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する | removedItemsGiveAReason |
