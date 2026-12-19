// Fight a visible player or an attacker.
// At half health, cycle through approach, slam and dash even after healing.
public class Boss : AiScript {
    Entity? enemy;
    int phase = 1;

    public override Node Main(Mob mob) {
        // Check the target again when the action starts.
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
