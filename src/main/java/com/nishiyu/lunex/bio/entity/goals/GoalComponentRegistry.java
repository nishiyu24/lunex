package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Args;
import org.jetbrains.annotations.Nullable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.util.*;

/**
 * Goal 部品（条件・アクション）の登録簿。{@link GoalConditions} / {@link GoalActions} の注釈付きフィールドを自動収集する。
 * <p>
 * 引数は注釈の {@code args}（{@code "型:名前"}）で宣言し、省略可能な引数は {@code defaults}（{@code "名前=値"}）で既定値を持つ。
 * 既定値の無い引数は必須で、欠けた定義は構築時に {@link #problemOf} で検出する（決定 LH）。
 */
public class GoalComponentRegistry {

    public enum Kind {CONDITION, ACTION}

    /** 引数 1 つの宣言。{@code defaultValue} が null なら必須。 */
    public record ArgSpec(String type, String name, @Nullable Object defaultValue) {
    }

    private record Entry(Object component, List<ArgSpec> args, String[] argDefs, String[] requiredTraits,
                         String desc, String descEn) {
    }

    private static final Map<String, Entry> CONDITIONS = new HashMap<>();
    private static final Map<String, Entry> ACTIONS = new HashMap<>();

    static {
        registerComponents(GoalConditions.class);
        registerComponents(GoalActions.class);
    }

    private static void registerComponents(Class<?> clazz) {
        for (Field field : clazz.getDeclaredFields()) {
            try {
                if (field.isAnnotationPresent(GoalConditionDef.class)) {
                    GoalConditionDef ann = field.getAnnotation(GoalConditionDef.class);
                    CONDITIONS.put(ann.value(), new Entry(field.get(null), parseArgs(ann.value(), ann.args(), ann.defaults()),
                            ann.args(), ann.requiredTraits(), ann.desc(), ann.descEn()));
                } else if (field.isAnnotationPresent(GoalActionDef.class)) {
                    GoalActionDef ann = field.getAnnotation(GoalActionDef.class);
                    ACTIONS.put(ann.value(), new Entry(field.get(null), parseArgs(ann.value(), ann.args(), ann.defaults()),
                            ann.args(), ann.requiredTraits(), ann.desc(), ann.descEn()));
                }
            } catch (IllegalAccessException e) {
                Lunex.LOGGER.error("Failed to register", e);
            }
        }
    }

    static List<ArgSpec> parseArgs(String component, String[] argDefs, String[] defaults) {
        Map<String, String> defaultText = new HashMap<>();
        for (String d : defaults) {
            int eq = d.indexOf('=');
            if (eq <= 0) throw new IllegalStateException(component + ": 既定値の書式が不正: " + d);
            defaultText.put(d.substring(0, eq), d.substring(eq + 1));
        }
        List<ArgSpec> out = new ArrayList<>();
        for (String def : argDefs) {
            int colon = def.indexOf(':');
            String type = colon < 0 ? "str" : def.substring(0, colon);
            String name = colon < 0 ? def : def.substring(colon + 1);
            String text = defaultText.remove(name);
            Object value = text == null ? null : switch (type) {
                case "num" -> Double.parseDouble(text);
                case "bool" -> Boolean.parseBoolean(text);
                default -> text;
            };
            out.add(new ArgSpec(type, name, value));
        }
        if (!defaultText.isEmpty()) {
            throw new IllegalStateException(component + ": 宣言されていない引数の既定値: " + defaultText.keySet());
        }
        return List.copyOf(out);
    }

    private static Map<String, Entry> table(Kind kind) {
        return kind == Kind.CONDITION ? CONDITIONS : ACTIONS;
    }

    public static boolean exists(Kind kind, String type) {
        return table(kind).containsKey(type);
    }

    @Nullable
    public static ActionComponent getAction(String type) {
        Entry e = ACTIONS.get(type);
        return e == null ? null : (ActionComponent) e.component();
    }

