// Choose an activity by time of day.
// Work near a composter from 1000 to 9000, wander until 12000, then rest by a red bed.
public class Npc : AiScript {
    Pos? workplace;
    Pos? bed;

    public override Node Main(Mob mob) {
        return Bt.Priority(
            Bt.Named("sleep", Bt.When(() => mob.TimeBetween(12000, 1000), Bt.Sequence(
                Bt.Run(() => mob.FindBlock("minecraft:red_bed", p => { bed = p; })),
                Bt.Run(() => {
                    var b = bed;
                    if (b == null) {
                        return mob.LookAround();
                    }
                    return mob.MoveTo(b, distance: 1.5);
                }),
                Bt.Run(() => mob.Wait(ticks: 0))
            ))),
            Bt.Named("work", Bt.When(() => mob.TimeBetween(1000, 9000), Bt.Sequence(
                Bt.Run(() => mob.FindBlock("minecraft:composter", p => { workplace = p; })),
                Bt.Run(() => {
                    var w = workplace;
                    if (w == null) {
                        return mob.LookAround();
                    }
                    return mob.MoveTo(w, distance: 2.0);
                }),
                Bt.Run(() => {
                    var w = workplace;
                    if (w == null) {
                        return mob.LookAround();
                    }
                    return mob.LookAt(w, ticks: 100);
                })
            ))),
            Bt.Named("free", Bt.Run(() => mob.Wander(radius: 6)))
        );
    }
}
