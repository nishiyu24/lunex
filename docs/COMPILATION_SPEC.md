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

**更新日 2026-12-16**　対象は Lunex 本体（`src/main`・`src/main/resources`・`src/enderframe-parked`）。コンパイルブロック化アーキテクチャの実装完了までを扱う。

[現在地](#plan-status) ｜ [現状監査と設計決定](#plan-audit) ｜ [優先順位表](#plan-roadmap) ｜ [各段の詳細](#plan-phases) ｜ [検証と完了判定](#plan-gates) ｜ [運用ルール](#plan-rules)

<a id="plan-status"></a>

### 10.0 現在地

**目標は MOD 全体の軸を「`bio`（自律・Lua 制御モブ）」＋「`machine`（16×16×16 → 1×1×1 コンパイルブロック）」の 2 本柱へ集約し、柔軟な開発（Dynamic）と超軽量な量産（Sealed）・他 MOD 連携（Layer C）を両立すること。**

**[P0](#p0)（`TurtleBot` の BioMob 統合・廃止）と [P1](#p1)（`common` / `bio` / `machine` / `lua` / `api` / `network` の大枠パッケージ整理・レジストリ分割）は完了。次は [P2](#p2)**（データ基盤と Basic コンパイル）。以降 [P2](#p2)〜[P5](#p5) でコンパイルブロック化を段階実装する。

| 項目 | 2026-12-16 時点 |
| --- | --- |
| 完了済み | 化学要素（`chemistry` パッケージ / DNA 解析）の削除、Enderframe 依存 UI の切り離し退避（`src/enderframe-parked/`）、コンパイル仕様書 Draft v1.0 策定、**P0: `TurtleBot` の BioMob 統合・削除**、テスト基盤（JUnit 単体テスト＋GameTest）の導入、**P1: 6 大枠パッケージへの再編と `common/registry/` へのレジストリ分割** |
| 現在の課題 | `MainframeScanner`（`9×9×9`・未登録ブロック拒否）と常時マルチブロック描画が、コンパイル（`16×16×16` → 1×1×1）の前提と合わない |
| 次の着手 | **[P2](#p2)**: `machine/compile/` に `MachineBlueprint` / `CompiledMachineSpec` のデータモデルを追加するところから開始 |
| 続く順 | ~~[P0](#p0)~~ → ~~[P1](#p1)~~ → [P2](#p2) → [P3](#p3) → [P4](#p4) → [P5](#p5) |

---

<a id="plan-audit"></a>

### 10.1 現状監査と設計決定

#### 現状のコードベース監査

| 優先度・担当 | 対象・現状 | 問題と対処方針 |
| --- | --- | --- |
| ~~**P0**~~ [P0](#p0)（解消） | ~~`TurtleBotBlock` / `TurtleBotBlockEntity` / `TurtleCore` / `TurtleServerLuaVM` / `TurtleAPI` / `menu/turtle/*` / `TurtleBotRenderer` / `turtle_ide.html` 等~~ | 2026-12-16 解消。機能は `CustomBioMobEntity`＋`bio/entity/grid/`（`MobGridController` ほか）と `mob` Lua API へ移植し、一式を削除した |
| ~~**P0**~~ [P1](#p1)（解消） | ~~`Lunex.java`（全 `DeferredRegister` 集中）・`block/`・`blockentity/`・`menu/`・`program/`・`api/`・`mcnet/`~~ | 2026-12-16 解消。6 大枠へ再編し、登録は `common/registry/` へ分割した（`PackageLayoutTest` で常時検証） |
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

---

<a id="plan-roadmap"></a>

### 10.2 完了済みフェーズ要約

| 段 | 内容・主な成果 | 備考 |
| :--- | :--- | :--- |
| **Pre-0a** | 化学要素（`chemistry` パッケージ・インク・DNA 解析データパック）の廃止・削除、`ARGlasses` の役割整理 | 完了 |
| **Pre-0b** | Enderframe 依存 UI コードの切り離しと `src/enderframe-parked/` への退避（本体ビルドの独立化） | 完了 |
| **P0** | `TurtleBot` 一式を BioMob（`mechanical`）へ統合・削除。グリッド移動/旋回/採掘/設置・スロット操作・稼働エネルギー（FE/燃料）・`turtle` 外観プリセット・UI を移植。テスト基盤（JUnit＋GameTest）導入 | 完了（2026-12-16）。詳細は [§10.5 P0](#p0) |
| **P1** | 全 203 クラスを `common` / `bio` / `machine` / `lua` / `api` / `network` の 6 大枠へ移動、`Lunex.java` の登録群を `common/registry/` の 9 クラスへ分割、命名不統一（`menu/BioEntity`・`menu/utiles`）を解消。挙動不変をスナップショットテストで保証 | 完了（2026-12-16）。詳細は [§10.5 P1](#p1) |

### 10.3 残作業の優先順位（唯一の優先順位表）

**番号順に実施する。** 各段は前の段の完了条件（`§10.6` の共通判定を含む）を満たしてから次へ進む。

| 順 | 段 | 成果と完了の判定 | 状態 |
| ---: | :--- | :--- | :--- |
| 1 | **[P0](#p0)** | `TurtleAPI`・モデル・UI 資産を BioMob（`mechanical`）へ統合し、`TurtleBot` 関連コード・登録・アセット・退避物を完全削除する（決定 LA） | **完了**（2026-12-16） |
| 2 | **[P1](#p1)** | コードベースを **`common` / `bio` / `machine` / `lua` / `api` / `network`** の大枠へ整理し、`Lunex.java` のレジストリを分割する（決定 LB） | **完了**（2026-12-16） |
| 3 | **[P2](#p2)** | `MachineBlueprint` / `CompiledMachineSpec` / `CompiledMachineBlock` と Basic コンパイル（Layer A 畳み込み・Layer B 外装・1/16 ミニチュア描画・デコンパイル）を実装する（決定 LC） | **次に着手** |
| 4 | **[P3](#p3)** | 6面 Probe Capability 統合と ① Dynamic / ② Sealed 2モード（Flyweight 共有・イベント駆動・差分 UI）を実装し、旧マルチブロック維持機構を縮退する（決定 LE・LF） | 未着手 |
| 5 | **[P4](#p4)** | Advanced コンパイラ（仮想 `16×16×16` 空間エディタ・Blueprint 管理・Basic 互換・サバイバル資材精算）を実装する（決定 LC） | 未着手 |
| 6 | **[P5](#p5)** | Layer C プロファイラ（`lunex:sandbox` 隔離ドライラン・`BehaviorProfile` キャッシュ・JSON 定義併用）と本番データシミュレータを実装する（決定 LD） | 未着手 |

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

---

<a id="plan-phases"></a>

### 10.5 各段の詳細設計

<a id="p0"></a>

#### P0（最優先）　機械式タートル（`TurtleBot`）の BioMob 統合・廃止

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

<a id="p2"></a>

#### P2（次段）　データ基盤と Basic コンパイル（Layer A / B）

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
   - `interpreterThread`・`commandQueue`・`terminalLog`・`suggestions`・WebSocket 同期を生成しない専用軽量ランナーを `lua/` に追加。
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
| 機能・仕様整合 | 各段の対象機能（P0: BioMob 採掘/建築、P2: コンパイル/デコンパイル、P3: 6面 I/O、P4: 資材精算、P5: 変換一致）について増殖・欠損・進行不能がないこと |
| 性能・スレッド負荷 | P3（Sealed）以降は待機時に常駐スレッド増加や毎 tick ポーリングが発生しないこと。P5 は本番稼働中に `lunex:sandbox` を tick させないこと |
| 境界・削除確認 | `§10.4` の廃止対象が残置されていないこと、`Lunex.java` や単一ファイルへの無秩序な再集積が起きていないこと |
| クライアント描画 | P0（BioMob タートル外観）および P2（1/16 露出面カリングと `specId` メッシュキャッシュ）で描画崩れやフレームごとの再ベイクが発生しないこと |
| 自動テスト | `./gradlew test`（JUnit 単体テスト。ModDevGradle `unitTest` により FML 起動状態で Minecraft クラスを利用可）と `./gradlew runGameTestServer`（ワールド上の GameTest）が全件成功すること。破壊的変更を含む段は、旧仕様との対応・削除完了をテストで固定する |

#### テスト構成

| 種別 | 場所 | 対象 |
| :--- | :--- | :--- |
| 単体テスト | `src/test/java` | ワールド非依存のロジック（方向解決・補間・コスト・エネルギー・インベントリ・外観判定）、Lua API の公開面、`§10.4` 廃止台帳の削除ゲート（`TurtleBotRemovalGateTest`）、LuaJ 競合対策、パッケージ構成ゲート（`PackageLayoutTest`）、登録内容スナップショット（`RegistrySnapshotTest`） |
| GameTest | `src/gametest`（開発用 MOD `lunex_gametest`、配布 jar には含まれない） | ワールド上の挙動（移動/衝突/旋回/採掘/設置/燃料/FE 受電/AI 調停/NBT 永続化/Lua 経由の統合）、Capability 公開面スナップショット（`CapabilitySnapshotGameTests`）。テンプレート `lunex:grid_floor`（7×6×7 の石床） |
| スナップショット | `src/test/resources/snapshots/`・`src/gametest/resources/snapshots/` | 登録・Capability を意図的に変更したときだけ `LUNEX_UPDATE_SNAPSHOTS=true` で再生成し、差分をレビューする |

---

<a id="plan-rules"></a>

### 10.7 運用ルール

1. 実装順と進捗の正本は [§10.3](#plan-roadmap) とする。
2. パッケージ構成は `§10.5 P1` の大枠（`common` / `bio` / `machine` / `lua` / `api` / `network`）を維持し、必要が生じるまで無闇にサブパッケージを乱立させない。
3. 新経路への切替と旧経路の削除は同一の段で完結させ、消す予定のクラス（`§10.4`）へ恒久的な機能追加を行わない。
4. `Lunex.java` へ登録処理を戻さず、新規ブロック・アイテム・BE・Menu・Capability は `common/registry/ModRegistries` の該当セクションへ追加する（別のレジストリクラスは作らない。`PackageLayoutTest` が検出する）。
5. 各段の完了時は [§10.0](#plan-status)・[§10.3](#plan-roadmap) の状態・該当段の **到達点** 欄を更新し、設計契約の変更があれば [§10.1](#plan-audit) も同期する。
6. コミット・Pull Request には AI ツール（Claude 等）の共同作者表記（`Co-Authored-By:` トレーラー）や「Generated with …」等の生成表記を入れない。GitHub のコントリビューター／コラボレーターに AI ツールが表示されないようにするため。作者はリポジトリ所有者の Git 設定のみとする。
