package com.nishiyu.lunex.script.lang;

import java.util.List;
import java.util.Locale;

import static com.nishiyu.lunex.script.lang.Diagnostic.Severity.ERROR;

/**
 * 診断の種類と日英の文言。ID（{@link #id()}）は列挙名の小文字で、保存・試験・エディタの照合に使う。
 * 文言の {@code {0}}・{@code {1}}… は {@link Diagnostic#args()} で埋める。
 */
public enum DiagCode {

    // ---- 字句 ----
    UNEXPECTED_CHAR(ERROR, "使えない文字 {0} があります", "Unexpected character {0}"),
    UNTERMINATED_STRING(ERROR, "文字列が閉じていません（\" がありません）", "Unterminated string literal"),
    UNTERMINATED_COMMENT(ERROR, "コメントが閉じていません（*/ がありません）", "Unterminated comment"),
    INVALID_ESCAPE(ERROR, "文字列のエスケープ {0} は使えません", "Invalid escape sequence {0}"),
    INVALID_NUMBER(ERROR, "数値 {0} を読めません", "Invalid number {0}"),
    DOUBLE_OUT_OF_RANGE(ERROR, "数 {0} は double の範囲を超えています", "The number {0} is outside the double range"),
    CONSTANT_OVERFLOW(ERROR, "定数の計算が int の範囲を超えます", "The constant expression overflows int"),
    CONSTANT_DIVISION_BY_ZERO(ERROR, "定数の 0 で割っています", "Division by the constant zero"),
    CONSTANT_CONVERSION(ERROR, "定数 {0} は {1} にできません（範囲の外）", "The constant {0} cannot be converted to {1} (out of range)"),
    DUPLICATE_CASE(ERROR, "case {0} は同じ switch にもうあります", "The case label {0} already occurs in this switch"),
    EMBEDDED_DECLARATION(ERROR, "if・ループの本体に宣言だけは書けません。{ } で囲みます",
            "A declaration cannot be the body of an if or a loop; wrap it in { }"),
    INT_OUT_OF_RANGE(ERROR, "整数 {0} は int の範囲（-2147483648〜2147483647）を超えています。小数にするなら .0 を付けます",
            "Integer {0} is outside the int range (-2147483648 to 2147483647); add .0 to make it a double"),

    // ---- 構文 ----
    EXPECTED(ERROR, "{0} が必要です（{1} があります）", "Expected {0} but found {1}"),
    UNEXPECTED_TOKEN(ERROR, "ここに {0} は置けません", "Unexpected {0}"),
    RESERVED_WORD(ERROR, "{0} は予約語なので名前に使えません", "{0} is a reserved word and cannot be used as a name"),
    INVALID_ASSIGNMENT_TARGET(ERROR, "代入できるのは変数・プロパティ・添字だけです",
            "Only variables, properties and indexes can be assigned to"),
    INVALID_EXPRESSION_STATEMENT(ERROR, "この式だけでは文になりません（文にできるのは代入・呼び出し・++・--・await・new）",
            "Only assignment, call, increment, decrement, await and new expressions can be used as a statement"),
    MISSING_INITIALIZER(ERROR, "{0} には初期値が必要です（値がないことは null で表します）",
            "{0} needs an initial value (use null for no value)"),
    MIXED_LAMBDA_PARAMETERS(ERROR, "ラムダの引数は、全部に型を書くか、全部省くかのどちらかにしてください",
            "Lambda parameters must either all have types or all omit them"),
    BREAK_OUTSIDE_LOOP(ERROR, "break はループか switch の中でだけ使えます", "break can only be used inside a loop or switch"),
    CONTINUE_OUTSIDE_LOOP(ERROR, "continue はループの中でだけ使えます", "continue can only be used inside a loop"),
    RETURN_OUTSIDE_FUNCTION(ERROR, "return は関数の中でだけ使えます", "return can only be used inside a function"),
    AWAIT_OUTSIDE_ASYNC(ERROR, "await は async の関数の中でだけ使えます", "await can only be used inside an async function"),
    // PC-6g: 例外
    TRY_WITHOUT_CATCH(ERROR, "try には catch か finally が必要です", "A try block needs a catch or finally"),
    THROW_PLACE(ERROR, "式の中の throw は、?? の右・?: の枝・=> の後にだけ書けます",
            "A throw expression can only be used to the right of ??, in a branch of ?:, or after =>"),
    RETHROW_OUTSIDE_CATCH(ERROR, "throw; は catch の中でだけ使えます（新しく投げるなら throw new 例外(…);）",
            "throw; can only be used inside a catch block (use throw new …; to throw a new exception)"),
    RETHROW_IN_FINALLY(ERROR, "catch の中の finally では throw; を使えません", "throw; cannot be used in a finally block nested in a catch block"),
    JUMP_OUT_OF_FINALLY(ERROR, "{0} で finally の外へは出られません", "Control cannot leave a finally block with {0}"),
    AWAIT_IN_FILTER(ERROR, "catch の when の条件では await を使えません", "await cannot be used in the when condition of a catch clause"),
    NOT_AN_EXCEPTION(ERROR, "{0} は例外の型（Exception とその派生）ではありません", "{0} is not an exception type (Exception or a type derived from it)"),
    CATCH_UNREACHABLE(ERROR, "前の catch が {0} をすべて受けるので、この catch は使われません", "A previous catch clause already catches every {0}"),
    GENERAL_CATCH_ORDER(ERROR, "型のない catch は最後に書きます", "A catch clause without a type must be the last one"),
    DUPLICATE_DEFAULT(ERROR, "switch に default が 2 つあります", "A switch can have only one default label"),
    DUPLICATE_PARAMETER(ERROR, "引数 {0} が重複しています", "Duplicate parameter {0}"),
    REQUIRED_AFTER_OPTIONAL(ERROR, "省略できる引数の後に、省略できない引数 {0} は置けません",
            "Required parameter {0} cannot follow an optional parameter"),
    TOO_DEEP(ERROR, "入れ子が深すぎます（上限 {0}）", "Nesting is too deep (limit {0})"),
    SOURCE_TOO_LARGE(ERROR, "ソースが大きすぎます（上限 {0} 文字）", "Source is too large (limit {0} characters)"),
    TOO_MANY_NODES(ERROR, "プログラムが大きすぎます（構文木の上限 {0}）", "Program is too large (limit {0} syntax nodes)"),

