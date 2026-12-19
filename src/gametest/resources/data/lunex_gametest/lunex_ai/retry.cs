// GameTest 用の共有 AI（PE-6）。届かない位置（空気）を掘ろうとして、すぐに失敗し続ける。
// 失敗した行動が再試行の時刻を予約しなかったとき、次の tick にはまた試すこと（二度と試さなくなる不具合の回帰試験）
public class Retry : AiScript {
    public override Node Main(Mob mob) {
        return bt.priority(
            bt.named("dig", bt.run(() => mob.mine({ x: 0, y: -1000, z: 0 }))),
            bt.named("idle", bt.run(() => mob.lookAround()))
        );
    }
}
