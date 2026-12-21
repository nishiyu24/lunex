package com.nishiyu.lunex.script.lang.run;

/** C# の {@code char.IsDigit} など（PC-6h。Unicode の区分で決まる）。試験 {@code CharsMatchDotNetTest} が .NET 10 と 65536 文字すべてを比べる。 */
final class Chars {

    private Chars() {
    }

    /** 文字の区分。Java 21 の表（Unicode 15）になく .NET 10 の表（Unicode 16）にある 8 文字は、ここで補う。 */
    private static int category(char c) {
        return switch (c) {
            case 0x1C89, 0xA7CB, 0xA7CC, 0xA7DA, 0xA7DC -> Character.UPPERCASE_LETTER;
            case 0x1C8A, 0xA7CD, 0xA7DB -> Character.LOWERCASE_LETTER;
            default -> Character.getType(c);
        };
    }

    static boolean isDigit(char c) {
        return category(c) == Character.DECIMAL_DIGIT_NUMBER;
    }

    static boolean isLetter(char c) {
        return switch (category(c)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER,
                 Character.OTHER_LETTER -> true;
            default -> false;
        };
    }

    static boolean isUpper(char c) {
        return category(c) == Character.UPPERCASE_LETTER;
    }

    static boolean isLower(char c) {
        return category(c) == Character.LOWERCASE_LETTER;
    }

    /** 空白の区分・行と段落の区切り・U+0009〜U+000D・U+0085。 */
    static boolean isWhiteSpace(char c) {
        return Character.isSpaceChar(c) || (c >= 0x09 && c <= 0x0D) || c == 0x85;
    }
}
