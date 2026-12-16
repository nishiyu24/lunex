# Lunex コンパイルブロック化 アーキテクチャ仕様書（Draft v1.0）

## 1. 概要・ビジョン

### 1.1 コアコンセプト
**「16×16×16 の空間でハードウェア（機能・外観）を組み、Lua と UI でソフトウェアを書き、1×1×1 の軽量ブロックへとコンパイル・圧縮する」**

- **着想元**: ComputerCraft（Lua による自由なプログラミング・自動化）
- **差別化軸**:
  1. 固定的なコンピュータブロックではなく、**プレイヤーが 16×16×16 以内で組んだ構造を 1 ブロックへ圧縮**する。
  2. 16×16×16 → 1×1×1 への圧縮により、**元の 1 ブロック ＝ 1 ピクセル（1/16 ブロック）** として外観ミニチュアがそのまま再現される。
  3. 用途に応じて **「① 柔軟な Lua 制御ブロック」** と **「② 設計・UI 固定化（軽量・量産）ブロック」** の 2 形態でコンパイルできる。
  4. Lunex 機能ブロックだけでなく、**バニラブロック・他 MOD のブロック／独自機械** もコンパイル対象に含める。

---

## 2. 現行アーキテクチャからの移行位置づけ

現在のコードベースでは、以下の仕組みがすでに「複数ブロックの機能を集約し 1 つの Lua VM で動かす」基盤を持っています。

- [MainframeScanner.java](src/main/java/com/nishiyu/lunex/machine/frame/MainframeScanner.java): 最大 `9x9x9` のマルチブロック探索と構成検証
- [MainframeCore.java](src/main/java/com/nishiyu/lunex/machine/frame/MainframeCore.java): `activeFeatures` / `activeApis` / `resourceProviders` / `CoreMachineServerLuaVM` の集約コア
- [MainframeComponentRegistry.java](src/main/java/com/nishiyu/lunex/machine/frame/MainframeComponentRegistry.java): ブロックごとの機能・API・容量・拡張（`IMainframeExtension`）定義
- [MainframeAdapterBlockEntity.java](src/main/java/com/nishiyu/lunex/common/block/MainframeAdapterBlockEntity.java): 外部ブロック（`Blocks.CRAFTER`, `Blocks.FURNACE` 等）の保持・変換機構

新設計では、**「ワールド上に常時マルチブロックを展開したまま維持する」方式を廃止し、「設計時のみ 16×16×16 を扱い、稼働時は 1 ブロックのコンパイル済みマシンとして動かす」方式へ移行**します。

---

## 3. ブロック体系の整理

### 3.1 残す機能ブロック（コンパイル部品 / 周辺インフラ）
コンパイルの核となる最小限の機能ブロック群と、空間・ネットワーク系の補助ブロックは維持・再整理する。

| 分類 | ブロック例（現行対応） | コンパイル時の役割 |
|---|---|---|
| コア系 | `SimpleMachine` / `MachineFrame` | 演算基盤・CPU枠・API上限やメモリ/スロット基盤の付与 |
| I/O ポート | `Probe` | 16×16×16 の外周配置から、圧縮後ブロックの **6面（Direction）Capability / Redstone** にマッピング |
| ストレージ | `Database` | アイテム・データ容量の静的加算（`Fold` 対象） |
| ネットワーク | `Router`, `LANCable` | コンパイル内部のネットワーク有効化（`Router`）、コンパイルブロック間の外部配線（`LANCable`） |
| 出力・UI | `Screen`, `Speaker` | コンパイル後ブロックの表面モニタ化・音声出力、`PortableScreen` / `ARGlasses` 連携 |
| コンパイル器 | **Basic Compiler（新規/昇格）** | ワールド上の実体構造をスキャンしコンパイルブロックを生成 |
| 設計空間端末 | **Advanced Compiler（新規）** | 仮想 16×16×16 空間での構築・テスト・編集・コンパイルを実行 |
| 完成品実体 | **Compiled Machine Block（新規）** | コンパイル後の 1×1×1 ブロック（Dynamic / Sealed 両対応） |
| 独立・別枠 | `BioPrinter`, `Camera` 等 | バイオ錬成（自律・Lua制御モブ）や空間監視など、カスタムマシンの1ブロック圧縮とは別軸で連携する2本目の柱・周辺機能として保持 |

> **Note**: 既存の独立機能ブロック（例: `Printer` 等）も、機能ブロック部品として組み込めるようにしつつ、プレイヤーが同等の機能をコンパイルブロックとして自作・代替できる設計を目指す。

### 3.2 廃止・統合対象とした要素
- **化学要素（`chemistry` パッケージ / インク・DNA解析データパック）**:
  - コンパイルブロック化アーキテクチャでは不要なため廃止・削除済み。
  - `ARGlasses` はアイテムの DNA 解析ツールチップ用途を廃し、`PortableScreen` / コンパイル済みマシンの UI・オーバーレイ連携用途に専念する。
