// GameTest 用の共有 AI（PE-5）。敵が見えたら攻撃し、命令で「待機」と「見回し」を切り替える
public class Guard : AiScript {
    Entity? enemy;
    string task = "look";

    public override Node Main(Mob mob) {
        mob.Sense("@monster", radius: 8, filter: "attackable", found: e => { enemy = e; }, lost: e => {
            if (enemy == e) {
                enemy = null;
            }
        });
        mob.Command += name => { task = name; };

        return Bt.Priority(
            Bt.Named("fight", Bt.When(() => enemy != null, Bt.Run(() => {
                var target = enemy;
                if (target == null) {
                    return mob.LookAround();
                }
                return mob.AttackMelee(target, speed: 1.2);
            }))),
            Bt.Named("stay", Bt.When(() => task == "stay", Bt.Run(() => mob.Wait(ticks: 0)))),
            Bt.Named("look", Bt.Run(() => mob.Wait(ticks: 0)))
        );
    }
}