    @Nullable
    public static ConditionComponent getCondition(String type) {
        Entry e = CONDITIONS.get(type);
        return e == null ? null : (ConditionComponent) e.component();
    }

    public static List<ArgSpec> getArgSpecs(Kind kind, String type) {
        Entry e = table(kind).get(type);
        return e == null ? List.of() : e.args();
    }

    @Nullable
    public static ArgSpec argSpec(Kind kind, String type, String name) {
        for (ArgSpec a : getArgSpecs(kind, type)) if (a.name().equals(name)) return a;
        return null;
    }

    /**
     * 未登録の部品名・必須引数の欠落を検出する（決定 LH）。妥当なら空。
     */
    public static Optional<String> problemOf(Args args) {
        Kind kind = args.kind();
        if (kind == null) return Optional.of("部品の種別が不明: " + args.type());
        String label = kind == Kind.CONDITION ? "条件" : "アクション";
        if (args.type().isEmpty()) return Optional.of(label + "部品に type がない");
        Entry e = table(kind).get(args.type());
        if (e == null) return Optional.of("未登録の" + label + "部品: " + args.type());
        for (ArgSpec a : e.args()) {
            if (a.defaultValue() == null && !args.has(a.name())) {
                return Optional.of(args.type() + ": 必須引数 " + a.name() + " がない");
            }
        }
        return Optional.empty();
    }

    // 以下はエディタカタログ（LocalWebSocketServer）・Lua DSL 生成（CustomGoalAPI）向けの従来の取得口

    public static String[] getActionArgs(String type) {
        Entry e = ACTIONS.get(type);
        return e == null ? new String[0] : e.argDefs();
    }

    public static String[] getConditionArgs(String type) {
        Entry e = CONDITIONS.get(type);
        return e == null ? new String[0] : e.argDefs();
    }

    public static String[] getRequiredTraits(Kind kind, String type) {
        Entry e = table(kind).get(type);
        return e == null ? new String[0] : e.requiredTraits();
    }

    public static String[] getActionRequiredTraits(String type) {
        return getRequiredTraits(Kind.ACTION, type);
    }

    public static String[] getConditionRequiredTraits(String type) {
        return getRequiredTraits(Kind.CONDITION, type);
    }

    public static String getActionDesc(String type) {
        Entry e = ACTIONS.get(type);
        return e == null ? "" : e.desc();
    }

    public static String getActionDescEn(String type) {
        Entry e = ACTIONS.get(type);
        return e == null ? "" : e.descEn();
    }

    public static String getConditionDesc(String type) {
        Entry e = CONDITIONS.get(type);
        return e == null ? "" : e.desc();
    }

    public static String getConditionDescEn(String type) {
        Entry e = CONDITIONS.get(type);
        return e == null ? "" : e.descEn();
    }

    public static Set<String> getActionKeys() {
        return Collections.unmodifiableSet(ACTIONS.keySet());
    }

    public static Set<String> getConditionKeys() {
        return Collections.unmodifiableSet(CONDITIONS.keySet());
    }

    @FunctionalInterface
    public interface ConditionComponent {
        boolean test(CustomBioMobEntity mob, Map<String, Object> blackboard, Args args);
    }

    @FunctionalInterface
    public interface ActionComponent {
        void execute(CustomBioMobEntity mob, Map<String, Object> blackboard, Args args);
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface GoalActionDef {
        String value();

        String desc() default "";

        String descEn() default ""; // 英語用の説明文を追加

        String[] args() default {};

        /** 省略可能な引数の既定値（{@code "名前=値"}）。ここに無い引数は必須。 */
        String[] defaults() default {};

        String[] requiredTraits() default {};
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface GoalConditionDef {
        String value();

        String desc() default "";

        String descEn() default ""; // 英語用の説明文を追加

        String[] args() default {};

        /** 省略可能な引数の既定値（{@code "名前=値"}）。ここに無い引数は必須。 */
        String[] defaults() default {};

        String[] requiredTraits() default {};
    }
}
