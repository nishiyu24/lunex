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
