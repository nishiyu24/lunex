// Choose an activity by time of day.
// Work near a composter from 1000 to 9000, wander until 12000, then rest by a red bed.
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