- **機械式タートル（`TurtleBot` 系一式）［P0 で廃止・削除済み → BioMob へ統合］**:
  - MOD の構成を **「バイオ錬成（`BioMob`）」＋「カスタムマシン（コンパイルブロック）」の 2 柱** に集約するため、独立ブロックとしての `TurtleBot`（`TurtleBotBlock` / `TurtleCore` / `TurtleServerLuaVM` / `TurtleBotScreen`・`TurtleSettingsScreen` 等）は **削除した**（移植内容は [§10.5 P0](#p0) の到達点を参照）。
  - 機能・資産は廃棄せず、`CustomBioMobEntity` / `EntityServerLuaVM`（`mechanical`＝Lua Control ビヘイビア）側へ移植・統合する。
    - **タートル相当 API の移植**: グリッド・方向指定での採掘（`dig`）・設置（`place`）・1マス単位の精密移動／回転、スロット指定インベントリ操作、およびカスタムマシン（`net` / `storage` 等）との連携機能を `MobEntityAPI` 等へ移植・拡張する。
    - **モデル・外観の移植**: 既存のタートル用モデル／テクスチャ資産を `CustomBioMobEntity` 側のモデル選択肢（`shapeshifter` や機械系構成時の外観プリセット等）として移植・再利用する。

---

## 4. コンパイルワークフロー（Tier 設計）

Basic と Advanced でコンパイルパイプラインを分断せず、共通の中間データ **`MachineBlueprint`** を介して一本化する。

```text
[Basic: 実世界スキャン] ──┐
                          ├──▶ MachineBlueprint (最大 16×16×16)
[Advanced: 仮想空間編集] ─┘            │
                                       ▼ (機能畳み込み + メッシュ生成 + Lua/UIパッケージング)
                             CompiledMachineSpec
                              ├── モード①: Dynamic Block（開発・柔軟型）
                              └── モード②: Sealed Block （固定・軽量量産型）
```

### 4.1 Basic コンパイラ（実世界建築方式）
- **前提**: 序盤〜中盤の標準手段。プレイヤーはワールド上の空き地に最大 `16×16×16` のマシンを実際に積み上げる。
- **範囲指定**:
  - コアまたは Basic Compiler を起点とし、接続範囲（BFS）またはバウンディング指定マーカーで `16×16×16` 以内の領域を確定する。
- **コンパイル動作**:
  1. 範囲内のブロック・向き・必要な BlockEntity データ（インベントリ・NBT 等）をスキャンして `MachineBlueprint` を生成。
  2. 元のワールド領域のブロックをすべて回収/消去し、同位置（またはコンパイラ出力スロット）に **Compiled Machine** を生成。
- **デコンパイル（再展開）**:
  - ワールド上に `16×16×16` の空き空間がある場所でデコンパイルを実行すると、元のブロック群をワールドに再配置して修正できる。

### 4.2 Advanced コンパイラ（仮想空間方式）
- **前提**: 中盤〜終盤の上位手段。ワールドを汚さず高速に設計・検証・量産できる。
- **編集方式**:
  - 専用の仮想 `16×16×16` 空間（専用編集UI / ホログラムプレビュー空間、または編集用プライベート空間）でブロックを配置・コピー・ミラー・レイヤー表示編集できる。
  - サバイバル時はプレイヤーインベントリ／連携ストレージから必要資材を消費（デコンパイル・解体時は資材返却）。
- **互換性**:
  - Basic で作った `MachineBlueprint` を読み込んで Advanced 上で改造し、再コンパイルすることが可能。

---

## 5. 他 MOD・外部ブロックの 3 層ハイブリッド処理

「Lunex 機能ブロック＋バニラ＋他 MOD の独自機械」をすべて扱いつつ軽量化を両立するため、コンパイル時に各ブロックを **3つのレイヤー** に自動分類する。

### Layer A: 静的畳み込み（Static Folding）対象
- **対象**: Lunex 機能ブロック、`MainframeComponentRegistry`（およびデータパック/JSON）に登録されたバニラ・連携ブロック（`Furnace`, `Crafter`, `Chest` 等）。
- **コンパイル処理**:
  - 個別の `BlockEntity` を破棄し、機能・容量・並列度などの数値パラメータへ統合する。
  - 例: かまど×8 → `smeltParallel = 8`、`Database`×4 → `itemCapacity = 12000`。
  - 稼働中の `BlockEntity` 数は **0（親1個のみ）**。

### Layer B: 外装・装飾・静的特性ブロック
- **対象**: 機能未登録のバニラ建材、他 MOD の装飾・構造ブロック全般。
- **コンパイル処理**:
  - ロジックや tick 処理は一切持たせない。
  - **1/16 ミニチュア外観メッシュ** として焼き込み、必要に応じてブロックタグ等から軽量な静的補正（耐爆性・耐熱・構造強度など）のみを算出する。
  - 稼働時負荷は **完全ゼロ**。

### Layer C: 他 MOD の独自機械（コンパイル時プロファイル → 本番データシミュレーション）
- **対象**: 独自の `BlockEntity` や特殊ロジック（例: Mekanism、Create、Thermal 等の加工機・変換ライン）を持ち、Layer A に登録されていない他 MOD ブロック。
- **基本方針（稼働時ディメンション負荷ゼロ）**:
  - 本番稼働中に非表示ディメンションで他 MOD の `BlockEntity` を常時 tick させると CPU 負荷・チャンク負荷が残るため、**本番稼働時は一切ディメンションを使わず、純粋なデータシミュレーション（入力→平均処理時間・エネルギー消費→出力）のみで実行する**。
- **コンパイル前プロファイル手順（検証サンドボックス方式）**:
  1. **理想状態での隔離検証**: コンパイル時（またはテスト検証フェーズ）にのみ、専用の非表示検証ディメンション（例: `lunex:sandbox`）へ対象構成（単体機械、または複数の他 MOD 機械を含む `16×16×16` ライン全体）を一時展開する。
  2. **ブラックボックス実測プロファイル**:
     - 外周の入出力境界（`Probe` 等）にサンプル入力（Item / Fluid / Energy）を与え、内部機械を実レベル上で安全に動作させる。
     - 内部で他 MOD 独自のエネルギー・気体・回転力などが動いていても、外周境界から観測した **「入力条件 → 平均所要 tick ・平均消費エネルギー → 出力期待値／確率」** を抽出して `BehaviorProfile`（変換テーブル）を生成する。
     - タイミングが揺らぐ機械については、**MOD 側定義テーブルを優先しつつ、未定義機械は複数回計測の平均値に丸めて安定化**する。
  3. **破棄とキャッシュ**:
     - プロファイル完了と同時に検証ディメンション内のブロック・在庫・出力物はすべて破棄（ドライラン隔離によりアイテム増殖を防止）し、学習した `BehaviorProfile` のみを `CompiledMachineSpec` へ焼き込む。
     - 一度生成したプロファイルはキャッシュし、同一機械の再コンパイル時の待ち時間を短縮する。
- **プロファイル対象外の線引き**:
  - 周囲の地形採掘（Quarry 等）やワールド上のエンティティへ直接作用する機械はデータ化対象外とし、コンパイルブロックの外に配置して `Probe`（6 面 I/O）経由で Lua から制御する。
  - データパック / JSON で `RecipeType` や挙動テーブルを直接定義できる機械については、実測プロファイルをスキップして即座にデータシミュレーションへ変換できる経路も用意する。

---

## 6. コンパイル時の 2 つの出力モード（① 柔軟制御 vs ② 固定化）

同じ `MachineBlueprint` から、用途に応じて以下の 2 モードを選択してコンパイルできる。

### ① 柔軟制御ブロック（Dynamic Mode）
- **位置づけ**: 開発機・試作機・動的にコードを変えたい汎用マシン（従来の ComputerCraft 相当）。
- **特徴**:
  - `CoreMachineServerLuaVM`（LuaJ）とフル API・対話ターミナル・Monaco エディタ連携・HTML/CSS 動的 UI をそのまま保持。
  - コンパイル後も Lua スクリプトや UI の書き換え・ホットリロード・デバッグ出力が可能。
- **コスト**: 各ブロックごとに独立した Lua ランタイム／対話機能を持つため、大量配置時は相応のメモリ・CPU コストがかかる。

### ② 設計・UI 固定化ブロック（Sealed / Baked Mode）
- **位置づけ**: ユーザーが完成させた「ハード構成 ＋ Lua ロジック ＋ UI 設計」を焼き固めた **完成品・量産用カスタムブロック**。
- **ロック仕様**:
  - Lua コードおよび UI テンプレートの編集を禁止（封印）し、名前・アイコン・説明文を設定した 1 つの完成品マシンとして出力する。
  - 中身を書き換えたい場合は、別途 `MachineBlueprint` へ戻すか Advanced 空間で再ビルド・再封印する。
- **軽量化メカニズム**:
  1. **IDE / 対話機能の完全削除**:
     - 常駐インタプリタ用スレッド（`interpreterThread`）、`commandQueue`、`suggestions` 構築、`terminalLog` 履歴、WebSocket/エディタ同期を一切生成しない。
  2. **定義共有（Flyweight パターン）**:
     - 同一の設計ハッシュ（`specId`）を持つ量産ブロックがワールドに何十個あっても、**コンパイル済み Lua チャンク（`Prototype`）・UI テンプレート・3D ボクセルメッシュは 1 つだけ共有**する。
     - 各ブロック実体が保持するのは「個体状態データ（インベントリ・エネルギー・最小限の状態変数）」のみ。
  3. **完全イベント駆動（Event-Driven Sleep）**:
     - ポーリングループを排除し、**外部 I/O 変化・Redstone 変化・タイマー・UI 操作** のイベント発生時のみ共有 Virtual Thread プールからディスパッチして処理を実行する（待機中の CPU 負荷ゼロ）。
     - 将来的に「単純な I/O ルール／タイマー変換」のみのロジックは Lua VM を起動せず Java 側の静的イベントテーブル（IR）へ AOT 変換できるように拡張可能な設計にする。
  4. **UI 差分バインディング**:
     - UI（HTML/CSS）をコンパイル時に事前パースし、開いた際はテンプレートを再送せず **状態変数（バインド値）の差分のみ同期** する。

---

## 7. 6面 I/O と周辺機器マッピング

`16×16×16` 空間の外周 6 面（`NORTH`, `SOUTH`, `EAST`, `WEST`, `UP`, `DOWN`）と、圧縮後 1×1×1 ブロックの 6 面を 1:1 で対応付ける。

- **入力・出力（Item / Fluid / Energy / Redstone）**:
  - 外周面に接して配置された `Probe`（および入出力設定）が、圧縮後ブロックの対応 `Direction` の NeoForge Capability（`IItemHandler`, `IFluidHandler`, `IEnergyStorage`）および Redstone 出力として公開される。
  - 同一面に複数ポートを置いた場合はフィルタ／チャンネルで区別、または統合処理する。
- **スクリーン面（Screen）**:
  - 外周面に `Screen` を配置した場合、圧縮後ブロックの該当面（または正面）に簡易レンダリングされるほか、ブロック右クリックで専用 UI が開く。

---

## 8. クライアント描画仕様（1/16 ミニチュア最適化）

- **スケール**: `16×16×16` の各ブロックを `1/16` サイズ（`0.0625` ブロック）のボクセルとして 1×1×1 空間内に配置する。
- **軽量化施策**:
  1. **露出面カリング**: コンパイル時に隣接ブロックで完全に隠れている面を除外（中身の詰まった 4,096 ブロックでも外殻のみの面データに圧縮）。
  2. **クライアント側メッシュキャッシュ**: `specId` ごとに頂点データ / ベイク済みモデルを 1 度だけ構築してキャッシュし、毎フレームの再走査を行わない。
  3. **動的変化**: 稼働中ランプ・簡易プログレス・前面スクリーン面など動的表現が必要な要素だけを軽量オーバーレイで描画する。

---

## 9. コアデータ構造案

| モデル | 主な責務 | 保持内容 |
|---|---|---|
| `MachineBlueprint` | 設計図（未圧縮） | 16×16×16 パレット＋ブロックID配列、向き、一部NBT、メタ情報（作成者・名前） |
| `BehaviorProfile` | 抽出済み挙動モデル | 境界入出力ごとの変換レシピ、平均所要 tick、平均エネルギー/液体消費、出力確率（定義テーブルまたは検証プロファイルにより生成） |
| `CompiledMachineSpec` | コンパイル済み定義（共有可） | `specId`（ハッシュ）、モード（`DYNAMIC` / `SEALED`）、`activeFeatures` / `activeApis`、畳み込み能力値（容量・並列数等）、`BehaviorProfile` 群、6面I/Oマップ、露出面メッシュデータ、固定Luaチャンク/UIテンプレート（Sealed時） |
| `CompiledMachineBlockEntity` | ワールド上の実体（1ブロック） | `specId` 参照、個体インベントリ/エネルギー/シミュレーション進行タイマー、状態変数、`CoreMachineServerLuaVM`（Dynamic時のみ）または軽量イベントランナー（Sealed時） |

---

## 10. 段階的実装ロードマップ（計画正本）

**更新日 2026-12-17**　対象は Lunex 本体（`src/main`・`src/main/resources`・`src/enderframe-parked`）。コンパイルブロック化アーキテクチャの実装完了までを扱う。

[現在地](#plan-status) ｜ [現状監査と設計決定](#plan-audit) ｜ [優先順位表](#plan-roadmap) ｜ [各段の詳細](#plan-phases) ｜ [検証と完了判定](#plan-gates) ｜ [運用ルール](#plan-rules)

<a id="plan-status"></a>

### 10.0 現在地

**目標は MOD 全体の軸を「`bio`（自律・Lua 制御モブ）」＋「`machine`（16×16×16 → 1×1×1 コンパイルブロック）」の 2 本柱へ集約し、柔軟な開発（Dynamic）と超軽量な量産（Sealed）・他 MOD 連携（Layer C）を両立すること。**

**[P0](#p0)（`TurtleBot` の BioMob 統合・廃止）・[P1](#p1)（`common` / `bio` / `machine` / `lua` / `api` / `network` の大枠パッケージ整理・レジストリ分割）・[PB](#pb)（BioMob の安定化・軽量化）・[PX](#px)（Lua API・Bio・Lua DSL の拡張基盤＝宣言台帳とレジストリ）・[PT](#pt)（BioMob の AI をビヘイビアツリーへ作り直す）は完了。次は [PE](#pe)**（イベント駆動の AI と、種類ごとに共有する AI 定義）。その後 [P2](#p2)（データ基盤と Basic コンパイル）・[P3](#p3)〜[P5](#p5) でコンパイルブロック化を段階実装する。P2 以降で追加する Lua API・イベント・VM 種別は、PX の宣言台帳へ「宣言＋登録 1 行」で足す（[§10.5 PX の追加手順](#px-howto)）。

| 項目 | 2026-12-17 時点 |
| --- | --- |
| 完了済み | 化学要素（`chemistry` パッケージ / DNA 解析）の削除、Enderframe 依存 UI の切り離し退避（`src/enderframe-parked/`）、コンパイル仕様書 Draft v1.0 策定、**P0: `TurtleBot` の BioMob 統合・削除**、テスト基盤（JUnit 単体テスト＋GameTest）の導入、**P1: 6 大枠パッケージへの再編と `common/registry/` へのレジストリ分割**、**PB: BioMob の動作不能・クラッシュ・VM の停止漏れの解消、スレッド境界の整理、探索の分割**（全 20 ビヘイビアの生成・保存/読込・連続稼働を GameTest で常時検証）、**PX: 7 つのカスタムレジストリ（宣言台帳）への移行と旧登録経路の削除**（GameTest 用 MOD からの 6 種類の拡張宣言で、アドオン経路を常時検証）、**PT: BioMob の AI をビヘイビアツリー（`lunex:bt_node`・`bt` Lua API・木のエディタ）へ作り直し、Goal 方式を削除**（目標の動作 19 シナリオと全 20 ビヘイビアを GameTest で常時検証） |
| 現在の課題 | マシン側の `MainframeScanner`（`9×9×9`・未登録ブロック拒否）と常時マルチブロック描画が、コンパイル（`16×16×16` → 1×1×1）の前提と合わない。BioMob の spark による前後計測と、PT の実機確認（`runClient`）は未実施（[PB](#pb)・[PT の未実施項目](#pt)）。Entity VM の純 Lua 無限ループと、メインスレッドを経由しない一部の同期 API は P3 で扱う。BioMob の AI は毎 tick 全モブの木を評価し、Lua の AI はモブごとに VM を持ち、値を `store` / `key` の文字列で受け渡す（どんなモブでも作れ、数がいても軽い、という目標に合わない。[PE](#pe) で作り直す） |
| 次の着手 | **[PE](#pe)**: 感覚のイベント化・行動のタスク化・イベント駆動の木・種類ごとに共有する Lua の AI 定義。設計は [§10.5 PE](#pe) |
| 続く順 | ~~[P0](#p0)~~ → ~~[P1](#p1)~~ → ~~[PB](#pb)~~ → ~~[PX](#px)~~ → ~~[PT](#pt)~~ → **[PE](#pe)** → [P2](#p2) → [P3](#p3) → [P4](#p4) → [P5](#p5) |

---

<a id="plan-audit"></a>

### 10.1 現状監査と設計決定

#### 現状のコードベース監査

| 優先度・担当 | 対象・現状 | 問題と対処方針 |
| --- | --- | --- |
| ~~**P0**~~ [P0](#p0)（解消） | ~~`TurtleBotBlock` / `TurtleBotBlockEntity` / `TurtleCore` / `TurtleServerLuaVM` / `TurtleAPI` / `menu/turtle/*` / `TurtleBotRenderer` / `turtle_ide.html` 等~~ | 2026-12-16 解消。機能は `CustomBioMobEntity`＋`bio/entity/grid/`（`MobGridController` ほか）と `mob` Lua API へ移植し、一式を削除した |
| ~~**P0**~~ [P1](#p1)（解消） | ~~`Lunex.java`（全 `DeferredRegister` 集中）・`block/`・`blockentity/`・`menu/`・`program/`・`api/`・`mcnet/`~~ | 2026-12-16 解消。6 大枠へ再編し、登録は `common/registry/` へ分割した（`PackageLayoutTest` で常時検証） |
| ~~**P0**~~ [PB](#pb)（解消） | ~~`CustomBehaviorRegistry`・`MobGoalRegistry`・`DynamicComponentGoal`（AI 定義）~~ | 2026-12-16 解消（未登録 Goal 4 種を実装、部品名・引数を整合、無言フォールバックを廃止。`GoalComponentIntegrityTest`・`BioMobBehaviorGameTests` で常時検証）。旧状況: 未登録 Goal 4 種を `Objects.requireNonNull` で取得して NPE（生成・ワールド読込が失敗）。プリセット Goal が参照する部品名 14 種が実在せず黙って捨てられ、常時 `canUse` 真の Goal が MOVE/LOOK を占有して他の AI が動かない。必須引数欠落で毎 tick 例外ログ。→ 部品名・引数の整合と、無言フォールバックの廃止（決定 LH） |
| ~~**P0**~~ [PB](#pb)（解消） | ~~`EntityServerLuaVM`・`EntitySystemAPI`・`CustomBioMobEntity#remove`~~ | 2026-12-16 解消（除去・アンロードで VM・タイマーを停止、待機を中断、自動再開はワールド参加後に 1 回）。旧状況: モブの除去・アンロード・ディメンション移動で VM を停止せず、VM/タイマースレッドが残る。`executeInMainThreadSync` はタイムアウトなしで待つため永久待機する。再読込のたびに VM が自動起動して重複する。→ VM 寿命をホストと一致させる（決定 LI） |
| ~~**P1**~~ [PB](#pb)（解消） | ~~`EntityServerLuaVM`（`print`・エラー処理）・`DynamicComponentGoal`（`LuaTable` 保持）~~ | 2026-12-16 解消（`GoalDefinition` の不変スナップショットと VM の通知キュー）。旧状況: Lua スレッドが `getPersistentData()` を直接書き、メインスレッドが Lua の `LuaTable` を毎 tick 読む。→ 不変データとキューによる受け渡しへ（決定 LG） |
| ~~**P1**~~ [PB](#pb)（解消） | ~~`GoalConditions`・`GoalActions`・`MobFakePlayerContext`・`GeckoRendererHelper`~~ | 2026-12-16 解消（`BlockSearch` による分割探索、ID の参照比較、FakePlayer の固定 UUID、アニメーション状態の解放）。旧状況: 最大約 27 万ブロックの探索、毎 tick の `ResourceLocation.parse`・文字列連結、FakePlayer の蓄積、クライアント側アニメーション状態のリーク。→ 引数の事前解析・探索の分割と上限・参照の解放 |
| ~~**P0**~~ [PX](#px)（解消） | ~~`IMainframeAPI.LuaAPIRegistry`・`MainframeComponentData#addLuaAPI`~~ | 2026-12-16 解消（PX-0 のゲーム内確認で、マシン VM には `system` / `Direction` / `DEVICE` しか存在しないことを確認。PX-2 で Lua モジュール台帳から注入）。旧状況: `addLuaAPI` の呼び出しがコード全体にも git 履歴にもなく、`LuaAPIRegistry` は空のまま。マシン VM の `IMainframeAPI` 実装 14 種（`fs`・`net`・`inventory` 等）がグローバルへ登録される経路が静的には見当たらない（ゲーム内確認が必要）。→ Lua モジュール台帳へ一本化（決定 LJ） |
| ~~**P1**~~ [PX](#px)（解消） | ~~`APIRegistry`（`MachineAPIRegistry` / `EntityAPIRegistry`）・`ServerLuaVM.BASE_SYSTEM_GLOBALS`・`EntityServerLuaVM.SYSTEM_GLOBALS`・`MainframeConstants.API_*`・`ClientScriptManager#injectAPI`~~ | 2026-12-16 解消（`LuaBinder`・`EditorCatalog` が台帳から派生）。旧状況: VM への注入、エディタ補完、予約グローバル名、API 名定数を別々に手書きしている。`registerAPI` は `ServerLuaVM` と `EntityServerLuaVM` にコピーが 2 つある。VM 種別は `vmId` の接頭辞文字列（`biomob_` 等）で判定している。→ 宣言から派生させる（決定 LJ） |
| ~~**P1**~~ [PX](#px)（解消） | ~~Lua イベント（`triggerEvent("…")` の文字列リテラル）~~ | 2026-12-16 解消（`LuaEventSpec` の宣言定数から `fire`。`on_hurt` と `"hurt"` リスナーの両方が呼ばれる）。旧状況: Java は `"hurt"` を発火するが予約名は `on_hurt` で、ユーザーの `on_hurt` は呼ばれない。Entity VM の `on_tick` / `on_reach_target` はどこからも発火されない。エディタは Entity VM にもマシン用の `on_redstone` / `on_item_in` を補完する。→ イベント台帳（決定 LJ） |
| ~~**P1**~~ [PX](#px)（解消） | ~~`CustomBehaviorRegistry`（`int id`＋`1 << id` ビットマスク）・`TraitRegistry`（リスト添字が ID）・`AITab` のマジックナンバー `19`~~ | 2026-12-16 解消（`ResourceLocation` ID。旧 int 配列は `LegacyBioIds` で読み替え）。旧状況: ID が並び順・番号に依存し、BioPrinter の NBT（`SelectedBehaviors` / `SelectedTraits` の int 配列）に保存される。特性を途中に挿入すると保存済みの選択がずれる。ビヘイビアは 32 個が上限。→ `ResourceLocation` の安定 ID（決定 LK） |
| ~~**P1**~~ [PX](#px)（解消） | ~~`MobTraitManager`（37 個の boolean フラグ）・`CustomBioMobEntity`（19 箇所）・`MobInteractHandler`（6 箇所）~~ | 2026-12-16 解消（`TraitSpec` のフック）。旧状況: 特性の定義（`ModTraits`）はステータス補正だけを持ち、振る舞いは別ファイルの if 文に散らばる。振る舞いを持つ特性を 1 つ足すのに 4〜5 ファイルを触る。→ 特性フックを定義と同居させる（決定 LL） |
| ~~**P1**~~ [PX](#px)（解消） | ~~`MobGoalRegistry`（部品名を文字列で参照する Builder）・`GoalComponentRegistry`（`"str:name"` 文字列の引数定義＋`defaults`）・`AppearancePresets`＋`CustomBioMobRenderer` の if 連鎖~~ | 2026-12-16 解消（`GoalComponentSpec` / `GoalPresetSpec` / `AppearanceSpec`。誤りは呼び出し時の `LuaError` と起動時検証）。旧状況: プリセットが部品を文字列で参照するため、名前のずれ（PB で判明した 14 種）をコンパイル時には検出できない（PB で構築時の WARN と `GoalComponentIntegrityTest` による検出までは入れた）。`buildGoal` の誤りは呼び出し元へ返らず、WARN と常に偽の条件になる。→ 型付き宣言と構築時検証（決定 LL） |
| ~~**P0**~~ [PT](#pt)（解消） | ~~`DynamicComponentGoal`・`GoalPresets`・`BehaviorGoals`・`CustomBioMobEntity#targetEntity` / `#targetPos` / `#aiBlackboard`・Web のノードエディタ（`node-editor.js` の状態遷移図）~~ | 2026-12-16 解消（ビヘイビアツリー。`BehaviorScenarioGameTests`・`BehaviorTreeGameTests`・`PackageLayoutTest` で常時検証）。旧状況: PX の実機確認（2026-12-16）で判明。AI はバニラの Goal の奪い合いで動き、①ターゲット欄がモブに 1 つで全 Goal が共有するため取り合いになる、②アクションが成功・失敗・実行中を返さず順序を条件の推測で組む、③割り込まれると進み具合が消える、④状態遷移を `state_*` 文字列キーで手組みする、⑤ビヘイビアの優先度が BioPrinter で選んだ順になる。PX で個別に直したが構造が原因のため、ビヘイビアツリーへ作り直す（決定 LM） |
| **P0** [PE](#pe) | `MobBrain`（全モブの木を毎 tick 根から評価）・Lua の `bt`（`store` / `key` の文字列による受け渡し、葉は Java だけ）・Lua で動くモブの 1 体 1 VM・`mob.getBlackboard` などの同期の問い合わせ・経路計算（上限なし） | 2026-12-17 に判明（PT の実機確認と設計の見直し）。何もしていないモブにも毎 tick コストがかかり、Lua では変数・関数で条件を書けず、同じ AI のモブが増えるほど VM が増える。重い tick の原因は経路計算。→ 判断のイベント駆動化・種類ごとに共有する AI 定義・経路の予算（決定 LN） |
| **P2** [P3](#p3) | `EntityServerLuaVM`（1 モブ 1 Virtual Thread＋30ms ポーリング・実時間基準のスケジューラ）・`MobEntityAPI` の同期 API（`getEnergy` など一部はメインスレッドを経由せず Lua スレッドから読む） | PB ではリーク・停止漏れのみ解消した。tick 駆動のランナーへの移行は Sealed ランナーと共通基盤化して P3 で行う。メインスレッドを経由しない純 Lua の無限ループ（`while true do end`）はスレッド割り込みでは止まらず、モブ除去後も CPU を使い続ける（命令数予算で止める仕組みが必要。P3 で解消） |
| **P1** [P2](#p2) | `MainframeScanner`（`9×9×9` 上限・未登録ブロック拒否）・`MachineFrameRenderer`（常時マルチブロック描画） | コンパイル時の `16×16×16` スキャンと `MachineBlueprint` / `CompiledMachineSpec` 化、Layer B 装飾許容、1/16 ミニチュア露出面カリング描画へ置換する |
| **P1** [P3](#p3) | `CoreMachineServerLuaVM`（常時 `interpreterThread`・`commandQueue`・WebSocket 同期）＋ `ProbeBlockEntity` / `MainframeCapabilityHandler` | Dynamic 用と別に、共有 Flyweight＋イベント駆動＋対話機能ゼロの Sealed ランナーを新設し、6面 Probe Capability へ接続する |
| **P2** [P5](#p5) | `MainframeAdapterBlockEntity`（外部ブロックのワールド保持） | 本番稼働でのワールド/別ディメンション常時 tick 負荷をなくすため、検証サンドボックス実測（`BehaviorProfile`）＋純データシミュレーションへ移行し縮退する |

#### 設計決定

| 決定 | 守る契約 | 適用先 |
| :--- | :--- | :--- |
| **LA** | 2本柱集約の先行完了: `TurtleBot` の統合・廃止を最優先で完結させ、不要ファイルを次段のディレクトリ移動対象に持ち込まない | P0 |
| **LB** | 大枠モジュール分割: パッケージは **`common` / `bio` / `machine` / `lua` / `api` / `network`** の 6 領域を大枠とし、初期段階から過度な細分化を行わない。全レジストリは `common/registry/` へ分離する | P1・全段 |
| **LC** | 単一中間表現の一本化: Basic（実世界スキャン）と Advanced（仮想空間）のパイプラインを分断せず、共通の `MachineBlueprint` → `CompiledMachineSpec` を通す | P2〜P4 |
| **LD** | 本番ディメンション負荷ゼロ: Layer C（他 MOD 独自機械）はコンパイル時の検証空間 `lunex:sandbox` でのみ実測して即破棄し、本番時は `BehaviorProfile` に基づくデータシミュレーションのみで実行する | P5 |
| **LE** | Sealed モードの軽量不変性: `specId` ハッシュ単位で Lua `Prototype`・事前パース UI・3D メッシュを Flyweight 共有し、`interpreterThread`・対話ログ・ポーリングを持たずイベント駆動のみで動作させる | P3 |
| **LF** | 新経路切替と旧経路削除の同時実施: 移行完了した旧ブロック・旧レンダラ・退避コードを残置せず、対象段の完了条件として削除まで完結させる | P0・P1・P3 |
| **LG** | Lua スレッドとワールドの分離: Lua 実行スレッドは Entity・World・NBT に直接触れず、メインスレッドとの受け渡しは不変データとキューに限る。メインスレッドは Lua 側の `LuaTable`・関数を保持・評価しない | PB・P3 |
| **LH** | 無言フォールバックの禁止: 未登録の Goal 名・AI 部品名・必須引数の欠落は、黙って捨てたり NPE で落としたりせず、警告ログと自動テストで検出する。Lua から渡された誤りは呼び出し時に `LuaError`（部品名・引数名入り）で呼び出し元へ返し、宣言どうしの参照の誤りは起動時に `DeclarationLedger` で検出する（開発環境では起動を止める） | PB・PX・全段 |
| **LI** | VM の寿命はホストと一致: Entity / BlockEntity の除去・アンロードで、VM・タイマー・待機中のメインスレッド呼び出しを必ず停止・解放する。再起動はワールド参加後に 1 回だけ行う | PB・P3 |
| **LJ** | 宣言台帳の一本化: 拡張点（Lua モジュール・Lua イベント・特性・ビヘイビア・BT ノード・外観。PT までは Goal 部品・Goal プリセット）は、1 つの宣言（Spec）を 1 つのレジストリへ登録するだけで追加できるようにする。VM への注入、予約グローバル名、エディタ補完、印刷機 UI、翻訳、整合テストはすべてレジストリから派生させ、手書きの一覧を持たない | PX・P2 以降の全段 |
| **LK** | 安定 ID: 宣言の ID は `ResourceLocation`（`lunex:vitality` 等）とし、リスト添字・連番・ビットマスクを ID として保存・送信しない。旧形式の保存データは固定の対応表で読み替える | PX・全段 |
| **LM** | BioMob の AI はビヘイビアツリー: 1 体に 1 つの木をメインスレッドで tick し、ノードは毎 tick 成功・失敗・実行中を返す。行動間の値の受け渡しは名前付きの黒板で行い、共有のターゲット欄・`state_*` キー・バニラ Goal の奪い合いを使わない。ビヘイビアは宣言した段（生存・戦闘・作業・追従・待機）へ部分木として差し込み、選択順で優先度を変えない。葉（条件・行動）は Java で宣言し、Lua は木の組み立てと黒板の読み書きだけを行う（Lua の葉は P3 の tick 駆動ランナーの後） | PT・以降の全段（[PE](#pe) の完了時に LN で置き換える） |
| **LN** | BioMob の AI はイベント駆動（[PE](#pe) で導入。2026-12-17 合意）: 判断（木の評価）は感覚のイベント・行動の完了・タイマーが来たときだけ行い、毎 tick 評価しない。毎 tick 動くのは実行中の行動だけ。Lua の AI は種類ごとに 1 つ共有する AI 定義（VM は定義ごとに 1 つ）で書き、値は Lua の変数、条件は Lua の関数とする（`store` / `key` の文字列による受け渡しを Lua に見せない）。Lua の判断は Lua スレッドで行い、メインスレッドとは 1 tick に 1 回、不変のイベントと命令の束で受け渡す（1 tick の遅れを許容。決定 LG を保つ）。時間の精度が要る技は Java の行動（`lunex:skill`）として宣言する。経路計算は 1 tick の予算内で行う | PE・以降の全段 |
| **LL** | 宣言と振る舞いの同居・構築時検証: 特性の効果は特性の宣言にフックとして持たせ、別ファイルの分岐に散らさない。BT ノード（PT までは Goal 部品・プリセット）・Lua DSL の引数は型付きスキーマで宣言し、構築時（`bt.*` / `mob.setTree` 呼び出し時・起動時）に検証する。実行時（毎 tick）に文字列を解釈しない | PX・PB |

---

<a id="plan-roadmap"></a>

### 10.2 完了済みフェーズ要約

| 段 | 内容・主な成果 | 備考 |
| :--- | :--- | :--- |
| **Pre-0a** | 化学要素（`chemistry` パッケージ・インク・DNA 解析データパック）の廃止・削除、`ARGlasses` の役割整理 | 完了 |
| **Pre-0b** | Enderframe 依存 UI コードの切り離しと `src/enderframe-parked/` への退避（本体ビルドの独立化） | 完了 |
| **P0** | `TurtleBot` 一式を BioMob（`mechanical`）へ統合・削除。グリッド移動/旋回/採掘/設置・スロット操作・稼働エネルギー（FE/燃料）・`turtle` 外観プリセット・UI を移植。テスト基盤（JUnit＋GameTest）導入 | 完了（2026-12-16）。詳細は [§10.5 P0](#p0) |
| **P1** | 全 203 クラスを `common` / `bio` / `machine` / `lua` / `api` / `network` の 6 大枠へ移動、`Lunex.java` の登録群を `common/registry/` の 9 クラスへ分割、命名不統一（`menu/BioEntity`・`menu/utiles`）を解消。挙動不変をスナップショットテストで保証 | 完了（2026-12-16）。詳細は [§10.5 P1](#p1) |
| **PB** | 未登録 Goal 4 種の実装・部品名の整合・VM 寿命のホスト一致・スレッド境界の整理・ブロック探索の分割 | 完了（2026-12-16。spark 計測のみ未実施）。詳細は [§10.5 PB](#pb) |
| **PX** | Lua モジュール・Lua イベント・特性・ビヘイビア・Goal 部品・Goal プリセット・外観を 7 つの NeoForge カスタムレジストリ（宣言台帳）へ移し、VM 注入・予約名・エディタ補完・BioPrinter UI・翻訳を宣言から派生。旧登録経路 7 クラスを削除。ID を `ResourceLocation` 化し旧 NBT を読み替え | 完了（2026-12-16）。詳細は [§10.5 PX](#px) |
| **PT** | BioMob の AI を 1 体 1 つのビヘイビアツリーへ作り直し（中核・葉 43 種・組み立て/修飾 12 種・黒板・段）、20 ビヘイビアを段付きの部分木で再宣言。`bt` Lua API・`mob.setTree` ほか、木のエディタ、実行中の枝の表示。Goal 部品・プリセット・旧 Lua API・共有ターゲット欄・状態遷移図エディタを削除 | 完了（2026-12-16。実機確認のみ未実施）。詳細は [§10.5 PT](#pt) |

### 10.3 残作業の優先順位（唯一の優先順位表）

**番号順に実施する。** 各段は前の段の完了条件（`§10.6` の共通判定を含む）を満たしてから次へ進む。

| 順 | 段 | 成果と完了の判定 | 状態 |
| ---: | :--- | :--- | :--- |
| 1 | **[P0](#p0)** | `TurtleAPI`・モデル・UI 資産を BioMob（`mechanical`）へ統合し、`TurtleBot` 関連コード・登録・アセット・退避物を完全削除する（決定 LA） | **完了**（2026-12-16） |
| 2 | **[P1](#p1)** | コードベースを **`common` / `bio` / `machine` / `lua` / `api` / `network`** の大枠へ整理し、`Lunex.java` のレジストリを分割する（決定 LB） | **完了**（2026-12-16） |
| 3 | **[PB](#pb)** | BioMob の安定化・軽量化。安全網テスト → 動作不能・クラッシュの解消 → スレッド境界の整理 → 軽量化の順で行い、全ビヘイビアが生成・保存/読込・連続稼働で例外なく動き、除去後に VM スレッドが残らないことを確認する（決定 LG・LH・LI） | **完了**（2026-12-16。spark 計測のみ未実施） |
| 4 | **[PX](#px)** | Lua API・Lua イベント・特性・ビヘイビア・Goal 部品/プリセット・外観を、`ResourceLocation` ID の宣言（Spec）とレジストリ（宣言台帳）で追加できる構造へ移す。VM 注入・予約名・エディタ補完・印刷機 UI を宣言から派生させ、旧来の手書き登録経路を削除する（決定 LJ・LK・LL・LF） | **完了**（2026-12-16） |
| 5 | **[PT](#pt)** | BioMob の AI をビヘイビアツリーへ作り直す。BT の中核（ノード・黒板・実行器）、葉の宣言（`lunex:bt_node`）、ビヘイビアの部分木化と段、`bt` Lua API、木のエディタ、実行中の枝の表示。旧 Goal 方式（Goal 部品・プリセット・`mob.buildGoal` / `mob.addGoal`・共有ターゲット欄）を削除する（決定 LM・LF） | **完了**（2026-12-16。実機確認のみ未実施） |
| 6 | **[PE](#pe)** | BioMob の AI をイベント駆動にし、Lua の AI を種類ごとに共有する定義へ作り直す。経路の予算と間引き → 感覚のイベント化 → 行動のタスク化と技 → イベント駆動の木（等価性テスト）→ 共有 AI 定義と新しい Lua の `bt` → 見本（ボス・NPC・メイド）。目標の数値をベンチマークと spark で満たす（決定 LN・LG・LH・LJ） | **次に着手** |
| 7 | **[P2](#p2)** | `MachineBlueprint` / `CompiledMachineSpec` / `CompiledMachineBlock` と Basic コンパイル（Layer A 畳み込み・Layer B 外装・1/16 ミニチュア描画・デコンパイル）を実装する（決定 LC） | 未着手 |
| 8 | **[P3](#p3)** | 6面 Probe Capability 統合と ① Dynamic / ② Sealed 2モード（Flyweight 共有・イベント駆動・差分 UI）を実装し、旧マルチブロック維持機構を縮退する。Entity VM の tick 駆動ランナーへの移行も Sealed ランナーと共通基盤で行う（決定 LE・LF・LG・LI） | 未着手 |
| 9 | **[P4](#p4)** | Advanced コンパイラ（仮想 `16×16×16` 空間エディタ・Blueprint 管理・Basic 互換・サバイバル資材精算）を実装する（決定 LC） | 未着手 |
| 10 | **[P5](#p5)** | Layer C プロファイラ（`lunex:sandbox` 隔離ドライラン・`BehaviorProfile` キャッシュ・JSON 定義併用）と本番データシミュレータを実装する（決定 LD） | 未着手 |

### 10.4 凍結した例外・廃止予定台帳

移行完了まで暫定残置する旧要素と、削除・解消を行う担当段をここに固定する。

| 対象 | 現状の扱い | 解消する段 |
| :--- | :--- | :---: |
| ~~`TurtleBotBlock`・`TurtleBotBlockEntity`・`TurtleCore`・`TurtleServerLuaVM`・`TurtleAPI`・`menu/turtle/*`・`TurtleBotRenderer`・`turtle_*` リソース~~ | 削除済み（`TurtleBotRemovalGateTest` で残置 0 を常時検証） | ~~P0~~ |
| ~~`src/enderframe-parked/java/.../menu/turtle/*`~~ | 削除済み | ~~P0~~ |
| ~~`entity/grid/`（P0 で追加したグリッド動作一式）~~ | `bio/entity/grid/` へ移動済み | ~~P1~~ |
| ~~`menu/BioEntity/`（PascalCase）・`menu/utiles/`（タイポ）・`Lunex.java` 内の巨大レジストリ群~~ | `bio/menu/bioentity/`・`common/util/`・`common/registry/` へ解消済み（`PackageLayoutTest` で再発を検出） | ~~P1~~ |
| `MainframeScanner`（`9×9×9`）・`MainframeCore` の常時ワールド展開前提部分 | Basic コンパイラ実装まで維持 | **P2〜P3** |
| `MainframeAdapterBlock` / `MainframeAdapterBlockEntity` | 外部ブロック保持の旧方式 | **P3〜P5** |
| ~~`MobGoalRegistry` 内の実在しない部品名参照（14 種）・`CustomBehaviorRegistry` の未登録 Goal 参照（`RangedAttack` / `Kamikaze` / `PlaceTorch` / `Fisher`）~~ | 解消済み（`GoalComponentIntegrityTest` で旧名 14 種の再発と未登録参照を常時検出） | ~~PB~~ |
| ~~`GoalConditions` / `GoalActions` の `aiBlackboard` 文字列キー方式・`"str:name"` 形式の部品引数定義・`GoalDefinition.Args`~~ | 削除済み（部品インスタンスの型付き状態・`ParamSchema`・`GoalComponentSpec.Params`。ユーザーに見える `state_*`・`timer_*` は残した） | ~~PX~~ |
| ~~`IMainframeAPI.LuaAPIRegistry`・`MainframeComponentData#addLuaAPI`・`MainframeConstants.API_*`~~ | 削除済み（`LuaModuleSpec`・`LuaModules`） | ~~PX~~ |
| ~~`APIRegistry` の `MachineAPIRegistry` / `EntityAPIRegistry`（＋`ClientAPIRegistry`）・`registerEvents` / `registerBaseSuggestions` の手書き補完・`getRegistryFor(vmId)` の接頭辞判定~~ | 削除済み（`EditorCatalog`・`VmKind`。`PackageLayoutTest` が `new SuggestionDef(` の再発を検出） | ~~PX~~ |
| ~~`ServerLuaVM.BASE_SYSTEM_GLOBALS`・`EntityServerLuaVM.SYSTEM_GLOBALS`・`EntityServerLuaVM#registerAPI`（`ServerLuaVM#registerAPI` の複製）・`ClientScriptManager#injectAPI`~~ | 削除済み（`LuaBinder`。`PackageLayoutTest` が `registerAPI(` / `injectAPI(` の再発を検出） | ~~PX~~ |
| ~~`CustomBehaviorRegistry`（`int id`・`1 << id` マスク）・`TraitRegistry` の添字 ID・`AITab` の `19`・BioPrinter NBT の int 配列~~ | 削除済み（`BehaviorSpec`・`ResourceLocation` ID。旧 NBT の読み込みだけ `LegacyBioIds` で残す） | ~~PX~~ |
| ~~`MobTraitManager` の boolean フラグ群と、`CustomBioMobEntity` / `MobInteractHandler` 内の特性分岐~~ | 削除済み（`TraitSpec` のフック。`MobTraitManager` は配送だけ） | ~~PX~~ |
| ~~`AppearancePresets` の固定リストと `CustomBioMobRenderer` の外観 if 連鎖~~ | 削除済み（`AppearanceSpec`・`AppearanceRenderers`） | ~~PX~~ |
| `LegacyBioIds`（旧 BioPrinter NBT の int 配列・モブ NBT の素の特性キーの読み替え） | 読み込み互換のためだけに維持（保存は ID 文字列のみ）。対応表は固定で、宣言の並び替えに追従させない（`DeclarationLedgerTest` が現在の並びとの一致を検証。並びを変えるときは表を変えずテストの期待だけを外す） | 恒久（削除しない） |
| ~~`GoalComponentSpec`・`GoalConditions` / `GoalActions`・`GoalPresetSpec` / `GoalPresets`・`GoalDefinition`・`DynamicComponentGoal`・`BehaviorGoals`・`BehaviorSpec.AiSink`・`api/bio/CustomGoalAPI`・Lua の `GoalCondition` / `GoalAction` / `goal.*` / `mob.buildGoal` / `mob.addGoal` / `mob.clearGoals`・`CustomBioMobEntity#targetEntity` / `#targetPos` / `#aiBlackboard` / `#aiBusyUntil`・レジストリ `lunex:goal_component` / `lunex:goal_preset`・`node-editor.js` の状態遷移図~~ | 削除済み（`lunex:bt_node`・`bt` API・`MobBrain`・木のエディタ。`PackageLayoutTest` が `bio/entity/goals` と旧 Goal 名・共有ターゲット欄の再発を検出） | ~~PT~~ |
| PT の Lua API のうち `store` / `key` による受け渡し（`bt.cond.entity_near{store}`・`bt.action.*{key}` など）・`mob.getBlackboard` / `mob.setBlackboard`・`mob.setTree` の `inputs` | PE-5 まで維持（新しい Lua の `bt` と `ai.define` に置き換えて削除）。Java の組み込みのビヘイビアの中の値の受け渡しは内部の仕組みとして残す | **PE** |
| `EntityServerLuaVM` の 1 モブ 1 Virtual Thread＋30ms ポーリング・`EntitySystemAPI` のタイマー 1 本ごとの Virtual Thread・Lua スレッドから直接読む同期 API | PB で停止漏れ・リークを解消して維持（除去時の停止は GameTest で検証）。純 Lua の無限ループは止められない | **P3** |

---

<a id="plan-phases"></a>

### 10.5 各段の詳細設計

<a id="p0"></a>

#### P0（完了）　機械式タートル（`TurtleBot`）の BioMob 統合・廃止

[§10.1](#plan-audit) の重複系統を解消し、移動型ロボットを `CustomBioMobEntity`（`mechanical`）へ一本化する（決定 LA・LF）。

1. **Lua VM・タートル相当 API の移植**
   - `TurtleAPI`（`isTurtle`, `forward`, `back`, `up`, `down`, `turnLeft`, `turnRight`, `dig(toolSlot, recoverySlot, dirStr)`, `place(slot, dirStr)`）および `Direction` 定数を、`EntityServerLuaVM` / `EntityAPIRegistry` / `MobEntityAPI` 側へ移植する。
   - `TurtleBotBlockEntity` 依存のブロックテレポート移動（`pendingMoveTarget`, `pendingTurnFacing`）を、`CustomBioMobEntity` のグリッドスナップ移動・90度単位旋回・既存 `MachineMove` ゴールとの調停へ置き換える。
   - `CustomBioMobEntity.inventory`（`SimpleContainer`）および `MobFakePlayerContext` を使い、ツール採掘速度・耐久消費・ドロップ回収・ブロック設置を再現する。
   - `EntityServerLuaVM`（現在 `BaseLuaVM` 直継承）から `net` / `storage` / `fs` 等へアクセスできるよう、`ServerLuaVM` 系 API との連携経路を整える。
2. **モデル・外観・アニメーション資産の移植**
   - `assets/lunex/models/block/turtle_bot_block.json` と `textures/block/turtle_bot.png` の外観を `CustomBioMobRenderer` と `BioModelTab` の Appearance 選択肢（例: `turtle` プリセット）へ移植し、移動・旋回・採掘スイングの表現を再現する。
3. **UI・運用仕様の統合**
   - `BioEntitySettingsScreen` / `BioEntitySettingsMenu`（各タブ）へタートル向けスニペット・スロット操作・稼働コスト制御を取り込み、`turtle_ide.html` / `turtle_inventory.html` の必要要素を引き継ぐ。
4. **`TurtleBot` 一式の廃止・削除**
   - レシピ（`data/lunex/recipe/turtle_bot_block.json`）・クリエイティブタブ（`Lunex.LUNEX_TAB`）から除外したうえで、以下を一括削除する。
   - Java: `TurtleBotBlock`, `TurtleBotBlockEntity`, `TurtleCore`, `TurtleTaskManager`, `TurtleServerLuaVM`, `TurtleAPIRegistry`, `TurtleAPI`, `TurtleBotMenu`, `TurtleBotScreen`, `TurtleSettingsMenu`, `TurtleSettingsScreen`, `TurtleBotRenderer`
   - 参照除去: `Lunex.java`（登録・Capability）, `ClientModEvents.java`, `WrenchItem.java`, `APIRegistry.java`（`turtle_` 分岐）, `ServerLuaVM.java`（`BASE_SYSTEM_GLOBALS` の `"turtle"`）, `AppMessageC2SPacket.java`, `AppMessageS2CPacket.java`, `ItemFileListS2CPacket.java`, `ModMessages.java`（`message.lunex.error_turtle_only`）
   - リソース・退避物: `turtle_bot_block` 関連アセット/レシピ、`turtle_ide.html` / `turtle_inventory.html`、`src/enderframe-parked/java/.../menu/turtle/*`

**完了条件**　`CustomBioMobEntity`（`mechanical`）単体で移動・回転・採掘・設置・インベントリ操作・ネットワーク連携が動作し、`TurtleBot` 関連コード・アセットが完全に `0` の状態でビルド・ゲーム起動・`runData` が通過すること。

**到達点**　**完了（2026-12-16）**。`./gradlew build`（単体テスト 75 件）・`./gradlew runGameTestServer`（GameTest 18 件、3 回連続成功）・`./gradlew runData` が通過。クライアント描画（`turtle` 外観・ダッシュボード UI）は未起動のため目視確認が残る。

##### P0 実装内容

| 領域 | 実装 |
| :--- | :--- |
| グリッド動作 | `bio/entity/grid/MobGridController`（`CustomBioMobEntity.grid`）。移動・旋回は 6 tick（旧 300ms 相当）の ease-in-out 補間、採掘は tick 駆動のタスク、設置は即時。完了は `CompletableFuture` で Lua スレッドへ通知（固定 sleep を廃止） |
| AI との調停（`MachineMove`） | グリッド命令でモブは **グリッドロック**（ブロック中心へアンカー・無重力・`isImmobile()` で全ゴール停止・`targetPos` 破棄）。`mob.releaseGrid()` / `mob.moveTo()` / `mob.addGoal()` / `mob.buildGoal()`／UI の Release で解除（最後に使った系統が優先）。プログラム停止・再起動は進行中の動作だけ中断しアンカーは維持（旧タートル同様その場に留まる） |
| 採掘・設置 | モブ専用 FakePlayer（`CustomBioMobEntity.getFakePlayer()`）で `BlockEvent.BreakEvent`・設置イベント（保護 MOD 連携）を発火。ドロップは `Block.getDrops(…, tool)` で算出し回収スロット優先で格納、溢れはその場へドロップ。ツール耐久を 1 ブロックごとに消費。採掘時間は旧式「硬度×30÷道具速度」tick × 特性の採掘速度倍率 |
| 稼働コスト | `MobEnergyBuffer`（容量 100,000 FE、受電 1,000 FE/回、旧タートルと同値）を `Capabilities.EnergyStorage.ENTITY` として公開。消費は移動 200 / 旋回 50 / 採掘 150 / 設置 50 FE。`mob.refuel(slot, count)` で燃料（かまど燃焼時間 ×10 FE）を充填。設定 `bioGridActionCostMultiplier`（既定 1.0、0 で無償）で調整 |
| インベントリ | Lua 制御モブは最低 18 スロット（旧 16 を 9 の倍数へ）。スニーク右クリックまたはダッシュボードの Inventory ボタンで開く |
| 外観 | 旧タートルのモデル/テクスチャを `models/entity/bio_turtle.json`・`textures/block/bio_turtle.png` へ移し、`CustomBioMobRenderer` の `turtle` プリセットとして描画（採掘スイングで前方へ小突く）。Model タブは shapeshifter に加え Lua 制御モブでも表示（`default` / `turtle` のみ選択可、サーバー側でも検証） |
| UI | ダッシュボードにエネルギーバー・グリッド状態・Inventory / Release ボタン。Files タブの右クリックメニューに「Grid Sample」（`grid_miner.lua` を生成、旧 IDE スニペットの統合）。Web エディタ補完に `mob.*` グリッド API と `Direction` 定数を追加 |
| 削除 | タートル系 Java 12 クラス＋`ItemFileListS2CPacket`（タートル画面専用）、`Lunex.java` の登録・Capability、`ClientModEvents`、`WrenchItem`、`APIRegistry` の `turtle_` 分岐、`ServerLuaVM` の `"turtle"` グローバル、`AppMessage*Packet` のタートル分岐と `ide_request_file`、`message.lunex.error_turtle_only`、アセット/レシピ/HTML、`src/enderframe-parked/.../menu/turtle/*` |

##### 旧 `turtle` API → `mob` API 対応表

| 旧（TurtleBot 上の `turtle.*`） | 新（Lua 制御 BioMob の `mob.*`） | 差分 |
| :--- | :--- | :--- |
| `turtle.isTurtle()` | `mob.isMechanical()` | — |
| `turtle.forward()` / `back()` / `up()` / `down()` | 同名 | 身長分（通常 2 ブロック）の空間が必要。`up` 後も落下しない（ロック中は無重力） |
| `turtle.turnLeft()` / `turnRight()` | 同名 | — |
| `turtle.dig(toolSlot, recoverySlot, dir)` | `mob.dig(toolSlot, recoverySlot, dir)` | **スロットは 1 始まり**（旧は 0 始まり）。`toolSlot = 0` で素手。水平方向は身長分の縦 1 列、`up` は頭上、`down` は足元を掘る |
| `turtle.place(slot, dir)` | `mob.place(slot, dir)` | **スロットは 1 始まり**。水平は足元の高さに設置 |
| `Direction.*` 定数 | 同じ（`EntityServerLuaVM` のグローバル） | — |
| （FE は外部から充電のみ） | `mob.getEnergy()` / `getMaxEnergy()` / `refuel(slot[, count])` | 燃料アイテムでの充填を追加 |
| — | `mob.getFacing()` / `isGridLocked()` / `releaseGrid()` / `getLastGridError()` | 失敗理由: `blocked` / `no_energy` / `busy` / `invalid_slot` / `nothing_to_dig` / `not_a_block` / `place_rejected` / `aborted` / `released` |
| — | `mob.getInventorySize()` / `getItemDetail(slot)` / `getItemCount(slot)` / `transferTo(from, to[, count])` | スロット指定インベントリ操作 |

##### 破壊的変更（移行時の注意）

- 既存ワールドの `lunex:turtle_bot_block` は読み込み時に消滅する（中身のインベントリ・FE も失われる）。アップデート前にタートル内のアイテムを回収すること。
- タートル用 Lua スクリプトは上表に従い `turtle.` → `mob.` へ置換し、スロット番号を +1 する。
- `turtle_bot_block` のレシピ・クリエイティブタブ項目・言語キーを削除した。

##### P0 で併せて修正した既存不具合

- **ツール判定タグの読み込み失敗**: `data/minecraft/tags/block/mineable/pickaxe.json` と `needs_stone_tool.json` が未登録の `lunex:advanced_machine` を必須参照していたため、タグ全体が読み込まれず **バニラのツルハシで石などのドロップが得られない**状態だった。参照を `"required": false` に変更した（GameTest で検出）。
- **LuaJ の変換キャッシュ競合**: `CoerceJavaToLua.COERCIONS`（非同期 `HashMap`）へ複数 VM スレッドが同時に書き込むと、`String`/`Integer` の変換規則が恒久的に userdata 化し、Lua 側で文字列・数値が壊れる不具合があった（GameTest の断続的失敗で検出）。`lua/LuaJHardening`（P0 当時は `program/core/`）が最初の VM 生成前にキャッシュを事前登録・容量予約して再発を防ぐ（`LuaJHardeningTest` は対策なしで 3/3 失敗、対策ありで安定成功を確認）。

---

<a id="p1"></a>

#### P1　大枠ディレクトリ構造・レジストリ整理

コードベースを **BIO / Machine / Lua エンジン系 / API / Network / Common** の大枠パッケージへ再編し、`Lunex.java` 肥大化と命名不統一を解消する（決定 LB）。細分化は行わず、各ドメインを粗粒度の 6 モジュールで管理する。

1. **目標ディレクトリ構成（`com.nishiyu.lunex` 配下）**
   ```text
   com.nishiyu.lunex
   ├── common/          # 共通基盤: Lunex本体、registry/（Block/Item/BE/Menu/Entity/Capability分割）、config、item（汎用ツール）、recipe、event、datagen、jei、util（旧 menu/utiles も統合）、共通 client
   ├── bio/             # BIO 系統一式: CustomBioMobEntity・goals・traits・BioPrinter（block/be）・BioMob UI（menu/bioentity, menu/bioprinter）・CustomBioMobRenderer・gecko
   ├── machine/         # カスタムマシン＆コンパイル系統一式: 現行 machine/frame＋部品 block/be/menu/renderer、および今後の blueprint・spec・compiler・sandbox・compiled block
   ├── lua/             # Lua エンジン系一式: BaseLuaVM・ServerLuaVM・ClientLuaVM・CoreMachineServerLuaVM・EntityServerLuaVM・APIRegistry・ServerProgramData・実行スケジューラ/ランナー
   ├── api/             # API 系統一式: MainframeComponentRegistry・IMainframeAPI/Extension・action/・extension/・ui/（パネル/タブ）および Lua 公開 API（machine/bio/client）
   └── network/         # 通信・ネットワーク系一式: mcnet/（McNetManager, VirtualStorage, ScreenSession*）、packet/（c2s, s2c）、web/（LocalWebServer, LocalWebSocketServer）
   ```
2. **現行パッケージからの大枠移行マッピング**

| 現行パッケージ・要素 | 移行先大枠 | 主な整理内容 |
| :--- | :--- | :--- |
| `Lunex.java`・`Config`・`item/`・`recipe/`・`event/`・`datagen/`・`jei/`・`util/`・`menu/utiles/` | **`common/`** | 全 `DeferredRegister` を `common/registry/` へ分割。`menu/utiles/` のタイポを解消し共通 GUI ユーティリティへ統合 |
| `entity/`・`BioPrinterBlock*`・`menu/BioEntity/`・`menu/bioprinter/`・`CustomBioMobRenderer`・`gecko/` | **`bio/`** | BioMob のエンティティ・AI・錬成機・UI・描画を 1 ドメインへ集約。`BioEntity` を小文字へ統一 |
| `machine/frame/`・マシン/部品系 `block/`・`blockentity/`・`menu/`・`MachineFrameRenderer`・`PrinterBlockEntityRenderer` | **`machine/`** | マシン部品とフレーム構造を集約し、P2〜P5 で追加するコンパイル基盤の受け皿とする |
| `program/core/`・`program/client/`（VM 部）・`program/server/`（VM 本体）・`server/ServerProgramData` | **`lua/`** | Lua ランタイム本体（VM・スレッド・サンドボックス・状態永続化）を API 実装から切り離して集約 |
| `api/`・`program/server/*/api/`・`program/client/api/` | **`api/`** | ブロック機能登録 API・UI 拡張 API・Lua 公開関数群を 1 箇所へ集約し、API 追加時の探索コストを下げる |
| `mcnet/`・`network/`（`packet/`, `LocalWeb*`） | **`network/`** | MCNet・NeoForge パケット・WebIDE サーバーを通信層として統合 |

3. **実施手順**
   - **Step 1**: `common/registry/` へ `Lunex.java` の登録群を機能/種別ごとに分割し、動作不変でコンパイルを通す。
   - **Step 2**: `bio/` と `network/` を切り出して移動（`menu/BioEntity` 等の命名正規化・`src/enderframe-parked` の不要分整理を同時実施）。
   - **Step 3**: `lua/` と `api/` の境界（VM エンジン本体 vs Lua 公開関数/コンポーネント登録）を整理して移動。
   - **Step 4**: 残るマシン系ブロック・BE・UI・レンダラと `machine/frame/` を `machine/` へ集約し、P2 以降のコンパイル基盤（`MachineBlueprint` / `CompiledMachineSpec` 等）を置く位置を確定する。

**完了条件**　機能仕様を変更せず 6 つの大枠パッケージへの再編とレジストリ分割が完了し、ビルド・起動・`runData`・既存マシン／BioMob／WebIDE 連携がすべて正常に動作すること。

**到達点**　**完了（2026-12-16）**。`./gradlew build`（単体テスト 82 件）・`./gradlew runGameTestServer`（GameTest 19 件）・`./gradlew runData` が通過し、挙動不変は下記 3 つのスナップショットで機械的に確認した。クライアント起動での画面・WebIDE 連携の目視確認は残る。

##### P1 確定パッケージ構成（`com.nishiyu.lunex` 配下）

[P1 追補](#p1-consolidation)（小クラス統合）後の現在の構成。エントリポイント `Lunex` だけはパッケージ直下（`com.nishiyu.lunex`）に置く。

| 大枠 | サブパッケージ | 内容 |
| :--- | :--- | :--- |
| **`common`** | （直下） | `Config` |
| | `registry/` | `ModRegistries`（全登録・Capability・エンティティ属性。データ生成の翻訳収集対象） |
| | `block/` | 全 Block と BlockEntity（マシン系 Simple/Screen/Probe/LANCable/Speaker/MachineFrame/Router/Printer/Camera/MainframeAdapter/Database と `BioPrinter`） |
| | `item/` | 全アイテム |
| | `jei/` | `LunexJeiPlugin`（メインフレーム画面へのレシピ転送ヘルパーをネスト） |
| | `recipe/` | `PrinterRecipe`（入力 `PrinterRecipeInput` をネスト） |
| | `datagen/` | `LunexLanguageProvider`（データ生成の入口・言語プロバイダ・`@Translatable`・`ITranslationGatherer`） |
| | `util/` | 旧 `util/` ＋ 旧 `menu/utiles/`（`GuiRenderUtils`・`PlaceholderUi`・`SkinLoader`・`TargetUtil`・`WorkspaceManager`） |
| | `client/` | `ClientModEvents`・`ClientCameraManager`・`ClientUtil`（エラートースト・Web エディタ起動） |
| **`bio`** | `entity/`（`goals/`・`traits/`・`grid/`） | 旧 `entity/` 一式（P0 の `grid/` を含む）。`grid/` のワールド非依存ロジック（方向・コスト・インベントリ・補間）は `GridMath` に、サンプルプログラムは `MobGridController` にネスト |
| | `menu/bioentity/`・`menu/bioprinter/` | 旧 `menu/BioEntity/`（小文字化）・旧 `menu/bioprinter/` |
| | `client/` | `CustomBioMobRenderer`（`GeckoRendererHelper` をネスト） |
| **`machine`** | `menu/` | Simple/Probe/Printer/MainframeOverview/PortableScreen の Screen、5 つの Menu をまとめた `MachineMenus`、メインフレーム画面の UI 部品（`IdeScreenFramework`・`MainframeUIRegistry`・`MainframePanels`・`MainframeBottomTabs`。公開 API ではない） |
| | `frame/` | マルチブロック基盤（`MainframeCore` に VM キャッシュと `IResourceProvider` を統合）と部品定義（`MainframeComponentRegistry`・`MainframeActionProviders`・`MainframeExtensions`） |
| | `client/` | `MachineFrameRenderer`・`PrinterBlockEntityRenderer`・`ChunkLoadRenderer`・`PortableScreenItemRenderer` |
| **`lua`** | （直下） | `BaseLuaVM`・`ServerLuaVM`・`CoreMachineServerLuaVM`・`EntityServerLuaVM`・`APIRegistry`（`MachineAPIRegistry`・`EntityAPIRegistry`・`LuaFunction`・`SuggestionDef` をネスト）・`ServerProgramData`・`LuaJHardening` |
| | `client/` | `ClientLuaVM`・`ClientScriptManager`・`ClientAPIRegistry` |
| **`api`** | （直下） | Lua 公開 API のみを置く。`IMainframeAPI`（Lua API の雛形。登録窓口 `LuaAPIRegistry` をネスト）・`SystemAPI` |
| | `machine/`・`bio/`・`client/` | Lua 公開関数群（マシン VM・BioMob VM・クライアント VM 向け） |
| **`network`** | （直下）・`packet/c2s/`・`packet/s2c/` | `NetworkHandler` とパケット（`c2s/` は `AppMessageC2SPacket` とマシン画面用 3 種をまとめた `MachineC2SPackets`、`s2c/` は 3 種をまとめた `S2CPackets`） |
| | `mcnet/` | 旧 `mcnet/`（`MCNetUtil` に旧 `IPUtils`・`McNetManager` を統合、`IMCNetBlock` は `IMCNetDevice` にネスト） |
| | `web/` | `LocalWebServer`・`LocalWebSocketServer` |

- **P2 以降の配置**: `MachineBlueprint` / `CompiledMachineSpec` / Basic・Advanced コンパイラ / スキャナは `machine/compile/`、`CompiledMachineBlock` とその BE は `common/block/`、Sealed ランナーは `lua/`、検証サンドボックス（`lunex:sandbox`）は `machine/sandbox/` に置く（必要になった段で作成する）。
- **Block と BlockEntity はドメインを問わず `common/block/` に置く**（細分化を避けるため。`blockentity/` は作らない）。アイテムも同様に `common/item/`。
- **`api/` は Lua 公開 API 専用**。画面 UI・部品登録など Lua 以外の拡張点は公開 API とせず、使う側のドメイン（`machine/` など）に置く（`PackageLayoutTest` が検出）。
- `src/test` のテストは対象クラスと同じパッケージへ追従させた（`bio/entity/grid/`・`lua/`）。`src/enderframe-parked` も同じ規則でパッケージを付け替え、再統合時に参照先が一致するようにした（ビルド対象外のまま）。

##### 挙動不変の検証（P1 で追加したゲート）

| ゲート | 検証内容 | 再編前後の結果 |
| :--- | :--- | :--- |
| `RegistrySnapshotTest`（単体） | lunex の全登録（ブロック 12・アイテム 17・BE 11・Menu 7・エンティティ 1・アタッチメント 1・クリエイティブタブ並び）と、硬度・耐性・音・ツール要否・ルートテーブル・スタック数・BE 対象ブロック・エンティティ寸法を `src/test/resources/snapshots/registry.txt` と比較 | 一致 |
| `CapabilitySnapshotGameTests`（GameTest） | BE を持つ全ブロックを単独設置し、ItemHandler / EnergyStorage / FluidHandler の有無と値を 7 面分 `src/gametest/resources/snapshots/capabilities.txt` と比較 | 一致 |
| `runData` 出力 | 言語ファイルを削除して再生成し、再編前の `src/generated` とバイト一致を確認（311 キー） | 一致 |
| `PackageLayoutTest`（単体） | 全クラスが 6 大枠内（パッケージ直下は `Lunex` のみ）・パッケージ名小文字・宣言とディレクトリ一致・旧パッケージ不在・`DeferredRegister` は `ModRegistries` のみ・`Lunex` に登録ホルダーなし | 合格（意図的な違反 2 種で失敗することも確認） |

スナップショットは登録を**意図的に**変える段（P2 以降で新ブロック追加時など）に、環境変数 `LUNEX_UPDATE_SNAPSHOTS=true` を付けて `./gradlew test` / `./gradlew runGameTestServer` を実行して再生成し、差分をレビューしてから採用する。

##### P1 で併せて整理した点

- `Capabilities` の登録が `Lunex#registerCapabilities`・`event/ModCapabilitiesEvent`（GAME バス宣言の `@EventBusSubscriber`）・`MainframeCapabilityHandler` の 3 箇所に分散し、`BioPrinter` の EnergyStorage は二重登録だった。`ModCapabilities` へ集約し重複を除いた（提供値は同一で、公開面はスナップショットで不変を確認）。`event/` パッケージは消滅。
- データ生成の翻訳収集が `Lunex.class` のみを走査していたため、レジストリクラスを走査する形へ変更（[P1 追補](#p1-consolidation)で `ModRegistries` 1 クラスの走査に一本化）。

<a id="p1-consolidation"></a>

##### P1 追補　小クラスの統合（挙動不変・2026-12-16）

P1 の分割で細かく分かれすぎたクラスを、役割の近いもの同士で統合した。パッケージ（サブパッケージ）構成は維持し、統合対象は数十行規模の小クラスと重複クラスに限った（Lua API や Block / BlockEntity など主要クラスは 1 クラス 1 ファイルのまま）。main のソースファイルは 209 → 144。

| 方式 | 対象 |
| :--- | :--- |
| 1 クラスへ統合（旧クラスは廃止） | `registry/` 10 クラス → `ModRegistries`、`datagen/` 7 クラス（EnUs / JaJp の重複プロバイダを含む）→ `LunexLanguageProvider`、`IPUtils`・`McNetManager` → `MCNetUtil`、`CoreMachineVMCache` → `MainframeCore`、`MainframeBottomTabRegistry` → `MainframeUIRegistry`、`ClientToastHelper`・`EditorLauncher` → `ClientUtil` |
| 関連先へネスト（参照は import の変更のみ） | 定義・インターフェース・アノテーション類（`MainframeComponentData`・`MainframeConstants`・`LuaAPIRegistry`・`MainframeExtensionRegistry`・`SuggestionDef`・`LuaFunction`・`MachineAPIRegistry`・`EntityAPIRegistry`・`TraitDef`・`TraitCategory`・`GoalActionDef`・`GoalConditionDef`・`IMachineTab`・`AbstractPrinterTab`・`IResourceProvider`・`IMCNetBlock`・`PrinterRecipeInput`・`GeckoRendererHelper`・グリッド系ロジック）と、同種の小クラス群（Action Provider 7・Extension 2・右パネル 7・下部タブ 2・Menu 5・パケット 6） |
| 対象外 | Enderframe 再統合で差し替える予定の仮置きクラス（`src/enderframe-parked` に対応物がある `PortableScreenScreen`・`PortableScreenItemRenderer`・`ScreenSessionManager`・`ClientAPIRegistry`・`ScreenAPI` と `PlaceholderUi`） |

続けて、Block / BlockEntity（旧 `machine/block/`・`bio/block/`）を `common/block/` へ集約し、`api/` を Lua 公開 API だけに絞った（旧 `api/client/`（UI）は `machine/menu/`、旧 `api/MainframeComponentRegistry`・`api/mainframe/` は `machine/frame/`、JEI 転送ヘルパーは `LunexJeiPlugin`、旧 `api/lua/*` は `api/*` へ）。`AbstractRightPanel`・`AbstractBottomTab`・`IMainframeActionProvider`・`IMainframeExtension` は各実装の集約クラスへネストした。main のソースファイルは最終的に 139。

検証: `./gradlew test`（82 件。翻訳収集対象の検査 2 件を `ModRegistries` 集約の検査 1 件へ置換し、`api/` が Lua API 専用であることの検査を追加）・`./gradlew runGameTestServer`（19 件、Capability スナップショット一致）・`./gradlew runData`（言語ファイル書き込み 0 件＝バイト一致）が通過。`src/enderframe-parked` の import も追従させた。

---

<a id="pb"></a>

#### PB（完了）　BioMob の安定化・軽量化

P0 で Lua 制御も `CustomBioMobEntity` へ一本化したため、BioMob は 2 本柱の一方として常駐・量産される前提になった。しかし 2026-12-16 の静的調査で、挙動が不安定な原因は性能より先に **正しさ**（壊れた AI 定義・VM の停止漏れ・スレッド境界違反）にあると判明した。既存ワールドの読み込み失敗やスレッドの蓄積という実害があり、この状態では軽量化の効果も計測できないため、P2 より先に最優先で行う（決定 LG・LH・LI）。

##### 調査結果（2026-12-16・コード読解のみ、ゲーム内計測は未実施）

| 分類 | 箇所 | 症状 |
| :--- | :--- | :--- |
| クラッシュ | `CustomBehaviorRegistry`（archer / kamikaze / torch_placing / fisher） | 未登録の `RangedAttack` / `Kamikaze` / `PlaceTorch` / `Fisher` を `Objects.requireNonNull(MobGoalRegistry.createGoal(…))` で取得して NPE。`setupAI()` は生成時と `readAdditionalSaveData` の両方から呼ばれるため、これらの行動を持つモブは生成も読み込みも失敗する |
| 動作不能 | `MobGoalRegistry` のプリセット（FollowPlayer / PickupItem / Farming / Lumberjack / Breeder / LoyalTarget / HitAndRun / MachineMove） | 参照する部品名 14 種が `GoalConditions` / `GoalActions` に存在せず、`DynamicComponentGoal` が黙って捨てる。`canUse` が空になって常に真となり、MOVE/LOOK フラグを握り続けて wander など低優先の Goal が動かない。ターゲットを決める部品も消えるため、追従・収集・農業・伐採・繁殖は実質何もしない |
| ログ大量出力 | `Move.ToTargetEntity` / `Move.ToTargetBlock` | プリセットが `speed` しか渡さず、必須の `distance` を `checkdouble()` して毎 tick 例外ログ。`speed` も無視され移動速度は常に 1.0 |
| VM の停止漏れ | `CustomBioMobEntity#remove`・`EntityServerLuaVM`・`EntitySystemAPI` | 除去・アンロード・ディメンション移動で `stopProgram()` が呼ばれず、VM スレッドとタイマースレッドが残る。`executeInMainThreadSync` は `future.get()` をタイムアウトなしで待つため、モブが tick しなくなると永久に待つ。`WasRunning` により再読込のたびに新しい VM が起動し、重複が増える |
| 永続化 | `CustomBioMobEntity#readAdditionalSaveData` | `behaviors`（List）をクリアせず追記するため、2 回読むと重複する。`abilities` は保存されない。VM の自動再開がワールド参加前の読込処理中に走る |
| スレッド境界 | `EntityServerLuaVM`（`print`・エラー処理）・`DynamicComponentGoal` | Lua スレッドが `mob.getPersistentData().putString("LastError")` を直接書く（メインスレッドの保存処理と競合）。メインスレッドが Lua 由来の `LuaTable` を保持して毎 tick `get()` する（LuaJ はスレッドセーフではない） |
| 重い処理 | `TargetBlock.FindAndTarget`・`System.IsBlockNear` | 半径最大 32 で、20 tick ごとに最大約 27 万ブロック（`IsBlockNear` は約 2.1 万）を走査し、`getKey().toString().equals()` で比較。`FindAndTarget` は一致ごとに視線判定も行う |
| 重い処理 | 条件・アクション全般 | 毎 tick の `ResourceLocation.parse`・`"sys_ent_time_" + id` などの文字列連結・boxing した値の `ConcurrentHashMap` 出し入れ |
| リーク | `MobFakePlayerContext` | FakePlayer の UUID を毎回ランダムに作り保存しないため、`FakePlayerFactory` のキャッシュにモブの読込ごとに溜まる |
| リーク（クライアント） | `CustomBioMobRenderer.GeckoRendererHelper` | `WeakHashMap<UUID, DummyAnimatable>` の値が Entity を強参照するため解放されない。static の `RENDERER` が最初の `Context` に固定され、リソース再読込後も古いまま |
| 構造（P3 へ） | `EntityServerLuaVM` + `scheduler.lua` | 1 モブ 1 Virtual Thread で、待機中も 30ms 周期でポーリング（秒間約 33 回起床）。`system.getTime` / `sleep` / タイマーが実時間基準のため、サーバーのラグや一時停止とずれる |

##### 実施手順

1. **PB-1　安全網（現状の失敗をテストで固定する）**
   - 単体テスト `GoalComponentIntegrityTest`: `MobGoalRegistry` の全プリセットが参照する部品名が `GoalComponentRegistry` に存在すること、全 `BehaviorDef` の `aiSetup` が参照する Goal 名が登録済みであることを検査する。
   - GameTest `BioMobBehaviorGameTests`: 全 `BehaviorDef`（20 種）について「生成 → 200 tick 稼働 → 保存 → 読込 → 200 tick 稼働」が例外・ERROR ログなしで通ること。代表動作（follower がプレイヤーへ近づく・wander が移動する・collector がアイテムを拾う・farming が小麦を壊す）を確認する。
   - 永続化の往復: 保存・読込を 2 回繰り返しても traits / behaviors / abilities が不変で重複しないこと。
   - VM の寿命: Lua 実行中のモブを `discard()`／チャンクアンロードしたあと、`Lunex-Entity-VM-*` スレッドとタイマースレッドが残らないこと。
   - `DynamicComponentGoal` は未知の部品名を捨てずに WARN を出す（決定 LH）。
2. **PB-2　動作不能・クラッシュの解消**
   - 未登録 Goal 4 種を実装する。間に合わないものは `BehaviorDef` を選択不可にする。`aiSetup` の `Objects.requireNonNull` は廃止し、Goal が得られない場合は警告してスキップする（既存ワールドの該当モブも読み込めるようにする）。
   - プリセットの部品名を実在名へ合わせる（下表）。部品引数は省略可能にして既定値を持たせ（`Move.*` の `distance` 省略時は操作可能距離）、`speed` を Navigation へ反映する。
   - `remove()`（または `onRemovedFromLevel`）で `stopProgram()` とタイマー停止を行う。`executeInMainThreadSync` はタイムアウト付きで待ち、VM 停止・モブ除去で中断する。
   - 読込時は traits / behaviors / abilities をクリアしてから読み、`abilities` を保存する。VM の自動再開は読込処理中ではなくワールド参加後（初回 tick）に 1 回だけ行う（決定 LI）。
3. **PB-3　スレッド境界の整理（決定 LG）**
   - `buildGoal` / `addGoal` の定義は、呼び出し時に Java 側の不変スナップショットへ複製し、`LuaTable` を保持しない（実装では、`LuaTable` に触れてよい唯一のスレッドである Lua スレッド上で複製し、メインスレッドへは不変データだけを渡した）。型付きスキーマによる構築時検証は [PX-4](#px) で行う（PB では複製までに留め、作り直しを避ける）。
   - `LastError`・デバッグ出力・エラートーストは VM 側のキューへ積み、モブの tick で反映する。Lua スレッドから `getPersistentData()` や Entity の状態に直接触れない。
4. **PB-4　軽量化**
   - 部品の引数解析を構築時へ移すことと、`aiBlackboard` の文字列キー（`"rem_blk_time_" + id` 等）を部品インスタンスごとの型付き状態へ置き換えることは、Goal 部品の宣言化と同時に [PX-4](#px) で行う。PB では、ホットパスにある `ResourceLocation.parse` と `getKey().toString().equals()` だけを参照比較へ置き換える。
   - ブロック探索は、半径の上限を下げ、1 tick あたりの走査ブロック数に上限を設けて複数 tick に分割する。対象ブロックを含まないチャンクセクションはパレットでスキップし、視線判定は候補を決めたあとに 1 回だけ行う。
   - FakePlayer の UUID はモブの UUID から決定的に作り、同じものを再利用する。
   - Trait の範囲効果（echolocation・noisy・luminous_lure・fragrance）は周期をずらし、対象を絞る。
   - クライアントは、Entity 除去時に `ANIMATABLES` から解放し（値から Entity への強参照を外す）、リソース再読込時に `RENDERER` を破棄する。
   - 計測: spark で「BioMob 50 体（各ビヘイビア混在、うち Lua 制御 10 体）」の MSPT・スレッド数・探索スパイクを PB の前後で記録し、本節の到達点に残す。

##### プリセット部品名の対応表（PB-2）

| 現在の参照（実在しない） | 置換先（実在） | 備考 |
| :--- | :--- | :--- |
| `TargetEntity.HasTarget` / `TargetBlock.HasTarget` | `TargetEntity.IsSet` / `TargetBlock.IsSet` | — |
| `TargetEntity.Forget` / `TargetBlock.Forget` | `TargetEntity.ClearTarget` / `TargetBlock.ClearTarget` | — |
| `TargetEntity.DistanceLessThan` / `TargetBlock.DistanceLessThan` | `TargetEntity.IsNear` / `TargetBlock.IsNear` | 引数名 `distance` は同じ |
| `TargetEntity.RememberNear` / `TargetBlock.RememberNear` | `TargetEntity.FindAndTarget` / `TargetBlock.FindAndTarget` | `FindAndTarget` に省略可能な `radius`（上限は感知範囲）を追加する |
| `System.HasEntityNear` / `System.HasBlockTypeNear` | `System.IsEntityNear` / `System.IsBlockNear` | 引数 `radius` → `distance` |
| `TargetEntity.RememberAttacker` | `TargetEntity.TargetAttacker` | — |
| `TargetEntity.Attack` / `TargetEntity.PickUp` / `TargetEntity.Breed` | `TargetEntity.AttackMelee` / `TargetEntity.PickUpItem` / `TargetEntity.BreedAnimal` | — |

##### PB の範囲外

- Entity VM を「1 モブ 1 スレッド＋30ms ポーリング」から「サーバー tick で coroutine を予算付きで再開する tick 駆動ランナー」へ移すことと、時刻を game tick 基準にすることは、Sealed ランナー（決定 LE）と共通基盤にして [P3](#p3) で行う（§10.4 に記載）。PB では停止漏れとリークの解消に留める。
- 既存 Lua API（`mob.*`・`goal.*`・`GoalCondition` / `GoalAction`）の名前と引数は変えない。プリセットの内部定義だけを直す。

**完了条件**　PB-1 のテストがすべて成功し、全ビヘイビアのモブが生成・保存/読込・連続稼働で例外と ERROR ログなしに動作すること。Lua 実行中のモブを除去・アンロードしたあとに Entity VM・タイマースレッドが残らないこと。spark の前後比較で、BioMob 由来の tick 時間が減り、ブロック探索による単発スパイクがなくなっていること。

**到達点**　完了（2026-12-16）。spark による前後計測だけは、ゲームクライアントでの実測が必要なため未実施（下記「未実施・残した課題」）。

##### 実施内容

| 手順 | 対象 | 内容 |
| :--- | :--- | :--- |
| PB-1 | `GoalComponentIntegrityTest`（単体・15 件）・`BioMobBehaviorGameTests`（GameTest・32 件） | 下記「PB で追加したテスト」。整合テストは、旧名を 1 つ戻す・Goal を 1 つ消すと失敗すること、VM 寿命の GameTest は停止処理を外すと失敗することを確認した |
| PB-2 | `goals/BehaviorGoals`（新規） | 未登録だった Goal を Java の Goal として実装: `RangedAttack`（射程 12・30 tick 間隔で矢を撃つ）・`Kamikaze`（3 ブロック以内で 30 tick の導火線のあと爆発・自身は消滅）・`PlaceTorch`（暗所 < 8 でインベントリの松明を消費して設置。`EntityPlaceEvent` を発火）・`Fisher`（半径 8 の水源へ近づき、200〜600 tick 待って釣りのルートテーブルから 1 回分をインベントリへ。1 回の起動で 3 回まで） |
| PB-2 | `MobGoalRegistry`（作り直し） | プリセットを部品名の対応表どおりに直し、Builder（`GoalDefinition.builder()`）で組む形へ変更。Java の Goal とプリセットを同じ名前空間で登録し、重複名は起動時に例外。未登録名は WARN を出して `null`（ビヘイビアの組み立てでは飛ばす）。`canUse` が空のプリセットをなくした（ターゲット Goal を除く） |
| PB-2 | `CustomBehaviorRegistry` | `aiSetup` を `BiConsumer<Mob, Integer>` から `AiSetup`（`AiSink` へ `goal` / `target` / `named` を記録する宣言）へ変更し、`Objects.requireNonNull` を廃止。モブを作らずに構成を検査できるようにした。ID・マスク・翻訳キーは不変 |
| PB-2 | `GoalComponentRegistry`・`GoalActionDef` / `GoalConditionDef` | 引数に既定値（`defaults = {"distance=0"}`）を宣言できるようにし、既定値のない引数を必須とした。`Move.ToTargetEntity` / `Move.ToTargetBlock` は `distance`（0 = 操作可能距離）・`speed`（既定 1.0）を省略可能にし、`speed` を `getSafeSpeed` 経由で Navigation へ渡す。`TargetEntity.FindAndTarget` / `TargetBlock.FindAndTarget` に省略可能な `radius`（0 = 感知範囲、上限は感知範囲）を追加 |
| PB-2 | `DynamicComponentGoal`（作り直し） | 構築時に部品を 1 回だけ解決する。未登録・必須引数欠落の**条件は常に偽**（以前は捨てて `canUse` が常に真になった）、**アクションは除外**し、いずれも WARN を出す（決定 LH）。必要特性を持たない場合は DEBUG で無効化。実行時例外は部品ごとに初回だけ ERROR を出し、`CustomBioMobEntity#aiErrorCount` を加算する |
| PB-2 | `CustomBioMobEntity` | `remove()` と `onRemovedFromLevel()`（チャンクのアンロード・ディメンション移動も通る）で VM を停止。読込時に traits / behaviors / abilities をクリアしてから読み、`Abilities` を保存。`WasRunning` は読込中に VM を起動せず、ワールド参加後の最初の tick で 1 回だけ再開する。未登録のビヘイビアは WARN を出して無視 |
| PB-2 | `CustomBioMobEntity`（調査外で判明） | `removeWhenFarAway` を `false`、`requiresCustomPersistence` を `true` にした。`PathfinderMob` の既定のままだと、プレイヤーから 128 ブロック離れたモブは自然消滅し、放置時間（`noActionTime`）が溜まると散歩などの Goal も止まっていた |
| PB-2 | `CustomBioMobEntity`（調査外で判明） | ユーザーが `stopProgram` で止めても `wasRunning` が真のまま保存され、以後読み込むたびに自動起動していた。保存値を「VM が動いている、または再開待ち」に限定した |
| PB-2 | `EntityServerLuaVM`・`EntitySystemAPI` | `shutdown()`（ワールドに触れない停止）と `hasActiveThread()` を追加。`executeInMainThreadSync` は 50ms ごとに起きて、VM 停止・モブ除去・割り込みで `LuaError("VM Stopped")` を投げて抜ける。タイマーは生存数を数え（`liveTimerThreads()`）、`system.sleep` は割り込みを握りつぶさず VM 停止として扱う |
| PB-3 | `GoalDefinition`（新規）・`MobEntityAPI#addGoal` / `#buildGoal` | `canUse` / `tick` / `condition`（単体・配列）を Lua スレッドで不変の `GoalDefinition` へ複製する。値は文字列・数値・真偽値だけを写し、関数は写さない（`onAction` は呼び出し元でイベントリスナーへ登録）。メインスレッドは `LuaTable` を保持しない（決定 LG） |
| PB-3 | `EntityServerLuaVM` | `LastError`・デバッグ出力・エラートーストを通知キュー（上限 256 件・1 tick 64 件まで反映）へ積み、モブの tick で反映する。Lua スレッドは `getPersistentData()` に触れない。`DebugLog` の設定値はメインスレッドから `volatile` で写す |
| PB-4 | `GoalDefinition.Args` | ブロック・アイテム・エンティティ種別・`ResourceLocation` の解決を引数ごとに 1 回だけ行ってキャッシュし、条件は参照比較（`state.is(block)`・`getType() == type`）にした。登録されていない ID は空気と誤一致させず `null`（条件は偽） |
| PB-4 | `BlockSearch`（新規）・`System.IsBlockNear`・`TargetBlock.FindAndTarget` | 半径の上限 16（旧 32）・1 tick あたり 4,096 ブロックまでの分割探索。セクションを中心から近い順に走査し、空気だけのセクション・パレットに対象を含まないセクション・未読込チャンクを飛ばす。結果は近い順に 64 件まで保持し、視線判定は近い候補から最大 8 回。エンティティ探索も種別で絞った `getEntities` と、近い順の最大 8 回の視線判定に変更 |
| PB-4 | `MobFakePlayerContext` | FakePlayer のプロファイルをモブの UUID から決定的に作る（`profileFor`。名前は `[Bot]` ＋ UUID 先頭 8 桁で 16 文字以内） |
| PB-4 | `MobTraitManager` | photosensitive / echolocation / fragrance / luminous_lure / noisy の判定を、モブごとの位相に加えて効果ごとに周期内の位相をずらした。範囲効果は 1 回 8 体まで、作用済み（発光の残りが長い・既にターゲットあり・移動中）の対象は除く。photosensitive は毎 tick から 20 tick ごとへ |
| PB-4 | `CustomBioMobRenderer.GeckoRendererHelper`・`ClientModEvents` | アニメーション状態はエンティティを弱参照し、クライアントの `EntityLeaveLevelEvent` で解放する。レンダラの作り直し（リソース再読込）で static の `RENDERER` を破棄する（GeckoLib 導入時のみ） |

##### 仕様の変更点・計画からの逸脱

- **`LoyalTarget` / `HitAndRun` は Java の Goal として実装した**（対応表の部品名置換では直らなかった）。`LoyalTarget` は「最後に攻撃した・攻撃してきた」の相手を部品で表せず、`HitAndRun` は離脱の移動先を部品で表せないため。`LoyalTarget` は半径 16 の最寄りプレイヤーを主人とみなし、主人を攻撃した相手・主人が攻撃した相手を狙う（プレイヤーと自身は除く）。`HitAndRun` は攻撃後 40 tick 離脱する。
- **archer は矢を所持しなくても撃つ**（スケルトンと同じ）。撃った矢はプレイヤーが回収できない。torch_placing はインベントリの松明を消費し、持っていなければ置かない。
- **`MachineMove` は到着後も目的地を保持する**（`mob.stop()` まで）。既存の `mob.moveTo` の挙動と GameTest に合わせた。
- **Lua の誤った部品定義の扱いが変わった**: 未登録・必須引数欠落の条件は、以前は無視されて条件なし（常に実行）だったが、常に偽（実行しない）になる。呼び出し元へのエラー化は PX-4 で行う。
- **Lua エラーの `LastError` 反映はモブの次の tick になる**（Lua スレッドから直接書かないため）。
- 部品の引数は既定値を持てるようになったため、`GoalCondition.*` / `GoalAction.*` で `distance` / `speed` / `radius` を省略できる。既存の呼び出し方はそのまま動く。

##### 破壊的変更（Java 側。Lua API の名前・引数は不変）

| 変更前 | 変更後 |
| :--- | :--- |
| `GoalComponentRegistry.ConditionComponent#test(mob, blackboard, LuaTable)` / `ActionComponent#execute(…, LuaTable)` | `(mob, Map blackboard, GoalDefinition.Args)` |
| `MobGoalRegistry.createGoal(name, mob, speed, LuaTable options, callbackId)`・`buildOptions` | `createGoal(name, mob, speed, Args)`・`buildPreset`・`isTargetGoal` |
| `new DynamicComponentGoal(mob, LuaTable)` | `new DynamicComponentGoal(mob, GoalDefinition[, name])` |
| `BehaviorDef#aiSetup`: `BiConsumer<CustomBioMobEntity, Integer>` | `CustomBehaviorRegistry.AiSetup`（`AiSink` への記録） |
| `CustomBioMobEntity#wasRunning`（public） | 廃止（非公開の再開待ちフラグ）。`aiErrorCount` を追加 |
| `EntityServerLuaVM#stopProgram` のみ | `shutdown()`（ワールドに触れない停止）・`hasActiveThread()`・`systemApi()` を追加 |

##### PB で追加したテスト

| テスト | 種別 | 検証内容 |
| :--- | :--- | :--- |
| `GoalComponentIntegrityTest` | 単体（15 件） | 全プリセットが既定オプションで組み立てられ、参照する部品がすべて登録済みで必須引数がそろう。旧名 14 種を参照しない。移動部品へ `speed` が渡る。ターゲット以外のプリセットの `canUse` が空でない。全ビヘイビアが登録済みの Goal だけを参照する（旧クラッシュ 4 種は Java の Goal）。ID・キーの一意性。引数宣言の型・重複。検証が未登録部品・必須引数欠落を報告する。`LuaTable` からの複製が独立・不変で関数を写さない。ID の参照解決と未登録 ID の `null`。FakePlayer プロファイルの決定性 |
| `BioMobBehaviorGameTests` | GameTest（`@GameTestGenerator` の 20 件＋12 件） | 全 20 ビヘイビアで「生成 → 200 tick → 保存・除去・同じ UUID で再生成 → 200 tick」が AI 部品エラー 0・Goal 数不変で通る。2 回の往復で traits / behaviors / abilities が重複しない。未登録ビヘイビアを含む NBT を読める。誤った部品が fail-closed になる。`BlockSearch` が分割・近い順・セクション省略で動く。Lua 実行中のモブを除去すると VM スレッド・タイマースレッドが残らない（メインスレッド待ち中も解放される）。Lua エラーがモブの tick で `LastError` に記録される。読込後の自動再開がワールド参加後に 1 回だけ起き、停止後は再開しない。代表動作（follower がプレイヤーへ近づく・wander が移動する・collector がアイテムを拾う・farming が小麦を壊す） |

検証: `./gradlew test`（97 件）・`./gradlew runGameTestServer`（51 件。最終形で連続 3 回成功。途中で見つかった wander テストの確率的な失敗は、止まっている間に散歩を発火し直す形へ直した）・`./gradlew runData`（生成物の差分なし）が通過。`RegistrySnapshotTest`・`CapabilitySnapshotGameTests` のスナップショットは不変。

##### 未実施・残した課題

- **spark による前後計測（BioMob 50 体）は未実施**。ゲームクライアントでの計測が必要なため、PX の作業中に実施して本欄へ追記する。探索の 1 tick あたり上限（4,096 ブロック）と範囲効果の上限（8 体）は、計測結果を見て調整する。
- メインスレッドを経由しない純 Lua の無限ループ（`while true do end`）は、スレッド割り込みでは止まらず、モブ除去後も Virtual Thread が CPU を使い続ける。`mob.getEnergy()` など一部の同期 API は今もメインスレッドを経由せずに Lua スレッドから読む。いずれも命令数予算を持つ tick 駆動ランナーへ移す [P3](#p3) で解消する（§10.1・§10.4 に記載）。
- ~~`aiBlackboard` の内部キー（探索キャッシュ・タイマー）は文字列連結のまま。`CraftItem` の材料指定は 20 tick ごとに `ResourceLocation` を解析する。~~ [PX-4](#px) で解消（部品インスタンスの型付き状態・構築時の 1 回解析）。

---

<a id="px"></a>

#### PX（完了）　拡張基盤: 宣言台帳とレジストリ（Lua API・Bio・Lua DSL）

Lua API・Lua イベント・特性・ビヘイビア・Goal 部品・外観を、**「宣言（Spec）を 1 つ書いて登録 1 行を足すだけ」** で追加できる構造へ移す。VM への注入・予約グローバル名・エディタ補完・BioPrinter の UI・翻訳・整合テストは、すべてレジストリから派生させる（決定 LJ・LK・LL）。P2 以降はコンパイルブロック用の API・イベント・VM 種別（Sealed）を大量に追加するため、その受け皿としてコンパイル化より先に行う。

##### 調査結果（2026-12-16・コード読解）

**追加に必要な手作業**

| 追加したいもの | 現在触る場所 | 抜けたときに起きること |
| :--- | :--- | :--- |
| マシン用 Lua API | ① API クラス（`@LuaFunction`）② `IMainframeAPI` 実装 ③ `MainframeComponentData#addLuaAPI` ④ `APIRegistry.MachineAPIRegistry#registerAPIs` ⑤ `ServerLuaVM.BASE_SYSTEM_GLOBALS` ⑥ `MainframeConstants.API_*` と `MainframeComponentRegistry#addApi`。`scheduler.lua` で包む関数は、補完を `APIRegistry` に別途手書きする | ③ は一度も呼ばれておらず、`LuaAPIRegistry` は空のまま（git 履歴にも呼び出しがない）。補完には出るのに実行時は存在しない。⑤ の漏れは、API テーブルがユーザーメモリとして NBT へ保存される原因になる（`extractMemoryToTag` が予約名で除外しているため） |
| Entity 用 Lua API | ① API クラス ② `EntityServerLuaVM#initSandboxAndAPIs` への直書き ③ `APIRegistry.EntityAPIRegistry` ④ `EntityServerLuaVM.SYSTEM_GLOBALS` | ②〜④ の名前がずれても検出されない。`registerAPI` は `ServerLuaVM` からの複製で、修正が片方にしか入らない |
| Lua イベント | Java の `triggerEvent("…")` 文字列、`APIRegistry#registerEvents`、各 VM の予約名一覧、`scheduler.lua` の配送 | `"hurt"` を発火しているが予約名は `on_hurt` で、ユーザーの `on_hurt` は呼ばれない。Entity VM の `on_tick` / `on_reach_target` は発火元がない。Entity VM の補完にマシン用イベントが出る |
| 特性 | ① `ModTraits`（ステータス補正・ja/en 文言）② `MobTraitManager` のフラグと `updateTraits` ③ `CustomBioMobEntity`（`tick`・`hurt`・`doHurtTarget`・`die`・`causeFallDamage`・`travel`）④ `MobInteractHandler` | 振る舞いが 4〜5 ファイルに散る。ID がリスト添字のため、途中に挿入すると BioPrinter に保存済みの選択がずれる |
| ビヘイビア | ① `CustomBehaviorRegistry`（手動の連番 `id`）② `MobGoalRegistry` のプリセット（部品名は文字列）③ 特殊扱いなら `AITab` のマジックナンバー（`19` = mechanical） | 未登録の Goal 名で NPE（PB で判明）。`1 << id` のため 32 個が上限 |
| Goal 部品 | `GoalConditions` / `GoalActions` の static フィールド＋アノテーション（自動収集） | 収集は良い設計。ただし引数が `"str:name"` 文字列で型がなく、引数の解釈と誤りの検出が毎 tick の実行時になる |
| 外観 | `AppearancePresets` の固定リスト、`CustomBioMobRenderer` の if 連鎖 | 描画とサーバー側の許可リストが別管理 |

**活かす既存の仕組み**: `GoalComponentRegistry` のアノテーション自動収集、`@LuaFunction` のメタデータ（エディタのノード定義まで生成できている）、`MainframeComponentRegistry` の Builder、`DeviceAPIRegistry`、エディタがサーバーからカタログを取得する方式（JS 側に API 名の直書きがない）。

##### 目標構造

```text
宣言（Spec）1 つ ──登録 1 行──▶ レジストリ（NeoForge カスタムレジストリ / ID = ResourceLocation）
                                  │ 起動時に凍結し、参照の整合を検証する
      ┌────────────┬──────────────┼──────────────┬──────────────┬────────────┐
  VM への注入    予約グローバル名   エディタカタログ   BioPrinter UI・生成   翻訳（datagen）  整合テスト
  （LuaBinder）  （メモリ保存除外）  （get_api_data）   （解放判定・保存）
```

| レジストリ（キー） | 宣言型（置き場所） | 主な項目 | 置き換える既存物 |
| :--- | :--- | :--- | :--- |
| `lunex:lua_module` | `LuaModuleSpec`（`lua/`） | 名前空間、対象 `VmKind`、必要機能（`requiredFeature`）、インスタンス生成、API クラス、Lua 前処理スクリプト（`scheduler.lua` から分割したラッパー）、定数表 | `IMainframeAPI` / `LuaAPIRegistry`、`APIRegistry` の各サブクラス、`EntityServerLuaVM` の直書き、`ClientScriptManager#injectAPI`、`MainframeConstants.API_*`、予約名一覧 |
| `lunex:lua_event` | `LuaEventSpec`（`lua/`） | イベント名、ハンドラのグローバル名（`on_hurt` 等）、対象 `VmKind`、引数スキーマ、説明。Java からは `LuaEvents.HURT.fire(vm, …)` で発火する | `triggerEvent("…")` の文字列、`registerEvents` |
| `lunex:bio_trait` | `TraitSpec`（`bio/entity/traits/`） | 分類、前提特性、必要素材、ステータス補正、**フック**（`onTick` / `onIncomingDamage` / `onHurtBy` / `onAttack` / `onDeath` / `onFall` / `onInteract` / `onTravel`）、説明 | `ModTraits`＋`TraitRegistry`、`MobTraitManager` のフラグ群、各ファイルの分岐 |
| `lunex:bio_behavior` | `BehaviorSpec`（`bio/entity/`） | 既定で解放か、解放条件、排他グループ（mechanical 等）、AI 構成（Goal プリセットの参照） | `CustomBehaviorRegistry`、`1 << id` マスク、`AITab` の `19` |
| `lunex:goal_component` | `GoalComponentSpec<P>`（`bio/entity/goals/`） | 種別（条件 / アクション）、引数スキーマ `ParamSchema`、必要特性、`compile(引数) → 型付き状態を持つ実行インスタンス`、説明 | `GoalComponentRegistry` の文字列引数、`aiBlackboard` の文字列キー |
| `lunex:goal_preset` | `GoalPresetSpec`（`bio/entity/goals/`） | 部品の宣言定数を直接参照する型付き Builder で組む（例: `GoalPresetSpec.builder().canUse(Conditions.ENTITY_NEAR.with(…))`） | `MobGoalRegistry#buildOptions` の無型 `LuaTable` |
| `lunex:bio_appearance` | `AppearanceSpec`（`bio/`）＋クライアント専用の描画登録（`bio/client/`） | 許可条件（shapeshifter / mechanical）、描画の割り当て | `AppearancePresets`、レンダラの if 連鎖 |

**共通部品**

- `VmKind`（`MACHINE` / `ENTITY` / `CLIENT`、P3 で `SEALED` を追加）: VM と WebSocket セッションが保持し、`vmId` の接頭辞判定を廃止する。
- `LuaDoc`・`LuaType`・`ParamSchema`: 説明（ja/en）・引数・戻り値・非同期・実行ピンの共通モデル。`@LuaFunction`（メソッド用は今の書き方のまま）、イベント、Goal 部品のすべてがこのモデルへ変換される。`"str:name"` 形式は移行中だけ読み取り、`LuaType` 列挙へ置き換える。
- `LuaBinder`（`lua/`）: Java オブジェクトを Lua テーブルへ結び付ける処理の唯一の実装。`ServerLuaVM` と `EntityServerLuaVM` の複製を統合する。
- `EditorCatalog`: `get_api_data` の応答を、`VmKind` に応じて台帳から生成する。`LocalWebSocketServer` 内の Goal 部品の特別扱いもここへ統合する。
- 起動時検証: 全レジストリの凍結後に参照（前提特性・プリセット→部品・ビヘイビア→プリセット・モジュール→マシン機能）を解決し、開発環境では解決失敗で起動を止める（決定 LH）。

**配置と P1 の規則との関係**: レジストリのキーと `DeferredRegister` は `common/registry/ModRegistries` に置く（運用ルール 4 のまま）。宣言型はそれを使うドメイン（`lua/`・`bio/`）に置き、Lua 公開 API の実装クラスは今どおり `api/` に置く。NeoForge カスタムレジストリにすることで、他 MOD（アドオン）も自分の `DeferredRegister` から `lunex:*` レジストリへ追加できる。通信では数値 ID を使わず、ID 文字列で送る。

##### 実施手順

1. **PX-0　基準線の固定**
   - `VmKind` ごとの `get_api_data` 応答と、VM 初期化直後のグローバル名一覧をスナップショット化する（`src/test/resources/snapshots/` または GameTest）。
   - マシン VM で `fs` / `net` / `inventory` 等が実際に存在するかをゲーム内で確認し、結果を本節に記録する（静的には登録経路がない）。
2. **PX-1　台帳基盤**
   - 7 つのカスタムレジストリと、`LuaDoc` / `LuaType` / `ParamSchema` / `VmKind` を追加する。
   - `DeclarationLedgerTest`（下記）の骨組みと、起動時検証を入れる。
3. **PX-2　Lua モジュール・イベント**
   - 既存の全 API（マシン 14 種＋`system`、Entity の `mob` / `goal` / `system`、クライアントの fetch）を `LuaModuleSpec` へ移し、`LuaBinder` で注入する。予約名と補完は台帳から派生させる。
   - `scheduler.lua` を、中核（スケジューラ・`system.*`）と、モジュールごとの前処理（`http` / `fs` / `mcNet` / `mcLAN` のラッパー）へ分割し、それぞれの説明を同じ宣言に持たせる。
   - イベントを `LuaEventSpec` へ移し、発火を宣言定数経由に限定する。`on_hurt` が呼ばれない問題と、Entity VM のイベント一覧を直す（`"hurt"` のリスナーも引き続き動くよう、リスナー名とハンドラ名を分けて宣言する）。
   - マシン API の登録漏れを、この移行で解消する。
   - 旧経路（§10.4 の PX 行）を削除する（決定 LF）。
4. **PX-3　Bio の宣言化**
   - 特性を `TraitSpec` へ移し、効果をフックとして同居させる。`MobTraitManager` は、有効な特性のフックをフック種別ごとに前計算した一覧へ配送するだけの役にする（効果を持たないフックは毎 tick 回さない）。
   - ビヘイビアを `BehaviorSpec` へ移す。排他グループで mechanical の特殊扱いを表し、32 個の上限をなくす。
   - 外観を `AppearanceSpec` へ移す。
   - BioPrinter の NBT と通信を ID 文字列へ切り替える。旧 int 配列は、現在の並び順を固定した対応表（`LegacyBioIds`）で読み替える。モブの NBT の素の文字列（`vitality`）は `lunex:` 名前空間として読む。
5. **PX-4　Goal 部品と Lua DSL**
   - 部品を `GoalComponentSpec` へ移す。引数は `ParamSchema` で型・既定値・必須を宣言し、`compile` で型付きの実行インスタンスを作る。`aiBlackboard` の内部用文字列キーは、インスタンスの状態へ置き換える（ユーザーに見える `state_*` キーは残す）。
   - プリセットを型付き Builder の `GoalPresetSpec` へ移し、部品を名前の文字列で参照しない。
   - `GoalCondition.*` / `GoalAction.*`（Lua DSL）と `mob.buildGoal` は、呼び出し時に検証する。未知の部品・未知の引数・型違いは、部品名と引数名を含む `LuaError` として呼び出し元へ返す。
6. **PX-5　追加手順の固定**
   - 下の「追加手順」を本節で確定させる。
   - GameTest 用 MOD（`lunex_gametest`）から `lunex_gametest:` 名前空間で、6 種類の拡張点（Lua モジュール・イベント・特性・ビヘイビア・Goal 部品・外観）を 1 つずつ宣言し、VM・カタログ・UI に現れることを確かめる（アドオン経路の証明）。
   - `PackageLayoutTest` に、台帳を迂回する書き方の検出を追加する（`new SuggestionDef(`・`LuaBinder` 以外での `registerAPI`・`triggerEvent("` の文字列リテラル・`1 << def.id()` など）。

<a id="px-howto"></a>

##### 追加手順（確定）

宣言はすべて「Spec の宣言 → `DeferredRegister` へ登録 1 行」で、ID は `<modid>:<path>` の `ResourceLocation`。Lunex 本体は `common/registry/ModRegistries` の `DeferredRegister`（`LUA_MODULES` / `LUA_EVENTS` / `BIO_TRAITS` / `BIO_BEHAVIORS` / `BT_NODES` / `BIO_APPEARANCES`。PT で `GOAL_COMPONENTS` / `GOAL_PRESETS` を `BT_NODES` に置き換えた）へ、アドオンは自分の `DeferredRegister.create(ModRegistries.*_KEY, modid)` へ登録する。宣言の置き場所は、本体では `api/LuaModules`・`api/LuaEvents`・`bio/entity/traits/ModTraits`・`bio/entity/ModBehaviors`・`bio/entity/bt/BtNodes` / `BtConditions` / `BtActions`・`bio/ModAppearances`。実例は GameTest 用 MOD の `gametest/addon/GameTestAddon`（6 種類を 1 つずつ宣言）。

| 追加するもの | 書くもの | 自動で反映されるもの |
| :--- | :--- | :--- |
| Lua API モジュール | API クラス（メソッドに `@LuaFunction`）と `LuaModuleSpec.builder(VmKind…).api("名前", Api.class, ctx -> new Api(…))`（必要なら `.requires(機能)`・`.prelude(パス, 順序, 定義するグローバル…)`・`.constants(…)`）を登録 | 対象 VM への注入（必要機能がなければ「not found を通知する無効テーブル」）、予約名（メモリ保存から除外）、エディタ補完 |
| Lua イベント | `LuaEventSpec.builder("リスナー名", VmKind…).handler("on_…").arg(名前, LuaType)…describe(ja, en)` を登録。発火は `SPEC.get().fire(vm, 引数…)` | `on_…` ハンドラと `addEventListener("リスナー名")` の両方の呼び出し、予約名、補完、対象 VM の絞り込み |
| 特性 | `TraitSpec.builder(分類).name(en, ja).describe(en, ja).requires(前提…).material(アイテム, 数).status(補正…).on*(フック)` を登録 | BioPrinter の一覧・前提ツリー・解放判定、ステータス計算、フックの配送（フックを持つ特性だけを前計算して回す）、保存 |
| ビヘイビア | `BehaviorSpec.builder().name(en, ja).describe(en, ja).unlockedByDefault()` または `.unlockWith(アイテム, 数)` / `.unlockWhen(…)`、必要なら `.exclusive()`、`.tree(Stage.WORK, 部分木)`（段ごとに 1 つ。部分木は `BtNodes.sequence(…)` や `BtActions.MOVE_TO.with("key", "harvest", …)` で組む）を登録 | AI タブ、解放判定、排他（最大 3 つ）、生成、保存、段への差し込み、`bt.behavior("ID")`、起動時の木の検証（引数・子の数・黒板のキー） |
| BT ノード（PT） | `BtNodeSpec.register(登録先, BtNodeSpec.action("名前")`（または `condition` / `decorator` / `composite`）`.param(名前, LuaType[, 既定値])`・`.reads(引数, 黒板の型)` / `.writes(…)`・`.children(最小, 最大)`・`.describe(ja, en)`・`.create((p, children) -> new BtNode() {…}))`。名前は snake_case | Lua（`bt.action.名前{…}` / `bt.cond.名前{…}`）、補完、ツリーエディタの一覧、呼び出し時と起動時の検証（引数・子の数・黒板のキーの読み書き） |
| 外観 | `AppearanceSpec.of(Access.ANYONE / SHAPESHIFTER / MECHANICAL)`（変種があれば `family`）を登録し、クライアント側で `AppearanceRenderers.register(ID, 生成関数)` を 1 行（既存の描画を使うなら `AppearanceRenderers.sameAs(既存 ID)`） | Model タブ、サーバー側の許可判定、描画の振り分け |

- **翻訳**: 本体の特性・ビヘイビアは宣言の `name` / `describe`（en / ja）を `runData` が `trait.<ns>.<path>.name` / `.desc`・`behavior.<ns>.<path>.name` / `.desc` へ書き出す（キーは旧版と同一）。アドオンは同じキーを自分の言語ファイルに書く（例: `src/gametest/resources/assets/lunex_gametest/lang/`）。Lua API・イベント・Goal 部品の説明は宣言の ja / en をエディタがそのまま表示する。
- **検証**: 起動時（`FMLLoadCompleteEvent`）に `DeclarationLedger.validate()` が、グローバル名・ハンドラ名・部品名・プリセット名の重複、前提特性・必要特性・素材・必要機能・前処理スクリプトの存在、前提の循環、ビヘイビア→プリセット→部品の参照と引数（PT 以降は BT ノードの Lua 名の一意性・予約名、ビヘイビアの木の検証）を検査する。開発環境では 1 件でも問題があれば起動を止め、本番では ERROR ログに出す。
- **してはいけないこと**（`PackageLayoutTest` が検出）: 補完の手書き（`new SuggestionDef(` は `EditorCatalog` だけ）、`registerAPI(` / `injectAPI(` による直接注入、`triggerEvent("…")` / `enqueueEvent("…")` の文字列イベント、`1 << x.id()` のマスク、`traits.contains("…")` の素のキー判定、`"trait.lunex.…"` の手書き翻訳キー、削除した旧登録簿の参照。

##### PX の範囲外

- 既存の Lua 関数名・引数は変えない（`on_hurt` が呼ばれるようになるなど、PX-0 のスナップショットとの差分として明示する修正だけを行う）。
- Entity VM の tick 駆動ランナーへの移行は [P3](#p3)（Sealed ランナーと共通基盤）。P3 の Sealed ランナーは `VmKind.SEALED` として、Lua モジュール台帳から使える API を選ぶ。
- 特性・ビヘイビアをデータパック（JSON）で定義できるようにするのは将来の拡張とする。PX では Java の宣言だけを扱うが、宣言型は Codec 化できる形（純データ＋フック参照）にしておく。

**完了条件**　6 種類の拡張点がそれぞれ「宣言・登録 1 行・翻訳」だけで追加でき、GameTest 用 MOD からのサンプル宣言が VM・エディタカタログ・BioPrinter UI に現れること。`DeclarationLedgerTest` が成功し、PX-0 のスナップショットとの差分が本節に挙げた意図的な修正だけであること。旧 NBT（BioPrinter の int 配列・素の特性キー）を持つワールドが同じ選択・同じ特性で読み込めること。§10.4 の PX 対象の旧経路が削除されていること。

**到達点**　完了（2026-12-16）。完了条件をすべて満たした: GameTest 用 MOD からの 6 種類のサンプル宣言が VM・エディタカタログ・BioPrinter の一覧・生成に現れ（`LedgerAddonGameTests`）、`DeclarationLedgerTest` が成功し、PX-0 のスナップショットとの差分は下記「PX-0 との意図的な差分」だけ。旧 NBT は同じ選択・同じ特性で読める。§10.4 の PX 行の旧経路は削除済み。

##### PX-0 で判明したこと（ゲーム内確認）

- **マシン VM の実行時グローバルは `system` / `Direction` / `DEVICE` だけだった**。`fs`・`net`・`inventory` などのマシン API 14 種は補完には出るが実行時には存在しなかった（静的調査どおり `addLuaAPI` が呼ばれていなかった）。PX-2 で台帳から注入するようにした。
- Entity VM の `on_hurt` は呼ばれず（Java は `"hurt"` を発火）、`on_tick` / `on_reach_target` は発火元がなかった。

##### 実施内容

| 手順 | 対象 | 内容 |
| :--- | :--- | :--- |
| PX-0 | `EditorCatalogSnapshotTest`（単体）・`LuaGlobalsSnapshotGameTests`（GameTest） | `VmKind` ごとのエディタカタログ・Goal 部品・予約名（`src/test/resources/snapshots/editor_catalog.txt`）と、実行中のマシン VM・Entity VM のグローバル名とテーブルのキー（`src/gametest/resources/snapshots/lua_globals.txt`）を固定。以後の差分はすべてレビューして再生成した |
| PX-1 | `ModRegistries`・`lua/LuaSchema`・`lua/VmKind`・`common/registry/DeclarationLedger` | 7 つの NeoForge カスタムレジストリ（`lunex:lua_module` / `lua_event` / `bio_trait` / `bio_behavior` / `goal_component` / `goal_preset` / `bio_appearance`。同期なし）。`LuaType`・`LuaDoc`・`Param`・`ParamSchema`（検証・旧 `"str:name"` 形式への変換）。起動時検証 |
| PX-2 | `lua/LuaModuleSpec`・`LuaEventSpec`・`LuaBinder`・`EditorCatalog`・`api/LuaModules`・`api/LuaEvents` | 既存の全 API（マシン 14 種＋`system`、Entity の `mob` / `goal` / `system` / Goal DSL、クライアントの fetch）を宣言へ移し、3 種類の VM が `LuaBinder.install(globals, VmKind, …)` で注入。予約名・補完は台帳から派生。`scheduler.lua` を中核と `modules/http.lua`・`modules/fs.lua` に分割し、配送は `ev.handler or ev.name`。`LuaBinder` は Java 側が投げた `LuaError` を LuaJ の `vm error:` で包まずに返す |
| PX-3 | `TraitSpec`・`TraitEffects`・`ModTraits`（92 種）・`MobTraitManager` | 特性の効果をフック（`onTick` / `onIncomingDamage` / `onHurtBy` / `onAttack` / `onDeath` / `onFall` / `onTravel` / `onInteract`・優先度付き）として宣言に同居。`MobTraitManager` は有効な特性のフックを種別ごとに前計算して配送するだけ |
| PX-3 | `BehaviorSpec`・`ModBehaviors`（20 種）・`LegacyBioIds` | 排他（mechanical）・解放条件・AI 構成（プリセット参照）を宣言化。選択規則（最大 3・排他は単独）を `BehaviorSpec.toggled` に集約。旧連番・旧添字は固定の対応表で読み替え |
| PX-3 | `AppearanceSpec`・`ModAppearances`・`bio/client/AppearanceRenderers`・`CustomBioMobRenderer` | 外観の許可条件と変種（`gecko:<種類>`）を宣言化し、描画は ID → 生成関数の対応で振り分け（重複登録は例外） |
| PX-3 | `BioPrinterBlockEntity`・`BioPrinterSelectC2SPacket`（新規）・`AITab` / `TraitTab` ほか UI | 選択を ID 文字列で保存（`SelectedBehaviorIds` / `SelectedTraitIds`）・送信。旧 int 配列は読み込みだけ対応。`CustomBioMobEntity` の特性・ビヘイビアも ID で保持・保存し、素のキーは `lunex:` として読む |
| PX-4 | `GoalComponentSpec`・`GoalConditions` / `GoalActions`（各 22 種）・`GoalDefinition`・`DynamicComponentGoal` | 部品を型付き引数（`ParamSchema`）と `compile`（構築時に 1 回だけ引数を解析し、状態を持つ実行インスタンスを作る）で宣言。探索キャッシュ・タイマー・クールダウンは部品インスタンスの状態に（`aiBlackboard` には `state_*` と `timer_*` だけが残る）。部品をまたぐ移動・採掘中の印は `CustomBioMobEntity#aiBusyUntil` |
| PX-4 | `GoalPresetSpec`・`GoalPresets`（12 種）・`BehaviorGoals` | プリセットは部品の宣言定数（`Ref.with(…)`）を直接参照する Builder で組み、オプションを `ParamSchema` で宣言。Java の Goal 4 種＋`LoyalTarget` / `HitAndRun` も同じ台帳 |
| PX-4 | `api/bio/CustomGoalAPI`・`MobEntityAPI#addGoal` / `#buildGoal` | DSL・`buildGoal`・`addGoal` は呼び出し時に検証し、未知の部品・未知の引数・型違い・必須引数の欠落・未登録プリセットを、部品名と引数名を含む `LuaError` で返す |
| PX-5 | `gametest/addon/GameTestAddon`・`GameTestAddonAPI`・`GameTestAddonClient`・`LunexGameTestMod` | `lunex_gametest:` 名前空間で Lua モジュール `gtaddon`（`ping`）・イベント `gt_ping`（`on_gt_ping`）・特性 `sturdy`（被ダメージ半減のフック）・ビヘイビア `idle_spin`・Goal 部品 `GameTest.Spin`＋プリセット `GameTestSpin`・外観 `robot`（機械系、描画はタートルを流用）を宣言。Lunex 本体のコードには手を入れていない |
| PX-5 | `PackageLayoutTest` | 台帳を迂回する書き方の検出を 4 件追加（上の「してはいけないこと」） |

##### PX-0 との意図的な差分

| 対象 | 変更 |
| :--- | :--- |
| マシン VM の実行時グローバル | `fs`・`net`・`inventory` などのマシン API が実際に注入される（必要機能を持たない構成では、呼ぶと「not found」を通知する無効テーブル）。必要機能の判定を直した。`printer` は必要機能を指定しない |
| マシン VM の補完 | `probe` を追加（実在するが補完になかった）。イベントは `on_init` / `on_tick` / `net_receive` / `net_wan_receive` / `network_updated` / `on_fetch_request` / `websocket_message` / `websocket_closed`（発火元のない `on_click` / `on_redstone` / `on_item_in` を削除） |
| Entity VM | イベントは `on_init` / `on_click` / `on_hurt`（発火元のない `on_tick` / `on_reach_target` とマシン用イベントを削除）。**`on_hurt` が呼ばれるようになった**（`addEventListener("hurt", …)` も引き続き動く） |
| クライアント VM の補完 | 実在しない `require` / `parallel` / `system` / `events` を削除 |
| 予約名 | 台帳（モジュールのグローバル・イベントハンドラ名）から派生 |
| エディタ（WebSocket） | Goal 部品のノード定義は Entity VM のセッションにだけ送る |
| `scheduler.lua` | 使われていない `mcNet` / `mcLAN` のラッパーと `"dispatchEvent"` 分岐を削除 |

##### 仕様の変更点・計画からの逸脱

- **Lua からの誤りは `LuaError` になった**: `GoalAction.*` / `GoalCondition.*`（DSL）・`mob.buildGoal`・`mob.addGoal` は、未知の部品・未知の引数・型違い・必須引数の欠落・未登録プリセット・未知のオプションで、部品名と引数名（例: `GoalAction.TargetBlock.Place: 必須引数 blockID がない`）を含む `LuaError` を投げる。以前は WARN と fail-closed（常に偽の条件・除外されるアクション）だった。`pcall` で捕まえられる。保存済みの定義（NBT）や Java からの構築は、従来どおり WARN と fail-closed。
- **引数の型変換**: 数値を渡す引数に数値の文字列（`"3"`）、文字列の引数に数値を渡しても受け付ける（旧版の実行時解釈と同じ寛容さ）。空文字列は「省略」として扱う。
- **部品の状態は部品インスタンスごと**: クールダウン・探索キャッシュは、同じモブの別の Goal にある同じ部品とは共有しない。`Self.TimeInState` は Goal の開始からの経過で数える。
- **`isNot`** は条件にだけ指定できる（アクションに付けると `LuaError`）。
- BioPrinter のメニューから、選択ビヘイビアのビットマスクを送っていたデータスロットを削除し、選択の切り替えは `BioPrinterSelectC2SPacket`（ID 文字列）で送る（`clickMenuButton` の 100 番台・200 番台は廃止）。
- 計画の「`GoalComponentIntegrityTest` を `DeclarationLedgerTest` に吸収」はせず、Goal 部品・プリセット・DSL の詳細は `GoalComponentIntegrityTest` に残し、台帳全体の整合は `DeclarationLedgerTest` に分けた。
- 単体テストと GameTest は同じクラスパスで `lunex_gametest` も読み込むため、Lunex 本体の件数・スナップショットを固定するテストは `lunex` 名前空間だけを数える（アドオンの宣言はスナップショットから除き、`LedgerAddonGameTests` で検証）。

##### 破壊的変更（Java 側・保存形式・通信）

| 変更前 | 変更後 |
| :--- | :--- |
| `IMainframeAPI`・`APIRegistry`（`MachineAPIRegistry` / `EntityAPIRegistry`）・`ClientAPIRegistry`・`ServerLuaVM#registerAPI`・`EntityServerLuaVM#registerAPI`・`ClientScriptManager#injectAPI` | `LuaModuleSpec`＋`LuaBinder.install(globals, VmKind, …)`・`EditorCatalog` |
| `triggerEvent("hurt", …)` などの文字列イベント | `LuaEvents.X.get().fire(vm, …)` |
| `ModTraits` のリスト・`TraitRegistry` の添字 ID・`MobTraitManager` の boolean フラグ | `TraitSpec`（`ResourceLocation` ID・フック）・`TraitRegistry` は台帳の窓口 |
| `CustomBehaviorRegistry.BehaviorDef`（`int id`・`1 << id`） | `BehaviorSpec`・`ModBehaviors`（`ResourceLocation` ID） |
| `AppearancePresets` | `AppearanceSpec`・`ModAppearances`・`AppearanceRenderers` |
| `GoalComponentRegistry`・`GoalConditionDef` / `GoalActionDef`・`GoalDefinition.Args`・`MobGoalRegistry` | `GoalComponentSpec`（`Ref`・`Params`）・`GoalPresetSpec`・`GoalPresets` |
| `CustomBioMobEntity#initializeMob(List<String> traits, …, List<String> behaviors, …)`・`traits` / `behaviors` が文字列 | `Collection<ResourceLocation>` / `List<ResourceLocation>` |
| `BioMobGenerator.calculateStatus(Map, List<String>)`・`generateMob(…, List<Integer> selectedBehaviors, List<Integer> selectedTraits)`（添字・連番）・`getTraits` | `calculateStatus(Map, Collection<ResourceLocation>)`・`generateMob(…, List<ResourceLocation> behaviors, List<ResourceLocation> traits)`。`getTraits` は廃止 |
| BioPrinter NBT `SelectedTraits` / `SelectedBehaviors`（int 配列） | `SelectedTraitIds` / `SelectedBehaviorIds`（ID 文字列のリスト）。旧形式は読み込みのみ |
| モブ NBT `Traits` / `Behaviors` の素のキー（`vitality`） | ID 全体（`lunex:vitality`）で保存。素のキーは `lunex:` として読む |
| `BioPrinterMenu#clickMenuButton`（100＋添字 / 200＋ID） | `BioPrinterSelectC2SPacket(containerId, trait, id)` |

##### PX で追加・更新したテスト

| テスト | 種別 | 検証内容 |
| :--- | :--- | :--- |
| `DeclarationLedgerTest`（新規） | 単体（15 件） | `DeclarationLedger.validate()` が空。各台帳の Lunex 本体の宣言数（特性 92・ビヘイビア 20・部品 44・プリセット 12・外観 5）。`hurt` イベントのリスナー名とハンドラ名。予約名が台帳から派生。特性のキー・解放・フックの有無。`LegacyBioIds` の表が現在の宣言順と一致。ビヘイビアの選択規則（最大 3・排他）。mechanical の解放条件。翻訳キーが旧版と同一。素材一覧 |
| `GoalComponentIntegrityTest`（作り直し） | 単体（23 件） | 全プリセット・全ビヘイビアの参照と引数がそろう。部品の宣言（各 22）・ID と名前の対応。検証メッセージに部品名と引数名が入る。`LuaType` の型変換。DSL の誤りが `LuaError`。空文字列は省略。`LuaTable` からの複製。`Params` の ID 解決。部品インスタンスが独立。FakePlayer |
| `AppearanceSpecTest`（`AppearancePresetsTest` を置換） | 単体（5 件） | 外観の正規化・変種の解決・許可条件・Model タブの有無 |
| `EditorCatalogSnapshotTest`（PX-0） | 単体（1 件） | `VmKind` 別のエディタカタログ・Goal 部品・予約名のスナップショット |
| `PackageLayoutTest`（4 件追加） | 単体（計 10 件） | 台帳を迂回する書き方がないこと |
| `LuaGlobalsSnapshotGameTests`（PX-0） | GameTest（1 件） | 実行中のマシン VM・Entity VM のグローバル名のスナップショット（アドオンのグローバル・DSL 分類は除く） |
| `LedgerAddonGameTests`（新規） | GameTest（7 件） | アドオン込みで台帳の参照が解決する。アドオンの API・イベント・部品が両 VM の補完・予約名・ノードエディタに出る。特性・ビヘイビア・外観が BioPrinter の一覧と解放判定・Model タブ・許可判定に出て、選択が ID 文字列で保存される。アドオン特性のフックで被ダメージが半分になり、アドオンのビヘイビア → プリセット → 部品でモブが回る。Entity VM で `gtaddon.ping` が動き、`on_hurt` と `"hurt"` リスナー・`on_gt_ping` が呼ばれ、DSL・`buildGoal`・`addGoal` の誤りが `LuaError`（`vm error` で包まれない）で返る。旧 BioPrinter の int 配列と、モブ NBT の素のキーが同じ選択・同じ特性で読める |
| `TargetSharingGameTests`（実機確認で追加） | GameTest（3 件） | プレイヤーを追従中でも collector がアイテムを拾う。follower＋lumberjack がプレイヤーのそばの原木を壊し切る。プレイヤーをターゲット中の防衛 Goal が敵へ乗り換えて攻撃する |
| `StringMetatableTest`（実機確認で追加） | 単体（2 件） | VM が `StringLib` より先に初期化されても文字列のメソッド呼び出しが使える |
| `BioMobBehaviorGameTests`・`BioMobGridGameTests` | GameTest | ID ベースの API へ追従（検証内容は不変） |

検証: `./gradlew test`（126 件・全件成功。PB 完了時 97 件）・`./gradlew runGameTestServer`（62 件。実機確認の修正後の最終形で連続 3 回成功。起動時検証は「問題なし」。途中で PB の VM 寿命テスト `discardReleasesThreadWaitingForMainThread` が 1 回だけ失敗した。原因はスレッドの終了が実時間（50ms 周期）で起きるのに、GameTest サーバーは tick を詰めて進めるため 200 tick では足りないことがあるため。実時間に依存する 2 件の制限を 1,200 tick へ広げた。永久待ちの再発は引き続き検出できる）・`./gradlew runData`（生成物の差分なし。特性 184 キー・ビヘイビア 40 キーは旧版と同一）が通過。`RegistrySnapshotTest`・`CapabilitySnapshotGameTests` のスナップショットは不変。

##### 実機確認で判明・修正した不具合（2026-12-16）

`runClient` で、Lua 制御モブに Goal の DSL・イベント・グリッド移動を一通り使うスクリプト（自己診断付き）を動かして確かめた。GameTest では再現していなかったものがあり、それぞれ修正して回帰テストを足した。

| 症状 | 原因 | 修正・回帰テスト | PX 前から |
| :--- | :--- | :--- | :---: |
| VM の中で `s:find(…)` など文字列のメソッド呼び出しが、サーバーを再起動するまで「attempt to index ? (a string value)」になる | `BaseLuaVM` のコンストラクタが、LuaJ の `StringLib` より先に `__index` のない文字列メタテーブルを作っていた（`StringLib` はメタテーブルが無いときだけ設定する）。JVM で最初に作られた VM の順序しだいで起きる | `injectStringMetatable` で先に `StringLib` を読み込ませ、`__index` が欠けていれば補う。`StringMetatableTest`（修正前のコードで失敗することを確認） | はい |
| 窒息など、無敵時間中に弾かれた被ダメージでも `on_hurt` が毎 tick 呼ばれる | ダメージが入ったか（`wasHurt`）に関係なく発火していた | 実際にダメージが入ったときだけ発火。`LedgerAddonGameTests` で同じ tick の 2 回目は呼ばれないことを検証 | はい |
| プレイヤーの近くでは、アイテムを拾わない（collector・`PickupItem`）、敵を狙えない | ターゲット欄はモブに 1 つで Goal どうしが共有するが、`TargetEntity.FindAndTarget` は生きたターゲットがいると別の種類でも探さず、プリセットも「ターゲットが空」のときしか探さなかった | `FindAndTarget`（エンティティ・ブロック）は「探している種類を捕まえていれば維持、別の種類なら探して見つかれば乗り換え」に変更。プリセット（`FollowPlayer`・`PickupItem`・`Breeder`・農業・伐採）は `IsSet` ではなく `IsType` で判定。`TargetSharingGameTests` | はい |
| follower と他のビヘイビアを組むと、プレイヤーのそばでも他のビヘイビアが動かない | `FollowPlayer` の開始条件が「プレイヤーが近くにいる」だけで、そばにいても移動・視線を握り続けた | プレイヤーが `stopDist` より離れているときだけ動き、そばでは他のビヘイビアに譲る。`TargetSharingGameTests` | はい |
| 「○ブロック以内」のエンティティ判定が、斜め方向では指定の約 1.4 倍まで真になる | 当たり判定の箱を広げた範囲で集めて、距離で絞っていなかった | 実際の距離（球）で絞る（`System.IsEntityNear`・`TargetEntity.FindAndTarget`）。`followerApproachesPlayer` | はい |
| 伐採・`mob.dig` の採掘が 5 倍遅く、途中で他の Goal に割り込まれて原木を壊し切らない | 採掘を代行する FakePlayer は tick されず接地状態が偽のままで、バニラの「空中では採掘速度 1/5」が掛かっていた | FakePlayer の接地状態をモブに合わせる。`TargetSharingGameTests` の伐採 | はい |

挙動の変更（Lua から見えるもの）: `GoalAction.TargetEntity.FindAndTarget` / `GoalAction.TargetBlock.FindAndTarget` は、別の種類をターゲット中でも探して乗り換える。`FollowPlayer` はプレイヤーのそば（`stopDist` 以内）では動かない。`on_hurt` / `"hurt"` は実際にダメージが入ったときだけ呼ばれる。

##### 未実施・残した課題

- 同時に動く移動用の Goal とターゲット用の Goal（`isTarget`）が、別々の種類を `FindAndTarget` すると、探索の周期（20 tick）ごとにターゲットを取り合う。ターゲット欄を Goal ごとに持つかは P3 の tick 駆動化と合わせて検討する。
- 特性・ビヘイビアをデータパック（JSON）で定義する仕組みは範囲外のまま（宣言型は純データ＋フック参照の形にしてある）。
- Entity VM の tick 駆動ランナー・`VmKind.SEALED` は [P3](#p3)。Sealed ランナーは `LuaBinder.install(globals, VmKind.SEALED, …)` で同じ台帳から API・イベントを選ぶ。
- PB から持ち越した spark の前後計測は未実施（[PB の未実施項目](#pb)）。

---

<a id="pt"></a>

#### PT（完了）　BioMob の AI をビヘイビアツリーへ作り直す

> 使い方（仕組み・Lua からの使い方・全ノードの命令セット・組み込みのビヘイビア・拡張方法）は [docs/BEHAVIOR_TREE.md](BEHAVIOR_TREE.md) にまとめた。この節は設計の経緯と検証の記録。

BioMob の AI を、バニラの Goal の奪い合いから、**1 体に 1 つのビヘイビアツリー（BT）** へ作り直す（決定 LM）。PX の実機確認で出た不具合（アイテムを拾わない・敵を狙わない・伐採が途中で止まる）は、個別には直したが、原因は Goal 方式の構造にある。P2 以降で Lua 制御モブ・マシンとの連携を増やす前に、bio 側の土台を固める。

##### 背景（PX の実機確認・2026-12-16）

| 構造の問題 | 今の作り | 実際に起きたこと |
| :--- | :--- | :--- |
| ターゲット欄が 1 つ | モブに `targetEntity` / `targetPos` が 1 つずつで、全 Goal が共有 | 追従のプレイヤーが残り、アイテム・敵を探さない（PX で乗り換え方式に修正。移動用とターゲット用の Goal が同時に動くと、まだ取り合う） |
| 終わったかが分からない | アクションは毎 tick 呼ばれるだけで、成功・失敗・実行中を返さない | 「近ければ壊す」のように条件の推測で順序を組むしかなく、移動の停止距離と採掘の届く距離がずれると止まる |
| 割り込み＝リセット | バニラの `GoalSelector` が優先度とフラグで奪い合い、奪われた Goal は `stop()` | 防衛の Goal が割り込むたびに採掘がやり直しになる |
| 状態遷移が手組み | `state_*` の文字列キーと `SetStateKey` / `HasStateKey` / `IsInitialState` / `TimeInState` | ノードエディタは状態遷移図を `state_*` 付きの `mob.buildGoal` へ変換している。Lua で手書きするのは難しく、誤りに気づけない |
| 組み合わせが不透明 | ビヘイビアの優先度は BioPrinter で選んだ順（10・20・30） | 追従を先に選ぶと、離れた原木を伐採しない |

##### 決定（2026-12-16 にユーザーと合意）

- 旧 Lua API（`GoalCondition` / `GoalAction` / `goal.*` / `mob.buildGoal` / `mob.addGoal` / `mob.clearGoals`）は**廃止**し、`bt` API に置き換える。変換層は作らず、移行表を本節に書く。
- **P2 より先**に行う。
- BioPrinter で選んだビヘイビアは、**宣言した段**（生存・戦闘・作業・追従・待機）へ部分木として差し込み、選んだ順で優先度を変えない。
- 葉（条件・行動）は **Java の宣言だけ**。Lua の葉は、Lua を tick で動かす [P3](#p3) の後に追加する。

##### 目標構造

```text
モブ 1 体 ── BehaviorTreeRunner（メインスレッド・毎 tick、移動/視線/ジャンプの権利を持つ唯一の Goal）
               │
               └─ 根: priority（上の段の条件が成り立てば下の段を中断する）
                    ├─ 段 SCRIPT   … Lua が mob.setTree で差し込む木・mob.moveTo などの命令
                    ├─ 段 SURVIVAL … 溺れ・炎上・体力低下からの退避
                    ├─ 段 COMBAT   … fighter / hostile / archer / kamikaze など
                    ├─ 段 WORK     … farming / lumberjack / collector / breeder / fisher など
                    ├─ 段 FOLLOW   … follower / loyal など
                    └─ 段 IDLE     … wander / wait など
黒板（モブごと・名前付き・型付き）: owner, enemy, item, work_block, home, …
```

| 要素 | 内容 |
| :--- | :--- |
| ノードの結果 | `SUCCESS` / `FAILURE` / `RUNNING`。行動は `start` → `tick`（`RUNNING` の間くり返す）→ `stop`（中断・終了時に必ず呼ぶ。採掘の進み具合などはここで片付ける） |
| 組み立てノード | `sequence`（順に実行、失敗で打ち切り）、`selector`（上から試し、最初の成功を採用）、`priority`（毎 tick 上の子の条件を評価し直し、成り立てば実行中の下の子を中断する）、`parallel`（同時実行。成功・失敗の判定方針を指定） |
| 修飾ノード | `invert`、`succeed`（常に成功）、`repeat(n)`（実装では `loop`。下記「逸脱」）、`retry(n)`、`cooldown(tick)`、`timeout(tick)`、`guard(条件)`（条件が偽になったら子を中断） |
| 葉 | 条件（副作用なし。`SUCCESS` / `FAILURE`）と行動（`RUNNING` を返せる）。PX の Goal 部品 44 種と Java の Goal 6 種（`RangedAttack` / `Kamikaze` / `PlaceTorch` / `Fisher` / `LoyalTarget` / `HitAndRun`）を、終わりの判定を持つ葉へ移す。例: `move_to(key, distance)` は着けば成功・詰まれば失敗、`mine(key)` は壊れるまで実行中 |
| 黒板 | モブごと・木ごとの名前付きの値（エンティティ・ブロック位置・数値・文字列・真偽値・アイテム）。葉は読む／書くキーを宣言し、起動時・構築時に「読むキーをどこかで書いているか」を検証する。共有ターゲット欄はなくなる。保存はしない（ビヘイビア・スクリプトから毎回組み直す） |
| 宣言（台帳） | `lunex:bt_node`（葉・組み立て・修飾。引数は PX の `ParamSchema`）が `lunex:goal_component` / `lunex:goal_preset` を置き換える。`BehaviorSpec` は `ai(…)` の代わりに `tree(段, 部分木)` を持つ。アドオンも同じ台帳へ足せる（PX-5 と同じ経路） |
| 実行器 | `BehaviorTreeRunner` が唯一の移動系 Goal として移動・視線・ジャンプのフラグを持つ（水に浮く `FloatGoal` などバニラの最小限は残す）。中断は BT の規則（`priority` / `guard` / `timeout`）でだけ起きる |
| Lua API（`bt`） | `bt.sequence{…}` / `bt.selector{…}` / `bt.priority{…}` / `bt.parallel{…}`、修飾 `bt.invert(n)` など、葉 `bt.action.move_to{key = "enemy", distance = 2}` / `bt.cond.entity_near{type = "minecraft:zombie", radius = 10, store = "enemy"}`。`mob.setTree(木[, {replace = true}])` で SCRIPT 段へ差し込む（`replace` で全段を置き換え）、`mob.clearTree()`、`mob.getBlackboard(key)` / `mob.setBlackboard(key, 値)`（Lua スレッドからは複製・キュー経由。決定 LG）、`mob.getRunningPath()`。木は呼び出し時に検証し、誤りはノード名・引数名入りの `LuaError` |
| エディタ | Web のノードエディタを木の編集（組み立て・修飾・葉をつなぐ）に作り直し、`bt.*` の Lua を出力する。モブの設定画面に「今実行中の枝」を表示する |

##### 実施手順

1. **PT-0　目標の動作を固定する**: 実機確認で使ったシナリオ（防衛＋伐採＋追従、追従中の収集、旧形式 NBT）と、全 20 ビヘイビアの代表動作を GameTest のシナリオとして先に書く（今の Goal 方式で通るものは通し、BT 化の前後で比べる）。
2. **PT-1　BT の中核**: ノードの型・結果・黒板・実行器・`lunex:bt_node` 台帳・構築時と起動時の検証。ワールド不要の単体テスト（偽の葉で組み立てノード・修飾ノード・中断と `stop` の呼び出しを網羅）。
3. **PT-2　葉の移植**: 条件・行動を終わりの判定を持つ葉へ移す。Java の Goal 6 種も葉（または部分木）にする。
4. **PT-3　ビヘイビアの部分木化**: 20 ビヘイビアを段付きの部分木で宣言し直し、`BehaviorSpec.ai` / `AiSink` / プリセットを削除する。`mob.moveTo` / `mob.stop` / グリッド移動は SCRIPT 段の命令として扱う。`targetEntity` / `targetPos` / `aiBlackboard` / `aiBusyUntil` を削除する。
5. **PT-4　Lua API**: `bt` モジュールと `mob.setTree` などを台帳から宣言し、`CustomGoalAPI`・`goal_dsl` モジュール・旧 `mob.*` を削除する。エディタカタログ・グローバル名のスナップショットを更新する。
6. **PT-5　エディタと表示**: ノードエディタを木の編集へ作り直し、設定画面に実行中の枝を表示する。
7. **PT-6　仕上げ**: アドオン経路（`lunex_gametest` から葉 1 つ・部分木付きビヘイビア 1 つ）、実機確認（スクリプトを `bt` で書き直して `runClient`）、文書。

##### 旧 Lua API からの移行（確定）

変換層は作らない。旧 API を呼ぶと `attempt to index nil`（`GoalAction` などのグローバルが無い）または `attempt to call nil`（`mob.buildGoal` など）になる。

| 旧 | 新 |
| :--- | :--- |
| `mob.buildGoal{ canUse = {…}, tick = {…} }` | `mob.setTree(bt.sequence{ 条件…, 行動… })`（`tick` の各行動の `condition` は `bt.sequence{ 条件, 行動 }`、条件が偽になったら中断したいなら `bt.guard(条件, 行動)`） |
| `mob.addGoal("FollowPlayer", {…})` などのプリセット | ビヘイビアの木を名前で参照する `bt.behavior("lunex:follower")`、または同等の木を `bt.*` で書く |
| `GoalCondition.X.Y{…}` / `GoalAction.X.Y{…}` | `bt.cond.<名前>{…}` / `bt.action.<名前>{…}`（下表。名前は snake_case）。引数は名前付きのテーブルか宣言順の位置引数 |
| `isNot = true` | `bt.invert(…)` |
| `System.SetStateKey` / `HasStateKey` / `IsInitialState` / `TimeInState` | `bt.sequence` / `bt.selector` / `bt.priority` の構造と `bt.timeout` / `bt.cooldown`（状態キーは不要） |
| `System.StartTimer` | `bt.cooldown(ticks, 子)`・`bt.action.wait(ticks)` |
| `TargetEntity.*` / `TargetBlock.*`（共有ターゲット欄） | 黒板のキーを指定する葉（`store = "enemy"` で書き、`key = "enemy"` で読む） |
| `mob.clearGoals()` | `mob.clearTree()` |
| 黒板（`aiBlackboard`）の直接参照 | `mob.getBlackboard(key)` / `mob.setBlackboard(key, 値)`（Lua で入れるキーは `mob.setTree(木, {inputs = {"key"}})` で宣言する） |
| （なし） | `mob.getRunningPath()`（例: `root > WORK > lumberjack > mine`） |
| `goal.getAction(分類)` / `goal.getCondition(分類)` | 廃止（補完とツリーエディタの一覧はエディタカタログの `btNodes`） |

| 旧部品 | 新しい葉 |
| :--- | :--- |
| `System.IsEntityNear` ＋ `TargetEntity.FindAndTarget` | `bt.cond.entity_near{type, radius, store, filter}`（`type` は ID か群れ `@monster` / `@animal` / `@player` / `@item` / `@living`。`filter` は `attackable` / `breedable` / `pickable`） |
| `System.IsBlockNear` / `TargetBlock.FindAndTarget` | `bt.cond.block_near{block, radius}` / `bt.action.find_block{block, radius, store}` |
| `TargetEntity.IsSet` / `TargetBlock.IsSet` / `IsType` / `IsNear` / `CanSee` / `IsAlive` | `bt.cond.has{key}` / `is_type{key, type}` / `near{key, distance}` / `can_see{key}`（死んだエンティティは黒板から自動で消える） |
| `TargetEntity.TargetAttacker` | `bt.cond.hurt_by{store, ticks}`（攻撃してよい相手だけ） |
| `Self.*`（`InWater` / `OnGround` / `IsBurning` / `IsHealthLow` / `HasItem` / `HasEffect`）・`System.IsDaytime` / `RandomChance` | `bt.cond.in_water` / `on_ground` / `burning` / `health_below{percent}` / `has_item{item, count}` / `has_effect{effect}` / `daytime` / `chance{p}` |
| `TargetBlock.HasItem` | `bt.cond.container_has{key, item, count}` |
| `Move.ToTargetEntity` / `Move.ToTargetBlock` / `Move.Stop` / `Look.AtTargetEntity` | `bt.action.move_to{key, distance, speed}` / `stop_moving` / `look_at{key, ticks}` |
| `TargetEntity.AttackMelee` / `ShootArrow` / `PickUpItem` / `BreedAnimal` | `bt.action.attack_melee{key, speed, cooldown, hits}` / `shoot{key, range, cooldown, consume}` / `pick_up{key}` / `breed{key}` |
| `TargetBlock.Break` / `Place` / `Interact` / `PutItemInFurnace` / `TakeItemFromContainer` | `bt.action.mine{key}` / `place_block{key, block}` / `interact{key}` / `furnace_put{key, item, count, slot}` / `container_take{key, item, count}` |
| `Self.CraftItem` | `bt.action.craft{result, count, ingredients}` |
| `TargetEntity.ClearTarget` / `TargetBlock.ClearTarget` / `System.ClearStateKey` | `bt.action.clear{key}` |
| Java の Goal（`RangedAttack` / `Kamikaze` / `PlaceTorch` / `Fisher` / `LoyalTarget` / `HitAndRun`） | `shoot`・`explode`・`place_torch`・`find_water` ＋ `fish`・`bt.cond.owner_threat` ＋ `attack_melee`・`attack_melee{hits = 1}` ＋ `timeout(move_away)` |
| （新規） | `bt.cond.attacked` / `dark` / `bt.action.panic` / `wander` / `look_around` / `move_away` / `wait` / `find_water` |

##### PT の範囲外

- Lua の関数を葉にすること（[P3](#p3) の tick 駆動ランナーの後）。
- 木をデータパック（JSON）で定義すること。宣言は Codec にできる形（純データ＋ノード ID）にしておく。
- 群れ・複数モブの協調（黒板の共有）。

**完了条件**　全 20 ビヘイビアと PT-0 のシナリオが BT で通り、実機確認で「防衛＋伐採＋追従」「追従中の収集」が正しく動くこと。§10.4 の PT 行の旧経路（Goal 部品・プリセット・共有ターゲット欄・旧 Lua API・状態遷移図エディタ）が削除されていること。`bt` の誤りがノード名・引数名入りの `LuaError` になること。中断のたびに `stop` が呼ばれ、採掘の進み具合などが残らないこと。

**到達点**　完了（2026-12-16）。完了条件のうち、全 20 ビヘイビアと PT-0 のシナリオが BT で通ること・§10.4 の PT 行の削除・`bt` の誤りの `LuaError`・中断時の `stop` は、自動テストで満たした。**実機確認（`runClient` で「防衛＋伐採＋追従」「追従中の収集」を目視）だけは未実施**（下記「未実施・残した課題」）。

##### PT-0 シナリオの前後比較（`BehaviorScenarioGameTests`・19 件）

PT-0 で、Goal 方式のまま先にシナリオを書いて走らせた（GameTest 全 81 件中、失敗 4 件はすべてこのシナリオ）。BT 化の後は 19 件すべて成功し、連続 3 回の実行でも変わらない。

| シナリオ | Goal 方式（PT 前） | BT（PT 後） | 原因・備考 |
| :--- | :---: | :---: | :--- |
| 防衛＋伐採＋追従（`defendChopAndFollow`） | 失敗（原木を壊し切らない） | 成功 | 防衛の Goal が割り込むたびに採掘がやり直しになっていた。**PT 後に条件を強めた**: 敵の体力を 4 にして「倒してから原木を壊し切る」を求める（体力 20 のままでは攻撃力 0.5 のモブが 900 tick で倒し切れず、BT では戦闘の段が伐採より優先されるため）。強めた条件は Goal 方式では走らせていない |
| `mechanical` が目的地へ着く（`mechanicalMovesToDestination`） | 失敗（動かない） | 成功 | プログラムの開始時に `resetForProgram` が Goal を全部消し、`MachineMove` も消えていたため `mob.moveTo` が効かなかった（PB 以前からの不具合）。BT では開始時に消すのは Lua の木だけ |
| loyal がプレイヤーの攻撃した相手を攻撃（`loyalAttacksWhatThePlayerAttacked`） | 失敗（体力 10.0 / 10.0） | 成功 | `bt.cond.owner_threat`（主人の `getLastHurtMob` / `getLastHurtByMob`） |
| fisher が何かを釣る（`fisherCatchesSomething`） | 失敗 | 成功 | `find_water` → `move_to` → `fish` の順序が葉の成功・失敗で決まる |
| 追従中の収集・wait・wander・autonomous・hostile・fighter・swordsman・hit_and_run・archer・berserker・kamikaze・timid・torch_placing・lumberjack・breeder（15 件） | 成功 | 成功 | 行動の結果だけを確かめる（内部の Goal・ノードには触れない） |

##### 実施内容

| 手順 | 対象 | 内容 |
| :--- | :--- | :--- |
| PT-0 | `BehaviorScenarioGameTests`（新規・19 件） | 上表。内部構造に依存せず、モブの行動の結果（敵の体力・ブロック・インベントリ・位置）だけを確かめる。サバイバルのプレイヤー（`hostile`）は創造モードでないモックプレイヤーを作る |
| PT-1 | `bio/entity/bt/`: `BtNode`・`BtComposites`・`Blackboard`・`TreeSpec`・`BtNodeSpec`・`BehaviorTree`・`MobBrain`・`BehaviorTreeRunner`・`Stage` | ノードは `start` → `update` → `stop(中断か)` で、`stop` は終了・中断のどちらでも必ず呼ぶ（`halt`）。ノード内の例外は FAILURE にして、ノード名ごとに 1 回だけ ERROR を出す。組み立て 4 種（`sequence` / `selector` は記憶あり、`priority` は毎 tick 上から評価し直して下の実行中の子を中断、`parallel{policy = all / any}`）・修飾 7 種（`invert` / `succeed` / `loop` / `retry` / `cooldown` / `timeout` / `guard`）・`behavior`（ビヘイビアの木を展開）。黒板は型付き（ENTITY / BLOCK / NUMBER / STRING / BOOL / ITEM。読む側は TARGET / ANY も可）で、死んだエンティティは読むときに消える。移動・採掘は資源（MOVE / MINE）として要求し、後から取った葉が持ち主になり、片付けは持ち主だけが行う。`TreeSpec`（不変の宣言）を検証（引数・子の数・展開の循環と深さ・読むキーを書く葉があるか・型の整合）してから組み立てる |
| PT-1 | `ModRegistries`・`DeclarationLedger` | レジストリ `lunex:bt_node`（`BT_NODE_KEY` / `BT_NODES`）が `lunex:goal_component` / `lunex:goal_preset` を置き換え、台帳は 6 つ。起動時検証に、Lua 名の一意性・予約名（`cond` / `action` / `named`）・全ビヘイビアの木（段ごとと全体）の検証を追加 |
| PT-2 | `BtSensing`・`BtConditions`（19 種）・`BtActions`（24 種） | 旧部品 44 種と Java の Goal 6 種を、終わりの判定を持つ葉へ移した（上の対応表）。探索は PB の `BlockSearch`（`bio/entity/bt/` へ移動）と 20 tick 間隔のキャッシュ。`move_to` は距離が 5 回続けて縮まなければ失敗、`mine` は壊れるまで RUNNING で、中断されたら掘りかけを戻す。攻撃系の葉は実行中だけバニラの攻撃対象（`setTarget`）にも入れる（特性・他モブからの参照用） |
| PT-3 | `BehaviorSpec`・`ModBehaviors`（20 種）・`CustomBioMobEntity`・`MobGridController` | `BehaviorSpec.Builder.tree(段, 部分木)` で 20 ビヘイビアを宣言し直した（`wait` は木なし）。モブの Goal は `FloatGoal` と `BehaviorTreeRunner`（MOVE＋LOOK）の 2 つだけ。`targetEntity` / `targetPos` / `aiBlackboard` / `aiBusyUntil` / `aiErrorCount` を削除し、`brain`（`MobBrain`）へ。`mob.moveTo` は黒板の `destination` を書き、`mechanical` の WORK 段の木がそこへ動かす。グリッドのロックは `destination` を消して木を止める |
| PT-4 | `api/bio/BehaviorTreeAPI`・`MobEntityAPI`・`LuaModules` | `bt` モジュール（組み立て・修飾は `bt.*`、葉は `bt.cond.*` / `bt.action.*`、`bt.named(名前, 木)`）。ノードは不変の `TreeSpec` を包んだ userdata で、呼び出し時に検証して誤りはノード名・引数名・キー名入りの `LuaError`。`mob.setTree(木, {replace, inputs})`（Lua スレッドで検証し、メインスレッドへは `TreeSpec` だけを渡す。決定 LG）・`mob.clearTree`・`mob.getBlackboard` / `mob.setBlackboard`（メインスレッドで複製）・`mob.getRunningPath`。`CustomGoalAPI`・`goal` / Goal DSL モジュール・`mob.buildGoal` / `addGoal` / `clearGoals` を削除 |
| PT-5 | `web/js/node-editor.js`（作り直し）・`css/style.css`・`EditorCatalog`・`BioDashboardTab` | ツリーエディタ: 左にノード一覧（カタログの `btNodes`・検索）、中央に木（選択中のノードの子へ追加・包む・並べ替え・削除）、右に引数（ブロック・アイテム・エンティティ・ビヘイビア・黒板のキーの候補）。エディタでも子の数・必須引数・型・「読むキーを書くノードがあるか」を確かめ、`bt.*` で木を組んで `mob.setTree` を呼ぶ Lua を出力し、木は末尾の `--[==[@BT_TREE_DATA …]==]` に JSON で残す。カタログに `btNodes`（引数・既定値・黒板の読み書き・子の数）・`btEntityGroups`・`btBehaviors` を追加。モブの設定画面に「AI: 実行中の枝」を表示（エンティティデータで同期、4 tick ごと・256 文字まで） |
| PT-6 | `gametest/addon/GameTestAddon`・`LedgerAddonGameTests` | アドオン経路: Goal 部品＋プリセットの代わりに葉 `bt.action.spin`（`lunex_gametest:action/spin`）と、それを使う IDLE 段の木を持つビヘイビア `idle_spin` |

##### 仕様の変更点・計画からの逸脱

- **修飾 `repeat` は `bt.loop(times)`**（`repeat` は Lua の予約語で `bt.repeat` と書けないため）。`times = 0` は無限。
- **`guard` は子を 2 つ取る**（`bt.guard(条件, 本体)`。条件は毎 tick 評価し、偽になったら本体を中断）。計画の `guard(条件)` の引数ではなく、条件も木として書けるようにした。
- **段 AMBIENT を追加した**: 根の `priority` の外で毎 tick 動く段。`torch_placing`（暗ければ松明を置く。移動しない）が他の段の行動を中断しないようにするため。
- **同じ段の中の順序はモブの選択順**（計画は登録順）。段をまたぐ優先度は選択順に左右されない（決定 LM のとおり）。同じ段に 2 つ以上を選んだときだけ選択順が効く。
- **葉を追加した**: 計画の移植に加え `panic` / `wander` / `look_around` / `move_away` / `explode` / `fish` / `find_water` / `place_torch` / `wait` / `attacked` / `dark` / `owner_threat`（旧 Java の Goal を葉の組み合わせで書くため）。
- **`move_to` / `attack_melee` は経路の終点から最後は目標へ直接寄る**: 経路は目標のブロックの手前で終わるため、小柄なモブは攻撃・拾得の届く距離に入れなかった（シナリオで判明。Goal 方式でも同じだったが、戦闘で 1 回当てれば成功する検証だったため見えていなかった）。
- **`pickable` はアイテムの拾得待ち時間を見ない**（インベントリに入るかだけ）。
- **Lua の木（SCRIPT 段）は保存しない**: プログラムの開始・停止（`stopProgram`）で外れ、プログラムが正常に終わっても残る。ワールドを読み直すと消える（保存時に動いていたプログラムは自動再開で最初から動き直すので、`mob.setTree` を呼べば載せ直される。正常に終わっていたプログラムは再開しないため、木も戻らない）。黒板も保存しない（計画どおり）。Goal 方式の `mob.buildGoal` も保存しなかったので、扱いは同じ。
- **Java から検証を通さずに載せた木が組み立てられないときは、Lua の木だけを外し**、ビヘイビアの木は動かし続ける（ERROR ログ）。
- **`mob.setTree` / `mob.setBlackboard` の引数は `Object` で受ける**: LuaJ は userdata・数値・文字列を Java の値に変換してから渡すため、`LuaValue` 型の引数では「argument type mismatch」になる（実行して判明）。
- 実行中の枝の表示は、ビヘイビアの段では `root > WORK > lumberjack > mine`、Lua の木では `root > SCRIPT > <bt.named の名前または script> > …`。

##### 破壊的変更（Lua API・Java・エディタの保存形式）

| 変更前 | 変更後 |
| :--- | :--- |
| Lua の `GoalCondition` / `GoalAction` / `goal.*`・`mob.buildGoal` / `mob.addGoal` / `mob.clearGoals` | `bt.*`・`mob.setTree` / `mob.clearTree` / `mob.getBlackboard` / `mob.setBlackboard` / `mob.getRunningPath`（上の移行表） |
| レジストリ `lunex:goal_component` / `lunex:goal_preset`・`ModRegistries.GOAL_COMPONENT*` / `GOAL_PRESET*` | `lunex:bt_node`・`ModRegistries.BT_NODE_KEY` / `BT_NODES` / `BT_NODE_REGISTRY`（ID は `lunex:<kind>/<name>`。例 `lunex:action/move_to`） |
| パッケージ `bio/entity/goals/`（`GoalComponentSpec`・`GoalConditions` / `GoalActions`・`GoalPresetSpec` / `GoalPresets`・`GoalDefinition`・`DynamicComponentGoal`・`BehaviorGoals`・`BlockSearch`）・`api/bio/CustomGoalAPI` | `bio/entity/bt/`（`BtNodeSpec`・`BtConditions` / `BtActions` / `BtNodes`・`TreeSpec`・`MobBrain` ほか。`BlockSearch` はここへ移動）・`api/bio/BehaviorTreeAPI` |
| `BehaviorSpec.Builder#ai(AiSetup)`・`AiSink` | `BehaviorSpec.Builder#tree(Stage, TreeSpec)`・`trees()`・`combinedTree(id)` |
| `CustomBioMobEntity#targetEntity` / `#targetPos` / `#aiBlackboard` / `#aiBusyUntil` / `#aiErrorCount`・`isAiBusy()` | `CustomBioMobEntity#brain`（黒板・`errorCount()`・`runningPath()`）・`getSyncedRunningPath()` |
| ビヘイビアごとの Goal（数はビヘイビアしだい）・`targetSelector` の Goal | `FloatGoal` と `BehaviorTreeRunner` の 2 つだけ（`targetSelector` は空） |
| エディタカタログの `actions` / `conditions` | `btNodes`・`btEntityGroups`・`btBehaviors` |
| ノードエディタの保存形式 `--[[@NODE_GRAPH_DATA …]]`（状態遷移図） | `--[==[@BT_TREE_DATA …]==]`（木）。旧形式のファイルは開くと「組み直してください」と表示し、読み込まない |

モブの NBT（`Behaviors` / `Traits`）は変わらない。PT 前に保存したモブも、読み込み時に選択済みのビヘイビアから木を組む（`legacyNbtBuildsTreesInStageOrder`）。

##### PT で追加・更新したテスト

| テスト | 種別 | 検証内容 |
| :--- | :--- | :--- |
| `BtCoreTest`（新規） | 単体（17 件） | 探索の時刻がモブごとの位相でずれること（同じ tick に読み込まれた 20 体が 20 個の別々の tick に探索する）。偽の葉で、組み立てノード（記憶・中断・`priority` の割り込み・`parallel` の方針）と修飾ノードの結果、中断時に `stop(中断)` が子孫まで深い順に 1 回ずつ呼ばれること、例外が FAILURE と 1 回の報告になること、資源の持ち主だけが片付けること、黒板の型の判定・削除・数値の正規化 |
| `BehaviorTreeTest`（新規） | 単体（13 件） | 全ビヘイビアの木（段ごと・全体）が検証を通って組み立てられる。段と展開、読むキーを書く葉がない・型の不一致・未知の引数・子の数・未登録の ID の検出（ノード名・引数名入り）。木から作るノードが独立。`TreeSpec` が不変。Lua の `bt`（名前付き・位置引数・誤りの `LuaError`・`tostring`・予約名） |
| `BehaviorTreeDocTest`（新規） | 単体（2 件） | `docs/BEHAVIOR_TREE.md` の命令セット（7 章）に Lunex 本体の全ノードが載り、載っているノードがすべて登録されている（表は `src/test/js/gen_bt_reference.mjs` で台帳から作り直す）。文書の Lua の例が実際の `bt` API で木になり、`mob.setTree` と同じ検証を通る |
| `TreeEditorOutputTest`（新規） | 単体（3 件） | ツリーエディタの生成処理（`src/test/js/tree_editor_sample.mjs` で Node から実行）が出した Lua が、実際の `bt` API で木になってサーバーの検証を通る（引用符・長括弧の終わりを含む名前、数値・真偽値の型）。保存データの JSON。カタログにエディタが使う項目がある。生成スクリプトはエディタ側の検証・読み込み → 生成の往復・旧形式の通知も確かめる |
| `DeclarationLedgerTest` | 単体（16 件） | 6 つの台帳。Lunex 本体の BT ノード 55（組み立て・修飾 12・条件 19・行動 24）。Lua 名の一意性と ID の形。`wait` 以外の全ビヘイビアが木を持つ |
| `PackageLayoutTest` | 単体（11 件） | `bio/entity/goals` を退役パッケージに追加。旧 Goal 名・`targetPos` / `targetEntity` / `aiBlackboard` などの再発と、`CustomBioMobEntity` 以外での `addGoal` を検出 |
| `EditorCatalogSnapshotTest` | 単体（1 件） | スナップショットの `[goal_components]` を `[bt_nodes]` に置き換えて再生成（差分は Goal API の削除と `bt.*` / `mob.*` の追加だけ） |
| `GoalComponentIntegrityTest`（23 件） | 単体 | **削除**（対象の Goal 部品がなくなったため。木の整合は `BehaviorTreeTest`・`DeclarationLedgerTest`） |
| `BehaviorScenarioGameTests`（PT-0・新規） | GameTest（19 件） | 上の前後比較 |
| `BehaviorTreeGameTests`（新規） | GameTest（8 件） | 実行中の枝の文字列は枝が変わったときだけ作り直し、木を外すと同期値も空になる。同時に現れたモブの初回の探索が別々の tick になる。敵が来たら戦闘の段が伐採を中断し、掘りかけが戻り（`stop`）、敵がいなくなったら伐採に戻って壊し切る。プレイヤーのそばでも伐採を壊し切る。Lua の `mob.setTree`（SCRIPT 段・`bt.named`・`inputs`）・黒板の読み書き（`{x, y, z}` はブロック位置、`nil` で消す）・`mob.getRunningPath` と設定画面への同期・`replace`・`mob.clearTree`。プログラムを再起動しても `mechanical` の木は残り、前の Lua の木は外れる。旧 NBT（素のビヘイビアキー）から段の順に木が組まれ、保存 → 読込で同じ木 |
| `BioMobBehaviorGameTests` | GameTest（12 件＋生成 20 件） | 全 20 ビヘイビアで Goal が 2 つだけ・木のエラー 0・読込後も同じ木。組み立てられない木の扱い（Lua の木だけ外す）。wander の葉で移動。ほかは PB の内容のまま |
| `LedgerAddonGameTests` | GameTest（7 件） | アドオンの葉 `bt.action.spin` がカタログ・補完に出て、`idle_spin` の木でモブが回る。Lua の誤り（誰も書かないキー・未知の引数・未登録のビヘイビア・未登録の ID・木ではない引数）がノード名・引数名入りの `LuaError` |
| `BioMobGridGameTests`・`LuaGlobalsSnapshotGameTests` | GameTest | 目的地を黒板の `destination` で確かめる。グローバル名のスナップショットを再生成（`GoalAction` / `GoalCondition` / `goal` の削除、`bt` と `mob.*` の追加だけ） |
| `TargetSharingGameTests`（3 件） | GameTest | **削除**（共有ターゲット欄がなくなったため。同じシナリオは `BehaviorScenarioGameTests`・`BehaviorTreeGameTests` が引き継ぐ） |

検証: `./gradlew test`（140 件・全件成功。PX 完了時 126 件）・`./gradlew runGameTestServer`（86 件。最終形で連続 3 回成功。ログの ERROR / WARN は誤りを意図的に与えたテストのものだけ）・`./gradlew runData`（生成物の差分なし）が通過。`RegistrySnapshotTest`・`CapabilitySnapshotGameTests` のスナップショットは不変。

##### 負荷の計測（PT 完了後・2026-12-16）

一時的な計測コード（木の tick とモブの tick 全体の経過時間）と、7×7 の床に 49 体を同じ tick に置く GameTest で、100 tick 動かした後の 600 tick を計った（spark ではなく、他のテストも同時に動く GameTest サーバーでの値。計測コードはコミットしていない）。

| 構成（49 体） | 木（AI）の 1 tick 合計の平均 | 1 体あたり | 1 tick 合計の上位 1% | モブの tick 全体（1 体あたり） |
| :--- | :--- | :--- | :--- | :--- |
| `wait`（木なし） | 0 ms | 0 µs | 0 ms | 4〜6 µs |
| `wander` のみ | 0.06〜0.09 ms | 1.1〜1.8 µs | 0.5〜0.8 ms | 8〜11 µs |
| 混在（戦闘・伐採・追従・収集・農業・繁殖・弓など） | 0.10〜0.19 ms | 2.1〜3.8 µs | 0.6〜1.1 ms | 8〜13 µs |

- 平均は 49 体で 1 tick（50 ms）の約 0.3%。モブの処理時間の大半は経路移動・当たり判定などバニラ側。混在の構成では、床から落ちる・矢に当たるなどで計測中に 12〜21 体が減った（1 体あたりは 49 体で割っている）。
- 1 tick 合計が 0.4 ms を超えた tick を調べると、ほぼ 1 体が 0.2〜0.5 ms を使っていた。実行中の枝は `wander`・`attack_melee`・`mine`・`panic` の開始時で、経路計算（バニラの `PathNavigation`）が主因。木そのものの処理ではない。まれに 1 tick だけ 16〜18 ms になる外れ値があり、原因は未確認（GC・JIT と推測）。
- 計測で見つけた 2 点を直した: ① 周辺探索（`entity_near` / `block_near` / `owner_threat` / `find_block` / `find_water`）の時刻はモブの経過 tick 基準で、同時に読み込まれたモブが同じ tick に探索していた（コメントには「ずらす」とあったが未実装）。モブごとの位相（エンティティ ID）に揃えて散らした。初回の探索は最大 19 tick 遅れる。② 実行中の枝の文字列を、変化がなくても全モブで 4 tick ごとに作っていた。ノードの並びが変わったときだけ作り直すようにし、木の組み直し・停止で同期値も空にするようにした（以前は設定画面に古い枝が残ることがあった）。
- 直した後も同じ条件で 3 回計ったが、平均・上位 1% とも差は誤差の範囲だった。この規模では探索の重なりは主因ではなかった。経路計算の負荷を下げる（経路の引き直しの間隔を広げる、同じ tick に経路を引くモブ数を絞るなど）のは、spark での実測を見てから判断する。

##### 未実施・残した課題

- **実機確認（`runClient`）は未実施**。「防衛＋伐採＋追従」「追従中の収集」は GameTest のシナリオで確かめたが、ゲームクライアントでの目視（PX のときと同じく `bt` で書き直したスクリプトを動かす）が残っている。ツリーエディタもブラウザでの操作は確かめていない（生成・読み込みの処理だけを Node で確かめた）。
- **PT 前からの不具合（範囲外のため未修正）**: `mob.refuel(slot, count)` / `mob.transferTo(from, to, count)` は `count` を `LuaValue` 型で受けるため、数値を渡すと LuaJ の型変換で「argument type mismatch」になる（省略時だけ動く）。`mob.setTree` で判明した原因と同じで、`Object` で受ければ直る。
- Lua の関数を葉にすること・木のデータパック化・群れの協調は範囲外のまま（上の「PT の範囲外」）。Lua の関数で条件を書くことは [PE](#pe) で扱う（Lua の AI 定義と `bt.check` / `bt.when`）。
- PB から持ち越した spark の前後計測は未実施（[PB の未実施項目](#pb)）。

---

<a id="pe"></a>

#### PE（次に着手）　イベント駆動の AI と、種類ごとに共有する AI 定義

**目標**　ボスのような複雑な AI、平凡な NPC、便利なメイドなど、**どんなモブでも作れること**。条件が複雑でも**作りやすく**、数がいても**軽い**こと。反応の遅れは人間と同じくらい（1 tick 程度）まで許容する。

PT で AI をビヘイビアツリーにしたが、作り方と動かし方に次の問題が残った。PE では、判断をイベント駆動にし、Lua の AI を種類ごとに共有する定義へ作り直す（決定 LN）。

##### 背景（PT の実機確認と設計の見直し・2026-12-17）

| 問題 | PT の作り | 影響 |
| :--- | :--- | :--- |
| 毎 tick 評価する | 全モブの木を毎 tick 根から評価する | 何もしていないモブにもコストがかかる。今は 1 体 1〜4 µs/tick（[PT の計測](#pt)）だが、数百体では無視できない |
| 値の受け渡しが独自の仕組み | 部品どうしは `store = "enemy"` / `key = "enemy"` の文字列の名前で値を渡す | プログラムらしくない。Lua の変数・関数が使えず、複雑な条件は Java の葉が用意されていないと書けない |
| Lua の条件が書けない | 葉は Java の宣言だけ（Lua の葉は P3 の後としていた） | ボスのフェーズ・NPC の予定・メイドの命令のような、モブごとの複雑な判断を Lua で書けない |
| モブごとに Lua の VM | Lua で動くモブは 1 体ごとに VM とスレッドを持つ | メイドを 100 体置くと VM が 100 個になる。一番重い部分 |
| Lua からの問い合わせが遅い | `mob.getBlackboard` などはメインスレッドを 1 回ずつ待つ（`executeInMainThreadSync`） | 1 回の問い合わせに最低 1 tick かかる |
| 重い tick の原因 | 経路計算（バニラの `PathNavigation`）に上限がない | PT の計測で、1 tick が 0.4〜1 ms になった原因はほぼ経路計算だった |

##### 決定（2026-12-17 にユーザーと合意）

- **判断はイベント駆動**にする。木の評価は、感覚のイベント・行動の完了・タイマーが来たときだけ行う。毎 tick 動くのは、実行中の行動（移動・攻撃など）だけ。
- **1 tick 程度の遅れは許容**する。Lua の判断は Lua のスレッドで行い、結果は次の tick に反映してよい。
- **Lua の値は普通の変数、条件は普通の関数**で書く。`store` / `key` の文字列による受け渡しは、Lua からは廃止する。
- **Lua の AI は種類ごとに 1 つの定義を共有**する（VM は種類ごとに 1 つ）。モブ 1 体ごとの値は、定義の関数を体ごとに 1 回呼んで作るクロージャに持たせる。
- **時間の精度が要る動き**（ボスの技の溜め・発動・硬直など）は、Java の行動として宣言し、tick 単位で正確に動かす。Lua は「どの技をいつ使うか」を選ぶ。
- **ビヘイビアツリーは残す**。Java（組み込みのビヘイビア）でも Lua（AI 定義）でも、同じ考え方の木で組む。

##### 目標構造

```text
            ┌──────────── メインスレッド（tick）────────────┐          ┌──── Lua スレッド（AI 定義ごとに 1 つ）────┐
            │                                              │  イベント │                                          │
  感覚 ─────┤ 一定間隔で調べ、変わったときだけイベントを出す │ ────────▶ │ 体ごとのハンドラが変数を書き換える        │
 （Java）   │ （ずらし・遠いモブの間引き）                   │  の束     │ 変数が変わった体だけ木を評価し直す        │
            │                                              │ （1 tick  │ 条件 = Lua の関数、値 = Lua の変数        │
  行動 ◀────┤ 命令の束を次の tick に適用する                 │ ◀──────── │ 行動の開始・中断を命令として出す          │
 （Java）   │ 実行中の行動だけ毎 tick 動く。終わったら完了    │  に 1 回）│                                          │
            │ イベント（成功・失敗・中断）を出す              │   命令    └──────────────────────────────────────────┘
            │                                              │   の束
  Java の木 │ 組み込みのビヘイビア（Lua を持たないモブ）も    │
            │ イベントが来たときだけ評価する                  │
            └──────────────────────────────────────────────┘
```

| 要素 | 内容 |
| :--- | :--- |
| 感覚（`lunex:sensor`） | 周囲のエンティティ（見えた・見えなくなった）、距離（境目をまたいだ。往復を防ぐ幅を持つ）、体力・明るさ・時刻（境目をまたいだ）、ブロック（見つかった・なくなった）、インベントリの数（境目をまたいだ）、ダメージ・右クリック・命令（すぐ届く）。台帳に宣言し、アドオンからも足せる（決定 LJ）。調べる時刻はモブごとにずらし（PT の位相を引き継ぐ）、**変わったときだけ**イベントを出す |
| 間引き（LOD） | 一番近いプレイヤーからの距離で、感覚の間隔を延ばす（近い: 基本、中くらい: 2 倍、遠い: 4 倍）。シミュレーション距離にプレイヤーがいないモブは、判断を止める |
| 行動（タスク） | PT の行動の葉（`move_to` / `attack_melee` / `mine` など）を、単独でも動く「タスク」にする。開始すると手形（ハンドル）を返し、終わると完了イベント（成功・失敗・中断と理由）を出す。中断の片付け（掘りかけを戻すなど）は PT の `stop` をそのまま使う |
| 技（`lunex:skill`） | 溜め → 発動 → 硬直のような段階を tick 単位で持つ行動。Java で宣言し、Lua から `mob.useSkill(id, {target = …})` で使う。見本として 3 種（突進・範囲攻撃・飛び道具の連射）を用意する |
| 経路の予算 | 1 tick に計算する経路の数に上限を設け、順番待ちにする（プレイヤーに近いモブを先に）。待っている間は前の経路を使う |
| Java の木（イベント駆動） | 「判断」と「行動」を分ける。木は、条件が依存するイベント（宣言する）・行動の完了・タイマー（`cooldown` / `wait` / `timeout` は時刻の予約）が来たときだけ評価する。`priority` の上の枝は、依存するイベントが来たときだけ見直す（Unreal の Observer Abort と同じ考え方）。部品どうしの値の受け渡しは Java の内部の仕組みとして残し、Lua には見せない |
| AI 定義（Lua・共有） | `ai.define(id, function(mob) … return 木 end)`。定義は種類ごとに 1 回だけ読み込み、`function(mob)` を体ごとに 1 回呼ぶ。関数の中の `local` 変数が、その体だけの値になる。データパック（`data/<名前空間>/lunex_ai/<名前>.lua` → ID `<名前空間>:<名前>`）で配布でき、`/reload` で読み直す。モブへの割り当ては NBT（`AiDefinition`）・BioPrinter・コマンド |
| Lua の木（新しい `bt`） | `bt.priority` / `sequence` / `selector` / `parallel`・修飾（`invert` / `cooldown` / `timeout` / `loop` / `retry`）は今と同じ。葉は `bt.check(関数)`（条件）・`bt.when(関数, 子)`（条件を見張りながら子を動かす。今の `guard`）・`bt.run(関数)`（関数がタスクの手形を返す）・`bt.behavior(id)`（組み込みのビヘイビアを 1 つのタスクとして動かす）。条件の関数は Lua の変数だけを見る純粋な関数にする。**変数が変わるのはイベントの処理の中だけなので、イベントの後にだけ評価し直せば、毎 tick 評価するのと同じ結果になる** |
| Lua とメインスレッドの受け渡し | 1 tick に 1 回、不変のイベントの束を Lua へ、不変の命令の束をメインスレッドへ渡す（決定 LG を保つ。メインスレッドは Lua の値・関数を持たない）。Lua からワールドへの同期の問い合わせはしない。必要な値（位置・体力・種類・名前など）はイベントとハンドルの写しで届ける |
| 予算と隔離 | イベントの処理 1 回ごとに命令数の上限（LuaJ のデバッグフック）を設ける。超えた・エラーになった体は、その体だけ AI 定義を外し、組み込みのビヘイビアに戻してエラーを記録する（決定 LH）。同じ定義の他の体は動き続ける |
| 個別のプログラム | 今の「1 体に 1 プログラム」（`mechanical` のロボット・グリッド移動）は残す。同じタスク（`mob.attack(…)` など）を呼べ、終わるまで待つ形（`:await()`）でも使える |

**Lua で書く例（目標の形）**

```lua
-- data/mymod/lunex_ai/maid.lua → ID mymod:maid。定義は 1 回だけ読み込み、function(mob) は体ごとに呼ばれる
return ai.define("mymod:maid", function(mob)
  local enemy, master, task = nil, nil, nil            -- この体だけの変数

  mob.sense("@monster", { radius = 12, filter = "attackable" }, {
    found = function(e) enemy = e end,
    lost  = function(e) if enemy == e then enemy = nil end end,
  })
  mob.on("click", function(player) master = player; task = "follow" end)
  mob.on("command", function(name) task = name end)

  return bt.priority(
    bt.when(function() return enemy ~= nil end,
      bt.run(function() return mob.attack(enemy, { timeout = 300 }) end)),
    bt.when(function() return task == "harvest" end, bt.behavior("lunex:farming")),
    bt.when(function() return task == "follow" and master ~= nil end,
      bt.run(function() return mob.follow(master, { distance = 2 }) end)),
    bt.run(function() return mob.idle() end))
end)
```

| 作るもの | 書き方の例 |
| :--- | :--- |
| ボス | 体力の境目のイベントで `phase = 2` にする。木は `phase` で枝を分け、技（`mob.useSkill`）を重み付きの抽選と `cooldown` で選ぶ |
| 平凡な NPC | 時刻のイベント（朝・夕・夜）で `schedule` を切り替える（働く → 帰る → 寝る）。仕事は組み込みのビヘイビアを `bt.behavior` で並べる |
| 便利なメイド | 右クリック・GUI・アイテムからの命令を `task` に入れる（上の例） |

| 作る人の段階 | 方法（どれも同じ仕組みの上で動く） |
| :--- | :--- |
| 0. コードを書かない | BioPrinter で組み込みのビヘイビアを選ぶ |
| 1. 少し凝りたい | ツリーエディタで組む（AI 定義の Lua を出力する） |
| 2. 複雑な AI | Lua で AI 定義を書く |
| 3. 新しい行動・感覚・技 | Java のアドオンで台帳に足す |

##### 目標の数値

PE-0 で作る常設のベンチマーク（下記）と、実機の spark で確かめる。

| 項目 | 目標 |
| :--- | :--- |
| 何もしていないモブ 500 体 | AI（感覚・判断）の合計が 1 tick に 1 ms 以下 |
| 行動中のモブ 100 体 | 経路計算を除いて 1 tick に 2 ms 以下 |
| 経路計算 | 予算により、1 tick の経路計算が上限を超えない（重い tick の外れ値がなくなる） |
| 反応の遅れ | イベントから行動の開始・切り替えまで 2 tick 以内（Lua の AI 定義） |
| Lua の VM | 同じ AI 定義のモブが何体いても、VM は定義ごとに 1 つ |

##### 実施手順

1. **PE-0　計測の基盤と基準値**: PT の計測で使った一時コードを、常設のベンチマーク（`LUNEX_BENCH=true` のときだけ動く GameTest。何もしていない 500 体・行動中の 100 体・経路計算）にして、今の PT の値を記録する。以降の段はこれと比べる。
2. **PE-1　経路の予算と間引き**: 経路計算の予算と、遠いモブの感覚の間引き・判断の停止。今の作りのままでも効果が出るので先に行う。
3. **PE-2　感覚のイベント化**: `lunex:sensor` 台帳・スケジューラ（時刻の予約・ずらし・間引き）・変化の検出（往復を防ぐ幅）。
4. **PE-3　行動のタスク化と技**: 行動の葉を単独で動くタスクにし、完了イベントを出す。`lunex:skill` と見本の技 3 種。
5. **PE-4　Java の木をイベント駆動に**: 判断と行動を分け、条件に依存するイベントを宣言し、タイマーを予約にする。組み込みの 20 ビヘイビアを移す。**等価性テスト**（同じ入力で、毎 tick 評価した場合と行動の列が一致すること）で、イベントの取りこぼしを検出する。
6. **PE-5　共有 AI 定義と新しい Lua の `bt`**: `ai.define`・データパックからの読み込みと `/reload`・体ごとのクロージャ・1 tick に 1 回の受け渡し・命令数の上限と体ごとの隔離・`mob.sense` / `mob.on` / タスク（`mob.attack` など）・`bt.check` / `bt.when` / `bt.run`。PT の Lua API（`store` / `key`、`mob.getBlackboard` / `mob.setBlackboard`）を削除する。
7. **PE-6　見本と仕上げ**: ボス・NPC・メイドの見本の AI 定義、ツリーエディタ（AI 定義を出力）、`docs/BEHAVIOR_TREE.md` の書き直し、実機確認（`runClient`）、spark での計測。

##### PT の Lua API からの移行（予定）

| PT | PE |
| :--- | :--- |
| `bt.cond.entity_near{ type, radius, store = "enemy" }` | `mob.sense(type, {radius, filter}, { found = function(e) enemy = e end, lost = … })` で変数に代入する |
| `bt.action.attack_melee{ key = "enemy" }` | `bt.run(function() return mob.attack(enemy) end)` |
| `bt.cond.near{ key = "leader", distance = 4 }` | `mob.watchDistance(leader, 4, function(far) leaderFar = far end)` で変数に入れ、`bt.check(function() return leaderFar end)` |
| `bt.guard(条件, 子)` | `bt.when(function() … end, 子)` |
| `mob.setBlackboard` / `mob.getBlackboard` | Lua の変数（廃止） |
| `mob.setTree(木, {inputs = …})`（モブごとのプログラム） | AI 定義（`ai.define`）。モブごとのプログラムからは `mob.setTree(木)` で同じ新しい `bt` の木を載せる |
| `bt.behavior(id)` | そのまま（組み込みのビヘイビアを 1 つのタスクとして動かす） |

##### テスト計画

| テスト | 種別 | 確かめること |
| :--- | :--- | :--- |
| 感覚 | 単体 | 変わったときだけイベントが出る。境目の往復で連続しない。ずらしで同じ tick に重ならない。間引きの段階 |
| スケジューラ・経路の予算 | 単体 | 予約した時刻に起きる。予算を超えない。順番待ちが飢えない（近いモブ優先でも、遠いモブがいつかは計算される） |
| イベント駆動の木 | 単体 | 偽の感覚・偽のタスクで、組み立て・修飾ノードと中断を網羅（PT の `BtCoreTest` を移す）。**等価性**: ランダムなイベント列で、毎 tick 評価した場合と行動の列が一致する |
| AI 定義のランタイム | 単体 | 同じ定義の N 体が別々の変数を持つ。受け渡しの順序（イベント → 評価 → 命令が次の tick）。命令数の上限・エラーで、その体だけが外れる。`/reload` で定義が入れ替わる |
| シナリオ | GameTest | PT-0 の 19 シナリオと全 20 ビヘイビアが、新しい仕組みで同じように通る（前後比較） |
| 見本 | GameTest | ボス（体力 50% でフェーズが変わり、技の溜めから発動までの tick が正確）、NPC（時刻で予定が切り替わる）、メイド（命令で作業が切り替わる・敵が来たら戦って戻る） |
| 間引き・遅れ | GameTest | プレイヤーのいない場所で判断が止まる。イベントから行動の切り替えまで 2 tick 以内 |
| ベンチマーク | GameTest（`LUNEX_BENCH=true`） | 目標の数値。PE-0 の基準値と各段の値を本節に記録する |

##### PE の範囲外

- 群れ・複数モブの協調（共有の変数・役割分担）。AI 定義の中で書ける部分（同じ定義の体どうしの連絡）は PE-5 の後に検討する。
- 木を JSON（データパック）で書くこと。Lua の AI 定義をデータパックで配る形で代える。
- マシン側の Sealed ランナー（[P3](#p3)）。ただし、AI 定義のランナー（種類ごとに共有・イベント駆動・命令数の上限）は P3 の Sealed と共通にできる形で作る。

##### 未決事項（着手前に決める）

- 順番: 計画では [P2](#p2) より先に置いた（PT と同じく、bio 側の土台を先に固めるため）。マシン側を先にするなら、§10.3 の順を入れ替える。
- AI 定義の置き場所: データパック（配布・`/reload` 向き）を正とする案。ゲーム内のエディタで作った定義をどこに保存するか（ワールドのデータパック）。
- 個別のプログラム（`mechanical`）の VM も PE で共有・イベント駆動に寄せるか、P3 に残すか。
- 間引きの距離の段階と、経路の予算の既定値（PE-0 の計測で決める）。

**完了条件**　目標の数値を満たすこと（ベンチマークと spark）。PT-0 の 19 シナリオと全 20 ビヘイビアが新しい仕組みで通り、等価性テストが通ること。ボス・NPC・メイドの見本が GameTest と実機で動くこと。PT の Lua API（`store` / `key`・`mob.getBlackboard` / `mob.setBlackboard`）が削除され、`docs/BEHAVIOR_TREE.md` が新しい書き方になっていること。

**到達点**　未着手（2026-12-17 に計画を合意）。

---

<a id="p2"></a>

#### P2　データ基盤と Basic コンパイル（Layer A / B）

ワールド上の最大 `16×16×16` 構造をスキャンし、`MachineBlueprint` → `CompiledMachineSpec` へ畳み込んで 1×1×1 の `CompiledMachineBlock` として設置・描画・デコンパイルできる最小ループを確立する（決定 LC）。

1. **`machine/` へのデータモデル追加**: `MachineBlueprint`（16×16×16 パレット＋ブロック状態、向き、一部保持 NBT、メタ情報、Codec/NBT シリアライズ）と `CompiledMachineSpec`（`specId` ハッシュ、`activeFeatures`/`activeApis`、畳み込み値、6面 I/O マップ、露出面メッシュ）を実装。
2. **Basic Compiler と `16×16×16` スキャン**: `MainframeScanner`（`9×9×9`・未登録拒否）を置き換え、BFS・バウンディング検証（最大 `16×16×16`）を実装。未登録ブロックを **Layer B（外装・装飾・静的特性）** として受理する。
3. **Layer A 静的畳み込み & デコンパイル**: `machine/frame/` の `MainframeComponentRegistry` 登録ブロックから能力値・並列度を算出して個別 `BlockEntity` を破棄し `CompiledMachineBlock` を生成。空き `16×16×16` 空間への再展開（デコンパイル）を実装。
4. **1/16 ミニチュア描画キャッシュ**: コンパイル時の露出面カリングと、`specId` 単位のクライアント側メッシュ/モデルキャッシュを実装し、毎フレームの再走査をゼロにする。

**完了条件**　Layer A＋Layer B 混在の `16×16×16` 構造を 1 ブロックへ Basic コンパイルでき、元の外観の 1/16 ミニチュアとして描画され、デコンパイルで元通りに復元できること。

**到達点**　未着手。

---

<a id="p3"></a>

#### P3　2つの出力モード（① Dynamic / ② Sealed）と 6面 I/O 統合

コンパイルブロックをプログラム・外部 I/O 付きで実稼働させ、量産向けの超軽量 Sealed モードと 6面 Capability 統合を完成させる（決定 LE・LF）。

1. **6面 I/O マッピング**: 外周 `ProbeBlock`（`IOMode`, `TargetType`, `NBTFilter`）の配置面（6 方向）を `CompiledMachineBlockEntity` の対応 `Direction` Capability（`IItemHandler`, `IFluidHandler`, `IEnergyStorage`）および Redstone 入出力へマッピング。外周 `ScreenBlock` による表面簡易描画・UI 起動・`PortableScreen`/`ARGlasses` 連携を接続。
2. **① Dynamic モード**: `lua/` の `CoreMachineServerLuaVM` を `CompiledMachineBlockEntity` 上で稼働させ、対話ターミナル・エディタ同期・動的 UI・ホットリロードを提供。
3. **② Sealed モード**:
   - `specId` 単位でのコンパイル済み Lua `Prototype`・事前パース UI テンプレート・3D メッシュの Flyweight 共有。
   - `interpreterThread`・`commandQueue`・`terminalLog`・`suggestions`・WebSocket 同期を生成しない専用軽量ランナーを `lua/` に追加。ランナーは `VmKind.SEALED` として、[PX](#px) の Lua モジュール台帳・イベント台帳から利用可能な API とイベントを選ぶ（専用の登録経路を作らない。決定 LJ）。
   - 外部 I/O・Redstone・タイマー・UI 操作イベント発生時のみ共有 Virtual Thread プールから実行するイベント駆動（Event-Driven Sleep）と、UI 状態変数の差分バインディング同期・ロック仕様（名前/アイコン/説明文設定、編集封印）を実装。
4. **旧常時マルチブロック維持機構の縮退**: ワールド展開維持型の旧マルチブロック処理（`MainframeAdapterBlock` 等）をコンパイル方式へ一本化・縮退。

**完了条件**　同一 `MachineBlueprint` から Dynamic / Sealed 両モードへコンパイルでき、6面搬出入と UI が動作し、Sealed ブロック大量配置時の待機時 CPU・スレッド負荷がほぼゼロであること。

**到達点**　未着手。

---

<a id="p4"></a>

#### P4　Advanced コンパイラ（仮想空間）

ワールドを汚さず仮想 `16×16×16` 空間で高速に設計・検証・量産できる上位環境を提供する（決定 LC）。

1. **仮想 `16×16×16` 編集空間**: 配置・削除・Y 軸レイヤー表示・コピー/ペースト・ミラー反転を備えた仮想編集 UI/空間を実装。
2. **Blueprint 管理・互換フロー**: `MachineBlueprint` の保存・複製・一覧管理、および Basic で作成した Blueprint の読み込み・改造・再コンパイル互換を実装。
3. **サバイバル資材精算 & テスト実行**: プレイヤーインベントリ／連携ストレージ（`Database` / `VirtualStorage`）からの資材消費、解体・編集差分時の資材返却（増殖・ロスト防止の原子性チェック）、仮想空間内テストから Dynamic / Sealed 出力までの導線を構築。

**完了条件**　仮想空間のみで 16×16×16 マシンの設計・保存・資材精算付きコンパイルが完結し、Basic 版 Blueprint と相互運用できること。

**到達点**　未着手。

---

<a id="p5"></a>

#### P5　他 MOD 独自機械プロファイラ & データシミュレータ（Layer C）

Layer A 未登録の他 MOD 独自機械を「コンパイル時のみ一時検証空間で実測 → 本番時はディメンション・BlockEntity 負荷ゼロのデータシミュレーション」へ統合する（決定 LD）。

1. **検証ディメンション（`lunex:sandbox`）基盤**: コンパイル要求時にのみ隔離区画へ対象機械を展開し、計測完了と同時にブロック・在庫・出力物を完全破棄するドライラン管理（アイテム増殖防止）を実装。
2. **境界ブラックボックス・プロファイラ**: 境界 `Probe` 等へのサンプル入力から「入力条件 → 平均所要 tick・平均消費エネルギー → 出力期待値/確率」を抽出し、`BehaviorProfile` を生成（揺らぎのある機械は複数回平均へ丸め）。
3. **キャッシュ・JSON 定義併用・対象外判定**: `BehaviorProfile` キャッシュ、データパック/JSON による `RecipeType`/変換テーブル直接定義（実測スキップ経路）、地形採掘（Quarry 等）・エンティティ直接作用系の除外判定を実装。
4. **本番データシミュレータ**: `CompiledMachineBlockEntity` 上で別ディメンションを一切使用せず、`BehaviorProfile` のみに基づくデータシミュレーションを実行。

**完了条件**　他 MOD 加工機械を含む構成をコンパイルすると `lunex:sandbox` での計測・キャッシュ後に検証空間が完全破棄され、本番ワールドで別ディメンションや内部 BlockEntity を tick させずに同一の加工出力が得られること。

**到達点**　未着手。

---

<a id="plan-gates"></a>

### 10.6 検証と完了判定（各段共通ゲート）

| 検証軸 | 判定方法 |
| --- | --- |
| ビルド・Datagen | 全段で Gradle ビルドおよび `runData`（言語・レシピ・モデル生成）がエラーなく通過すること |
| 機能・仕様整合 | 各段の対象機能（P0: BioMob 採掘/建築、PB: 全ビヘイビアの生成・保存/読込・連続稼働、PT: 目標の動作のシナリオ・段の割り込みと中断時の片付け、P2: コンパイル/デコンパイル、P3: 6面 I/O、P4: 資材精算、P5: 変換一致）について増殖・欠損・進行不能がないこと。未登録の名前・必須引数の欠落を黙って捨てていないこと（決定 LH） |
| 性能・スレッド負荷 | PB 以降は、ホスト（Entity / BlockEntity）の除去・アンロード後に VM・タイマースレッドが残らないこと、Lua スレッドがワールド・NBT に直接触れないこと（決定 LG・LI）。P3（Sealed）以降は待機時に常駐スレッド増加や毎 tick ポーリングが発生しないこと。P5 は本番稼働中に `lunex:sandbox` を tick させないこと。PE 以降は [PE の目標の数値](#pe)（何もしていない 500 体で AI 合計 1 ms/tick 以下など）をベンチマーク（`LUNEX_BENCH=true`）で満たし、何もしていないモブの木を毎 tick 評価しないこと |
| 境界・削除確認 | `§10.4` の廃止対象が残置されていないこと、`Lunex.java` や単一ファイルへの無秩序な再集積が起きていないこと |
| 宣言台帳 | PX 以降、Lua モジュール・イベント・特性・ビヘイビア・BT ノード（PT までは Goal 部品/プリセット）・外観の追加が台帳経由だけで行われていること（`DeclarationLedgerTest`・`PackageLayoutTest`）。ID が `ResourceLocation` で、添字・連番を保存・送信していないこと（決定 LJ・LK） |
| クライアント描画 | P0（BioMob タートル外観）および P2（1/16 露出面カリングと `specId` メッシュキャッシュ）で描画崩れやフレームごとの再ベイクが発生しないこと |
| 自動テスト | `./gradlew test`（JUnit 単体テスト。ModDevGradle `unitTest` により FML 起動状態で Minecraft クラスを利用可）と `./gradlew runGameTestServer`（ワールド上の GameTest）が全件成功すること。破壊的変更を含む段は、旧仕様との対応・削除完了をテストで固定する |

#### テスト構成

| 種別 | 場所 | 対象 |
| :--- | :--- | :--- |
| 単体テスト | `src/test/java` | ワールド非依存のロジック（方向解決・補間・コスト・エネルギー・インベントリ・外観判定）、Lua API の公開面、`§10.4` 廃止台帳の削除ゲート（`TurtleBotRemovalGateTest`）、LuaJ 競合対策、パッケージ構成ゲート（`PackageLayoutTest`）、登録内容スナップショット（`RegistrySnapshotTest`） |
| GameTest | `src/gametest`（開発用 MOD `lunex_gametest`、配布 jar には含まれない） | ワールド上の挙動（移動/衝突/旋回/採掘/設置/燃料/FE 受電/AI 調停/NBT 永続化/Lua 経由の統合）、Capability 公開面スナップショット（`CapabilitySnapshotGameTests`）。テンプレート `lunex:grid_floor`（7×6×7 の石床）。`BioMobBehaviorGameTests`（PB で追加・PT で更新）: 全ビヘイビアの生成・保存/読込・連続稼働（`@GameTestGenerator` でビヘイビアごとに 1 件。Goal は 2 つだけ・読込後も同じ木）、永続化の往復、組み立てられない木の扱い、分割ブロック探索、Entity VM・タイマーの停止と自動再開、代表動作 |
| 単体テスト（PT で追加。PB・PX の `GoalComponentIntegrityTest` を置き換え） | `src/test/java`（`bio/entity/bt/`）・`src/test/js`・`src/test/resources/web/` | `BtCoreTest`: 偽の葉による組み立て・修飾ノード・中断と `stop`・例外・資源・黒板。`BehaviorTreeTest`: 全ビヘイビアの木の検証と組み立て、段・展開、キーと型・引数・子の数・ID の検証メッセージ（ノード名・引数名）、Lua の `bt`。`TreeEditorOutputTest`: ツリーエディタの出力（`tree_editor_sample.mjs` で生成）が実際の `bt` API とサーバーの検証を通ること。`BehaviorTreeDocTest`: `docs/BEHAVIOR_TREE.md` の命令セットが台帳と一致し、Lua の例が検証を通ること |
| 単体テスト（PX で追加） | `src/test/java`（`common/registry/`・`lua/`・`bio/`） | `DeclarationLedgerTest`: `DeclarationLedger.validate()`（名前の一意性、前提特性・必要特性・プリセット→部品・ビヘイビア→プリセット・モジュール→マシン機能の解決、前提の循環）、宣言数、翻訳キーの不変、予約名が台帳から派生、`LegacyBioIds` の対応表。`EditorCatalogSnapshotTest`: エディタカタログの `VmKind` 別スナップショット。`AppearanceSpecTest`。`PackageLayoutTest` の台帳迂回の検出 |
| GameTest（PX で追加） | `src/gametest`（拡張宣言は `gametest/addon/`） | `LedgerAddonGameTests`: `lunex_gametest:` 名前空間のサンプル宣言（6 種類）が VM・カタログ・UI・生成に現れること（アドオン経路の証明）、旧 NBT（BioPrinter の int 配列・素の特性キー）からの読み込み互換、`on_hurt` と `"hurt"` リスナー、Goal の誤りの `LuaError`。`LuaGlobalsSnapshotGameTests`: 実行中の VM のグローバル名のスナップショット |
| GameTest（PT で追加） | `src/gametest` | `BehaviorScenarioGameTests`（PT-0）: 実機確認の構成と全 20 ビヘイビアの代表動作を、行動の結果だけで確かめるシナリオ（BT 化の前後比較に使った）。`BehaviorTreeGameTests`: 段の割り込みと中断時の片付け・仕事への復帰、Lua の `mob.setTree` / 黒板 / `getRunningPath` / `replace` / `clearTree`、プログラムの再起動、旧 NBT からの木 |
| スナップショット | `src/test/resources/snapshots/`（`registry.txt`・`editor_catalog.txt`）・`src/gametest/resources/snapshots/`（`capabilities.txt`・`lua_globals.txt`） | 登録・Capability・Lua の公開面を意図的に変更したときだけ `LUNEX_UPDATE_SNAPSHOTS=true` で再生成し、差分をレビューする。Lunex 本体（`lunex` 名前空間）だけを固定し、`lunex_gametest` の宣言は含めない |

---

<a id="plan-rules"></a>

### 10.7 運用ルール

1. 実装順と進捗の正本は [§10.3](#plan-roadmap) とする。
2. パッケージ構成は `§10.5 P1` の大枠（`common` / `bio` / `machine` / `lua` / `api` / `network`）を維持し、必要が生じるまで無闇にサブパッケージを乱立させない。
3. 新経路への切替と旧経路の削除は同一の段で完結させ、消す予定のクラス（`§10.4`）へ恒久的な機能追加を行わない。
4. `Lunex.java` へ登録処理を戻さず、新規ブロック・アイテム・BE・Menu・Capability は `common/registry/ModRegistries` の該当セクションへ追加する（別のレジストリクラスは作らない。`PackageLayoutTest` が検出する）。
5. Lua モジュール・Lua イベント・特性・ビヘイビア・BT ノード（`lunex:bt_node`。条件・行動・組み立て・修飾）・外観は、宣言（Spec）と `ModRegistries` の `DeferredRegister` への登録 1 行だけで追加する（アドオンは自分の `DeferredRegister.create(ModRegistries.*_KEY, modid)`）。VM への注入・予約名・補完・UI の一覧を手書きせず、ID には `ResourceLocation` を使う（[§10.5 PX の追加手順](#px-howto)。起動時検証・`DeclarationLedgerTest`・`PackageLayoutTest` が検出する）。BioMob の AI はビヘイビアツリーだけで組み、バニラの Goal を足さない（`CustomBioMobEntity` の `FloatGoal` と `BehaviorTreeRunner` だけ。`PackageLayoutTest` が検出する）。
6. 各段の完了時は [§10.0](#plan-status)・[§10.3](#plan-roadmap) の状態・該当段の **到達点** 欄を更新し、設計契約の変更があれば [§10.1](#plan-audit) も同期する。
7. コミット・Pull Request には AI ツール（Claude 等）の共同作者表記（`Co-Authored-By:` トレーラー）や「Generated with …」等の生成表記を入れない。GitHub のコントリビューター／コラボレーターに AI ツールが表示されないようにするため。作者はリポジトリ所有者の Git 設定のみとする。
