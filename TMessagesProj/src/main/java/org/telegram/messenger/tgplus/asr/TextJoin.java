package org.telegram.messenger.tgplus.asr;

/** Joins recognized pieces of text: a space between them, except between two CJK characters (Chinese, Japanese) or
 *  next to a line break. */
public final class TextJoin {

    private TextJoin() {}

    /** {@code more} after {@code text}. */
    public static void append(StringBuilder text, String more) {
        if (more == null || more.isEmpty()) return;
        if (text.length() > 0 && !joinsWithoutSpace(text.charAt(text.length() - 1), more.charAt(0))
            && !Character.isWhitespace(text.charAt(text.length() - 1)) && !Character.isWhitespace(more.charAt(0))) {
            text.append(' '); // none after a paragraph break ("\n\n")
        }
        text.append(more);
    }

    /** No space between {@code a} and {@code b}: both are CJK (ideographs, kana, CJK punctuation). */
    public static boolean joinsWithoutSpace(char a, char b) {
        return isCjk(a) && isCjk(b);
    }

    private static boolean isCjk(char c) {
        final Character.UnicodeBlock b = Character.UnicodeBlock.of(c);
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
            || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
            || b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
            || b == Character.UnicodeBlock.HIRAGANA
            || b == Character.UnicodeBlock.KATAKANA
            || b == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }
}