    // ---- 未対応の構文（v1 の対象外。黙って読み飛ばさない） ----
    UNSUPPORTED_CLASS(ERROR, "{0} は使えません（書けるクラスはプログラムの外枠の 1 つだけです）",
            "{0} is not supported (only the one program class can be declared)"),
    UNSUPPORTED_BASE(ERROR, "base は使えません（継承した Wait などは名前だけか this. で呼びます）",
            "base is not supported (use inherited members such as Wait by name or through this.)"),
    PROPERTY_PLACE(ERROR, "プロパティはクラスの中に書きます（メソッドの中では変数を使います）",
            "Properties are declared inside the class, not in a method (use a variable there)"),
    PROPERTY_FORM(ERROR, "プロパティの {0} は使えません（書けるのは { get; set; }・{ get; } と、式のプロパティ => 値; です）",
            "{0} is not supported in a property (write { get; set; }, { get; } or an expression body => value;)"),
    PROPERTY_ACCESSORS(ERROR, "プロパティには get; が 1 つ要ります（{ get; } か { get; set; }）",
            "A property needs exactly one get; and at most one set; ({ get; } or { get; set; })"),
    UNSUPPORTED_MODULE(ERROR, "{0} はここでは使えません。using はファイルの先頭に書きます（API は using なしでも使えます）",
            "{0} is not allowed here; write using directives at the top of the file (APIs are available without them)"),
    UNSUPPORTED_USING(ERROR, "この using の書き方は使えません（using 名前空間; だけ書けます）",
            "This form of using is not supported (only using Namespace;)"),
    INTERPOLATION_BRACE(ERROR, "補間文字列の中の } は }} と書きます", "A '}' in an interpolated string must be doubled as '}}'"),
    INTERPOLATION_CONDITIONAL(ERROR, "補間文字列の中の ?: は括弧で囲みます（$\"{(a ? b : c)}\"）。括弧の外の : は書式の始まりです",
            "Put ?: in parentheses inside an interpolated string ($\"{(a ? b : c)}\"); a ':' outside parentheses starts a format"),
    UNSUPPORTED_ARRAY_CREATION(ERROR, "new T[n]・new T[] { … } は使えません。コレクション式 [ … ] を型のある変数に入れます",
            "new T[n] and new T[] { … } are not supported; assign a collection expression [ … ] to a typed variable"),
    UNSUPPORTED_SPREAD(ERROR, "展開 .. は使えません", "The spread element .. is not supported"),
    UNSUPPORTED_GENERATOR(ERROR, "yield は使えません", "yield is not supported"),
    UNSUPPORTED_LABEL(ERROR, "ラベルと goto は使えません", "Labels and goto are not supported"),
    UNSUPPORTED_COMMA(ERROR, "for の初期化・更新にカンマで式を並べることはできません。1 つにするか、ループの中で書きます",
            "Comma-separated expressions in a for loop are not supported; use one expression"),
    UNSUPPORTED_OPERATOR(ERROR, "演算子 {0} は使えません", "The {0} operator is not supported"),
    UNSUPPORTED_KEYWORD(ERROR, "{0} は使えません", "{0} is not supported"),
    UNSUPPORTED_NUMERIC_TYPE(ERROR, "{0} 型はありません。整数は int、小数は double を使います",
            "There is no {0} type; use int for integers and double for fractions"),
    UNSUPPORTED_IDENTIFIER_ESCAPE(ERROR, "名前の中の \\u エスケープは使えません", "Unicode escapes in names are not supported"),
    UNSUPPORTED_TYPE_SYNTAX(ERROR, "型の書き方 {0} は使えません", "{0} is not supported in types"),

