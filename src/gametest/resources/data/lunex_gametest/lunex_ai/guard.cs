// GameTest 用の共有 AI（PE-5）。敵が見えたら攻撃し、命令で「待機」と「見回し」を切り替える
public class Guard : AiScript {
    Entity? enemy;
    string task = "look";

    public override Node Main(Mob mob) {
        mob.sense("@monster", { radius: 8, filter: "attackable" }, {
            found: e => { enemy = e; },
            lost: e => {
                if (enemy == e) {
                    enemy = null;
                }
            }
        });
        mob.on("command", name => { task = name; });

        return bt.priority(
            bt.named("fight", bt.when(() => enemy != null, bt.run(() => {
                var target = enemy;
                if (target == null) {
                    return mob.lookAround();
                }
                return mob.attackMelee(target, { speed: 1.2 });
            }))),
            bt.named("stay", bt.when(() => task == "stay", bt.run(() => mob.wait({ ticks: 0 })))),
            bt.named("look", bt.run(() => mob.wait({ ticks: 0 })))
        );
    }
}
