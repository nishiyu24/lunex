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
                return mob.LookAround();
            }
            return make(target);
        }

        mob.Sense("@player", radius: 16, filter: "attackable", found: e => { enemy = e; }, lost: e => {
            if (enemy == e) {
                enemy = null;
            }
        });
        mob.Hurt += (amount, cause, attacker) => {
            if (attacker != null) {
                enemy = attacker;
            }
            if (phase == 1 && mob.HealthBelow(50)) {
                phase = 2;
            }
        };

        return Bt.Priority(
            Bt.Named("enraged", Bt.When(() => phase == 2 && enemy != null, Bt.Sequence(
                Bt.Run(() => ToEnemy(t => mob.MoveTo(t, distance: 2.5, speed: 1.4))),
                Bt.Run(() => ToEnemy(t => mob.Skill("lunex:slam", target: t))),
                Bt.Run(() => ToEnemy(t => mob.Skill("lunex:dash", target: t)))
            ))),
            Bt.Named("fight", Bt.When(() => enemy != null, Bt.Run(() => ToEnemy(t => mob.AttackMelee(t, speed: 1.1))))),
            Bt.Named("guard", Bt.Run(() => mob.LookAround()))
        );
    }
}