    // ---- プログラムの形 ----
    TOP_LEVEL_STATEMENT(ERROR, "クラスの外に書けるのは using だけです。フィールドとメソッドはクラスの中に書きます",
            "Only using directives can appear outside the class; declare fields and methods inside it"),
    MISSING_CLASS(ERROR, "プログラムのクラスがありません。{0} と書いてください", "The program class is missing; declare {0}"),
    MULTIPLE_CLASSES(ERROR, "クラスは 1 つのファイルに 1 つだけ書けます", "Only one class can be declared in a file"),
    // PC-7: 補助クラス（ほかのファイルの public static class）
    LIBRARY_SHAPE(ERROR, "補助クラスは public static class {0} { … } と書きます（基底クラスは書けません）",
            "A helper class must be declared public static class {0} { … } without a base class"),
    LIBRARY_NAME(ERROR, "補助クラスの名前 {0} がファイルの名前 {1} と違います。同じにします",
            "The helper class {0} must have the same name as its file ({1})"),
    LIBRARY_DUPLICATE(ERROR, "補助クラス {0} が 2 つのファイルにあります（{1} と {2}）。どちらかの名前を変えます",
            "The helper class {0} is declared in two files ({1} and {2}); rename one of them"),
    LIBRARY_ERRORS(ERROR, "使っている補助クラスに誤りがあります（{0}）。そのファイルを直します",
            "A helper class used here has an error ({0}); fix that file"),
    LIBRARY_MEMBER(ERROR, "{0} は補助クラスに書けません（書けるのは static のメソッド、const、enum、record だけです）",
            "{0} cannot be declared in a helper class (only static methods, constants, enums and records are allowed)"),
    LIBRARY_INHERITED(ERROR, "{0} はプログラムの基底クラスのメンバーなので、補助クラスからは使えません。呼ぶ側で使うか、値を引数で渡します",
            "{0} is a member of the program's base class and cannot be used in a helper class; use it in the calling program or pass the value as a parameter"),
    LIBRARY_WAIT(ERROR, "補助クラスでは Wait の代わりに Server.Wait を使います（Wait はプログラムの基底クラスのメンバーです）",
            "Use Server.Wait instead of Wait in a helper class (Wait is a member of the program's base class)"),
    USING_AFTER_CLASS(ERROR, "using はクラスより前に書きます", "using directives must come before the class"),
    UNKNOWN_NAMESPACE(ERROR, "名前空間 {0} はありません（使えるのは {1}）", "Unknown namespace {0} (available: {1})"),
    CLASS_MEMBER(ERROR, "クラスに書けるのはフィールド・プロパティ・メソッド・enum・record だけです。処理はメソッドの中に書きます",
            "A class can only contain fields, properties, methods, enums and records; put statements inside a method"),
    MISSING_BASE(ERROR, "このプログラムのクラスは {0} を継承します（class 名前 : {0}）",
            "This program's class must derive from {0} (class Name : {0})"),
    WRONG_BASE(ERROR, "基底のクラスは {0} です（{1} は継承できません）", "The base class must be {0} ({1} cannot be inherited)"),
    MISSING_MAIN(ERROR, "Main がありません。{0} を書いてください", "Main is missing; declare {0}"),
    MAIN_SIGNATURE(ERROR, "Main の形が違います。{0} にしてください", "Main must be declared as {0}"),
    MAIN_MODIFIERS(ERROR, "Main には public override を付けます（{0}）", "Main must be declared public override ({0})"),
    DUPLICATE_MODIFIER(ERROR, "修飾子 {0} が重なっています", "Duplicate modifier {0}"),
    MODIFIER_NOT_ALLOWED(ERROR, "修飾子 {0} はここでは使えません", "The modifier {0} is not allowed here"),
    OVERRIDE_NOTHING(ERROR, "override できるのは Main だけです", "Only Main can be overridden"),
    STATIC_FIELD(ERROR, "共有 AI では static のフィールド・プロパティを使えません（C# では全部の個体で共有されますが、共有 AI の値は個体ごとです）。static を外すか、定数なら const にします",
            "static fields and properties are not supported in a shared AI (C# would share them between all mobs, but each mob has its own values); remove static, or use const for constants"),
    STATIC_INITIALIZER_EFFECT(ERROR, "static の初期値から、プログラムの外に働く {0} は呼べません（C# では static の初期値がいつ動くか決まりません）。Main の中で代入します",
            "A static initializer cannot call {0}, which acts outside the program (C# does not define when static initializers run); assign the value in Main"),
    INSTANCE_FROM_STATIC(ERROR, "static のメソッド・プロパティから {0} は使えません（インスタンスのメンバーです）",
            "{0} cannot be used in a static method or property (it is an instance member)"),
    THIS_STATIC_MEMBER(ERROR, "{0} はインスタンスのメンバーではないので、this. を付けずに書きます",
            "{0} is not an instance member; write it without this."),
    THIS_VALUE(ERROR, "クラス自身を値として使う this は書けません（this.名前 と書いてメンバーを使います。record のメソッドの中では値として使えます）",
            "this cannot be used as a value of the program class (use this.Name for a member; inside a record method it is the record)"),
    FIELD_INITIALIZER_INSTANCE(ERROR, "フィールドの初期値から {0} は使えません（インスタンスのメンバーです）。Main の中で代入します",
            "{0} cannot be used in a field initializer (it is an instance member); assign it in Main"),
    FIELD_NEEDS_INITIALIZER(ERROR, "{0} には初期値が必要です（{1} には既定値がありません。値がないことは {1}? と null で表します）",
            "{0} needs an initial value ({1} has no default; use {1}? and null for no value)"),
    VAR_FIELD(ERROR, "フィールドには var を使えません。型を書きます", "Fields cannot be declared with var; write the type"),
    ASSIGN_TO_ITERATION_VARIABLE(ERROR, "foreach の変数 {0} には代入できません", "Cannot assign to the foreach variable {0}"),
    ASSIGN_TO_READONLY(ERROR, "readonly のフィールド {0} には初期値でしか値を入れられません",
            "The readonly field {0} can only be set by its initializer"),
    PROPERTY_READ_ONLY(ERROR, "プロパティ {0} には代入できません（set; がありません）",
            "The property {0} cannot be assigned (it has no set;)"),
    PROPERTY_OUT(ERROR, "プロパティ {0} は out に渡せません。変数で受けてから代入します",
            "The property {0} cannot be passed as out; receive the value in a variable and assign it"),
    ACCESSOR_ACCESS(ERROR, "{0} の修飾子は、get と set の両方があるプロパティの片方にだけ付けられ、プロパティより狭くします（public int X { get; private set; }）",
            "The modifier on {0} is only allowed on one accessor of a property with both get and set, and must be more restrictive than the property (public int X { get; private set; })"),

