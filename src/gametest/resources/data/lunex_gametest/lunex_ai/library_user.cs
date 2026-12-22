// GameTest 用の共有 AI（PC-7b）。データパックの lib/guard_rules.cs の補助クラスを使う。
public class LibraryUser : AiScript {
    public override Node Main(Mob mob) {
        return Bt.Priority(
            Bt.When(() => GuardRules.IsHurt(mob), Bt.Run(() => mob.LookAround())),
            Bt.Run(() => mob.LookAround())
        );
    }
}
