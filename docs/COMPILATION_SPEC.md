# Lunex コンパイルブロック設計と実装計画

**Draft v1.1 ｜ 2026-12-17 ｜ 監査対象は `df59db6` の実装と旧稿 v1.0・言語案 v0.2**

**条件付きで採用を推奨する。** 実測の基準を作る PE-0 は開始できる。旧稿どおりに進めると、共有 AI と量産マシンを LuaJ で実装した後、新言語向けに作り直す必要が生じる。Java の AI と言語の核を先に検証し、共有 AI で両者を接続する。構造の消去を伴う Basic は、復元と障害時の回復を先に検証する。

- [現在地](#plan-status) ／ [監査結果と設計決定](#plan-audit) ／ **[着手順と依存関係](#plan-roadmap)** ／ [移行台帳](#plan-retire)
- [PE と PL の接続](#pe) ／ [P2〜P5 の完了条件](#p2) ／ [共通の検証](#plan-gates) ／ [過去の移行記録](#history)
- 言語・実行・エディタは [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md)、現行版の Lua と BT の使い方は [BEHAVIOR_TREE.md](BEHAVIOR_TREE.md) を参照する。

「現行」はコードで確認した状態、「記録」は当時の試験報告、「合意」は旧稿にある決定を指す。**将来の手順と具体的な処理規則は、合意と明記したものを除き改訂案**。この監査ではゲームの起動や性能の再計測は行っていない。

## 1. 目標と対象

Lunex の柱は、自律動作とプログラム制御を組み合わせる **BioMob** と、最大 **16×16×16** の構造を **1 ブロック**にまとめる **カスタムマシン**。設計時の形を 1/16 の縮尺で見せ、稼働時は親の BlockEntity（BE）で機能と資源を管理する。

| 利用者の操作 | 選択肢 | 実装段 |
| --- | --- | --- |
| 構造を作る | ワールドに建てる Basic ／ 仮想空間で編集する Advanced | P2 ／ P4 |
| 部品を組み込む | A は機能を集約、B は外観を保持、C は対応機械をデータで模擬 | P2 ／ P5 |
| 完成品を使う | 編集できる Dynamic ／ 設計と UI を固定した Sealed | P3 |
| BioMob を動かす | 組み込みの行動、種類ごとの AI 定義、個体のプログラム | PE・PL |

設計手段、部品の分類、出力モードは独立している。P2 の最小構成では圧縮と再展開までを扱い、実行と外部 I/O は P3 で接続する。

## 2. 現行実装からの移行

| 実装で確認したこと | 次に利用する部分と変更点 |
| --- | --- |
| [MainframeScanner](../src/main/java/com/nishiyu/lunex/machine/frame/MainframeScanner.java) は各辺 9 以下、外殻に空気不可、未登録部品を拒否。配置場所・個数・他マシンへの所属も検証する | P2 では旧構造の検証を残し、新構造の選択範囲と A/B 判定を独立に試験する。上限値だけの変更では足りない |
| [MainframeCore](../src/main/java/com/nishiyu/lunex/machine/frame/MainframeCore.java) は `activeFeatures` から `activeLuaApis()` を導出し、資源と VM を保持する | 特性と資源容量の集約を利用する。公開 API 一覧は台帳から導出し、設計図に重複保存しない |
| [MainframeComponentRegistry](../src/main/java/com/nishiyu/lunex/machine/frame/MainframeComponentRegistry.java) は `FURNACE`、`CRAFTER` などを登録。[MainframeAdapterBlockEntity](../src/main/java/com/nishiyu/lunex/common/block/MainframeAdapterBlockEntity.java) は旧方式の一部 | 既存の登録だけでは可逆な変換を保証できない。部品ごとに保存・復元できる状態を宣言する |
| [CoreMachineServerLuaVM](../src/main/java/com/nishiyu/lunex/lua/CoreMachineServerLuaVM.java) は対話用スレッドを起動する。[VmKind](../src/main/java/com/nishiyu/lunex/lua/VmKind.java) は `MACHINE`、`ENTITY`、`CLIENT` の 3 種 | PL-6 で現行ホストを移し、P3 で同じ実行器にモードごとの権限と制限を加える。`SEALED` は未実装 |

## 3. 部品と受け入れ条件

| 部品候補 | 圧縮後の役割 |
| --- | --- |
| `SimpleMachine`、`MachineFrame` | コア・機能枠・容量の基礎 |
| `Probe`、`Screen`、`Speaker` | 面別の入出力、画面、音声 |
| `Database`、`Router` | 資源容量とネットワーク機能。`LANCable` は外部配線に使う |
| `Printer`、`Camera`、`BioPrinter` | 独立した周辺機器として連携。内蔵には個別の変換規則が必要 |
| Basic Compiler、Advanced Compiler、Compiled Machine | 新設予定の製造設備と完成品。完成品の入れ子は P2 で拒否する |

化学要素の廃止、機械式タートルの統合、Enderframe 依存 UI の退避は[完了記録](#plan-done)を参照。`PortableScreen` と `ARGlasses` の接続は P3 の対象。

<a id="pipeline"></a>

## 4. 共通のコンパイル手順

```text
Basic の範囲指定 ─┐
                  ├→ MachineBlueprint → 検証・分類 → CompiledMachineSpec
Advanced の編集 ──┘                                      ↓
                               資材・個体状態の移動 → 完成品を一度だけ渡す
```

### 4.1 Basic で範囲を確定する

- 起点と対角点から直方体を選び、無関係な隣接構造を巻き込まない。接続探索を使う場合も選択内に限る。各軸 1〜16、最大 4,096 セルを検証し、範囲・部品・拒否理由をプレビューする。
- サーバーが操作権、チャンクの読込、コア数、配置制約、他機への所属、出力先の空きと各状態の変換可否を確認する。クライアントの見積りは再計算する。
- 初版では停止済みで、内容物・エネルギー・加工途中の状態が空の機器を対象とする案を推奨する。非空の機器は、移送先と逆変換を実証した種類だけ許可する。検証できない場合は対象座標を示して中止する。

### 4.2 確定・中断・復旧

**同じ資材を元構造と完成品の両方から取り出せず、失敗時にも回収先が一つに決まること**を合格条件にする。通常のブロック破壊によるドロップとの二重払いも検査する。

1. **準備**　設計、復元用の状態、入出力先、資材の差分を操作 ID に関連付ける。変更前に復旧可能な記録を残し、対象の重複操作を防ぐ。
2. **再検証**　確定直前に範囲・権限・内容・出力先を照合する。プレビュー後の変更や未読込を検出したら、消去せずに終了する。
3. **変換**　元ブロックまたは資材を引き取り、再検証済みの設計から完成品を作る。途中状態では他の入出力を止める。出力の受取済み判定にも操作 ID を使う。
4. **再起動**　処理段階と実際の入出力を照合し、未確定なら復元、確定済みなら未完の引き渡しだけを再開する。判定できない状態は隔離し、対象と回復手順を記録する。推測で再発行しない。

複数チャンクとプレイヤー在庫をまたぐ保存の原子性は未実証。P2 では先に単一チャンク・専用出力スロットで障害を再現し、保存順の違いに耐えられた範囲だけを公開する案とする。

### 4.3 再展開と Advanced

再展開は元の寸法・向きに必要な空間と権限を確認し、完成品を一度だけ消費して部品を戻す。空間不足、未知 ID、個体在庫を戻せない場合は完成品を保持する。Sealed を再編集できる主体と再封印の条件は P3 までに決める。

Advanced は配置、削除、層表示、コピー、ミラー、一覧、試運転を提供する。Basic と同じ設計図を読み書きし、試運転の生成物は持ち出せない。サバイバルでは製造時に資材を引き落とし、改造・解体時は消費済み分との差だけを精算する。設計図を複製しても在庫や支払い済みの権利は複製しない。

<a id="layers"></a>

## 5. 部品の分類と他 MOD 互換

| 分類 | 受け入れる条件 | 稼働時の扱い |
| --- | --- | --- |
| A 機能の集約 | 機能、配置、容量の集計と復元方法が登録済み | 個別 BE を動かさず、親で処理。例として同条件のかまど 8 台なら並列数は最大 8。燃料と入力は台数分を精算 |
| B 外装 | 静的な外装として復元できると確認したブロック | 外観と宣言済みの静的補正だけを使う。部品単位の tick は行わない |
| C 機械の模擬 | 対応する変換定義または検証済みプロファイルがある機械 | 入出力・時間・消費を親で計算。稼働中に検証用ディメンションを使わない |
| 未対応 | 未知の BE、未対応の状態変化・複数ブロック依存、地形やエンティティへ直接作用する機械など | 圧縮前に理由を表示。外に置き Probe で連携できる場合は案内する |

A 未登録を理由に B として受理すると、在庫や動作を失う。**分類できない部品が一つでもあれば変換を開始しない。** P2 では C も未対応扱いとする。

### Layer C の検証範囲

1. まずレシピやデータパックの明示定義を使う。実測は外部への副作用を封じられる機械に限定し、一時区画 `lunex:sandbox` で行う。別ディメンションだけでは外部ネットワークや永続データを隔離できるとは限らない。
2. 入力の種類・成分・個数、初期状態、エネルギー、流体、時間、出力、副産物と失敗条件を記録する。出力詰まりや資源不足も試す。終了・例外・再起動後に試料、出力、区画、読込要求を回収する。
3. 決定的な変換は対応入力ごとに出力と消費を照合する。確率的な変換は試行数、許容差、判定方法を事前に決め、別の試料で分布を検証する。平均値だけから任意の入力で同じ結果になるとは判断できない。
4. プロファイルは設計、対象 MOD と設定、レシピ、変換規則の版で識別する。未知入力や版不一致では資源を消費せず、再検証または未対応を通知する。

## 6. Dynamic と Sealed

| 項目 | Dynamic | Sealed |
| --- | --- | --- |
| 用途 | 試作、診断、運用中の編集 | 名前・アイコン・説明を付けた固定製品の量産 |
| コードと UI | 編集、対話、ログ、再読込が可能。検査成功後に新しい版へ切替 | コードと UI を固定。サーバーでも編集を拒否。対話・補完・エディタ同期を生成しない |
| 実行 | [PL の実行器](SCRIPT_LANGUAGE.md#runtime)で個体ごとの状態を進める | 同じ実行器で不変の命令列と UI 定義を共有。I/O、タイマー、UI 操作、処理完了で起動 |
| 待機 | 継続可能な処理は次の tick へ | 待機個体のスクリプト評価は 0 回。明示的な待機に到達しない処理の停止条件は P3 前に決定 |

両モードとも機能と権限から API を絞る。Sealed の共有対象に変数・在庫・所有者・待機中の処理を含めない。UI は初回と版不一致時にテンプレートと全状態を送り、その後は差分を送る。欠落時は再同期する。

## 7. 6 面 I/O と周辺機器

設計の実寸の外周面に、ローカル方向でポートを割り当てる。小型設計でも 16 セルの端まで延長する必要はない。設置時の回転を 1 回だけ適用し、上下を含む 6 方向の対応を保存・再展開で検査する。

- Probe は向いている外面だけに公開する。角・辺の向きが曖昧、または内側を向く外部ポートは診断する。同じ面の複数ポートはチャンネル、フィルター、優先順を明示し、解決できない競合は拒否する。
- アイテム、流体、エネルギーは面ごとの Capability に接続する。模擬操作で資源を変更しない。Redstone は信号の変化を別に扱い、同じ値の再通知や同一 tick の循環を抑える。
- Screen のある面はクリックで UI を開く。画面の操作権はサーバーで確認する。携帯画面と眼鏡も同じ状態に接続する。

## 8. 1/16 ミニチュアと描画

1 セルを 1/16 ブロックで描く。完全に隠れた面だけを省き、透過・非立方体・未対応モデルを試験する。サーバーは外観用の状態と配置を渡し、クライアントがメッシュを生成する。所持品やスクリプト本文を外観同期に含めない。

同じ `specId` とリソース世代でメッシュを共有し、リロード時に破棄する。キャッシュの容量と解放条件を設け、ランプ・進捗・画面だけを個別に更新する。毎フレームの全セル走査や再生成がないことを計測する。

<a id="models"></a>

## 9. 保存するデータと識別子

| データ | 共有範囲 | 内容 |
| --- | --- | --- |
| `MachineBlueprint` | 設計ごと | 形式版、実寸、座標順、ブロックの ID と状態パレット、向き、復元を許した設定。作成者などのメタ情報は分離 |
| `BehaviorProfile` | 検証済み条件ごと | 有効入力、出力、消費、時間、統計条件、依存する版 |
| `CompiledMachineSpec` | `specId` ごと | 復元可能な設計への参照、モード、機能、集計値、面設定、外観、プロファイル参照、固定時のプログラムと UI の版 |
| `CompiledMachineBlockEntity` と移動中の完成品 | 個体ごと | 個体 ID、`specId`、所有・権限、在庫、エネルギー、加工進捗、実行状態、Dynamic の編集データへの参照 |
| 操作記録 | 製造・再展開の操作ごと | 操作 ID、変更前の状態、資材、引渡先、進行段階と回復結果 |

`specId` は順序・既定値を正規化した不変の設計内容と依存する版から求める。表示位置や実行中の変数を含めない。タスク復元に必要な [プログラムの識別子](SCRIPT_LANGUAGE.md#persistence) と使い分ける。

設計と復元情報はワールドに永続化し、キャッシュが空でも再構築できるようにする。未設置のアイテムや未読込チャンクにも参照が残るため、読込中の BE 数だけで削除しない。不明な形式版・欠落・改変時は稼働を止め、原データを保存して復旧を案内する。別ワールドへの持ち出し方式は P2 の未決事項。

## 10. 実装計画

<a id="plan-status"></a>

### 10.0 現在地

**PE-5 まで実装済み（2026-12-19）。次は PE-6。** PL-0 の言語の判断は、はじめ「なるべく JS に近づける」方針で決め、同日に C# に近い書き方（型を前に書く宣言、必須の `;`、`main` から実行、`int` と `double`）へ改めた（[SCRIPT_LANGUAGE.md §2.1](SCRIPT_LANGUAGE.md#pl0-decisions)。LO-4・LO-6 を変更）。PL-0〜1 で Lunex Script の構文解析・書式化・型検査を、PL-2 で命令列・実行器・タスク・保存と復元を作った（[実行の規則](SCRIPT_LANGUAGE.md#pl2-rules)、[実装結果](SCRIPT_LANGUAGE.md#pl2-results)）。PL-3 でゲームの API の型付き台帳（`lunex:script_module`）と、Lua の公開項目 438 件の[対応表](SCRIPT_API_MIGRATION.md)を作った（[台帳の規則](SCRIPT_LANGUAGE.md#pl3-rules)、[実装結果](SCRIPT_LANGUAGE.md#pl3-results)）。宣言の部品を移したので、アドオンには破壊的変更になる（[付録](#pl3-history)）。PL-4 でマシンのページの文字の編集器が `.lx` を扱えるようにした。診断・補完・説明は Java が返し、保存では内容の版を比べる（[やり取りの規則](SCRIPT_LANGUAGE.md#pl4-rules)、[実装結果](SCRIPT_LANGUAGE.md#pl4-results)）。あわせてエディタの接続を検証するようにしたので、旧来の Lua の編集にも破壊的変更になる（[付録](#pl4-history)）。PL-5 で `.lx` を文字とブロックの 2 つの表示で編集できるようにした。ブロックは Java が AST から作り、操作（追加・移動・削除・書き換え）と関数への切り出し・名前の変更は Java が文字に当てて正規形を返す。エンティティのページでも `.lx` を編集できる（[ブロックの規則](SCRIPT_LANGUAGE.md#pl5-rules)、[実装結果](SCRIPT_LANGUAGE.md#pl5-results)、[破壊的変更](#pl5-history)）。PE-5 で、Lunex Script の共有 AI（`lunex_ai` の定義）をゲームにつないだ。定義 1 件の命令列を N 体が共有し、変数・購読・失敗は個体ごとに持つ。スクリプトの判断はサーバーの tick の終わりに固定数のスレッドで並列に動かし、ワールドの観測と行動は主スレッドで行う（判断は約 1 tick 遅れる）。定義はデータパックとワールドのフォルダに置き、AI 段はビヘイビアの段より優先する（[実装結果](#pe5-results)、[破壊的変更](#pe5-history)）。マシン・個体のプログラム・画面のホストはまだつないでいないので、それらの `.lx` はゲームの中では動かない（PL-6）。PE はイベント駆動 AI、PL は言語移行、P2〜P5 はコンパイルブロックを扱う。実装済みの段にも目視・計測の残件がある。次の段の成果と混ぜずに記録する。

- P0・P1 のタートル外観、ダッシュボード、WebIDE 連携と、PT の「防衛＋伐採＋追従」「追従中の収集」、ツリーエディタのブラウザ操作は、PE-0 でも目視していない（PE-0 は GameTest サーバーでの計測と自動試験だけ）。「防衛＋伐採＋追従」「追従中の収集」は GameTest のシナリオとしては PE-4 後も成功している。実機・ブラウザでの確認は未実施のまま残す。
- PB の spark 前後比較は未実施。PE-0 の基準は GameTest サーバーでの計測（[PE の実装結果](#pe-results)）で、spark の値ではない。
- 現行 Lua の停止・同期処理は [移行台帳](#plan-retire) で追う。`count` 引数の不具合は PE-0 で修正した。
- PL-4 のブラウザ側（Monaco への登録と画面の流れ）は、ブラウザとゲームのクライアントで確かめていない。自動試験は、DOM のない文書の状態（Node）と Java・ソケットの側だけ。
- PL-5 のブロック表示は、ヘッドレスのブラウザで偽の文書を使って描画とクリックの操作を確かめただけ。ゲームにつないだブラウザでの操作（運ぶ操作、文字との同時表示、エンティティのページ、元に戻す操作）と、[SCRIPT_LANGUAGE.md §1.2](SCRIPT_LANGUAGE.md#audit) の 4 項目の実機確認は残件。
- PE-5 の共有 AI は GameTest と単体試験だけで確かめた。エンティティのページで AI の定義（ワールドのフォルダ `lunex_ai`）を編集・保存する流れ、BioPrinter からの割り当て（未実装。割り当てはコマンドと Java の API だけ）、実機での性能は残件。
- PL-2 の記録時、`runGameTestServer` を 3 回動かして 1 回だけ `BehaviorScenarioGameTests` の歩き回り（移動距離 0.0）が失敗した。PL-2 はゲームから呼ばれないので別の不安定さとして残す（原因は未調査）。

<a id="plan-audit"></a>

### 10.1 監査結果と設計決定

#### 実装前に対処する指摘

| 重要度 | 旧稿の問題と根拠 | 推奨する修正と確認時期 |
| --- | --- | --- |
| 高 | PL-7 で Lua を削除する一方、旧 PE-5 は Lua VM、旧 P3 は Lua の `Prototype` と仮想スレッドを要求 | PL の命令列を共用する。PE-5 着手前に LN と LO-5 の差分を確定する（2026-12-19 に確定。下の LN と [PE-5 の実装結果](#pe5-results)） |
| 高 | [BtNodeSpec](../src/main/java/com/nishiyu/lunex/bio/entity/bt/BtNodeSpec.java) は `LuaSchema` を参照。PE-0〜4 の成果も現行の Lua API と接続している | PE-4 で PT の Lua 利用者を切り捨てず、PL-3 で型と説明を分離する。切替までは現行テストを維持 |
| 高 | 旧 P2 は変換前の消去と未登録ブロックの一律受理を許し、共有設計に個別 NBT が混ざり得る | [変換手順](#pipeline)と[データの分離](#models)を先行。失敗・再起動・再試行でも資源総量と所有者が一致するまで破壊的変換を公開しない |
| 高 | プログラムごとの命令数では、多数の個体や重い Java 呼び出しの合計時間を制御できない | PE-0 で負荷を分解し、PE-1 と PL-2 で全体予算・呼び出し上限・公平性を検証 |
| 高 | 旧 PL-4 で Lua エディタを削除すると、PL-6 まで残る利用者が編集できない。[PackageLayoutTest](../src/test/java/com/nishiyu/lunex/migration/PackageLayoutTest.java) も `script/` を許可していない | 併存範囲を PL-0 で設定し、旧エディタ・テスト・依存を PL-7 で整理。PL-0 で `script` を暫定許可した（2026-12-18） |
| 中 | PT の実機確認を「未実施」「確認で判明」と併記。経路の件数制限を処理時間の保証としていた | 記録と目標を分離する。経路開始数・単発の時間・待ち時間を別々に測る |
| 中 | P5 は有限回の平均から全入力の出力一致を求めていた | [対応範囲](#layers)を定義し、決定的な出力と確率分布を別の基準で検証する |

#### 合意の適用範囲

| ID | 旧稿から引き継ぐ方針 | 適用時の注意 |
| --- | --- | --- |
| LA・LB | タートルを BioMob に統合。パッケージを 6 領域に整理し、登録を `common/registry/` に集約 | 現行は `common`、`bio`、`machine`、`lua`、`api`、`network`。PL の併存期間は `script` も許可する（PL-0 で実施。PL-7 で `lua` を外して 6 領域に戻す） |
| LC・LD | Basic と Advanced は同じ中間表現を使う。C は検証時のみ実測し、本番はデータで処理 | P2〜P5。検証不能な機械の互換性は約束しない |
| LE・LF | Sealed は不変定義を共有してイベント駆動。移行した経路は削除 | 旧 LE の Lua 固有部分を PL に差し替える案。旧利用者が残る共通基盤の撤去は[移行台帳](#plan-retire)で管理 |
| LG・LH・LI | ワールド操作のスレッド境界、無言の失敗の禁止、ホストと VM の寿命の一致 | 旧 Lua では不変データをキュー経由で渡す。PL では所有スレッドで実行し、非同期 I/O に同じ境界を適用 |
| LJ・LK・LL | 宣言台帳から公開面を導出。安定 ID、振る舞いと宣言の同居、構築時の検証 | ID は `ResourceLocation`。旧 ID は固定表で読む。アドオンも同じ経路を通す |
| LM | PT は個体ごとに BT、段ごとの優先順位、記憶、Java の葉を使う | PE-4 で評価の契機を移行。段内は選択順、段間は定義した優先順位 |
| LN | PE はイベント駆動、種類ごとの定義共有、個体ごとの変数、関数による条件、Java の技、経路予算。判断に約 1 tick の遅れを許容 | 当初の合意の Lua 専用スレッドは、利用者の判断で次のとおり改めた（2026-12-19。Lua を前提にしない）。判断は Lunex Script の命令列で、サーバーの tick の終わりに固定数のワーカーと主スレッドで並列に動かす。ワールドの観測と行動は主スレッド。個体ごとのスレッドは持たない。並列と小さなメモリを両立し、約 1 tick の遅れを許す（[規則](SCRIPT_LANGUAGE.md#pe5-rules)） |

<a id="plan-done"></a>

### 10.2 完了した段の記録

PT までは 2026-12-16、PE-0〜4 と PL-0〜3 は 2026-12-18、PL-4・PL-5・PE-5 は 2026-12-19 の記録。件数は各段の当時の結果であり、累計ではない。PE-0〜4 の GameTest 数は計測用（`LUNEX_BENCH=true` のときだけ登録する 12 件）を含まない。移行表・実測条件は[付録](#history)に残した。

| 段 | 到達点 | 単体 ／ GameTest |
| --- | --- | ---: |
| Pre-0a・0b | 化学要素を廃止。依存 UI は `src/enderframe-parked/` に退避 | — |
| [P0](#p0) | `TurtleBot` を削除し、グリッド動作・インベントリ・FE・外観を `mechanical` に統合 | 75 ／ 18 |
| [P1](#p1) | 6 領域に再編。追補で登録を `ModRegistries` に集約 | 82 ／ 19 |
| [PB](#pb) | BioMob の生成、探索、VM の停止と再開を修正 | 97 ／ 51 |
| [PX](#px) | 拡張宣言の登録と安定 ID を導入。当時は 7 台帳 | 126 ／ 62 |
| [PT](#pt) | Goal 部品とプリセットを BT ノードに統合。当時は 6 台帳、20 ビヘイビア、55 ノード | 140 ／ 86 |
| [PE-0〜4](#pe-results) | 基準計測、経路予算、センサー、タスクと技、イベント駆動の評価。現行は 8 台帳、20 ビヘイビア、56 ノード、14 センサー、3 技 | 164 ／ 95 |
| [PL-0〜1](SCRIPT_LANGUAGE.md#pl-results) | Lunex Script の構文解析、書式化、名前解決、型検査（`script/lang/`）。実行器はなく、ゲーム内の動作は変えていない | 203 ／ 95 |
| [PL-2](SCRIPT_LANGUAGE.md#pl2-results) | 命令列、実行器、タスク、予算と公平さ、保存と復元（`script/lang/compile/`・`run/`）。1 命令 約 6〜8 ns。他のスレッドからの通知・完了。ゲームのホストには未接続 | 260 ／ 95 |
| [PL-3](SCRIPT_LANGUAGE.md#pl3-results) | 型付き台帳（9 台帳目 `lunex:script_module`、本体の宣言 21 件）と、Lua の公開項目 438 件の対応表（同等 130・変更 151・廃止 157）。宣言の部品を `script/lang/decl/` へ移した（[破壊的変更](#pl3-history)）。関数の実装はゲームのホストに未接続 | 279 ／ 96 |
| [PL-4](SCRIPT_LANGUAGE.md#pl4-results) | 文字の編集器で `.lx` の診断・補完・説明を Java が返す（`script_*`）。入力の版で古い応答を捨て、保存は内容の版で競合を拒む。エディタの接続元・名前・大きさ・接続の数を検証（[破壊的変更](#pl4-history)）。ブラウザでの実機確認は未実施 | 317 ／ 98 |
| [PL-5](SCRIPT_LANGUAGE.md#pl5-results) | ブロックの表示（Java が AST から作り、自前の DOM で描く）と操作（`script_apply`）、関数への切り出し・名前の変更（`script_refactor`）、パレット。変数の札は参照できる範囲の欄にだけ置ける。エンティティのページで `.lx` を編集（[破壊的変更](#pl5-history)）。ゲームにつないだブラウザでの実機確認は未実施 | 336 ／ 98 |
| [PE-5](#pe5-results) | Lunex Script の共有 AI（`script/ai/`）。定義 1 件の命令列を N 体が共有し、判断は tick の終わりに並列、観測と行動は主スレッド。データパック・ワールドのフォルダの定義、AI 段、保存と復元、世代交代、`/lunex ai`（[破壊的変更](#pe5-history)）。実機・ブラウザでの確認は未実施 | 348 ／ 105 |

<a id="plan-roadmap"></a>

### 10.3 着手順と依存関係の正本

以下は PL を組み込んだ改訂案。番号は推奨順で、開始に必要な条件は「前提」列で判定する。**PE-0 と言語の設計判断は並行できる。PE-5 で合流する。** 旧言語案の PE-5′・PE-6′ は以下の PE-5・PE-6 に統一した。

| 順 | 段 | 前提 | 成果 | 状態 |
| ---: | --- | --- | --- | --- |
| 1 | [PE-0](#pe) | PT | 現行シナリオ・性能・残件の再確認 | 完了（2026-12-18。目視の残件は §10.0） |
| 2 | [PE-1〜4](#pe) | PE-0、各段は順次 | 経路、感覚、行動、Java のイベント駆動 BT | 完了（2026-12-18。[実装結果](#pe-results)） |
| 3 | [PL-0〜2](SCRIPT_LANGUAGE.md#phases) | [言語の事前判断](SCRIPT_LANGUAGE.md#open)、各段は順次 | 構文、検査、予算付き実行と復元。PE の進行と独立に試作可能 | 完了（2026-12-18。[PL-0〜1](SCRIPT_LANGUAGE.md#pl-results)・[PL-2](SCRIPT_LANGUAGE.md#pl2-results) の実装結果） |
| 4 | [PL-3〜5](SCRIPT_LANGUAGE.md#phases) | PL-2 完了、PE-4 の行動・イベント契約を確定 | 台帳、文字編集、ブロック編集。実行先未接続の機能は試験用に限定 | PL-3 完了（2026-12-18。[実装結果](SCRIPT_LANGUAGE.md#pl3-results)）。PL-4 完了（2026-12-19。[実装結果](SCRIPT_LANGUAGE.md#pl4-results)。ブラウザでの実機確認は残件）。PL-5 完了（2026-12-19。[実装結果](SCRIPT_LANGUAGE.md#pl5-results)。ゲームにつないだブラウザでの実機確認は残件） |
| 5 | [PE-5](#pe) | PE-4、PL-5、LN の変更判断 | Lunex Script による共有 AI と個体の隔離 | 完了（2026-12-19。[実装結果](#pe5-results)。実機・ブラウザでの確認は残件） |
| 6 | [PE-6](#pe) | PE-5 | 見本、実機、性能、移行ガイド | 次 |
| 7 | [PL-6〜7](SCRIPT_LANGUAGE.md#phases) | PE-6、撤去は全ホスト移行後 | 現行マシン、個別プログラム、クライアント、対話を移し、LuaJ を撤去 | 未着手 |
| 8 | [P2](#p2) | PL-7、保存・復旧方式の決定 | Basic と A/B の往復 | 未着手 |
| 9 | [P3](#p3) | P2 | 2 モード、6 面 I/O、旧マシンの移行 | 未着手 |
| 10 | [P4](#p4) | P3 | Advanced と資材精算 | 未着手 |
| 11 | [P5](#p5) | P4、対応機械と検証条件の決定 | Layer C | 未着手 |

P2 の前提に PL-7 を置くのは、既存マシンと新マシンで Lua 対応を重複させないための優先順位案。データ形式と復旧試験の設計は言語に依存しない。上表の順を維持する場合も、PL を待たずに設計検証できる。PE-0 は Java 側の基準を与える。PL の命令単価は PL-2 で実測した（1 命令 約 6〜8 ns、開発機）。予算の既定値（[§5.4](SCRIPT_LANGUAGE.md#pl2-rules)）は PE-6 で全体の目標と照合して決め直す。

<a id="plan-retire"></a>

### 10.4 移行台帳と現行版の残件

| 対象 | 移行中の扱い | 解消時期・判定 |
| --- | --- | --- |
| `LegacyBioIds` | 旧 BioPrinter の int 配列、素の特性キーの読込専用。並び順が変わっても表を変えない | 恒久維持。新規保存は完全な ID |
| [MobEntityAPI](../src/main/java/com/nishiyu/lunex/api/bio/MobEntityAPI.java) の `refuel`、`transferTo` | PE-0 で再現（`mob.refuel(1, 1)` が `argument type mismatch`）。`count` を `Object` で受けて修正し、省略・明示の両方を `luaRefuelAndTransferAcceptOmittedAndExplicitCount` で確認 | 現行は解消。PL-6 で新言語の回帰試験に引き継ぐ |
| PT の毎 tick 評価（設定 `bioBrainEventDriven = false`、計測の `LUNEX_BENCH_MODE=reference`） | イベント駆動との比較・不具合の切り分け用に残す。`BtRunnerTest` の一致試験は参照実装を使う | PE-6 の性能検証の後に、設定を残すか判断する。一致試験の参照実装はワールドに依存しないため残す |
| `EntityServerLuaVM` など | 割り込みだけで止まらない純 Lua ループ、`getEnergy` の直接参照を追跡。停止処理の存在だけで安全と判定しない | 現行配布前に暫定対策を判断。PL-6 で停止・解放・遅延通知を実証 |
| PT の Lua の `store`、`key`、記憶 API、`setTree` の `inputs` | 新 AI には公開しない。旧個別プログラムは PL-6 まで維持。Java 内部の記憶は継続可 | PL-6 で旧プログラム実行を終了し、PL-7 で旧 API を削除 |
| `lua/`、旧エディタ、LuaJ と Lua 用テスト | [言語移行表](SCRIPT_LANGUAGE.md#migration)で移行先を確認。現行の使い方は切替まで残す | PL-7。退避コードは現役依存と区別し、再統合条件を明記 |
| Lua の公開項目 438 件（[API 対応表](SCRIPT_API_MIGRATION.md)） | 変更 151 件・廃止 157 件は書き直しが要る。台帳（`ScriptModules`）の宣言は型検査まで。関数の実装は未接続で、呼ぶと「このホストで使えません」。`LuaSurface`（対応表の左側）は Lua の台帳から数える | PL-6 でホストごとに関数をつなぎ、対応表の行ごとに実ホストで試験する。PL-7 で `LuaSurface` と移行の列を撤去 |
| エディタの保存の権限 | PL-4 でワークスペースの外への読み書きは拒むようにした。プレイヤーがそのワークスペースを編集してよいかは、従来どおり確かめていない（マルチプレイでは他人のワークスペースへ書ける） | PL-6 で権限と合わせて決め、`ProgramSync` で検査する |
| エディタの機能・権限（`EditorSession.setCapabilities`） | PL-4 ではマシンのページが仮にすべての機能・権限を持つ（`provisional`）。補完に使えない名前が出る（PL-5 のパレットも同じ） | PL-6 でマシンごとに絞る |
| エンティティのページの BT のノードの画面 | PL-5 で `.lx` は文字とブロックの編集器で開くようにした。`.lx` 以外（Lua）は従来どおりノードの画面で編集する。ノードの内容を `.lx` に変換する道具は作らない | PL-6 で AI・個体のプログラムが Lunex Script に移った後、PL-7 でノードの画面と Lua の生成を撤去する |
| 共有 AI の定義の編集（ワールドのフォルダ `lunex_ai`） | PE-5 で、エディタのワークスペース `lunex_ai` をワールドのフォルダに向けた。保存・削除は OP（権限 2）だけ。読むのは誰でもできる。データパックの定義はエディタから編集できない（読み取りもできない） | PL-6 でエディタの権限と合わせて見直す。エンティティのページのファイル一覧には `lunex_ai` の中身が出ない（名前を入れて開く）。PE-6 で一覧と割り当ての UI を作る |
| 共有 AI の割り当て | PE-5 では `/lunex ai set`・`MobAi.assign`（Java）だけ。BioPrinter・NBT の生成時の指定・自然発生の種類ごとの既定はない | PE-6 で BioPrinter と種類ごとの既定を決める |
| Lua の `mob.setTree`（SCRIPT 段）と AI 段の併用 | 両方あれば SCRIPT 段 → AI 段 → ビヘイビアの段の順。`setTree(tree, true)`（置き換え）なら AI 段も外れる | PL-6 で個体のプログラムを Lunex Script に移すとき、SCRIPT 段の扱いを決め直す。PL-7 で Lua の `setTree` を撤去 |
| 権限（network・file・command） | 宣言だけ。権限がなければ名前が宣言・関数の結び付けに出ない。どのマシンに与えるかは未定（現行の Lua には制限がない） | PL-6 で付与の規則と UI を決める |
| `MainframeScanner`、常時展開と描画、`MainframeAdapterBlock` 系 | P2 では既存ワールドを維持。P3 で変換、回収、読込専用のいずれかを状態別に決定 | P3 で旧稼働経路を停止。未対応の外部機器は内容を回収できるまで読込経路を残し、P5 で再判定 |

<a id="plan-phases"></a>

### 10.5 各段の設計と終了条件

実装済みの [P0](#p0)・[P1](#p1)・[PB](#pb)・[PX と追加手順](#px-howto)・[PT](#pt) は付録にまとめた。

<a id="pe"></a>

#### PE　イベント駆動 AI と共有定義

現行の [BehaviorTreeRunner](../src/main/java/com/nishiyu/lunex/bio/entity/bt/BehaviorTreeRunner.java) は実行中に毎 tick [MobBrain.tick](../src/main/java/com/nishiyu/lunex/bio/entity/bt/MobBrain.java) を呼び、AMBIENT と根を評価する。新方式では**判断の再評価**と**開始済みの行動の進行**を分ける。感覚のサンプリング、時刻の予約、実行中の行動には引き続きコストがある。

| 段 | 作業 | 合格条件 |
| --- | --- | --- |
| PE-0 | `LUNEX_BENCH=true` のときだけ動く GameTest を追加。現行 PT の同条件の値を保存 | 基準値、環境、対象数、反応時間、例外、未確認項目を記録。通常の試験に計測負荷を加えない |
| PE-1 | 経路計算の開始数を制限。近い個体を優先し、待ち時間でも順を繰り上げる。無効な旧経路は捨てる | 開始数が上限内。遠い個体も処理され、破棄された個体の予約が残らない |
| PE-2 | `lunex:sensor` で対象の出入り、距離、体力、時刻、明るさ、ブロック、在庫を監視。被害・クリック・命令は直接通知 | 初期状態と変化を通知。境界の往復を抑え、探索時刻を分散。間引き解除時に再同期 |
| PE-3 | 移動などをタスクに分離。`lunex:skill` に溜め・発動・硬直を持つ Java の技を登録 | 成功・失敗・中断を理由付きで一度だけ通知。中断後に資源と途中の作業を解放。見本 3 種の発動 tick を検証 |
| PE-4 | Java の 20 ビヘイビアを移す。条件の依存先、期限、完了、初期化、再開で木を起こす | 同じセンサー入力・乱数・時刻で参照実装と行動列を比較。割り込み、再開、タイマー、AMBIENT、旧 Lua 接続を含む |
| PE-5 | [共有 AI 例](SCRIPT_LANGUAGE.md#examples)を台帳と接続。定義を種類ごとに読み込み、個体に割り当てる | 定義 1 件を N 体が共有し、変数・失敗は個体別。読込失敗、予算超過、アンロード、世代交代を試験 |
| PE-6 | ボス、NPC、メイドをブロックと文字の両方で編集し、移行ガイドと見本を提供 | 体力 50% での段階変更、時刻による予定変更、命令と割り込み後の作業復帰を GameTest と実機で確認。下記の性能を検証 |

<a id="pe-results"></a>

##### PE-0〜4 の実装結果（2026-12-18）

**PE-0　基準計測**　[BrainBenchGameTests](../src/gametest/java/com/nishiyu/lunex/gametest/BrainBenchGameTests.java) を `LUNEX_BENCH=true` のときだけ登録する。計測は [BrainMetrics](../src/main/java/com/nishiyu/lunex/bio/entity/bt/BrainMetrics.java) が行い、無効の間は分岐 1 つの負荷しか加えない。条件は次のとおり固定した。64×64 の石の床、強制読み込み、ウォームアップ 100 tick、計測 600 tick、反復 3 回、シナリオごとに専用のバッチ。結果は `run/lunex-bench/*.json` に書き、平均・p95・p99・最大・生存数・環境を残す。環境は Java 21.0.12、24 スレッド、ヒープ 16 GB、GameTest サーバー。ほかの GameTest と同じサーバーで動くため、spark の実機値ではない。PE-0 で次を見つけ、修正した。

- `refuel`・`transferTo` の `count` 指定の不具合（[移行台帳](#plan-retire)）。
- `luaReplaceAndClearTree` が実時間の `sleep` に依存して不安定だった。木の差し替えを待つ形に直した。

**PE-1　経路予算**　[PathBudget](../src/main/java/com/nishiyu/lunex/bio/entity/bt/PathBudget.java) で、ディメンションごとに 1 tick に始める経路計算の数を `bioPathStartsPerTick`（既定 8）までにした。超えた要求は待ち行列に入る。優先度は「プレイヤーとの距離（上限 256）− 2 × 待った tick 数」で決め、近い個体を先に処理しつつ、遠い個体も繰り上げる。同じ行動の新しい要求は古い要求を置き換える。行動の終了・中断・個体の除去では要求を取り消す。待っている間、`move_to` は「距離が縮まらない」を失敗に数えない。PE-1 の計測で、予算の数え直しが 1 tick に 2 回起きる不具合が見つかった（ゲーム時刻が `LevelTickEvent.Pre` の後に進むため）。そのため 1 tick に上限の 2 倍まで経路計算が始まっていた（最大 16）。数え直しを tick の開始時だけにして修正し、回帰試験を加えた。

**PE-2　センサーと通知**　レジストリ `lunex:sensor` に 14 種を宣言した（一覧は [BEHAVIOR_TREE.md §12](BEHAVIOR_TREE.md#12-感知探索の範囲頻度)）。条件の結果はノードごとのセンサーの値だけから決める。センサーは 1 tick に 1 度だけ値を計算する。見回りの間隔と位相はモブごとにずらした。境界の往復は、距離 0.5 ブロック、体力 2%、明るさ 1 段の幅で抑える。周辺の探索は従来どおり 20 tick ごとで、間の tick は前回の相手がまだ有効かだけを確かめる。間引き（`bioSensorThrottle`。既定は無効）は、プレイヤーから 32 ブロックより遠い個体で 2 倍、64 ブロックより遠い個体で 4 倍の間隔にする。倍率が下がった次の tick には、すべてのセンサーを読み直す。被害・クリック・命令（Lua の `setBlackboard` / `moveTo` / `stop`）は `MobEvent` で直接通知する。

- 通知の順序: 評価は通知の順に処理せず、評価の時点の値をすべて読み直す。同じ tick に届いた複数の通知・変化は、1 回の評価にまとめる。`entity_near` が通知する 1 体は、探索の時点で見えている最も近い相手。視線判定は近い順に最大 8 体まで行う。次の探索までは、その相手が有効な間は変えない。

**PE-3　タスクと技**　`RUNNING` を返した葉はタスクになる。評価の間は、タスクだけを木の順に進める。結末は `TaskResult` で、成功・失敗・中断を理由付きで 1 度だけ通知する。中断の理由は `preempted`、`guard_failed`、`timeout`、`parallel_done`、`halted`。葉は `fail(理由)` で失敗の理由を渡せる。評価の間に終わったタスクの結果は葉が覚えておき、同じ tick の評価で親に返す。中断されたときは、覚えた結果を捨てる。タスク ID は評価器ごとの通し番号。古い完了が後から届く経路は無い（結果は葉自身が持ち、中断で消える）ので、世代は `generation()` で診断用に出すだけにした。中断・終了の片付け（移動・採掘の解放、経路要求の取り消し）は、従来の `stop` と PE-1 の取り消しで行う。レジストリ `lunex:skill` に、溜め・発動・硬直を持つ技を宣言した。見本は `lunex:slam`（溜め 20・硬直 20）、`lunex:dash`（10・発動 10・10）、`lunex:heal`（30・10）。木からは `bt.action.skill{id, key}` で使う。発動は開始から溜めの tick 数ちょうど、終了は溜め＋発動＋硬直の tick 数ちょうどで起きることを、単体テストと GameTest で確かめた。溜めの間に中断されたときは発動しない。

**PE-4　イベント駆動の評価**　[BtRunner](../src/main/java/com/nishiyu/lunex/bio/entity/bt/BtRunner.java)（ワールドに依存しない）を加え、[MobBrain](../src/main/java/com/nishiyu/lunex/bio/entity/bt/MobBrain.java) をその上に載せた。評価する契機と方式は次のとおり。

- 評価する契機は、初回・木の差し替え・停止の後、tick されなかった間の後、通知、前回の評価で読んだセンサーの値の変化、予約した時刻、タスクの完了の 6 つ。
- 予約した時刻は、`cooldown` の明け、`timeout` の期限、`loop` / `retry` の次の回、`chance` の当たり、`find_block` の再探索。
- タスクが完了したときは、同じ tick に評価し直す。
- 依存先を宣言せずに終わった葉と、続きから動いて終わったノードがあれば、次の tick にも評価する。アドオンの葉は依存先を宣言しなくても、PT と同じく毎 tick 評価されるので正しく動く。
- `chance` は、毎 tick 試したときの初回の当たり（幾何分布）を先に引いて予約する。
- Java の 20 ビヘイビアは、木を変えずにそのまま動く。

一致の検証は [BtRunnerTest](../src/test/java/com/nishiyu/lunex/bio/entity/bt/BtRunnerTest.java) で行った。乱数で作った 400 本の木（組み立て・修飾・条件・タスク・即時の行動・確率・AMBIENT を含む）を 300 tick 動かし、参照実装（毎 tick 評価）と tick ごとの行動列が一致することを確かめた。センサーの入力・乱数・時刻は両方で同じにした。実装中にこの試験で 3 種類の不一致を見つけ、修正した。

1. 同じ評価の中で始まって中断されたタスク。
2. 冷却が明ける tick の評価の予約漏れ。
3. 続きから動いて終わった列の、次の tick の評価漏れ。

GameTest は、通常の 95 件を `LUNEX_BENCH_MODE=reference`（毎 tick 評価）でもすべて通した。毎 tick 評価との既知の違いは次の 3 つ。

- 完了したタスクがその tick に書いた記憶を、上の枝が同じ tick に読む。
- 間隔 2 tick 以上のセンサーは、変化に気付くのが最大で間隔ぶん遅れる。
- 境界の往復を抑える幅は PT に無かった。

| 計測（平均 ms/tick。括弧は p95 / p99） | PT 基準（PE-0） | PE-4（イベント駆動） | 同じ版の毎 tick 評価 |
| --- | --- | --- | --- |
| 待機 500 体（`wander`）: AI 全体 | 0.805（1.63 / 2.15） | 0.742（1.67 / 2.48） | 0.730（1.57 / 2.41） |
| 　うち経路計算 | 0.567 | 0.586 | 0.549 |
| 　評価回数 ／ tick | 500 | 26.6 | 500 |
| 待機 500 体（防衛＋伐採＋追従）: AI 全体 | 0.404（0.60 / 0.73） | 0.348（0.46 / 0.55） | 0.402（0.59 / 0.81） |
| 　評価回数 ／ tick | 500 | 25.0 | 500 |
| 行動中 100 体: AI 全体 | 0.176（0.43 / 1.84） | 0.120（0.40 / 0.85） | 0.157（0.53 / 1.10） |
| 　うち経路計算 | 0.106 | 0.117 | 0.135 |
| 　評価回数 ／ tick | 100 | 0.4 | 100 |
| 経路の開始数（1 tick の最大） | 28 | 8 | 8 |
| 被害 → 逃走の開始（tick。平均 / 最大） | 1.5 / 11 | 1.0 / 1 | 1.0 / 1 |
| 敵の出現 → 戦闘の開始（tick。平均 / 最大） | 10.7 / 20 | 10.2 / 20 | 9.8 / 20 |

評価の結果は次のとおり。

- **目標との照合**: 待機 500 体の「感覚と判断」は平均で 1 ms 以下を満たした（経路計算を除くと約 0.16 ms と約 0.35 ms）。ただし `wander` の p95・p99 は経路計算を含めると 1 ms を超える。行動中 100 体の「経路を除く 2 ms 以下」は満たした（約 0.003 ms）。経路の開始数は上限内。被害から逃走の開始は 1 tick。敵の出現から戦闘の開始は、20 tick ごとの探索が気付くまでの時間がほぼすべてを占める。気付いた tick に切り替える。
- **満たしていない目標**: 「感覚の通知がない tick で木の再評価が 0 回」は満たしていない。`wander` の 500 体では、評価の約半分（13 回 ／ tick）が依存先の無い葉・完了の翌 tick の評価（`volatile`）だった。防衛＋伐採＋追従の 500 体では、評価のすべてが `find_block` の再探索の予約（20 tick ごと）だった。どちらも毎 tick 評価との一致を保つために残している。
- **効果の大きさ**: 評価回数は 1/19〜1/250 に減った。それでも AI 全体の時間はあまり減っていない。PT と PB の時点で木の評価が既に軽く（1 体 1 回あたり 0.3〜0.8 µs）、時間の大半は経路計算とセンサーの見回り（`wander` で約 0.05 ms）が占めるため。経路 1 回の最長は 3.5〜5.8 ms で、開始数の上限では抑えられない。外れ値（`wander` の最大 8.3 ms、防衛＋伐採＋追従の最大 7.0 ms）の原因は特定していない。

<a id="pe5-results"></a>

##### PE-5 の実装結果（2026-12-19）

規則（実行の区間、観測、失敗、保存）は [SCRIPT_LANGUAGE.md §5.5](SCRIPT_LANGUAGE.md#pe5-rules)。実装は `script/ai/`。ワールドに依存しない部分（`AiAgent`・`AiNatives`・`AiRunner`・`AiLibrary`・`AiValues`・`AiTree`・`EntityRef`）と、ゲームにつなぐ部分（`MobAi`・`AiNodes`・`AiScheduler`・`AiDefinitions`・`AiCommands`）に分けた。

- **共有と個体**　定義 1 件（ID と版）につき命令列（`CompiledProgram`）は 1 組。ホストの関数の表（`Natives`）は全定義で 1 つ。個体は実行状態（`ScriptInstance`）と、木・条件の値・観測・取っ手の小さな表だけを持つ。`main` の返す `Node` は位置で並べた配列で、実行状態に留める（`ScriptInstance.pin`）ので保存できる。
- **実行の区間**　サーバーの tick の終わり（`ServerTickEvent.Post`）に 3 区間で動かす。(1) 主スレッドがワールドを読み、取っ手の写し・`mob.sense`・観測の値・イベントを個体に渡す。(2) 仕事のある個体のスクリプトを、固定数のワーカーと主スレッドで並列に動かす（ワールドには触らない）。(3) 主スレッドが木を組んで AI 段に載せ、条件が変わった個体の木を `MobEvent`（`SCRIPT`）で起こし、`bt.run` の行動を渡す。結果は次の tick の木の評価で使うので、判断は約 1 tick 遅れる。スレッド数は `aiWorkerThreads`（既定 0 = 自動。コア数 − 1、最大 4。主スレッドを含む）。仕事のある個体が 8 体未満なら主スレッドだけで動かす。
- **再計算の契機**　条件（`bt.check`・`bt.when`）は、イベント・行動の関数・観測の値・取っ手の写し（体力など）が変わったときだけ計算し直す。変化のない tick には個体を動かさない（`AiAgentTest#conditionsAreRecomputedOnlyWhenInputsChange`）。
- **AI 段**　`Stage.AI` を SCRIPT 段の次、ビヘイビアの段の前に置いた。AI 段が失敗・何もしないときはビヘイビアの木が動く。AI の失敗・定義の消滅・読み込みの失敗では AI 段を外し、ビヘイビアの木だけで動く。
- **定義の置き場所**　データパック `data/<ns>/lunex_ai/<path>.lx`（ID `<ns>:<path>`）とワールドのフォルダ `<ワールド>/lunex_ai/<path>.lx`（ID `world:<path>`）。読み直しは全候補をコンパイルしてからまとめて差し替える。内容が同じ定義は版を変えない。誤りのある定義は今の版を使い続ける。版が変わった定義の個体は次の tick に実行状態を作り直す（世代交代。プログラムが同じなら変数を引き継ぐ）。エディタの `lunex_ai` ワークスペースはワールドのフォルダに読み書きし、保存は OP だけで、保存すると読み直す。
- **コマンド**　`/lunex ai list|reload|set|clear|reset|command|status`（権限 2）。

| 試験（件数） | 確認したこと |
| --- | --- |
| `AiAgentTest`（11） | [§3.1](SCRIPT_LANGUAGE.md#examples) の例から組んだ木の形（`priority`・`guard`・`timeout`・`behavior`・検査と行動の番号）。3 体が命令列と関数の表を共有し、実行状態は別。変数・イベント・条件は個体ごと。入力が変わらなければ計算し直さない・購読していないイベントは積まない。`bt.run` の行動は記憶のキーではなく値（取っ手）を渡し、取り消した要求は呼ばない。`findBlock` の位置を関数へ返し、古い行動の結果は捨てる。観測の値がなければ誤りにせず主スレッドに求め、届いた区間でやり直す・同じ値では計算し直さない。無限ループ（`SYNC_BUDGET`）と添字の誤りはその個体だけを止め、同じ定義のほかの個体は動き続ける。全体の予算が足りなければ受付順に次の区間へ回す。保存と復元で変数・木・購読・`mob.sense` が戻る。コメントだけの違いは続きから、プログラムが変われば `main` からやり直す。200 体・30 区間で、1 スレッドと 4 スレッドの結果（条件と行動の列）が一致する |
| `ScriptTaskTest`（+1） | ホストが留めた値（`pin`）が保存形式 2 で往復し、形式 1 の保存データも読めること |
| `SharedAiGameTests`（7） | データパックの定義 1 件を 3 体が共有し（命令列は 1 組）、実行中の枝が `root > AI` で始まる。`mob.sense` で敵に気付いて攻撃する。命令は送った個体だけを切り替え、戦闘の枝は命令より優先される。誤りのある定義・ない定義の個体は AI 段を持たずビヘイビアの木で動く。予算超過の個体だけが止まり AI 段を外す。定義の差し替えで世代交代する。保存して読み込み直すと続きから（変数が戻る）。除去で実行状態を解放する |

`./gradlew build` は合格した。`./gradlew test` は 348 件（計測用の 2 件は既定で飛ばす）、`./gradlew runGameTestServer` は 105 件すべて合格した。`./gradlew runData` の生成差分はない。

**参考値（開発機、単体試験の JVM での一時計測。試験には入れていない）**　§3.1 の例の個体 2,000 体を初期化した後、個体あたりの増えたヒープは約 4.3〜4.6 KB（命令列・関数の表は含まない）。全員に命令 1 件と行動の要求 1 件を渡した区間（合計 34,000 命令）は、1 スレッドで約 2.2 ms、4 スレッドで約 0.56 ms。命令の単価より、個体ごとの受け渡し（約 1 µs ／ 体）が大きい。ゲームの中での計測（spark、`BrainBenchGameTests` と同じ条件）は PE-6 で行う。

**残件と制約**

- 実機（クライアント）とブラウザでは確かめていない。エンティティのページで「AI definition (ai)」を選ぶと、名前は `lunex_ai/<名前>` になる。ファイル一覧には出ない。
- 判断は約 1 tick 遅れる。`bt.run` は始めた次の tick に行動を始める（関数を呼ぶ区間を待つ）。PE-4 の Java のビヘイビアより 1 tick 遅い。
- 観測（`mob.healthBelow(0.5)` など）は、初めて呼ばれたときに主スレッドに求め、値が届くまで呼び出し全体をやり直す（`NOT_READY`）。そのため、行動の関数・イベントのハンドラーの中で観測の前に書いた代入は、やり直しで 2 度動く。条件の関数は代入できないので影響しない。
- 予算の超過・実行時の誤りは、その個体の AI を止める（ハンドラーのタスクだけを止める個別プログラムとは違う）。やり直すのは定義の版が変わったとき・`/lunex ai reset` のとき。
- 全体の予算は、動かす前に個体の上限（20,000 命令）を確保する方式。並列のとき、予算が尽きる境目でどの個体が次の区間に回るかはスレッドの進み方で変わりうる（単体試験は 1 スレッドで確かめた）。
- 一番外側の `const` に `Node`・行動の値を入れると、保存データを復元できず `main` からやり直す（木は `main` の戻り値として持つ）。
- 群れの共有変数、BioPrinter からの割り当て、種類ごとの既定の AI はない。

**イベントの処理案**　初回に一度評価する。以後は tick の受付境界までの通知を順序付きで取り出し、個体の変数を更新してから対象の木を評価する。高優先の枝への切替時は旧行動を中断し、次の行動を開始する。評価中の通知は次回に回す。タスク ID と世代が古い完了は無視する。初期値、時刻、乱数、外部状態の変化を監視できない条件は、依存先を宣言するか期限付きで再評価する。

**共有 AI の配布案**　`data/<namespace>/lunex_ai/<path>.lx` と定義 ID の一致を検証し、BioPrinter、コマンド、NBT の `AiDefinition` から参照する。`/reload` は全候補を検証してから tick 境界で切り替える。失敗なら現行版を維持し、削除された定義は診断して組み込みに戻す。作成した定義の保存先と編集権限は PE-5 前に決める。群れの共有変数は対象外。→ PE-5 で実装した。保存先はデータパックとワールドのフォルダ（`world:<path>`）、編集は OP だけ。BioPrinter からの参照は未実装（[実装結果](#pe5-results)）。

**PT からの移行**　`bt.cond.entity_near` の `store` は `mob.sense` の通知で個体変数に代入し、`key` は行動の引数に移す。`guard` は `bt.when`、条件は `bt.check`、行動は `bt.run`、既存の部分木は `bt.behavior` で表す。`priority`、`sequence`、`selector`、`parallel` と修飾の中断規則を比較する。個別プログラムの `mob.setTree` との優先関係を PE-5 までに決める。→ PE-5 で、SCRIPT 段（`mob.setTree`）→ AI 段 → ビヘイビアの段の順に決めた。

##### 性能目標と測定方法

| 対象 | 目標 | 測定上の注意 |
| --- | --- | --- |
| 待機 500 体 | 感覚と判断の合計 1 ms/tick 以下 | 感覚の通知がない tick で木の再評価が 0 回 |
| 行動中 100 体 | 経路計算を除いて 2 ms/tick 以下 | 経路込みの総時間も併記する |
| 経路 | 開始件数の上限を守る | 単発の最長時間、待ち行列長、最大待ち tick を記録。開始数から時間上限は導けない |
| 反応 | 通常負荷で通知受付から開始・切替まで 2 tick 以内 | 検知までの時間、経路の待ち、過負荷時の遅延は別に記録 |
| 定義の共有 | 同一 ID・版あたり命令列 1 組 | 個体数に応じて増える変数・タスクのメモリも測る |

PE-0 で JVM、ハードウェア、シード、配置、距離、ウォームアップ、測定 tick 数、反復数と集計基準を固定する。平均・p95・p99・最大、実際の生存数を保存し、基準と同じ条件で比較する。上の時間目標をどの統計量に適用するかも測定前に確定する。PE-6 では spark で実機の傾向も照合する。距離別の感覚間隔は 1／2／4 倍を候補とし、判断停止中の行動と復帰を試験する。

<a id="pl"></a>

#### PL　言語と実行環境の移行

[PL-0〜7 の作業とテスト](SCRIPT_LANGUAGE.md#phases)を参照。PL-3 は API の契約と変換規則を扱う（実装済み。[台帳の規則](SCRIPT_LANGUAGE.md#pl3-rules)）。PE-5 と PL-6 が実ホストでの実行を受け持つ。P3 ではこの基盤を使い、Lua 用ランナーを新設しない。

<a id="p2"></a>

#### P2　Basic と Layer A/B

[設計形式](#models)の往復、[検証と復旧](#pipeline)、製造、再展開、描画の順に実装する。寸法上限、回転、空気を含む設計、A/B 混在、未知の状態、領域変更、出力満杯、再起動、二重実行を試す。**最大サイズで復元対象の全セルと資材が一致し、失敗時に欠損や複製がなく、ミニチュアを確認できれば完了。**

<a id="p3"></a>

#### P3　2 モードと 6 面 I/O

同一設計から両モードを作り、全方向・回転後の搬出入、フィルター、信号、画面の初回同期と差分欠落、再読込、Sealed の編集拒否を確認する。台数を変えて待機時の評価回数、スレッド数、メモリ、起動遅延を比較する。**待機個体ごとの常駐スレッドとポーリングがなく、旧ワールドの移行・回収試験に通れば完了。**

<a id="p4"></a>

#### P4　Advanced

Basic から取込、改造、両モードで出力、再展開の往復を試す。プレイヤー在庫、Database、VirtualStorage の競合、資材不足、試運転、切断、返却先不足を含める。**設計の互換性と資材の収支を、再試行後も確認できれば完了。**

<a id="p5"></a>

#### P5　Layer C

明示定義と検証区画の両経路を試す。**[対象範囲と一致条件](#layers)を満たし、失敗時も検証区画が回収され、稼働中に内部機械の BE や検証区画を tick しなければ完了。** 検証できない組合せは理由を公開し、対象外に残す。

<a id="plan-gates"></a>

### 10.6 共通の検証と完了判定

実装段ごとに `./gradlew build`、`./gradlew test`、`./gradlew runGameTestServer`、`./gradlew runData` の結果と生成差分を記録する。画面・描画は `./gradlew runClient` とブラウザでも確認する。未実施の確認は合格数に含めない。

| 対象 | 現行の確認手段と今後の扱い |
| --- | --- |
| 登録と構成 | `PackageLayoutTest`、`TurtleBotRemovalGateTest`、`DeclarationLedgerTest`、`RegistrySnapshotTest`。一時的な許可も撤去条件をテストにする |
| 互換と拡張 | `LedgerAddonGameTests`、`CapabilitySnapshotGameTests`、`EditorCatalogSnapshotTest`、`LuaGlobalsSnapshotGameTests`。旧 NBT、拡張 MOD、実行時の公開面と候補の一致を確認。Lunex Script の台帳は `ScriptLedgerTest`（未分類 0 件、補完・宣言・結び付け・説明の一致、権限、アドオン、台帳のスナップショットと生成した [API 対応表](SCRIPT_API_MIGRATION.md)）と `LedgerAddonGameTests#addonJoinsTheScriptLedger` |
| BioMob | `BtCoreTest`、`BehaviorTreeTest`、`BioMobGridGameTests`、`BioMobBehaviorGameTests`、`BehaviorScenarioGameTests` の 19 件と `BehaviorTreeGameTests`。行動結果・中断・保存を比較 |
| イベント駆動 AI | `BtRunnerTest`（参照実装との一致、結末の一度きり、契機、間引き、確率、技）、`PathBudgetTest`、`EventDrivenBrainGameTests`、`PathBudgetGameTests`。性能は `LUNEX_BENCH=true` の `BrainBenchGameTests`（`LUNEX_BENCH_MODE=reference` で毎 tick 評価と比較） |
| 共有 AI | `AiAgentTest`（ワールドなしで共有・隔離・再計算・観測・失敗・予算・保存・並列の一致）、`SharedAiGameTests`（データパックの定義、AI 段、感知と命令、読み込みの失敗、予算超過、世代交代、保存と読み込み、除去） |
| 文書と編集 | `BehaviorTreeDocTest`、`TreeEditorOutputTest`。Lua の実行例を削除する前に新言語の検査と往復試験で対象を引き継ぐ |
| エディタとの接続 | `ScriptEditTest`（補完・説明・位置）、`ScriptEditorServiceTest`（`script_*`、版、競合、セッション、名前）、`EditorConnectionTest`（WebSocket のフレームと接続元、実際のソケット、旧来の Lua の要求の回帰）、`LunexScriptJsTest`（`src/test/js/lunex_script_check.mjs` を Node で。Node がなければ飛ばす）、`ProgramSyncGameTests`（サーバーの保存）。ブロック表示は `ScriptBlockTest`（表示・往復・札の範囲・操作・乱数の操作列）、`ScriptRefactorTest`（切り出しと名前の変更。偽のホストで実行の結果が元と同じこと）、`ScriptEditorServiceTest`（`script_apply`・`script_refactor`、すべてのホストのパレット）、`LunexScriptJsTest`（Java の実際の応答をブラウザの `lunex-blocks-model.js` で読む）。Monaco とブロックの画面はブラウザで目視する（PL-4・PL-5 は未実施。PL-5 はヘッドレスのブラウザでの描画だけ） |
| Lunex Script | `ScriptSyntaxTest`、`ScriptTypeTest`、`ScriptExecTest`、`ScriptTaskTest`、`ScriptConcurrencyTest`。`docs/` の `lunex` 例はすべて、正規形のまま書き、台帳の宣言（PL-3 から。`LedgerDeclarations`）で診断 0 件にし、コンパイルできることを確かめる。実行は偽の時刻とホストで試す。単価は `LUNEX_BENCH=true` の `ScriptBenchTest`。`PackageLayoutTest` で `script/lang/` が JDK 以外に依存しないことを確認 |
| 資源と寿命 | アンロード後の VM、予約、通信、購読、描画資源の解放と、再起動後の一度だけの再開。失敗時の診断・復旧・資源総量を確認 |

単体試験は `src/test/`、開発用 MOD は `src/gametest/`。スナップショットは各 `resources/snapshots/` に置く。意図した変更に限り `LUNEX_UPDATE_SNAPSHOTS=true` で再生成し、通常設定で再試験する。

<a id="plan-rules"></a>

### 10.7 運用ルール

1. 順序・状態は [§10.3](#plan-roadmap) で管理する。完了時に結果、条件、未確認項目を記録し、変更した決定と移行台帳も更新する。
2. 登録は `ModRegistries` に集約する。台帳を通さない補完やイベントを加えない。新規の行動は BT で組み、個別のバニラ Goal を増やさない。
3. 移行対象への恒久機能追加を避ける。旧経路を残す場合は利用者、互換範囲、撤去試験を明示する。
4. コミットと Pull Request に AI ツールの共同作者・生成表記を入れない。作者はリポジトリ所有者の Git 設定に従う。

---

<a id="history"></a>

## 付録　完了した段の移行資料

この付録は、PT までは 2026-12-16、PE-0〜4 と PL-0〜3 は 2026-12-18、PL-4・PL-5・PE-5 は 2026-12-19 時点の対応表・破壊的変更・試験記録を抜粋したもの。各段の実装には後続の段で置き換えたものがある。以後の作業は[移行台帳](#plan-retire)を参照する。旧稿の調査メモと段別の全作業記録は `git show df59db6:docs/COMPILATION_SPEC.md` で参照できる。

<a id="p0"></a>

### P0　タートルから BioMob への移行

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

#### Lua API の読み替え

| 旧（TurtleBot 上の `turtle.*`） | 新（Lua 制御 BioMob の `mob.*`） | 差分 |
| :--- | :--- | :--- |
| `turtle.isTurtle()` | `mob.isMechanical()` | — |
| `turtle.forward()` / `back()` / `up()` / `down()` | 同名 | 身長分（通常 2 ブロック）の空間が必要。`up` 後も落下しない（ロック中は無重力） |
| `turtle.turnLeft()` / `turnRight()` | 同名 | — |
| `turtle.dig(toolSlot, recoverySlot, dir)` | `mob.dig(toolSlot, recoverySlot, dir)` | **スロットは 1 始まり**（旧は 0 始まり）。`toolSlot = 0` で素手。水平方向は身長分の縦 1 列、`up` は頭上、`down` は足元を掘る |
| `turtle.place(slot, dir)` | `mob.place(slot, dir)` | **スロットは 1 始まり**。水平は足元の高さに設置 |
| `Direction.*` 定数 | 同じ（`EntityServerLuaVM` のグローバル） | — |
| （FE は外部から充電のみ） | `mob.getEnergy()` / `getMaxEnergy()` / `refuel(slot[, count])` | 燃料アイテムでの充填を追加 |
| — | `mob.getFacing()` / `isGridLocked()` / `releaseGrid()` / `getLastGridError()` | 失敗理由には `blocked` / `no_energy` / `busy` / `invalid_slot` / `nothing_to_dig` / `not_a_block` / `place_rejected` / `aborted` / `released` がある |
| — | `mob.getInventorySize()` / `getItemDetail(slot)` / `getItemCount(slot)` / `transferTo(from, to[, count])` | スロット指定インベントリ操作 |

#### 既存ワールドへの影響

- 既存ワールドの `lunex:turtle_bot_block` は読み込み時に消滅する（中身のインベントリ・FE も失われる）。アップデート前にタートル内のアイテムを回収すること。
- タートル用 Lua スクリプトは上表に従い `turtle.` → `mob.` へ置換し、スロット番号を +1 する。
- `turtle_bot_block` のレシピ・クリエイティブタブ項目・言語キーを削除した。

<a id="p1"></a>

### P1　パッケージ再編

旧 `block/`、`blockentity/`、`menu/`、`program/`、`mcnet/` などを役割ごとに再配置した。ルートのクラスは `Lunex.java` のみ。登録内容、Capability、生成言語ファイルの差分を確認した。

<a id="p1-consolidation"></a>

#### P1 追補　小クラスの統合

| 方式 | 対象 |
| :--- | :--- |
| 1 クラスへ統合（旧クラスは廃止） | `registry/` 10 クラス → `ModRegistries`、`datagen/` 7 クラス（EnUs / JaJp の重複プロバイダを含む）→ `LunexLanguageProvider`、`IPUtils`・`McNetManager` → `MCNetUtil`、`CoreMachineVMCache` → `MainframeCore`、`MainframeBottomTabRegistry` → `MainframeUIRegistry`、`ClientToastHelper`・`EditorLauncher` → `ClientUtil` |
| 関連先へネスト（参照は import の変更のみ） | 定義・インターフェース・アノテーション類（`MainframeComponentData`・`MainframeConstants`・`LuaAPIRegistry`・`MainframeExtensionRegistry`・`SuggestionDef`・`LuaFunction`・`MachineAPIRegistry`・`EntityAPIRegistry`・`TraitDef`・`TraitCategory`・`GoalActionDef`・`GoalConditionDef`・`IMachineTab`・`AbstractPrinterTab`・`IResourceProvider`・`IMCNetBlock`・`PrinterRecipeInput`・`GeckoRendererHelper`・グリッド系ロジック）と、同種の小クラス群（Action Provider 7・Extension 2・右パネル 7・下部タブ 2・Menu 5・パケット 6） |
| 対象外 | Enderframe 再統合で差し替える予定の仮置きクラス（`src/enderframe-parked` に対応物がある `PortableScreenScreen`・`PortableScreenItemRenderer`・`ScreenSessionManager`・`ClientAPIRegistry`・`ScreenAPI` と `PlaceholderUi`） |

続けて、Block / BlockEntity（旧 `machine/block/`・`bio/block/`）を `common/block/` へ集約し、`api/` を Lua 公開 API だけに絞った（旧 `api/client/`（UI）は `machine/menu/`、旧 `api/MainframeComponentRegistry`・`api/mainframe/` は `machine/frame/`、JEI 転送ヘルパーは `LunexJeiPlugin`、旧 `api/lua/*` は `api/*` へ）。`AbstractRightPanel`・`AbstractBottomTab`・`IMainframeActionProvider`・`IMainframeExtension` は各実装の集約クラスへネストした。main のソースファイルは最終的に 139。

<a id="pb"></a>

### PB　BioMob の寿命管理と探索

未登録の Goal 4 種とプリセット部品名の不整合を解消した。Goal 方式は PT で廃止したが、除去後の停止、再開の重複防止、探索の分割は後続の回帰試験でも確認する。

| 手順 | 対象 | 内容 |
| :--- | :--- | :--- |
| PB-2 | `CustomBioMobEntity` | `remove()` と `onRemovedFromLevel()`（チャンクのアンロード・ディメンション移動も通る）で VM を停止。読込時に traits / behaviors / abilities をクリアしてから読み、`Abilities` を保存。`WasRunning` は読込中に VM を起動せず、ワールド参加後の最初の tick で 1 回だけ再開する。未登録のビヘイビアは WARN を出して無視 |
| PB-2 | `CustomBioMobEntity`（調査外で判明） | `removeWhenFarAway` を `false`、`requiresCustomPersistence` を `true` にした。`PathfinderMob` の既定のままだと、プレイヤーから 128 ブロック離れたモブは自然消滅し、放置時間（`noActionTime`）が溜まると散歩などの Goal も止まっていた |
| PB-2 | `CustomBioMobEntity`（調査外で判明） | ユーザーが `stopProgram` で止めても `wasRunning` が真のまま保存され、以後読み込むたびに自動起動していた。保存値を「VM が動いている、または再開待ち」に限定した |
| PB-2 | `EntityServerLuaVM`・`EntitySystemAPI` | `shutdown()`（ワールドに触れない停止）と `hasActiveThread()` を追加。`executeInMainThreadSync` は 50ms ごとに起きて、VM 停止・モブ除去・割り込みで `LuaError("VM Stopped")` を投げて抜ける。タイマーは生存数を数え（`liveTimerThreads()`）、`system.sleep` は割り込みを握りつぶさず VM 停止として扱う |
| PB-3 | `EntityServerLuaVM` | `LastError`・デバッグ出力・エラートーストを通知キュー（上限 256 件・1 tick 64 件まで反映）へ積み、モブの tick で反映する。Lua スレッドは `getPersistentData()` に触れない。`DebugLog` の設定値はメインスレッドから `volatile` で写す |
| PB-4 | `BlockSearch`（新規）・`System.IsBlockNear`・`TargetBlock.FindAndTarget` | 半径の上限 16（旧 32）・1 tick あたり 4,096 ブロックまでの分割探索。セクションを中心から近い順に走査し、空気だけのセクション・パレットに対象を含まないセクション・未読込チャンクを飛ばす。結果は近い順に 64 件まで保持し、視線判定は近い候補から最大 8 回。エンティティ探索も種別で絞った `getEntities` と、近い順の最大 8 回の視線判定に変更 |
| PB-4 | `MobFakePlayerContext` | FakePlayer のプロファイルをモブの UUID から決定的に作る（`profileFor`。名前は `[Bot]` ＋ UUID 先頭 8 桁で 16 文字以内） |
| PB-4 | `MobTraitManager` | photosensitive / echolocation / fragrance / luminous_lure / noisy の判定を、モブごとの位相に加えて効果ごとに周期内の位相をずらした。範囲効果は 1 回 8 体まで、作用済み（発光の残りが長い・既にターゲットあり・移動中）の対象は除く。photosensitive は毎 tick から 20 tick ごとへ |
| PB-4 | `CustomBioMobRenderer.GeckoRendererHelper`・`ClientModEvents` | アニメーション状態はエンティティを弱参照し、クライアントの `EntityLeaveLevelEvent` で解放する。レンダラの作り直し（リソース再読込）で static の `RENDERER` を破棄する（GeckoLib 導入時のみ） |

<a id="px"></a>

### PX　宣言台帳と旧形式からの移行

<a id="px-howto"></a>

#### PT 時点の拡張手順

宣言はすべて「Spec の宣言 → `DeferredRegister` へ登録 1 行」で、ID は `<modid>:<path>` の `ResourceLocation`。Lunex 本体は `common/registry/ModRegistries` の `DeferredRegister`（`LUA_MODULES` / `LUA_EVENTS` / `BIO_TRAITS` / `BIO_BEHAVIORS` / `BT_NODES` / `BIO_APPEARANCES`。PT で `GOAL_COMPONENTS` / `GOAL_PRESETS` を `BT_NODES` に置き換えた）へ、アドオンは自分の `DeferredRegister.create(ModRegistries.*_KEY, modid)` へ登録する。宣言の置き場所は、本体では `api/LuaModules`・`api/LuaEvents`・`bio/entity/traits/ModTraits`・`bio/entity/ModBehaviors`・`bio/entity/bt/BtNodes` / `BtConditions` / `BtActions`・`bio/ModAppearances`。実例は GameTest 用 MOD の `gametest/addon/GameTestAddon`（6 種類を 1 つずつ宣言）。

| 追加するもの | 書くもの | 自動で反映されるもの |
| :--- | :--- | :--- |
| Lua API モジュール | API クラス（メソッドに `@LuaFunction`）と `LuaModuleSpec.builder(VmKind…).api("名前", Api.class, ctx -> new Api(…))`（必要なら `.requires(機能)`・`.prelude(パス, 順序, 定義するグローバル…)`・`.constants(…)`）を登録 | 対象 VM への注入（必要機能がなければ「not found を通知する無効テーブル」）、予約名（メモリ保存から除外）、エディタ補完 |
| Lua イベント | `LuaEventSpec.builder("リスナー名", VmKind…).handler("on_…").arg(名前, LuaType)…describe(ja, en)` を登録。発火は `SPEC.get().fire(vm, 引数…)` | `on_…` ハンドラと `addEventListener("リスナー名")` の両方の呼び出し、予約名、補完、対象 VM の絞り込み |
| 特性 | `TraitSpec.builder(分類).name(en, ja).describe(en, ja).requires(前提…).material(アイテム, 数).status(補正…).on*(フック)` を登録 | BioPrinter の一覧・前提ツリー・解放判定、ステータス計算、フックの配送（フックを持つ特性だけを前計算して回す）、保存 |
| ビヘイビア | `BehaviorSpec.builder().name(en, ja).describe(en, ja).unlockedByDefault()` または `.unlockWith(アイテム, 数)` / `.unlockWhen(…)`、必要なら `.exclusive()`、`.tree(Stage.WORK, 部分木)`（段ごとに 1 つ。部分木は `BtNodes.sequence(…)` や `BtActions.MOVE_TO.with("key", "harvest", …)` で組む）を登録 | AI タブ、解放判定、排他（最大 3 つ）、生成、保存、段への差し込み、`bt.behavior("ID")`、起動時の木の検証（引数・子の数・記憶のキー） |
| BT ノード（PT） | `BtNodeSpec.register(登録先, BtNodeSpec.action("名前")`（または `condition` / `decorator` / `composite`）`.param(名前, LuaType[, 既定値])`・`.reads(引数, 記憶の型)` / `.writes(…)`・`.children(最小, 最大)`・`.describe(ja, en)`・`.create((p, children) -> new BtNode() {…}))`。名前は snake_case | Lua（`bt.action.名前{…}` / `bt.cond.名前{…}`）、補完、ツリーエディタの一覧、呼び出し時と起動時の検証（引数・子の数・記憶のキーの読み書き） |
| 外観 | `AppearanceSpec.of(Access.ANYONE / SHAPESHIFTER / MECHANICAL)`（変種があれば `family`）を登録し、クライアント側で `AppearanceRenderers.register(ID, 生成関数)` を 1 行（既存の描画を使うなら `AppearanceRenderers.sameAs(既存 ID)`） | Model タブ、サーバー側の許可判定、描画の振り分け |

本体の特性・ビヘイビアの翻訳は `runData` で生成する。アドオンは対応する翻訳キーを自分の言語ファイルに持つ。名前、参照、前提の循環、木の引数を `DeclarationLedger.validate()` で検証し、台帳を迂回する登録を `PackageLayoutTest` で検出する。

#### PX 時点の Java・保存形式・通信の変更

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

#### PX の実機試験で見つかった不具合

| 症状 | 原因 | 修正・回帰テスト | PX 前から |
| :--- | :--- | :--- | :---: |
| VM の中で `s:find(…)` など文字列のメソッド呼び出しが、サーバーを再起動するまで「attempt to index ? (a string value)」になる | `BaseLuaVM` のコンストラクタが、LuaJ の `StringLib` より先に `__index` のない文字列メタテーブルを作っていた（`StringLib` はメタテーブルが無いときだけ設定する）。JVM で最初に作られた VM の順序しだいで起きる | `injectStringMetatable` で先に `StringLib` を読み込ませ、`__index` が欠けていれば補う。`StringMetatableTest`（修正前のコードで失敗することを確認） | はい |
| 窒息など、無敵時間中に弾かれた被ダメージでも `on_hurt` が毎 tick 呼ばれる | ダメージが入ったか（`wasHurt`）に関係なく発火していた | 実際にダメージが入ったときだけ発火。`LedgerAddonGameTests` で同じ tick の 2 回目は呼ばれないことを検証 | はい |
| プレイヤーの近くでは、アイテムを拾わない（collector・`PickupItem`）、敵を狙えない | ターゲット欄はモブに 1 つで Goal どうしが共有するが、`TargetEntity.FindAndTarget` は生きたターゲットがいると別の種類でも探さず、プリセットも「ターゲットが空」のときしか探さなかった | `FindAndTarget`（エンティティ・ブロック）は「探している種類を捕まえていれば維持、別の種類なら探して見つかれば乗り換え」に変更。プリセット（`FollowPlayer`・`PickupItem`・`Breeder`・農業・伐採）は `IsSet` ではなく `IsType` で判定。`TargetSharingGameTests` | はい |
| follower と他のビヘイビアを組むと、プレイヤーのそばでも他のビヘイビアが動かない | `FollowPlayer` の開始条件が「プレイヤーが近くにいる」だけで、そばにいても移動・視線を握り続けた | プレイヤーが `stopDist` より離れているときだけ動き、そばでは他のビヘイビアに譲る。`TargetSharingGameTests` | はい |
| 「○ブロック以内」のエンティティ判定が、斜め方向では指定の約 1.4 倍まで真になる | 当たり判定の箱を広げた範囲で集めて、距離で絞っていなかった | 実際の距離（球）で絞る（`System.IsEntityNear`・`TargetEntity.FindAndTarget`）。`followerApproachesPlayer` | はい |
| 伐採・`mob.dig` の採掘が 5 倍遅く、途中で他の Goal に割り込まれて原木を壊し切らない | 採掘を代行する FakePlayer は tick されず接地状態が偽のままで、バニラの「空中では採掘速度 1/5」が掛かっていた | FakePlayer の接地状態をモブに合わせる。`TargetSharingGameTests` の伐採 | はい |

<a id="pt"></a>

### PT　ビヘイビアツリーへの移行

現行版の利用方法とノードの定義は [BEHAVIOR_TREE.md](BEHAVIOR_TREE.md) を参照。

#### Goal 方式からの API 対応表

変換層は作らない。旧 API を呼ぶと `attempt to index nil`（`GoalAction` などのグローバルが無い）または `attempt to call nil`（`mob.buildGoal` など）になる。

| 旧 | 新 |
| :--- | :--- |
| `mob.buildGoal{ canUse = {…}, tick = {…} }` | `mob.setTree(bt.sequence{ 条件…, 行動… })`（`tick` の各行動の `condition` は `bt.sequence{ 条件, 行動 }`、条件が偽になったら中断したいなら `bt.guard(条件, 行動)`） |
| `mob.addGoal("FollowPlayer", {…})` などのプリセット | ビヘイビアの木を名前で参照する `bt.behavior("lunex:follower")`、または同等の木を `bt.*` で書く |
| `GoalCondition.X.Y{…}` / `GoalAction.X.Y{…}` | `bt.cond.<名前>{…}` / `bt.action.<名前>{…}`（下表。名前は snake_case）。引数は名前付きのテーブルか宣言順の位置引数 |
| `isNot = true` | `bt.invert(…)` |
| `System.SetStateKey` / `HasStateKey` / `IsInitialState` / `TimeInState` | `bt.sequence` / `bt.selector` / `bt.priority` の構造と `bt.timeout` / `bt.cooldown`（状態キーは不要） |
| `System.StartTimer` | `bt.cooldown(ticks, 子)`・`bt.action.wait(ticks)` |
| `TargetEntity.*` / `TargetBlock.*`（共有ターゲット欄） | 記憶のキーを指定する葉（`store = "enemy"` で書き、`key = "enemy"` で読む） |
| `mob.clearGoals()` | `mob.clearTree()` |
| 記憶（`aiBlackboard`）の直接参照 | `mob.getBlackboard(key)` / `mob.setBlackboard(key, 値)`（Lua で入れるキーは `mob.setTree(木, {inputs = {"key"}})` で宣言する） |
| （なし） | `mob.getRunningPath()`（表示例は `root > WORK > lumberjack > mine`） |
| `goal.getAction(分類)` / `goal.getCondition(分類)` | 廃止（補完とツリーエディタの一覧はエディタカタログの `btNodes`） |

| 旧部品 | 新しい葉 |
| :--- | :--- |
| `System.IsEntityNear` ＋ `TargetEntity.FindAndTarget` | `bt.cond.entity_near{type, radius, store, filter}`（`type` は ID か群れ `@monster` / `@animal` / `@player` / `@item` / `@living`。`filter` は `attackable` / `breedable` / `pickable`） |
| `System.IsBlockNear` / `TargetBlock.FindAndTarget` | `bt.cond.block_near{block, radius}` / `bt.action.find_block{block, radius, store}` |
| `TargetEntity.IsSet` / `TargetBlock.IsSet` / `IsType` / `IsNear` / `CanSee` / `IsAlive` | `bt.cond.has{key}` / `is_type{key, type}` / `near{key, distance}` / `can_see{key}`（死んだエンティティは記憶から自動で消える） |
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

#### PT-0 の比較試験

PT-0 で、Goal 方式のまま先にシナリオを書いて走らせた（GameTest 全 81 件中、失敗 4 件はすべてこのシナリオ）。BT 化の後は 19 件すべて成功し、連続 3 回の実行でも変わらない。

| シナリオ | Goal 方式（PT 前） | BT（PT 後） | 原因・備考 |
| :--- | :---: | :---: | :--- |
| 防衛＋伐採＋追従（`defendChopAndFollow`） | 失敗（原木を壊し切らない） | 成功 | 防衛の Goal が割り込むたびに採掘がやり直しになっていた。PT 後は敵の体力を 4 にして「倒してから原木を壊し切る」を求める（体力 20 のままでは攻撃力 0.5 のモブが 900 tick で倒し切れず、BT では戦闘の段が伐採より優先されるため）。強めた条件は Goal 方式では走らせていない |
| `mechanical` が目的地へ着く（`mechanicalMovesToDestination`） | 失敗（動かない） | 成功 | プログラムの開始時に `resetForProgram` が Goal を全部消し、`MachineMove` も消えていたため `mob.moveTo` が効かなかった（PB 以前からの不具合）。BT では開始時に消すのは Lua の木だけ |
| loyal がプレイヤーの攻撃した相手を攻撃（`loyalAttacksWhatThePlayerAttacked`） | 失敗（体力 10.0 / 10.0） | 成功 | `bt.cond.owner_threat`（主人の `getLastHurtMob` / `getLastHurtByMob`） |
| fisher が何かを釣る（`fisherCatchesSomething`） | 失敗 | 成功 | `find_water` → `move_to` → `fish` の順序が葉の成功・失敗で決まる |
| 追従中の収集・wait・wander・autonomous・hostile・fighter・swordsman・hit_and_run・archer・berserker・kamikaze・timid・torch_placing・lumberjack・breeder（15 件） | 成功 | 成功 | 行動の結果だけを確かめる（内部の Goal・ノードには触れない） |

#### 実装時に確定した挙動

- **修飾 `repeat` は `bt.loop(times)`**（`repeat` は Lua の予約語で `bt.repeat` と書けないため）。`times = 0` は無限。
- **`guard` は子を 2 つ取る**（`bt.guard(条件, 本体)`。条件は毎 tick 評価し、偽になったら本体を中断）。計画の `guard(条件)` の引数ではなく、条件も木として書けるようにした。
- **AMBIENT** は根の `priority` の外で毎 tick 動く。`torch_placing`（暗ければ松明を置く。移動しない）が他の段の行動を中断しないようにするため。
- **同じ段の中の順序はモブの選択順**（計画は登録順）。段をまたぐ優先度は選択順に左右されない（決定 LM のとおり）。同じ段に 2 つ以上を選んだときだけ選択順が効く。
- 旧 Java の Goal を木で表現するため、`panic` / `wander` / `look_around` / `move_away` / `explode` / `fish` / `find_water` / `place_torch` / `wait` / `attacked` / `dark` / `owner_threat` を追加した。
- **`move_to` / `attack_melee` は経路の終点から最後は目標へ直接寄る**。経路は目標のブロックの手前で終わるため、小柄なモブは攻撃・拾得の届く距離に入れなかった（シナリオで判明。Goal 方式でも同じだったが、戦闘で 1 回当てれば成功する検証だったため見えていなかった）。
- **`pickable` はアイテムの拾得待ち時間を見ない**（インベントリに入るかだけ）。
- **Lua の木（SCRIPT 段）は保存しない**。プログラムの開始・停止（`stopProgram`）で外れ、プログラムが正常に終わっても残る。ワールドを読み直すと消える（保存時に動いていたプログラムは自動再開で最初から動き直すので、`mob.setTree` を呼べば載せ直される。正常に終わっていたプログラムは再開しないため、木も戻らない）。記憶も保存しない（計画どおり）。Goal 方式の `mob.buildGoal` も保存しなかったので、扱いは同じ。
- **Java から検証を通さずに載せた木が組み立てられないときは、Lua の木だけを外し**、ビヘイビアの木は動かし続ける（ERROR ログ）。
- **`mob.setTree` / `mob.setBlackboard` の引数は `Object` で受ける**。LuaJ は userdata・数値・文字列を Java の値に変換してから渡すため、`LuaValue` 型の引数では「argument type mismatch」になる（実行して判明）。
- 実行中の枝の表示は、ビヘイビアの段では `root > WORK > lumberjack > mine`、Lua の木では `root > SCRIPT > <bt.named の名前または script> > …`。

#### Java と保存形式の変更

| 変更前 | 変更後 |
| :--- | :--- |
| Lua の `GoalCondition` / `GoalAction` / `goal.*`・`mob.buildGoal` / `mob.addGoal` / `mob.clearGoals` | `bt.*`・`mob.setTree` / `mob.clearTree` / `mob.getBlackboard` / `mob.setBlackboard` / `mob.getRunningPath`（上の移行表） |
| レジストリ `lunex:goal_component` / `lunex:goal_preset`・`ModRegistries.GOAL_COMPONENT*` / `GOAL_PRESET*` | `lunex:bt_node`・`ModRegistries.BT_NODE_KEY` / `BT_NODES` / `BT_NODE_REGISTRY`（ID は `lunex:<kind>/<name>`。例 `lunex:action/move_to`） |
| パッケージ `bio/entity/goals/`（`GoalComponentSpec`・`GoalConditions` / `GoalActions`・`GoalPresetSpec` / `GoalPresets`・`GoalDefinition`・`DynamicComponentGoal`・`BehaviorGoals`・`BlockSearch`）・`api/bio/CustomGoalAPI` | `bio/entity/bt/`（`BtNodeSpec`・`BtConditions` / `BtActions` / `BtNodes`・`TreeSpec`・`MobBrain` ほか。`BlockSearch` はここへ移動）・`api/bio/BehaviorTreeAPI` |
| `BehaviorSpec.Builder#ai(AiSetup)`・`AiSink` | `BehaviorSpec.Builder#tree(Stage, TreeSpec)`・`trees()`・`combinedTree(id)` |
| `CustomBioMobEntity#targetEntity` / `#targetPos` / `#aiBlackboard` / `#aiBusyUntil` / `#aiErrorCount`・`isAiBusy()` | `CustomBioMobEntity#brain`（記憶・`errorCount()`・`runningPath()`）・`getSyncedRunningPath()` |
| ビヘイビアごとの Goal（数はビヘイビアしだい）・`targetSelector` の Goal | `FloatGoal` と `BehaviorTreeRunner` の 2 つだけ（`targetSelector` は空） |
| エディタカタログの `actions` / `conditions` | `btNodes`・`btEntityGroups`・`btBehaviors` |
| ノードエディタの保存形式 `--[[@NODE_GRAPH_DATA …]]`（状態遷移図） | `--[==[@BT_TREE_DATA …]==]`（木）。旧形式のファイルは開くと「組み直してください」と表示し、読み込まない |

モブの NBT（`Behaviors` / `Traits`）は変わらない。PT 前に保存したモブも、読み込み時に選択済みのビヘイビアから木を組む（`legacyNbtBuildsTreesInStageOrder`）。

#### 参考値　PT 完了後の一時計測

一時的な計測コード（木の tick とモブの tick 全体の経過時間）と、7×7 の床に 49 体を同じ tick に置く GameTest で、100 tick 動かした後の 600 tick を計った（spark ではなく、他のテストも同時に動く GameTest サーバーでの値。計測コードはコミットしていない）。

| 構成（49 体） | 木（AI）の 1 tick 合計の平均 | 1 体あたり | 1 tick 合計の上位 1% | モブの tick 全体（1 体あたり） |
| :--- | :--- | :--- | :--- | :--- |
| `wait`（木なし） | 0 ms | 0 µs | 0 ms | 4〜6 µs |
| `wander` のみ | 0.06〜0.09 ms | 1.1〜1.8 µs | 0.5〜0.8 ms | 8〜11 µs |
| 混在（戦闘・伐採・追従・収集・農業・繁殖・弓など） | 0.10〜0.19 ms | 2.1〜3.8 µs | 0.6〜1.1 ms | 8〜13 µs |

- 平均は 49 体で 1 tick（50 ms）の約 0.3%。モブの処理時間の大半は経路移動・当たり判定などバニラ側。混在の構成では、床から落ちる・矢に当たるなどで計測中に 12〜21 体が減った（1 体あたりは 49 体で割っている）。

計測中の重い tick では経路計算が主な候補だった。まれに観測された 16〜18 ms の外れ値は原因未確認。探索の位相を個体ごとにずらし、実行中の枝の文字列を変更時だけ作り直した後も、同条件での 3 回の再測定では差は誤差の範囲だった。PE-0 の基準には新たな実測を使う。

<a id="pe-history"></a>

### PE-0〜4　イベント駆動 AI への移行

設計と計測は [PE の実装結果](#pe-results)、利用方法は [BEHAVIOR_TREE.md](BEHAVIOR_TREE.md) の 9.4・12・16 章を参照。

#### 挙動の変更

| 変更前（PT） | 変更後 |
| :--- | :--- |
| 木を毎 tick 根から評価する | 通知・センサーの変化・予約した時刻・タスクの完了のときだけ評価する。行動の結果は毎 tick 評価と同じ（既知の違いは 3 点） |
| `near` / `health_below` / `dark` は境界で毎 tick 切り替わる | 境界の外側に幅（0.5 ブロック・2%・1 段）を持ち、往復を抑える |
| `chance` は評価のたびに乱数を引く | 毎 tick 試したときの初回の当たりを先に引いて予約する（分布は同じ。乱数を引く時刻が変わるため、同じ種でも当たり方は変わる） |
| 経路計算は要求した tick に始まる（PT 基準の計測で 1 tick に最大 28） | ディメンションごとに 1 tick 8 件まで（`bioPathStartsPerTick`）。超えた要求は順番待ち |
| `panic` は逃げ先が見つからない tick に失敗する | 同じ tick に 4 回まで逃げ先を探す |
| `mob.refuel(slot, count)` / `mob.transferTo(from, to, count)` は `count` を渡すと失敗 | 省略・明示とも動く |

#### Java（アドオン）の変更

| 変更前 | 変更後 |
| :--- | :--- |
| `MobBrain implements BtNode.Context` | `MobBrain extends BtRunner`（`BtRunner` が `Context` を実装する。`tick()` の中身は `tickRunner()`） |
| `BtNode.Context` は 6 メソッド | `sense`・`wakeAt`・`watchEvent`・`taskStarted` / `taskRunning` / `taskEnded`・`lastEvent`・`nextRandom`・`skillActivated` などを足した。すべて既定の実装を持つため、`Context` を実装した既存のクラス（単体テストの偽物など）はそのままコンパイルできる |
| `BtNode#halt(ctx)` | `halt(ctx)` は残し、理由付きの `halt(ctx, 理由)` を足した。組み立てノードは `PREEMPTED` などを渡す |
| 条件は `ctx.mob()` から直接読む | Lunex 本体の条件は `Sensor` を通して読む。アドオンの葉は依存先を宣言しなくても動くが、毎 tick 評価される。評価を減らすには `ctx.sense(センサー)` / `ctx.wakeAt(tick)` で依存先を宣言する |
| （なし） | レジストリ `lunex:sensor`（`SensorSpec`・`ModRegistries.SENSOR_KEY`）と `lunex:skill`（`SkillSpec`・`SKILL_KEY`）。台帳は 8 つ |
| （なし） | `bt.action.skill{id, key}`（`key` は省略可能な読み取りキー。`BtNodeSpec.Builder#readsOptional` を足した） |
| `BrainMetrics.Wake.MEMORY` | `RESUME`（記憶の変化はセンサー `lunex:memory` が見回る） |

設定は `bioPathStartsPerTick`（8）、`bioSensorThrottle`（false）、`bioBrainEventDriven`（true）の 3 つを足した。保存形式（NBT）は変えていない。

<a id="pl-history"></a>

### PL-0〜1　Lunex Script の構文と型検査

仕様と結果は [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md) の [§2.1](SCRIPT_LANGUAGE.md#pl0-decisions)・[§4.4](SCRIPT_LANGUAGE.md#pl-rules)・[§10.1](SCRIPT_LANGUAGE.md#pl-results) を参照。利用者に見える変更はない。言語の書き方は、JS 風で一度実装した後、同日に C# 風へ改めた（JS 風の版は公開していない）。開発時の規則が次のとおり変わった。

| 変更前 | 変更後 |
| :--- | :--- |
| パッケージは 6 領域 | `script` を暫定の 7 領域目として許可（PL-7 まで）。`script/lang/` は JDK と `script/lang/` だけを参照する |
| `docs/` の ` ```lunex ` のコードは検査しない | 正規形で書き、[試験用の型宣言](../src/test/java/com/nishiyu/lunex/script/lang/TestDeclarations.java)で診断 0 件にする。新しい API を例に使うときは、その宣言も足す。例は `main` から書く（AI は `Node main(Mob mob)`、マシンは `void main()`） |
| 言語の合意 LO-4・LO-6 は `let`・`const` と、JS に近い構文・TypeScript 風の型注釈 | 型を書いた宣言・`var`・`const` と、C# に近い構文・厳密な型（`int`・`double`・`bool`・`string`、必須の `;`、ホストが形を決める `main`）。API の名前は camelCase のまま |

<a id="pl3-history"></a>

### PL-3　Lunex Script の型付き台帳

規則と結果は [SCRIPT_LANGUAGE.md §7.4](SCRIPT_LANGUAGE.md#pl3-rules)・[§10.3](SCRIPT_LANGUAGE.md#pl3-results)、対応表は [SCRIPT_API_MIGRATION.md](SCRIPT_API_MIGRATION.md)。ゲーム内の動作と保存形式（NBT）は変えていない。型・引数・説明の部品を Lua から切り離して `script/lang/decl/`（JDK だけに依存）へ移したので、Lua の台帳と BT のノードを宣言するアドオンには破壊的変更になる。ID の読み替えは要らない（保存データは Lua モジュールの ID を参照せず、BT のノードの ID は変えていない）。

| 変更前 | 変更後 |
| :--- | :--- |
| `lua.LuaSchema.LuaDoc` | `script.lang.decl.Doc`（`record Doc(String ja, String en)`） |
| `lua.LuaSchema.Param`・`ParamSchema` | `script.lang.decl.Param`・`ParamList`。型は Lunex Script の型名の文字列（`Param.STRING`・`INT`・`DOUBLE`・`BOOL`） |
| `BtNodeSpec.Builder#param(名前, LuaType[, 既定値])`、`BtNodeSpec#params()` は `ParamSchema` | `param(名前, Param.INT など[, 既定値])`、`params()` は `ParamList`。Lua の `num` は `int` か `double` を選ぶ（回数・tick・半径・個数などは `int`、距離・速さ・割合などは `double`）。`int` の既定値は整数で書く |
| `LuaEventSpec#args()` は `List<Param>` | `List<LuaEventSpec.Arg>`（`Arg(name, LuaType)`）。`builder…arg(名前, LuaType)` は同じ |
| `LuaModuleSpec.FunctionDoc` の引数・戻り値は `Param` のリスト、説明は `LuaDoc` | 旧形式の文字列 `"型:名前"` のリストと `Doc` |
| ノードの引数の誤り `引数 percent は num 型` | `引数 percent は double 型`（Lunex Script の型名） |
| 宣言台帳は 8 つ | 9 つ（`lunex:script_module`）。起動時の検証に Lunex Script の台帳の検証を足した（本体の Lua の項目の未分類は誤り、アドオンの未分類は警告） |
| マシンの `@LuaFunction` 74 件は説明が日本語だけ | 英語（`en`）を足した。スクリーン・スピーカーの 9 件の注釈に `str:target` を足し、Java の引数と揃えた（補完の候補と `EditorCatalogSnapshotTest` のスナップショットが変わる） |
| `docs/` の `lunex` の例は試験用の型宣言で検査し、新しい API は試験用の宣言に足す | 台帳の宣言で検査する。例で使う API は台帳（`ScriptModules` か BT のノード）に宣言する。[SCRIPT_LANGUAGE.md §3.1](SCRIPT_LANGUAGE.md#examples) の `mob.idle()`・`mob.attack(target, { timeout: 300 })` は `mob.lookAround()`・`mob.attackMelee(target, …)`・`bt.timeout(300, …)` に変えた |

アドオンが Lunex Script の API を足す手順（[PT 時点の拡張手順](#px-howto)に加える）:

| 追加するもの | 書くもの | 自動で反映されるもの |
| :--- | :--- | :--- |
| Lunex Script の API | `ScriptModuleSpec.builder(HostKind…)`（必要なら `.requires(機能)`・`.permission(権限)`）`.describe(ja, en)`、型（`.opaque`・`.alias`）、入れ物（`.namespace`）、関数・項目（`.function`・`.property`・`.member("Mob", …)`）、イベント（`.event([型,] 名前, 値)`）、説明（`.doc(ja, en)`。移行元があれば省ける）、Lua からの移行（`.same`・`.changed`・`.removed`・`.changedTo`）を `DeferredRegister.create(ModRegistries.SCRIPT_MODULE_KEY, modid)` へ登録 | ホストと機能・権限ごとの型の宣言、補完と説明、関数の結び付け、対応表、起動時の検証 |
| BT ノード | 上の `param` の型名だけが変わる | Lunex Script の AI の呼び方（`bt.名前(…)`・`mob.名前(…)`）を導く。記憶へ書くノードと何でも読むノードは導けないので、`ScriptModuleSpec` で移行先を書く（書かなければ警告） |

実例は GameTest 用 MOD の `gametest/addon/GameTestAddon`（7 種類目として `gtaddon` の宣言を足した。BT の葉 `spin` は宣言なしで `mob.spin()` になる）。

<a id="pl4-history"></a>

### PL-4　文字編集と `script_*`

規則と結果は [SCRIPT_LANGUAGE.md §8.3](SCRIPT_LANGUAGE.md#pl4-rules)・[§10.4](SCRIPT_LANGUAGE.md#pl4-results)。保存形式（NBT・ワークスペースのファイル）は変えていない。エディタの接続を検証するようにしたので、ブラウザの使い方と、ブラウザ・ゲームの間のメッセージに破壊的変更がある。

| 変更前 | 変更後 |
| :--- | :--- |
| WebSocket（14321）はどのページからでもつなげた（他のサイトのページからワークスペースを読み書きできた） | `Origin` が `localhost`・`127.0.0.1`・`[::1]` のポート 14320 以外なら 403。`file://` から開いたページ（`Origin: null`）もつながらない。HTTP（14320）から開く |
| 同じ種類のエディタを複数のタブで開け、応答が全タブに届いた | 種類ごとに 1 接続。新しいタブを開くと前のタブに `session_closed`（`replaced`）が届き、切れる。前のタブの未保存の `.lx` は下書きに残る |
| `../` や `\`・絶対パスを含む名前で、ワークスペースの外を読み書き・削除できた | 拒む。ブラウザへは `save_rejected`・`delete_rejected`（`reason: "bad_name"`）、`file_data` の `error: "bad_name"`。サーバーは保存・削除しない（応答なし）。ゲーム内のファイル管理でも作れない。ワークスペース ID は英数字と `_ . -` だけ |
| `save_file`・`delete_file` は常に `saved`・`deleted` を返した | 名前が正しければ従来どおり。拒んだときは上の `*_rejected` |
| 知らない要求・壊れた JSON には応答しなかった | `{type: "error", reason: "unknown_action"}`（`msgId` 付き）・`reason: "bad_json"` を返す |
| `.lx` を保存すると `.lx.lua` になった | `.lx` のまま。拡張子のない名前に `.lua` を足すのは従来どおり（知っている拡張子は `.lx`・`.lua`・`.html`・`.css`・`.json`・`.txt`） |
| WebSocket は 1 フレームの文字だけを読み、マスク・長さを検査しなかった | マスクのないフレーム 1002、バイナリ 1003、8 MiB を超えるメッセージ 1009 で閉じる。分割したメッセージと ping に応じる |
| C2S `editor_request_program` の応答（`file_content`）は `programName`・`content` | `revision`（内容の SHA-256）、名前が不正なら `error`、要求に `requestId` があればそれを足す |
| C2S `sync_program` は常に上書きし、応答しなかった | `baseRevision` があれば今の版と比べ、違えば書かない。`requestId` があれば S2C `save_result`（`requestId`・`status`（`saved`・`conflict`・`rejected`）・`revision`・`reason`）を返す。どちらもなければ従来どおり |
| ブラウザの `.lx` は Lua として構文検査した | 言語 ID `lunex`。診断・補完・説明は Java（`script_*`）。保存は `script_save`（誤りがあれば拒む。保存した文字は Java の正規形） |

<a id="pl5-history"></a>

### PL-5　ブロック編集と関数抽出

規則と結果は [SCRIPT_LANGUAGE.md §8.4](SCRIPT_LANGUAGE.md#pl5-rules)・[§10.5](SCRIPT_LANGUAGE.md#pl5-results)。保存形式（NBT・ワークスペースのファイル）は変えていない。ブロックの配置注記は持たないので、`.lx` の中身にブロック用の情報は増えない。

| 変更前 | 変更後 |
| :--- | :--- |
| エンティティのページで `.lx` を開くと、中身を Lua として BT のノードの画面に読み込んだ（読めない）。保存するとノードから作った Lua を `.lx` に書いた | `.lx` の名前なら文字とブロックの編集器を出し、`script_open`・`script_save` で読み書きする（ホストは `mob`・`ai` を選ぶ）。`.lx` 以外は従来どおりノードの画面。エンティティのページは Monaco を読み込むようになった |
| `.lx` はブロックで編集できなかった | 「文字」「文字とブロック」「ブロック」を選べる。ブロックの操作（`script_apply`）・切り出しと名前の変更（`script_refactor`）は、その時点の文字全体を Java の正規形に書式化して置き換える（利用者が整えた空白・改行は消える。元に戻す操作で戻せる） |
| `script_analyze` の応答は診断だけ | `blocks: true` を付けると、構文が正しいときに `blocks`・`viewKey` と、診断ごとの付け先 `node` を足す。付けなければ従来どおり |
| `script_catalog` は `entries` など | `palette`（パレットの項目）を足す |
| — | 新しい要求 `script_apply`（`script_applied`・`script_apply_rejected`）と `script_refactor`（`script_refactored`・`script_refactor_rejected`）。古い文字・表示への操作は `stale`・`stale_view` で拒む |
| `ScriptLedger.CatalogEntry` は 5 項目（`kind`・`qualified`・`signature`・`doc`・`source`） | 6 項目目 `paramNames`（イベントの値の名前。イベント以外は空）を足した。このレコードを直接作る Java のコード（アドオンを含む）は直す。読むだけなら影響しない |
| `Symbol`（`script/lang/check`）に代入の有無・一番外側かを返す公開の手段がなかった | `reassigned()`・`topLevel()` を足した（追加だけ） |

<a id="pe5-history"></a>

### PE-5　Lunex Script の共有 AI

規則と結果は [SCRIPT_LANGUAGE.md §5.5](SCRIPT_LANGUAGE.md#pe5-rules)・[§10.6](SCRIPT_LANGUAGE.md#pe5-results-lang)。AI を割り当てていないモブの動きは変わらない。

| 変更前 | 変更後 |
| :--- | :--- |
| `Stage` は SCRIPT・SURVIVAL・COMBAT・WORK・FOLLOW・IDLE・AMBIENT | SCRIPT の次に `AI` を足した。`Stage.values()` の添字・順序に頼る Java のコード（アドオンを含む）は直す。`BehaviorSpec.Builder.tree(Stage.AI, …)` は拒む（共有 AI 専用） |
| `MobEvent.Kind` は HURT・INTERACT・COMMAND | `SCRIPT`（共有 AI の条件の値が変わった）を足した。`switch` で全種を扱う Java のコードは直す |
| 実行中の枝は `root > SURVIVAL > …` など | AI を載せたモブは `root > AI > …`。AI を載せていなければ従来どおり |
| エンティティのページで「AI definition (ai)」を選んで保存した `.lx` は、そのモブのワークスペースに書いた | ワールドのフォルダ `lunex_ai` に書く（名前は `lunex_ai/<名前>`）。保存・削除は OP（権限 2）だけで、ほかのプレイヤーには `reason: "permission"`。保存すると定義を読み直す。PL-5 の間に個体のワークスペースへ保存した AI の `.lx` は移さない（手で移す） |
| C2S `editor_request_program`・`sync_program`・`delete_program` は、どのワークスペースも `ProgramSync` で読み書きした | ワークスペース名 `lunex_ai` はワールドのフォルダ（共有 AI の定義）を指す。名前は小文字・数字・`_ - . /` の `.lx` だけ（ID に使える文字）。誤りのある定義は保存しない（`reason: "errors"`） |
| 保存形式（`Snapshot`）は版 1 | 版 2。本体の最後にホストが留めた値（`pin`）を足した。版 1 も読める。版 2 の保存データは PL-5 以前の版では読めない（`FORMAT_VERSION` で拒む） |
| `RuntimeCode` は 21 種 | `NOT_READY`（ホストの値がまだない。共有 AI の観測でやり直しに使う）を足した |
| エンティティの NBT | AI を載せたモブに `LunexAi`（`Id` と、動いていれば `State`（実行状態のバイト列））を足した。読み込みで `State` を復元できなければ `main` からやり直す |
| — | 設定 `aiWorkerThreads`（既定 0 = 自動）、コマンド `/lunex ai …`、データパックのフォルダ `lunex_ai`、Java の API `CustomBioMobEntity.ai`（`MobAi`。`assign`・`clear`・`command`・`fire`）、`MobBrain.setAiTree`、`BtNode.stepInner` |
