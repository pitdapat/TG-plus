import org.telegram.messenger.tgplus.ChildRepostPolicy;

public class ChildRepostPolicyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        String a = ChildRepostPolicy.signature("chan1", true, false, 100, 1700, 2, "Alice", "hi\nthere");

        // Unchanged chats that are still shown are left alone (the bug: they re-alerted one by one)
        check(!ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, false, 100, 1700, 2, "Alice", "hi\nthere")),
                "unchanged shown child is not reposted");

        // The new message's own child is always posted so it can alert
        check(ChildRepostPolicy.shouldPost(true, true, a, a), "new message child always posted");

        // Not shown any more (swiped away, or never posted) -> post
        check(ChildRepostPolicy.shouldPost(false, false, a, a), "child no longer shown is posted");
        check(ChildRepostPolicy.shouldPost(false, true, null, a), "child never posted is posted");

        // Anything visible changing -> post
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan2", true, false, 100, 1700, 2, "Alice", "hi\nthere")), "channel change");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", false, false, 100, 1700, 2, "Alice", "hi\nthere")), "leaving the group");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, false, 101, 1700, 2, "Alice", "hi\nthere")), "newer message");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, false, 100, 1700, 1, "Alice", "hi\nthere")), "fewer messages");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, false, 100, 1700, 2, "Alice", "hi\nthere!")), "edited text");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, false, 100, 1700, 2, "Alicia", "hi\nthere")), "renamed chat");
        check(ChildRepostPolicy.shouldPost(false, true, a,
                ChildRepostPolicy.signature("chan1", true, true, 100, 1700, 2, "Alice", "hi\nthere")), "story vs chat");

        // A name containing the separator cannot shift into the text
        check(!ChildRepostPolicy.signature(null, true, false, 1, 1, 1, "a|b", "c")
                .equals(ChildRepostPolicy.signature(null, true, false, 1, 1, 1, "a", "b|c")), "name/text boundary is unambiguous");
        check(ChildRepostPolicy.signature(null, false, false, 0, 0, 0, null, null) != null, "nulls are allowed");

        System.out.println("ChildRepostPolicyTest: " + checks + " checks passed");
    }
}