    // ---- 名前と範囲 ----
    UNDECLARED(ERROR, "{0} は宣言されていません", "{0} is not declared"),
    USE_BEFORE_DECLARATION(ERROR, "{0} を宣言より前に使っています", "{0} is used before its declaration"),
    DUPLICATE_DECLARATION(ERROR, "{0} は同じ範囲で宣言済みです", "{0} is already declared in this scope"),
    SHADOWED(ERROR, "{0} は外側で宣言済みです。別の名前にしてください",
            "{0} is already declared in an enclosing scope; use a different name"),
    ASSIGN_TO_CONST(ERROR, "{0} は変更できません（const・関数・API の名前）",
            "{0} cannot be changed (it is a constant, a function or an API name)"),
    ASSIGN_TO_UNDECLARED(ERROR, "宣言していない {0} に代入しています。型名か var で宣言してください",
            "Assignment to undeclared {0}; declare it with a type or var"),

    // ---- 型 ----
    TYPE_MISMATCH(ERROR, "{0} 型の値は {1} 型にできません", "Type {0} is not assignable to type {1}"),
    NARROWING_CONVERSION(ERROR, "double は int に自動では変換できません。(int) を付けると小数点以下を切り捨てます",
            "double cannot be converted to int implicitly; use (int) to truncate"),
    INVALID_CAST(ERROR, "{0} 型は {1} に変換できません", "Type {0} cannot be converted to {1}"),
    CONDITION_NOT_BOOLEAN(ERROR, "条件は bool 型にしてください（{0} 型です）。null かどうかは != null で確かめます",
            "Conditions must be bool (got {0}); compare with != null to test for null"),
    NO_OVERLAP(ERROR, "{0} 型と {1} 型は == で比べられません", "Types {0} and {1} cannot be compared with =="),
    OPERATOR_TYPE(ERROR, "演算子 {0} は {1} 型と {2} 型には使えません", "Operator {0} cannot be applied to types {1} and {2}"),
    UNARY_OPERATOR_TYPE(ERROR, "演算子 {0} は {1} 型には使えません", "Operator {0} cannot be applied to type {1}"),
    UNKNOWN_PROPERTY(ERROR, "{1} 型に {0} はありません", "Property {0} does not exist on type {1}"),
    NOT_CALLABLE(ERROR, "{0} 型は呼び出せません", "Type {0} is not callable"),
    ARGUMENT_COUNT(ERROR, "引数は {0} 個です（{1} 個あります）", "Expected {0} arguments, but got {1}"),
    NO_MATCHING_OVERLOAD(ERROR, "{0} のどの呼び方にも合いません", "No form of {0} matches these arguments"),
    ANNOTATION_REQUIRED(ERROR, "{0} の型を決められません。型を書いてください（var や型のないラムダの引数では決まりません）",
            "Cannot infer the type of {0}; write its type (var and untyped lambda parameters need context)"),
    MISSING_RETURN(ERROR, "すべての経路で {0} 型の値を返す必要があります", "Not all code paths return a value of type {0}"),
    VOID_RETURNS_VALUE(ERROR, "値を返さない関数（void・Task）では値を返せません",
            "A function that returns void or Task cannot return a value"),
    VOID_VALUE(ERROR, "void の結果は値として使えません", "The result of a void expression cannot be used as a value"),
    POSSIBLY_NULL(ERROR, "{0} は null の可能性があります。先に != null で確かめるか ?. を使ってください",
            "{0} may be null; check it with != null first or use ?."),
    AWAIT_NOT_TASK(ERROR, "await できるのは Task 型だけです（{0} 型です）", "Only a Task can be awaited (got {0})"),
    ASYNC_RETURN_TYPE(ERROR, "async の関数の戻り値は Task か Task<T> にしてください",
            "The return type of an async function must be Task or Task<T>"),
    UNKNOWN_TYPE(ERROR, "{0} という型はありません", "Unknown type {0}"),
    TYPE_ARGUMENT_COUNT(ERROR, "{0} 型の型引数は {1} 個です", "Type {0} takes {1} type arguments"),
    NOT_ITERABLE(ERROR, "foreach で回せるのは配列・文字列・List・Dictionary・HashSet・Queue・Stack・IEnumerable だけです（{0} 型です）",
            "foreach needs an array, a string, a List, a Dictionary, a HashSet, a Queue, a Stack or an IEnumerable (got {0})"),
    INDEX_TYPE(ERROR, "{0} 型は [] で読めません", "Type {0} cannot be indexed"),
    NOT_CONSTRUCTIBLE(ERROR, "{0} は new で作れません（new で作れるのは List・Dictionary・HashSet・Queue・Stack・StringBuilder・例外と、Pos などの値の型だけです）",
            "{0} cannot be created with new (only List, Dictionary, HashSet, Queue, Stack, StringBuilder, exceptions and record types such as Pos can)"),
    NOT_CONSTANT(ERROR, "const の値は定数（数・文字列・bool と、それらの計算）にしてください",
            "A const value must be a constant (numbers, strings, bools and operations on them)"),
    CONST_TYPE(ERROR, "const にできるのは int・double・bool・char・string と enum だけです（{0} 型です）",
            "Only int, double, bool, char, string and enum values can be const (got {0})"),
    SWITCH_FALLTHROUGH(ERROR, "case の最後は break・return・continue で終えてください（次の case には進めません）",
            "A switch section must end with break, return or continue (control cannot fall through)"),
    OBSERVER_ASSIGN(ERROR, "条件の中では外側の {0} を書き換えられません", "A condition cannot change {0} from an outer scope"),
    OBSERVER_CALL(ERROR, "条件の中では {0} を呼べません（値を読む関数だけが使えます）",
            "A condition cannot call {0}; only functions that read values are allowed"),
    NOT_OBSERVER(ERROR, "{0} は値を読むだけの関数ではないので、条件に渡せません",
            "{0} is not a read-only function, so it cannot be used as a condition"),

