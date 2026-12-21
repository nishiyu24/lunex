package com.nishiyu.lunex.script.lang.types;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 例外の型（PC-6g）。.NET の例外の階層のうち、Lunex の実行時の誤りに当たるものと、スクリプトからよく投げるもの。
 * 型は {@link Type.Opaque} の親子として宣言するので、{@code is}・{@code switch}・代入・{@code List<Exception>} はほかの型と同じ規則で働く。
 * 読める項目は {@code Message} と {@code InnerException} だけ。{@code new} の引数の形と既定の {@code Message} は .NET と同じ。
 */
public final class Exceptions {

    /** すべての例外の型の親。 */
    public static final String ROOT = "Exception";

    /** {@code new} の引数の役割。 */
    public enum Role { MESSAGE, PARAM_NAME, INNER }

    /**
     * @param parent  親の型（{@link #ROOT} なら null）
     * @param message {@code new T()} の {@code Message}（.NET の英語の文）
     */
    private record Info(String parent, String message) {
    }

    private static final Map<String, Info> TYPES = new LinkedHashMap<>();

    private static void type(String name, String parent, String message) {
        TYPES.put(name, new Info(parent, message));
    }

    static {
        type(ROOT, null, "Exception of type 'System.Exception' was thrown.");
        type("SystemException", ROOT, "System error.");
        type("ArithmeticException", "SystemException", "Overflow or underflow in the arithmetic operation.");
        type("DivideByZeroException", "ArithmeticException", "Attempted to divide by zero.");
        type("OverflowException", "ArithmeticException", "Arithmetic operation resulted in an overflow.");
        type("ArgumentException", "SystemException", "Value does not fall within the expected range.");
        type("ArgumentNullException", "ArgumentException", "Value cannot be null.");
        type("ArgumentOutOfRangeException", "ArgumentException", "Specified argument was out of the range of valid values.");
        type("FormatException", "SystemException", "One of the identified items was in an invalid format.");
        type("IndexOutOfRangeException", "SystemException", "Index was outside the bounds of the array.");
        type("InvalidCastException", "SystemException", "Specified cast is not valid.");
        type("InvalidOperationException", "SystemException", "Operation is not valid due to the current state of the object.");
        type("KeyNotFoundException", "SystemException", "The given key was not present in the dictionary.");
        type("NullReferenceException", "SystemException", "Object reference not set to an instance of an object.");
        type("NotImplementedException", "SystemException", "The method or operation is not implemented.");
        type("NotSupportedException", "SystemException", "Specified method is not supported.");
        type("TimeoutException", "SystemException", "The operation has timed out.");
        type("OperationCanceledException", "SystemException", "The operation was canceled.");
        type("TaskCanceledException", "OperationCanceledException", "A task was canceled.");
    }

    private Exceptions() {
    }

    /** 標準の型として宣言する。 */
    static void install(Declarations.Builder b) {
        TYPES.forEach((name, i) -> b.opaque(name, i.parent()));
        b.typeMember(ROOT, "Message", "string");
        b.typeMember(ROOT, "InnerException", "Exception?");
    }

    public static List<String> names() {
        return List.copyOf(TYPES.keySet());
    }

    /** 例外の型か（null になりうる型は含まない）。 */
    public static boolean isException(Type t) {
        return t instanceof Type.Opaque o && !o.isNamespace() && TYPES.containsKey(o.name());
    }

    /**
     * 実行時の例外の型 {@code type} が {@code target} の値か。{@code type} が表にない名前（C# の {@code RuntimeBinderException} に当たる
     * dynamic の誤り）なら、{@code Exception} の値としてだけ扱う。
     */
    public static boolean isA(String type, String target) {
        if (target.equals(ROOT)) return true;
        for (String t = type; t != null; ) {
            if (t.equals(target)) return true;
            Info i = TYPES.get(t);
            t = i == null ? null : i.parent();
        }
        return false;
    }

    /** {@code new} の呼び方ごとの引数の役割（.NET の構築子と同じ並び）。 */
    public static List<List<Role>> constructors(String type) {
        List<List<Role>> out = new ArrayList<>();
        out.add(List.of());
        switch (type) {
            case "ArgumentException" -> {
                out.add(List.of(Role.MESSAGE));
                out.add(List.of(Role.MESSAGE, Role.INNER));
                out.add(List.of(Role.MESSAGE, Role.PARAM_NAME));
                out.add(List.of(Role.MESSAGE, Role.PARAM_NAME, Role.INNER));
            }
            case "ArgumentNullException", "ArgumentOutOfRangeException" -> {
                out.add(List.of(Role.PARAM_NAME));
                out.add(List.of(Role.MESSAGE, Role.INNER));
                out.add(List.of(Role.PARAM_NAME, Role.MESSAGE));
            }
            default -> {
                out.add(List.of(Role.MESSAGE));
                out.add(List.of(Role.MESSAGE, Role.INNER));
            }
        }
        return out;
    }

    /** {@code new} の呼び方（引数の名前と型は .NET と同じ）。 */
    public static Type.Overloads signatures(Type.Opaque type, Type.Opaque root) {
        List<Type.Function> out = new ArrayList<>();
        for (List<Role> roles : constructors(type.name())) {
            List<Type.Param> params = new ArrayList<>();
            for (Role r : roles) {
                params.add(switch (r) {
                    case MESSAGE -> new Type.Param("message", Types.nullable(Types.STRING), false, false);
                    case PARAM_NAME -> new Type.Param("paramName", Types.nullable(Types.STRING), false, false);
                    case INNER -> new Type.Param(type.name().equals("NotImplementedException") ? "inner" : "innerException",
                            Types.nullable(root), false, false);
                });
            }
            out.add(new Type.Function(List.of(), params, type, true));
        }
        return new Type.Overloads(out);
    }

    /** 選んだ呼び方の引数の役割（{@link #signatures} の 1 つから）。 */
    public static List<Role> roles(Type.Function constructor) {
        return constructor.params().stream().map(p -> switch (p.name()) {
            case "message" -> Role.MESSAGE;
            case "paramName" -> Role.PARAM_NAME;
            default -> Role.INNER;
        }).toList();
    }

    /**
     * {@code Message}（.NET と同じ）。文を省くか null なら型ごとの既定の文、引数の名前があれば {@code (Parameter 'x')} を付ける。
     *
     * @param given {@code message} の引数を書いた（null を渡した場合を含む）
     */
    public static String message(String type, boolean given, String message, String paramName) {
        String m = message != null ? message
                : given && type.equals("SystemException") ? "Exception of type 'System.SystemException' was thrown."
                : TYPES.get(type).message();
        return paramName == null || paramName.isEmpty() ? m : m + " (Parameter '" + paramName + "')";
    }
}
