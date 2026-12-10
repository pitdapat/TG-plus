import org.telegram.messenger.tgplus.asr.TextJoin;

public class TextJoinTest {
    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) TextJoin.append(b, p);
        return b.toString();
    }

    private static void check(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected [" + expected + "] got [" + actual + "]");
    }

    public static void main(String[] args) {
        check("Hello there. How are you?", join("Hello there.", "How are you?"));
        check("\u4e0d\u8981\u95ee\u4f60\u7684\u56fd\u5bb6\u80fd\u4e3a\u4f60\u505a\u4ec0\u4e48\uff0c\u800c\u8981\u95ee\u4f60\u80fd\u4e3a\u4f60\u7684\u56fd\u5bb6\u505a\u4ec0\u4e48", join("\u4e0d\u8981\u95ee\u4f60\u7684\u56fd\u5bb6\u80fd\u4e3a\u4f60\u505a\u4ec0\u4e48\uff0c", "\u800c\u8981\u95ee\u4f60\u80fd\u4e3a\u4f60\u7684\u56fd\u5bb6\u505a\u4ec0\u4e48"));
        check("\u6211\u5728\u7528 Telegram", join("\u6211\u5728\u7528", "Telegram"));
        check("OK \u597d\u7684", join("OK", "\u597d\u7684"));
        check("\u3053\u3093\u306b\u3061\u306f\u4e16\u754c", join("\u3053\u3093\u306b\u3061\u306f", "\u4e16\u754c"));
        check("one", join("", "one", "", null));
        check("First.\n\nSecond.", join("First.\n\n", "Second."));
        check("First.\n\nSecond.", join("First.", "\n\nSecond."));
        System.out.println("8 text join checks passed");
    }
}