    // ---- C# の標準ライブラリ（PC-2） ----
    RECORD_INIT_ONLY(ERROR, "{0} は変更できません（record の項目は new {1}(…) で作るときだけ決まります。変えた値は 値 with { 項目 = … } で新しく作ります）",
            "{0} cannot be changed (record properties are set only when the {1} is created; make a changed copy with value with { Property = … })"),
    COLLECTION_TARGET(ERROR, "コレクション式 [ … ] には渡し先の型（T[]・List<T>・HashSet<T>・IEnumerable<T>）が要ります。型を書いた変数・引数に入れてください",
            "A collection expression [ … ] needs a target type (T[], List<T>, HashSet<T> or IEnumerable<T>); assign it to a typed variable or parameter"),
    DEFAULT_OF_VALUE_TYPE(ERROR, "{0} は {1} 型には使えません（見つからないとき C# は null ではなく 0・false を返すため）。{2} を使います",
            "{0} cannot be used with {1} (C# returns 0 or false instead of null when nothing is found); use {2}"),
    STRING_READ_ONLY(ERROR, "文字列の文字は書き換えられません（{0} は読むだけです）。{0} から新しい文字列を作ります",
            "The characters of a string cannot be changed ({0} is read-only); build a new string from {0} instead"),
    DICTIONARY_KEY(ERROR, "Dictionary の鍵にできるのは int・double・bool・char・string・enum と、それらのタプルだけです（{0} 型です）",
            "Dictionary keys must be int, double, bool, char, string, an enum or a tuple of them ({0} was given)"),

    // ---- 台帳の API の C# の書き方（PC-3） ----
    NAMED_ARGUMENT_ORDER(ERROR, "名前付き引数の後に、名前のない引数は置けません", "A positional argument cannot follow a named argument"),
    NAMED_ARGUMENT_PLACE(ERROR, "名前付き引数（{0}: …）はメソッドの呼び出しの引数にだけ書けます",
            "Named arguments ({0}: …) can only be used in method calls"),
    UNKNOWN_PARAMETER(ERROR, "{1} に {0} という引数はありません", "{1} has no parameter named {0}"),
    DUPLICATE_ARGUMENT(ERROR, "引数 {0} を 2 回渡しています", "The argument {0} is given more than once"),
    MISSING_ARGUMENT(ERROR, "{1} の引数 {0} がありません", "The argument {0} of {1} is missing"),
    EVENT_USAGE(ERROR, "イベント {0} は += と -= でハンドラーを付け外しするときだけ使えます（{0} += (…) => { … };）",
            "The event {0} can only be used to add or remove a handler with += and -= ({0} += (…) => { … };)"),

    // ---- よく使う C#（PC-6） ----
    ENUM_PLACE(ERROR, "enum はプログラムのクラスの中（フィールド・メソッドと同じ所）に書きます",
            "An enum must be declared inside the program class, alongside its fields and methods"),
    ENUM_BASE(ERROR, "enum の値の型は書けません（いつも int です）", "An enum cannot declare its underlying type (it is always int)"),
    ENUM_VALUE(ERROR, "enum の項目の値は int の定数（数と、その計算）にしてください",
            "An enum member value must be an int constant (numbers and operations on them)"),
    ENUM_DUPLICATE_VALUE(ERROR, "{0} の値 {1} は {2} と同じです（項目ごとに違う値にします）",
            "{0} has the value {1}, the same as {2} (give each member its own value)"),
    TYPE_AS_VALUE(ERROR, "{0} は型なので値として使えません（enum なら {0}.項目、record なら new {0}(…) と書きます）",
            "{0} is a type and cannot be used as a value (write {0}.Member for an enum, new {0}(…) for a record)"),
    TYPE_NAME_TAKEN(ERROR, "{0} はすでにある型・API の名前なので、自分の型の名前に使えません",
            "{0} is already the name of a type or an API, so it cannot name your own type"),
    INCONSISTENT_ACCESSIBILITY(ERROR, "{1} の {0} は、それより見える範囲の狭い型 {2} を使っています（{2} を同じ修飾子にするか、{0} を private にします）",
            "{0} uses the type {2}, which is less accessible than the {1} member (give {2} the same modifier or make {0} private)"),

