// Harvest nearby pumpkins.
// Use work, stay or follow. Follow the last player who right-clicked.
// Defend against enemies, then resume the previous task.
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
