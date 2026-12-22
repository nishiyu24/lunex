// GameTest 用の補助クラス（PC-7b）。自作ブロックのラベルも付けられる（PC-7c）。lib/ のファイルは AI の定義にならず、同じ名前空間の定義（library_user.cs）から使う。
public static class GuardRules {
    [Block("{mob} が弱っている")]
    public static bool IsHurt(Mob mob) => mob.Health < 1;
}