    // ---- パターンと switch 式（PC-6b） ----
    UNSUPPORTED_PATTERN(ERROR, "パターン {0} は使えません（使えるのは定数・型・< などの比較・not・and・or・_）",
            "The {0} pattern is not supported (use constant, type, relational, not, and, or and _ patterns)"),
    PATTERN_TYPE(ERROR, "{0} 型の値は {1} のパターンで調べられません", "A value of type {0} cannot be tested with the pattern {1}"),
    PATTERN_NOT_CONSTANT(ERROR, "パターンの値は定数（数・文字・文字列・bool・null・enum の項目・const）にしてください",
            "A pattern value must be a constant (a number, character, string, bool, null, enum member or const)"),
    RELATIONAL_PATTERN_TYPE(ERROR, "< > <= >= のパターンで調べられるのは int・double・char・enum だけです（{0} 型です）",
            "Relational patterns (< > <= >=) can only test int, double, char and enum values (got {0})"),
    PATTERN_ON_DYNAMIC(ERROR, "dynamic の値は定数・比較のパターンで調べられません。先に int などの型のパターン（d is int n）で調べます",
            "A dynamic value cannot be tested with a constant or relational pattern; test its type first (d is int n)"),
    PATTERN_NAN(ERROR, "NaN はパターンに書けません（NaN かどうかは x != x で確かめます）", "NaN cannot be used in a pattern (test x != x for NaN)"),
    PATTERN_NEVER_MATCHES(ERROR, "このパターンに合う値はありません", "No value can match this pattern"),
    SUBSUMED_PATTERN(ERROR, "このパターンには届きません（前の case・腕がすべての値を扱っています）",
            "This pattern is never reached (earlier cases or arms already handle all its values)"),
    SWITCH_NOT_EXHAUSTIVE(ERROR, "switch 式が {0} などの値を扱っていません。最後に _ => … を足します",
            "The switch expression does not handle values such as {0}; add _ => … at the end"),
    SWITCH_EXPRESSION_TYPE(ERROR, "switch 式の腕の値に共通の型がありません（{0} と {1}）。型をそろえるか、型を書いた変数に入れます",
            "The switch expression arms have no common type ({0} and {1}); make them match or assign the result to a typed variable"),
    PATTERN_VARIABLE_PLACE(ERROR, "パターンの変数 {0} は or の中（switch では not の中も）では宣言できません",
            "The pattern variable {0} cannot be declared inside or (or inside not in a switch)"),
    DISCARD_PLACE(ERROR, "_ だけのパターンは switch 式の腕にだけ書けます（switch 文では default: を使います）",
            "A lone _ pattern can only be a switch expression arm (use default: in a switch statement)"),
    UNASSIGNED(ERROR, "{0} には値が入っていないことがあります（パターンに合わなかった経路・out の呼び出しを通らなかった経路）",
            "{0} may not have been assigned (on a path where the pattern did not match or the call with out did not run)"),
    PATTERN_VARIABLE_CAPTURE(ERROR, "パターン・out var の変数 {0} はローカル関数の中からは使えません（ラムダからは使えます）",
            "The variable {0} (declared by a pattern or out var) cannot be used inside a local function (lambdas can use it)"),

    // ---- LINQ（PC-6c） ----
    NOT_COMPARABLE(ERROR, "{1} は {0} 型の値の大小を比べられません（比べられるのは int・double・char・string・bool・enum とそのタプル、その T?）",
            "{1} cannot compare values of type {0} (only int, double, char, string, bool, enums, tuples of them and their T? can be compared)"),
    LINQ_METHOD_GROUP(ERROR, "{0} はメソッドのまま渡せません（呼び方が要素の型・引数で変わるため）。ラムダで包みます（() => xs.{0}()）",
            "{0} cannot be used as a method group (its overload depends on the element type and arguments); wrap it in a lambda (() => xs.{0}())"),

    // ---- 自分で書く record と with（PC-6d） ----
    RECORD_PLACE(ERROR, "record はプログラムのクラスの中（フィールド・メソッドと同じ所）に書きます",
            "A record must be declared inside the program class, alongside its fields and methods"),
    RECORD_FORM(ERROR, "record に {0} は使えません（書けるのは record 名前(型 項目, …); と、メソッドの本体 { … } だけです）",
            "{0} is not supported for records (write record Name(type Property, …); optionally with a body { … } of methods)"),
    RECORD_MEMBER(ERROR, "record の本体に書けるのはメソッドだけです（項目は record 名前(型 項目, …) の括弧の中に書きます）",
            "A record body can only contain methods (write the properties in the parentheses: record Name(type Property, …))"),
    RECORD_MEMBER_NAME(ERROR, "{0} は record {1} の項目・メソッドの名前に使えません（C# の record がもともと持つ名前か、record 自身の名前です）",
            "{0} cannot name a member of the record {1} (C# records already have it, or it is the record's own name)"),
    INSTANCE_FROM_RECORD(ERROR, "record {1} のメソッドから {0} は使えません（クラスのインスタンスのメンバーです）。引数で受け取ります",
            "{0} cannot be used in a method of the record {1} (it is an instance member of the class); take it as a parameter"),
    INACCESSIBLE_MEMBER(ERROR, "{1}.{0} は private なので、{1} の外からは使えません（public を付けます）",
            "{1}.{0} is private and cannot be used outside {1} (make it public)"),
    RECORD_METHOD_GROUP(ERROR, "record のメソッド {0} は、呼ばずに値として渡せません。ラムダで包みます（() => 値.{0}()）",
            "The record method {0} cannot be used without calling it; wrap it in a lambda (() => value.{0}())"),
    WITH_NOT_RECORD(ERROR, "with は record の値にだけ使えます（{0} は record ではありません）",
            "with can only be used on a record value ({0} is not a record)"),
    CONSTANT_CYCLE(ERROR, "const {0} の値が、自分自身を使って決まっています", "The value of the constant {0} depends on itself"),
    DUPLICATE_INITIALIZER(ERROR, "項目 {0} を 2 回書いています", "The property {0} is set more than once"),

