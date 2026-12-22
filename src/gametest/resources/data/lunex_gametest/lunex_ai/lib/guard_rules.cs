// GameTest 用の補助クラス（PC-7b）。lib/ のファイルは AI の定義にならず、同じ名前空間の定義（library_user.cs）から使う。
public static class GuardRules {
    public static bool IsHurt(Mob mob) => mob.Health < 1;
}
