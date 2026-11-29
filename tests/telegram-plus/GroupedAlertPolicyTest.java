import org.telegram.messenger.tgplus.GroupedAlertPolicy;

public class GroupedAlertPolicyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // ColorOS detection from ro.build.version.oplusrom
        check(!GroupedAlertPolicy.isColorOS16OrNewer(null), "missing property is not ColorOS");
        check(!GroupedAlertPolicy.isColorOS16OrNewer(""), "empty property is not ColorOS");
        check(!GroupedAlertPolicy.isColorOS16OrNewer("  "), "blank property is not ColorOS");
        check(GroupedAlertPolicy.isColorOS16OrNewer("V17.0.0"), "ColorOS 17");
        check(GroupedAlertPolicy.isColorOS16OrNewer("V16.0.1"), "ColorOS 16");
        check(GroupedAlertPolicy.isColorOS16OrNewer("16"), "bare 16");
        check(!GroupedAlertPolicy.isColorOS16OrNewer("V15.0.0"), "ColorOS 15 keeps upstream behaviour");
        check(!GroupedAlertPolicy.isColorOS16OrNewer("V13.1"), "ColorOS 13 keeps upstream behaviour");
        check(GroupedAlertPolicy.isColorOS16OrNewer("unknown"), "unparsable oplus ROM assumed current");
        check(GroupedAlertPolicy.isColorOS16OrNewer("V99999999999999.0"), "huge version does not overflow");

        // Which child is the new message's
        check(GroupedAlertPolicy.isNewMessageChild(true, false, 42, false, 42), "same chat alerts");
        check(!GroupedAlertPolicy.isNewMessageChild(true, false, 42, false, 7), "other chat does not alert");
        check(!GroupedAlertPolicy.isNewMessageChild(false, false, 42, false, 42), "update without new message never alerts");
        check(!GroupedAlertPolicy.isNewMessageChild(true, false, 42, true, 42), "story child of the same user does not alert for a chat message");
        check(!GroupedAlertPolicy.isNewMessageChild(true, true, 42, false, 42), "chat child of the same user does not alert for a story");
        check(GroupedAlertPolicy.isNewMessageChild(true, true, 42, true, 9), "story child alerts for any new story");
        check(!GroupedAlertPolicy.isNewMessageChild(false, true, 42, true, 42), "story update without new story never alerts");

        // Alert behaviour: stock Android is unchanged
        check(GroupedAlertPolicy.childAlertBehavior(false, true) == GroupedAlertPolicy.GROUP_ALERT_SUMMARY, "stock child keeps GROUP_ALERT_SUMMARY");
        check(GroupedAlertPolicy.childAlertBehavior(false, false) == GroupedAlertPolicy.GROUP_ALERT_SUMMARY, "stock child keeps GROUP_ALERT_SUMMARY");
        check(GroupedAlertPolicy.summaryAlertBehavior(false, true) == GroupedAlertPolicy.GROUP_ALERT_ALL, "stock summary keeps GROUP_ALERT_ALL");
        check(GroupedAlertPolicy.summaryAlertBehavior(false, false) == GroupedAlertPolicy.GROUP_ALERT_ALL, "stock summary keeps GROUP_ALERT_ALL");
        check(!GroupedAlertPolicy.childOnlyAlertOnce(false, false), "stock child onlyAlertOnce unchanged");
        check(!GroupedAlertPolicy.childOnlyAlertOnce(false, true), "stock child onlyAlertOnce unchanged");

        // Alert behaviour on ColorOS: exactly one notification alerts
        check(GroupedAlertPolicy.childAlertBehavior(true, true) == GroupedAlertPolicy.GROUP_ALERT_CHILDREN, "new message child alerts on ColorOS");
        check(GroupedAlertPolicy.childAlertBehavior(true, false) == GroupedAlertPolicy.GROUP_ALERT_SUMMARY, "other children stay quiet on ColorOS");
        check(GroupedAlertPolicy.childOnlyAlertOnce(true, false), "other children only alert once on ColorOS");
        check(!GroupedAlertPolicy.childOnlyAlertOnce(true, true), "new message child may alert again");
        check(GroupedAlertPolicy.summaryAlertBehavior(true, true) == GroupedAlertPolicy.GROUP_ALERT_CHILDREN, "summary quiet when a child alerts");
        check(GroupedAlertPolicy.summaryAlertBehavior(true, false) == GroupedAlertPolicy.GROUP_ALERT_ALL, "summary alerts when no child does, so no message is silent");

        // Channels on ColorOS
        String main = "chat_main", active = "chat_b", other = "other3";
        check(main.equals(GroupedAlertPolicy.colorOSChildChannel(false, false, main, active, true, other)), "single chat uses main channel");
        check(main.equals(GroupedAlertPolicy.colorOSChildChannel(true, true, main, active, true, other)), "new message child uses its chat channel");
        check(active.equals(GroupedAlertPolicy.colorOSChildChannel(true, false, main, active, true, other)), "shown child keeps its channel");
        check(GroupedAlertPolicy.colorOSChildChannel(true, false, main, other, true, other) == null, "child leaves the importance 3 channel");
        check(GroupedAlertPolicy.colorOSChildChannel(true, false, main, active, false, other) == null, "deleted channel is replaced");
        check(GroupedAlertPolicy.colorOSChildChannel(true, false, main, null, false, other) == null, "child not shown takes summary channel");

        // Diagnostics: event detail carries counts and flags only
        String detail = GroupedAlertPolicy.eventDetail(3, true, 4, 4, false, 2, 0, false);
        check(detail.equals("chats=3 alert=child child_imp=4 summary_imp=4 story=0 kept=2 fallback=0"), "event detail format: " + detail);
        check(GroupedAlertPolicy.eventDetail(2, false, 4, 3, true, 1, 1, true).equals("chats=2 alert=summary child_imp=-1 summary_imp=3 story=1 kept=1 fallback=1 lookup=fail"), "summary fallback detail");
        check(detail.length() <= 120, "detail fits the push-diagnostics detail limit");
        check(GroupedAlertPolicy.eventDetail(7, true, 4, 4, true, 6, 6, true).length() <= 120, "longest detail fits the limit");

        // Diagnostics: status line
        check(GroupedAlertPolicy.statusLine(true, "V17.0.0").equals("ColorOS fix active (oplusrom V17.0.0)"), "active status line");
        check(GroupedAlertPolicy.statusLine(false, "").equals("standard Android behaviour (oplusrom none)"), "standard status line");
        check(GroupedAlertPolicy.statusLine(false, null).equals("standard Android behaviour (oplusrom none)"), "null rom status line");

        // Diagnostics: summary of logged events
        check(GroupedAlertPolicy.summarizeEvents(null).equals("no grouped notifications logged"), "no history");
        check(GroupedAlertPolicy.summarizeEvents(new String[]{"1|NOTIFY|queued"}).equals("no grouped notifications logged"), "other events ignored");
        String[] history = {
                "1|GROUP_ALERT|" + GroupedAlertPolicy.eventDetail(2, true, 4, 4, false, 1, 0, false),
                "2|LIVE_NOTIFY|queued",
                "3|GROUP_ALERT|" + GroupedAlertPolicy.eventDetail(2, true, 3, 3, false, 1, 0, false),
                "4|GROUP_ALERT|" + GroupedAlertPolicy.eventDetail(3, false, -1, 4, false, 2, 1, true),
                "garbage",
                null,
        };
        String summary = GroupedAlertPolicy.summarizeEvents(history);
        check(summary.equals("3 grouped, 2 by chat (1 banner-capable), 1 by summary, 1 lookup failures; last: chats=3 alert=summary child_imp=-1 summary_imp=4 story=0 kept=2 fallback=1 lookup=fail"), "history summary: " + summary);

        System.out.println(checks + " grouped notification alert checks passed");
    }
}