    // ---- タプルと分解（PC-6e） ----
    TUPLE_ELEMENT_NAME(ERROR, "タプルの要素の名前に {0} は使えません（同じ名前が 2 つあるか、ItemN・ToString などタプルが持つ名前です）",
            "{0} cannot name this tuple element (it is used twice, or tuples already have it, like ItemN or ToString)"),
    TUPLE_READ_ONLY(ERROR, "{0} は変更できません（タプルと KeyValuePair の要素は作るときだけ決まります。t = (…) のように新しい値を入れます）",
            "{0} cannot be changed (tuple and KeyValuePair elements are set only when the value is created; assign a new value such as t = (…))"),
    TUPLE_TOO_LARGE(ERROR, "タプルの型が大きすぎます（入れ子を含めた要素の上限 {0}）",
            "The tuple type is too large (limit {0} elements, including nested ones)"),
    NULLABLE_TUPLE(ERROR, "{0} は {1} 型なので、そのままでは使えません（!= null で確かめても {1} のままです）。?? で代わりの値を渡すか、?. で要素を読みます",
            "{0} is of type {1} and cannot be used directly (it stays {1} even after a != null test); give a fallback with ?? or read an element with ?."),
    DECONSTRUCTION_PLACE(ERROR, "ここに分解や変数の宣言は書けません。分解は var (a, b) = 値;・(int a, string b) = 値;・(a, b) = 値; の形で、文として書きます",
            "Deconstruction or a variable declaration is not allowed here; write it as a statement: var (a, b) = value;, (int a, string b) = value; or (a, b) = value;"),
    DECONSTRUCTION_TARGET(ERROR, "{0} には分解した値を入れられません（変数・添字・宣言（int a・var b）・破棄 _ だけ。foreach では宣言と _ だけ）",
            "{0} cannot receive a deconstructed value (only variables, indexes, declarations such as int a or var b, and _; in foreach, only declarations and _)"),
    DECONSTRUCTION_COUNT(ERROR, "{0} 個の値を {1} 個には分解できません", "{0} values cannot be deconstructed into {1}"),
    NOT_DECONSTRUCTIBLE(ERROR, "{0} 型は分解できません（分解できるのはタプル・KeyValuePair・record だけ）",
            "Type {0} cannot be deconstructed (only tuples, KeyValuePair and records can)"),

    // ---- 書式と数の読み取り（PC-6f） ----
    INVALID_FORMAT(ERROR, "書式 \"{0}\" は {1} 型の値に使えません（D・X は int だけ。書式を付けられるのは数だけ）",
            "The format \"{0}\" cannot be used on a value of type {1} (D and X are for int only; only numbers take a format)"),
    UNSUPPORTED_FORMAT(ERROR, "書式 \"{0}\" はありません。使えるのは F・N・P・E・D・X（桁数 0〜99 を付けられます）と G です",
            "The format \"{0}\" is not supported; use F, N, P, E, D or X (optionally with 0 to 99 digits) or G"),
    INVALID_WIDTH(ERROR, "幅には -32767〜32767 の int の定数を書きます（{x,5} は右寄せ、{x,-5} は左寄せ）",
            "The width must be an int constant from -32767 to 32767 ({x,5} aligns right, {x,-5} aligns left)"),
    OUT_ARGUMENT(ERROR, "out は out の引数（int.TryParse の 2 つ目、Queue の TryDequeue など）にだけ書けます",
            "out can only be used for an out parameter (such as the second argument of int.TryParse or the argument of Queue.TryDequeue)"),
    OUT_REQUIRED(ERROR, "引数 {0} には out を付けます（out var n で変数を宣言、out n でいまある変数、out _ で捨てます）",
            "The argument {0} must be passed with out (out var n declares a variable, out n uses an existing one, out _ discards it)"),
    OUT_TARGET(ERROR, "out には変数だけを渡せます（{0} は渡せません）", "Only a variable can be passed with out ({0} cannot)"),
    NOT_A_METHOD_GROUP(ERROR, "{0} は、呼ばずに値として渡せません。ラムダで包みます",
            "{0} cannot be used without calling it; wrap it in a lambda"),
    FORMAT_ARGUMENT(ERROR, "string.Format に {0} の値は渡せません（C# で配列として扱われることがあるため）。$\"{…}\" を使います",
            "string.Format cannot take a value of type {0} (C# may treat it as the argument array); use $\"{…}\" instead"),

