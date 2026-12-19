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
