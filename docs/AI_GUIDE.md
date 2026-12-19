# BioMob の共有 AI ガイド（Lunex Script）

BioMob（`lunex:custom_bio_mob`）の判断を、**Lunex Script のプログラム 1 本**で書けます。これを **共有 AI** と呼びます。同じ AI を載せたモブは、命令列を共有しながら、変数はそれぞれのモブが持ちます。

- この文書は、共有 AI の書き方・載せ方のガイドです。ノードの動きの細部は [BEHAVIOR_TREE.md](BEHAVIOR_TREE.md)（Java 側の仕様）にあります。同梱の見本（ボス・NPC・メイド）を全文載せています。
- 言語の規則は [SCRIPT_LANGUAGE.md](SCRIPT_LANGUAGE.md)、AI の実行の規則は [§5.5](SCRIPT_LANGUAGE.md#pe5-rules) にあります。
- この文書の `lunex` の例は、すべて試験（台帳の型検査・書式化・ブロック表示・コンパイル）を通ります。見本は同梱のファイルと同じ文字です（`AiSamplesTest`）。

| 章 | 内容 |
| :--- | :--- |
| [1](#1-共有-ai-の置き場所と載せ方) | 置き場所と載せ方（BioPrinter・コマンド・NBT・Java） |
| [2](#2-書き方の要点) | 書き方の要点（木・条件・行動・イベント・感知） |
| [3](#3-同梱の見本) | 同梱の見本（ボス・NPC・メイド） |
| [4](#4-例-相棒右クリックで待てとついて来いを切り替える) | 例: 相棒（右クリックで待て・ついて来い） |
| [5](#5-注意点と制約) | 注意点と制約 |

---

## 1. 共有 AI の置き場所と載せ方

### 1.1 置き場所と ID

| 置き場所 | ID | 編集 |
| :--- | :--- | :--- |
| データパック `data/<名前空間>/lunex_ai/<パス>.cs` | `<名前空間>:<パス>` | ファイルを書いて `/reload` |
| ワールドのフォルダ `<ワールド>/lunex_ai/<パス>.cs` | `world:<パス>` | エンティティのページで「AI definition (ai)」を選び、名前 `lunex_ai/<パス>` で開く。保存できるのは OP（権限 2）だけ。保存すると読み直す |
| Lunex 本体（同梱） | `lunex:boss`・`lunex:npc`・`lunex:maid` | 本体の中のデータパック。同じ ID のデータパックで置き換えられる |

- 読み直しは、すべての候補を検査・コンパイルしてからまとめて差し替えます。誤りのある定義は今の版を使い続け、`/lunex ai list` に誤りを出します。
- 版が変わった定義のモブは、次の tick に新しい版で動き直します。コメント・書式・ローカル変数の名前だけの違いなら、変数を引き継いで続きから動きます。プログラムが変わったときは `Main` からやり直します。

### 1.2 モブに載せる

| 方法 | 書き方 |
| :--- | :--- |
| BioPrinter | AI タブの「共有 AI」の欄をクリック（左で次、右で前）。作ったモブに載ります。選べるのは読み込んだ定義だけ |
| コマンド（権限 2） | `/lunex ai set <モブ> <ID>`、外すのは `/lunex ai clear <モブ>` |
| 召喚の NBT | `/summon lunex:custom_bio_mob ~ ~ ~ {LunexAi:{Id:"lunex:maid"}}` |
| Java（アドオン） | `mob.ai.assign("lunex:maid")`（`CustomBioMobEntity#ai` は `MobAi`） |

- AI を載せたモブの木は `root > AI > …` から始まります。AI 段は、ビヘイビアの段より前です（その前の SCRIPT 段は、Java から木を載せる入口です。アドオンと試験だけが使い、ゲームの中から載せる道はありません）。AI が何もしない・止まったときは、ビヘイビアの木が動きます。
- 状態は `/lunex ai status <モブ>` で見られます（版・状態・止めた理由・実行中の枝）。止まった AI は `/lunex ai reset <モブ>` でやり直せます。
- 命令は `/lunex ai command <モブ> <名前>`、または個別プログラムの `mob.command("名前")`（[MOB_PROGRAM_GUIDE.md](MOB_PROGRAM_GUIDE.md#33-共有-ai-を載せて命令を送る)）で送れます。AI は `mob.on("command", …)` で受けます。
- AI の変数の中身を外から読む方法は、まだありません。

BioMob は自然には湧かず、「種類」もないので、種類ごとの既定の AI はありません。載せるのは上の 4 つの方法と、個別プログラムの `mob.setAi("ID")`（外すのは `mob.clearAi()`）だけです。

---

## 2. 書き方の要点

プログラムは `AiScript` を継承するクラス 1 つで書きます（PC-1 から。C# の書き方）。入口は `public override Node Main(Mob mob)` です。モブに AI を載せたとき（と、版が変わって作り直すとき）に **1 度だけ**呼ばれ、返した木（`Node`）でモブが動きます。クラスはモブごとに作られるので、フィールド（`Entity? enemy;` など）と `Main` の中の変数は、そのモブだけのものです。

```text
public class Maid : AiScript {
    Entity? enemy;            // フィールド: モブごとの状態。int・double・bool・T? は書かなければ 0・false・null
    string task = "work";     // ほかの型は初期値が要る。初期値でメソッドを呼んだり、ほかのフィールドを読んだりはできない

    public override Node Main(Mob mob) { … }
}
```

| 書くもの | 書き方 | 動き |
| :--- | :--- | :--- |
| 木 | `bt.priority(…)`・`bt.sequence(…)`・`bt.selector(…)`・`bt.parallel(…)`、修飾 `bt.timeout(ticks, …)` など | BT のノードと同じ（[BEHAVIOR_TREE.md 6 章](BEHAVIOR_TREE.md#6-命令セットノード一覧)） |
| 条件 | `bt.when(() => 条件, 子)`・`bt.check(() => 条件)` | 条件の関数は値を読むだけ（代入できない）。条件が偽になると子を中断する |
| 行動 | `bt.run(() => mob.moveTo(…))` | 始めるたびに関数を呼び、返した行動（`Act`）を動かす |
| 観測 | `mob.healthBelow(50)`・`mob.timeBetween(1000, 9000)`・`mob.near(target)` など | 条件・行動の関数の中で使う。値は主スレッドが用意する |
| イベント | `mob.on("hurt", (amount, cause, attacker) => { … })`、`click`・`command`・`threat` | 届いたときに関数を呼ぶ。変数を書き換えてよい |
| 感知 | `mob.sense("@monster", { radius: 10 }, { found: …, lost: … })` | 範囲内で一番近い 1 体が変わったら呼ぶ |
| 探す | `bt.run(() => mob.findBlock("minecraft:pumpkin", p => { crop = p; }))` | 見つけた位置を関数で受ける |
| 名前 | `bt.named("work", …)` | 実行中の枝（`/lunex ai status`）に出る |

**判断と動作は分かれています。** スクリプト（条件・イベント・行動の関数）は tick の終わりに別のスレッドで動き、ワールドには触りません。ワールドの観測と行動の実行は主スレッドです。そのため **判断は約 1 tick 遅れます**（`bt.run` の行動は、始めた次の tick に動き出す）。条件は、イベント・行動・観測の値・相手の体力などが変わったときだけ計算し直すので、何も起きていないモブはスクリプトを動かしません。

---

## 3. 同梱の見本

3 つとも Lunex 本体に入っています（`/lunex ai set <モブ> lunex:boss` などで使えます）。エンティティのページで文字とブロックのどちらでも開けます（ワールドのフォルダに写してから編集してください。データパックの定義はエディタから編集できません）。

### 3.1 ボス（`lunex:boss`）: 体力 50% で段階を変える

見えたプレイヤーか、攻撃してきた相手と戦います。体力が半分以下になると第 2 段階に移り、近づいて叩きつけ（`lunex:slam`）、突進（`lunex:dash`）を繰り返します。段階は変数 `phase` に持つので、回復しても第 1 段階には戻りません。

```csharp
// ボス（PE-6 の見本）。見えたプレイヤーか、攻撃してきた相手と戦う。
// 体力が半分以下になると第 2 段階に移り、近づいて叩きつけ、突進を繰り返す（回復しても第 1 段階には戻らない）
public class Boss : AiScript {
    Entity? enemy;
    int phase = 1;

    public override Node Main(Mob mob) {
        // 敵がいれば make(敵) の行動、いなければ見回す
        Act ToEnemy(Func<Entity, Act> make) {
            var target = enemy;
            if (target == null) {
                return mob.lookAround();
            }
            return make(target);
        }

        mob.sense("@player", { radius: 16, filter: "attackable" }, {
            found: e => { enemy = e; },
            lost: e => {
                if (enemy == e) {
                    enemy = null;
                }
            }
        });
        mob.on("hurt", (amount, cause, attacker) => {
            if (attacker != null) {
                enemy = attacker;
            }
            if (phase == 1 && mob.healthBelow(50)) {
                phase = 2;
            }
        });

        return bt.priority(
            bt.named("enraged", bt.when(() => phase == 2 && enemy != null, bt.sequence(
                bt.run(() => ToEnemy(t => mob.moveTo(t, { distance: 2.5, speed: 1.4 }))),
                bt.run(() => ToEnemy(t => mob.skill("lunex:slam", { target: t }))),
                bt.run(() => ToEnemy(t => mob.skill("lunex:dash", { target: t })))
            ))),
            bt.named("fight", bt.when(() => enemy != null, bt.run(() => ToEnemy(t => mob.attackMelee(t, { speed: 1.1 }))))),
            bt.named("guard", bt.run(() => mob.lookAround()))
        );
    }
}
```

- **段階を条件に書かず、変数にしています。** `bt.when(() => mob.healthBelow(50), …)` と書くと、回復したときに第 1 段階へ戻ります。戻したくないので、被害のイベントで 1 度だけ `phase = 2` にします。
- `ToEnemy` は `Main` の中の関数（ローカル関数）です。`mob` を使うので `Main` の中に置きます。行動の関数（`bt.run`）から呼べます。相手が消えていれば見回します（条件と行動は別の時刻に動くので、行動の側でも相手を確かめます）。
- 確かめた試験: `AiSamplesTest#bossEntersPhaseTwoAtHalfHealthAndStaysThere`（体力 80% は第 1 段階、45% で第 2 段階、回復しても戻らない）、`AiSamplesGameTests#bossEntersPhaseTwoAtHalfHealth`（ワールドで被害を与え、第 2 段階で技を使う）。

### 3.2 NPC（`lunex:npc`）: 時刻で予定を変える

1 日の時刻で、仕事・自由・休むを切り替えます。朝から昼（1000〜9000）は近くのコンポスターで働き、夕方（9000〜12000）は辺りを歩き、夜（12000〜翌 1000）は赤いベッドのそばで休みます。時刻は `mob.timeBetween(from, to)`（PE-6 で追加。0 は朝 6 時、6000 は正午、12000 は夕方 6 時、18000 は真夜中。`from` が `to` より大きければ日付をまたぐ）で調べます。

```csharp
// 村人役の NPC（PE-6 の見本）。1 日の時刻で予定を変える。
// 朝から昼（1000〜9000）は近くのコンポスターで働き、夕方（9000〜12000）は辺りを歩き、夜（12000〜1000）は赤いベッドのそばで休む
public class Npc : AiScript {
    Pos? workplace;
    Pos? bed;

    public override Node Main(Mob mob) {
        return bt.priority(
            bt.named("sleep", bt.when(() => mob.timeBetween(12000, 1000), bt.sequence(
                bt.run(() => mob.findBlock("minecraft:red_bed", p => { bed = p; })),
                bt.run(() => {
                    var b = bed;
                    if (b == null) {
                        return mob.lookAround();
                    }
                    return mob.moveTo(b, { distance: 1.5 });
                }),
                bt.run(() => mob.wait({ ticks: 0 }))
            ))),
            bt.named("work", bt.when(() => mob.timeBetween(1000, 9000), bt.sequence(
                bt.run(() => mob.findBlock("minecraft:composter", p => { workplace = p; })),
                bt.run(() => {
                    var w = workplace;
                    if (w == null) {
                        return mob.lookAround();
                    }
                    return mob.moveTo(w, { distance: 2.0 });
                }),
                bt.run(() => {
                    var w = workplace;
                    if (w == null) {
                        return mob.lookAround();
                    }
                    return mob.lookAt(w, { ticks: 100 });
                })
            ))),
            bt.named("free", bt.run(() => mob.wander({ radius: 6 })))
        );
    }
}
```

- 場所は座標で書かず、目印のブロック（コンポスター・ベッド）を `mob.findBlock` で探します。どこに置いても同じ定義が使えます。目印が見つからなければ、その予定の枝は失敗し、下の枝（歩き回る）になります。
- 時刻の見回りは 20 tick ごとです。`/time set` の後、切り替わるまで最大 20 tick と、判断の 1 tick かかります。
- 確かめた試験: `AiSamplesTest#npcFollowsTheClock`、`AiSamplesGameTests#npcChangesItsScheduleWithTheTimeOfDay`（朝はコンポスター、夜はベッド、夕方は歩き回る）。

### 3.3 メイド（`lunex:maid`）: 命令と割り込みの後に作業へ戻る

仕事は近くのカボチャの収穫です。命令 `work`・`stay`・`follow` で仕事・待機・付き添いを切り替えます。付き添う相手は最後に右クリックしたプレイヤーです。敵が来たら何をしていても戦い、片付いたら元の仕事に戻ります。

```csharp
// メイド（PE-6 の見本）。仕事は近くのカボチャの収穫。
// 命令（work・stay・follow）で仕事・待機・付き添いを切り替える。付き添う相手は最後に右クリックしたプレイヤー。
// 敵が来たら何をしていても戦い、片付いたら元の仕事に戻る（収穫は残ったカボチャから続ける）
public class Maid : AiScript {
    Entity? enemy;
    Player? master;
    Pos? crop;
    string task = "work";

    public override Node Main(Mob mob) {
        mob.sense("@monster", { radius: 10, filter: "attackable" }, {
            found: e => { enemy = e; },
            lost: e => {
                if (enemy == e) {
                    enemy = null;
                }
            }
        });
        mob.on("click", player => { master = player; });
        mob.on("command", name => { task = name; });

        return bt.priority(
            bt.named("defend", bt.when(() => enemy != null, bt.run(() => {
                var target = enemy;
                if (target == null) {
                    return mob.lookAround();
                }
                return mob.attackMelee(target, { speed: 1.3 });
            }))),
            bt.named("stay", bt.when(() => task == "stay", bt.run(() => mob.wait({ ticks: 0 })))),
            bt.named("follow", bt.when(() => task == "follow" && master != null, bt.run(() => {
                var m = master;
                if (m == null) {
                    return mob.lookAround();
                }
                return mob.moveTo(m, { distance: 3.0, speed: 1.2 });
            }))),
            bt.named("work", bt.when(() => task == "work", bt.sequence(
                bt.run(() => mob.findBlock("minecraft:pumpkin", p => { crop = p; }, { radius: 12 })),
                bt.run(() => {
                    var c = crop;
                    if (c == null) {
                        return mob.lookAround();
                    }
                    return mob.moveTo(c);
                }),
                bt.run(() => {
                    var c = crop;
                    if (c == null) {
                        return mob.lookAround();
                    }
                    return mob.mine(c);
                })
            ))),
            bt.named("rest", bt.run(() => mob.lookAround()))
        );
    }
}
```

- **割り込みの後に戻れるのは、仕事の状態を変数に持っているからです。** 戦闘（`defend`）は上の枝なので、敵が来ると仕事を中断します。敵が去ると `bt.priority` が下の枝を選び直し、変数 `task` が `"work"` のままなので収穫に戻ります。掘りかけのカボチャは元に戻りますが、残ったカボチャは見つけ直して続けます。
- 命令は変数を書き換えるだけで、木は変えません。
- 確かめた試験: `AiSamplesTest#maidSwitchesOnCommandsAndResumesItsWorkAfterAnInterruption`（命令の切り替え、付き添う相手、敵が去った後に同じカボチャへ戻る）、`AiSamplesGameTests#maidResumesHarvestingAfterCommandsAndAnInterruption`（ワールドで 1 つ収穫 → 待機の間は収穫しない → 再開 → 敵と戦う間は収穫しない → 敵が去ると残りを収穫しきる）。

---

## 4. 例: 相棒（右クリックで「待て」と「ついて来い」を切り替える）

近くのプレイヤーに付いて歩き、右クリックされるたびに「その場で待つ」と「付いて来る」を切り替えます。敵が来たら戦い、300 tick で打ち切ります。同梱の見本ではありません（使うときはデータパックかワールドのフォルダに書きます。[1.1](#11-置き場所と-id)）。

```csharp
public class Program : AiScript {
    // 相棒。右クリックで「待て」と「ついて来い」を切り替える
    public override Node Main(Mob mob) {
        Entity? enemy = null;
        Entity? leader = null;
        var staying = false;

        mob.sense("@player", { radius: 24 }, {
            found: p => { leader = p; },
            lost: p => {
                if (leader == p) {
                    leader = null;
                }
            }
        });
        mob.sense("@monster", { radius: 10, filter: "attackable" }, {
            found: e => { enemy = e; },
            lost: e => {
                if (enemy == e) {
                    enemy = null;
                }
            }
        });
        mob.on("click", player => { staying = !staying; });

        return bt.priority(
            bt.named("fight", bt.when(() => enemy != null, bt.timeout(300, bt.run(() => {
                var target = enemy;
                if (target == null) {
                    return mob.lookAround();
                }
                return mob.attackMelee(target);
            })))),
            bt.named("stay", bt.when(() => staying, bt.run(() => mob.wait({ ticks: 0 })))),
            bt.named("follow", bt.when(() => {
                var l = leader;
                return l != null && !mob.near(l, { distance: 4.0 });
            }, bt.run(() => {
                var l = leader;
                if (l == null) {
                    return mob.lookAround();
                }
                return mob.moveTo(l, { distance: 2.0 });
            }))),
            bt.named("idle", bt.run(() => mob.lookAround()))
        );
    }
}
```

- **記憶のキーは要りません。** `leader`・`enemy`・`staying` は `Main` の中の変数です（見本のようにフィールドにしても同じ）。打ち間違いは未宣言の変数として型検査で分かります。
- **「待て」はその場で止まります。** 共有 AI はエンティティの座標を読めない（取っ手は体力と種類だけ）ので、待つ場所を覚えて、戦った後にそこへ戻る動きは書けません。場所に戻したいときは、目印のブロックを置いて `mob.findBlock` で探します（[3.2](#32-npclunexnpc-時刻で予定を変える)）。
- **`bt.when` が見張る条件は、値が変わったときだけ計算し直します。** `mob.near(l, …)` は主スレッドが毎 tick 調べ、変わったときだけスクリプトを動かします。

---

## 5. 注意点と制約

| 項目 | 内容 | 対処 |
| :--- | :--- | :--- |
| 判断の遅れ | スクリプトは tick の終わりに動くので、判断は約 1 tick 遅れる。`bt.run` の行動は始めた次の tick に動き出す | 急ぐ反応（被害で逃げるなど）はビヘイビアの段（Java）にも任せられる |
| 観測のやり直し | 観測（`mob.healthBelow` など）は、初めて呼ばれたときに値がなく、呼び出し全体を次の区間でやり直す。イベント・行動の関数で、観測より前に書いた代入は 2 度動く | 観測を先に書くか、2 度動いても同じになる代入にする（ボスの `enemy = attacker` は同じ値を入れるので問題ない） |
| 失敗した行動 | `bt.run` の行動がすぐに失敗したら、その行動が決めた再試行の時刻（`mob.findBlock` なら探し直しの 20 tick ごと）までは、同じ `bt.run` を始め直しても関数を呼ばずに失敗する。イベント・感知・観測の値の変化があれば待たずに呼ぶ | 行動の関数の中で読むだけの変数を、別の行動の関数で変えても、待ちはやめない。急ぐなら条件（`bt.when`）で枝を分ける |
| 失敗 | 実行時の誤り（予算超過を含む）は、そのモブの AI を止める。モブはビヘイビアの木だけで動く | `/lunex ai status` で理由を見て直し、保存（版が変わる）か `/lunex ai reset` でやり直す |
| 予算 | 呼び出し 1 回は 10,000 命令、モブ 1 体は 1 tick 20,000 命令、全体は 1 tick 200,000 命令 | 重い計算はループを分けて書く。全体の予算が足りないモブは次の tick に回る |
| 保存 | 変数と木は保存され、読み込むと続きから動く。フィールドに `Node`・行動を入れると復元できず `Main` からやり直す | 木は `Main` の戻り値として持つ |
| 座標 | エンティティの座標・向きは読めない（取っ手は体力・種類だけ） | 目印のブロックと `mob.findBlock`、距離は `mob.near` |
| 群れ | モブどうしで変数を共有する方法はない | 命令（`/lunex ai command`・アドオンの `MobAi.fire`）で伝える |
| 編集 | データパックの定義はエディタから開けない。ワールドのフォルダの定義はエンティティのページの一覧に出ない（名前を入れて開く） | 見本はワールドのフォルダ（`<ワールド>/lunex_ai/`）に写して編集する |

性能の測定結果は [COMPILATION_SPEC.md の PE-6 の実装結果](COMPILATION_SPEC.md#pe6-results) にあります。