    // ---- 小物（PC-6h） ----
    NULL_ARGUMENT(ERROR, "null だけでは {0} のどの呼び方か決まりません（空の文字なら \"\" を書きます）",
            "null alone does not decide which form of {0} to call; write \"\" for empty text"),
    CHAR_LITERAL(ERROR, "'…' の中は 1 文字だけです（char 型）。文字列は \"…\" で書きます",
            "A character literal '…' must contain exactly one character (type char); use \"…\" for strings"),
    UNSUPPORTED_STRING(ERROR, "{0} の文字列は使えません。埋め込みは $\"…\"、そのままの文字は @\"…\" か \"\"\"…\"\"\" に分けて書きます",
            "{0} strings are not supported; use $\"…\" for interpolation, or @\"…\" or \"\"\"…\"\"\" for verbatim text"),
    RAW_STRING_QUOTES(ERROR, "生文字列の終わりに \" が多すぎます。始まりと同じ数の \" で閉じます",
            "Too many quotes at the end of the raw string; close it with the same number of quotes as it starts with"),
    RAW_STRING_EMPTY(ERROR, "複数行の生文字列には、\"\"\" の間に 1 行以上の中身が要ります", "A multi-line raw string needs at least one line between the quotes"),
    RAW_STRING_INDENT(ERROR, "生文字列の行は、閉じる \"\"\" と同じ空白で始めてください", "Each line of a raw string must start with the same white space as the closing quotes"),
    SUPPRESSED_TWICE(ERROR, "! は 1 つだけ付けます", "The ! operator can only be applied once"),
    SUPPRESS_OPERAND(ERROR, "{0} に ! は付けられません", "The ! operator cannot be applied to {0}"),
    INDEX_RANGE_PLACE(ERROR, "{0} は配列・List・文字列の [ ] の中にだけ書けます（xs[^1]・xs[1..3]）", "{0} can only be used inside [ ] of an array, a List or a string (xs[^1], xs[1..3])"),
    INDEX_RANGE_TYPE(ERROR, "{0} 型の [ ] に ^ と .. は使えません（使えるのは配列・List・文字列です）", "^ and .. cannot be used to index type {0} (only arrays, Lists and strings)"),
    RANGE_NEEDS_PARENTHESES(ERROR, "範囲 .. の端の式は括弧で囲みます（xs[i..(i + 2)]）", "Put parentheses around the ends of a range (xs[i..(i + 2)])"),
    RANGE_ASSIGN(ERROR, "範囲 {0} には代入できません（範囲は写しを作ります）", "The range {0} cannot be assigned to (a range makes a copy)"),
    NAMEOF_OPERAND(ERROR, "nameof には名前だけを書けます（nameof(x)・nameof(p.X)）", "nameof needs a name (nameof(x), nameof(p.X))"),
    DEFAULT_NEEDS_TYPE(ERROR, "ここでは default の型が決まりません。default(int) のように型を書きます", "The type of default cannot be determined here; write the type, as in default(int)"),
    DEFAULT_UNAVAILABLE(ERROR, "default({0}) は使えません（null にできない型の要素を持つため）", "default({0}) cannot be used (it contains an element whose type cannot be null)"),
    SET_ELEMENT(ERROR, "HashSet の要素にできるのは int・double・bool・char・string・enum と、それらのタプルだけです（{0} 型です）",
            "HashSet elements must be int, double, bool, char, string, an enum or a tuple of them ({0} was given)"),
    NAMESPACE_REQUIRED(ERROR, "{0} を使うには、先頭に using {1}; が要ります", "{0} needs using {1}; at the top of the program"),
    // PK-2: 自作ブロックの属性
    UNKNOWN_ATTRIBUTE(ERROR, "属性 {0} は使えません（使えるのは [Block(\"ラベル\")] だけです）", "The attribute {0} cannot be used (only [Block(\"label\")])"),
    ATTRIBUTE_PLACE(ERROR, "属性 [Block] を付けられるのは、プログラムのクラスのメソッドだけです（Main・中の関数・record と補助クラスのメソッドには付けられません）",
            "[Block] can only be put on a method of the program class (not on Main, a local function, or a method of a record or helper class)"),
    ATTRIBUTE_REPEATED(ERROR, "属性 {0} は 1 つのメソッドに 1 つだけ付けます", "The attribute {0} can only be applied once to a method"),
    BLOCK_LABEL_LITERAL(ERROR, "[Block] には文字列を 1 つ、そのまま書きます（[Block(\"{target} を攻撃する\")]。連結・補間・const は使えません）",
            "[Block] needs one string literal ([Block(\"attack {target}\")]; no concatenation, interpolation or const)"),
    BLOCK_LABEL_SYNTAX(ERROR, "ラベルの {0} を読めません（引数は {引数の名前}、波括弧そのものは {{ と }} と書きます）",
            "Cannot read {0} in the label (write {parameterName} for a parameter, {{ and }} for braces)"),
    BLOCK_LABEL_TEXT(ERROR, "ラベルには、見せる文字が要ります（改行などの制御文字は書けません）",
            "The label needs some visible text (and no line breaks or other control characters)"),
    BLOCK_LABEL_UNKNOWN(ERROR, "ラベルの {0} は引数にありません（引数: {1}）", "{0} in the label is not a parameter (parameters: {1})"),
    BLOCK_LABEL_MISSING(ERROR, "ラベルに引数 {0} がありません（省けない引数は、ラベルに必ず書きます）",
            "The label does not mention the parameter {0} (required parameters must appear in the label)"),
    BLOCK_LABEL_REPEATED(ERROR, "ラベルに {0} が 2 度あります", "{0} appears twice in the label");

    private final Diagnostic.Severity severity;
    private final String ja;
    private final String en;

    DiagCode(Diagnostic.Severity severity, String ja, String en) {
        this.severity = severity;
        this.ja = ja;
        this.en = en;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public Diagnostic.Severity severity() {
        return severity;
    }

    public String template(Locale locale) {
        return "ja".equals(locale.getLanguage()) ? ja : en;
    }

    /** 引数の数（文言中の {@code {n}} の最大値 + 1）。日英で一致することを試験で確かめる。 */
    public int arity(Locale locale) {
        String t = template(locale);
        int max = -1;
        for (int i = 0; i < 10; i++) if (t.contains("{" + i + "}")) max = i;
        return max + 1;
    }

    public String format(Locale locale, List<String> args) {
        String t = template(locale);
        StringBuilder sb = new StringBuilder(t.length() + 16);
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{' && i + 2 < t.length() && Character.isDigit(t.charAt(i + 1)) && t.charAt(i + 2) == '}') {
                int n = t.charAt(i + 1) - '0';
                sb.append(n < args.size() ? args.get(n) : "?");
                i += 2;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
