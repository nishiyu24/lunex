// Harvest nearby pumpkins.
// Use work, stay or follow. Follow the last player who right-clicked.
// Defend against enemies, then resume the previous task.
public class Maid : AiScript {
    Entity? enemy;
    Player? master;
    Pos? crop;
    string task = "work";

    public override Node Main(Mob mob) {
        mob.Sense("@monster", radius: 10, filter: "attackable", found: e => { enemy = e; }, lost: e => {
            if (enemy == e) {
                enemy = null;
            }
        });
        mob.Click += player => { master = player; };
        mob.Command += name => { task = name; };

        return Bt.Priority(
            Bt.Named("defend", Bt.When(() => enemy != null, Bt.Run(() => {
                var target = enemy;
                if (target == null) {
                    return mob.LookAround();
                }
                return mob.AttackMelee(target, speed: 1.3);
            }))),
            Bt.Named("stay", Bt.When(() => task == "stay", Bt.Run(() => mob.Wait(ticks: 0)))),
            Bt.Named("follow", Bt.When(() => task == "follow" && master != null, Bt.Run(() => {
                var m = master;
                if (m == null) {
                    return mob.LookAround();
                }
                return mob.MoveTo(m, distance: 3.0, speed: 1.2);
            }))),
            Bt.Named("work", Bt.When(() => task == "work", Bt.Sequence(
                Bt.Run(() => mob.FindBlock("minecraft:pumpkin", p => { crop = p; }, radius: 12)),
                Bt.Run(() => {
                    var c = crop;
                    if (c == null) {
                        return mob.LookAround();
                    }
                    return mob.MoveTo(c);
                }),
                Bt.Run(() => {
                    var c = crop;
                    if (c == null) {
                        return mob.LookAround();
                    }
                    return mob.Mine(c);
                })
            ))),
            Bt.Named("rest", Bt.Run(() => mob.LookAround()))
        );
    }
}
