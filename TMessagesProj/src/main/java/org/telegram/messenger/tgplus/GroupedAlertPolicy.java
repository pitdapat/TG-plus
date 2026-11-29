package org.telegram.messenger.tgplus;

/**
 * Decides which notification of a grouped (two or more chats) notification set alerts.
 *
 * ColorOS 16+ shows no heads-up banner for a group summary, and none for children in the
 * importance 3 "other notifications" channel. On ColorOS the child of the newly notified chat
 * therefore alerts in its own chat's channel instead of the summary. Based on upstream
 * Telegram-Android PR #2251.
 *
 * Pure Java (no Android types) so it can be tested on a plain JVM. The alert-behaviour values
 * match NotificationCompat.GROUP_ALERT_ALL / _SUMMARY / _CHILDREN.
 */
public final class GroupedAlertPolicy {

    public static final int GROUP_ALERT_ALL = 0;
    public static final int GROUP_ALERT_SUMMARY = 1;
    public static final int GROUP_ALERT_CHILDREN = 2;

    /** Push-diagnostics event code written for each new grouped notification on ColorOS. */
    public static final String EVENT_CODE = "GROUP_ALERT";
    /** Lowest channel importance that shows a heads-up banner (NotificationManager.IMPORTANCE_HIGH). */
    public static final int IMPORTANCE_HIGH = 4;

    private GroupedAlertPolicy() {
    }

    /**
     * Parses the ColorOS version property ro.build.version.oplusrom (for example "V17.0.0").
     * OnePlus and realme builds of the same base system report it too.
     */
    public static boolean isColorOS16OrNewer(String oplusRomVersion) {
        if (oplusRomVersion == null) {
            return false;
        }
        String version = oplusRomVersion.trim();
        if (version.isEmpty()) {
            return false;
        }
        int start = 0;
        while (start < version.length() && !Character.isDigit(version.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < version.length() && Character.isDigit(version.charAt(end)) && end - start < 4) {
            end++;
        }
        if (start == end) {
            // Present but unparsable: only an oplus ROM sets this property, so assume a current one.
            return true;
        }
        return Integer.parseInt(version.substring(start, end)) >= 16;
    }

    /**
     * Whether a child notification belongs to the newly notified message, i.e. may alert.
     *
     * A story child and a chat child can share a dialog id, so the kind must match as well. The
     * story child's dialog id is that of the first story notification, not necessarily the newest,
     * so any story child matches a story notification. Topics are not compared: there is one
     * child per dialog, and its topic is taken from its first message, which need not be the
     * topic of the newest one.
     */
    public static boolean isNewMessageChild(boolean notifyAboutLast, boolean lastIsStory, long lastDialogId,
                                            boolean childIsStory, long childDialogId) {
        if (!notifyAboutLast) {
            return false;
        }
        if (lastIsStory || childIsStory) {
            return lastIsStory && childIsStory;
        }
        return childDialogId == lastDialogId;
    }

    /** Group alert behaviour of a child notification shown together with a summary. */
    public static int childAlertBehavior(boolean colorOS, boolean newMessageChild) {
        return colorOS && newMessageChild ? GROUP_ALERT_CHILDREN : GROUP_ALERT_SUMMARY;
    }

    /**
     * Group alert behaviour of the summary. If no child alerts (the new message's child was
     * skipped or not created), the summary alerts as before, so the message is never silent.
     */
    public static int summaryAlertBehavior(boolean colorOS, boolean alertingChildPosted) {
        return colorOS && alertingChildPosted ? GROUP_ALERT_CHILDREN : GROUP_ALERT_ALL;
    }

    /** Children that do not alert keep only-alert-once, because ColorOS ignores GROUP_ALERT_SUMMARY on reposts. */
    public static boolean childOnlyAlertOnce(boolean colorOS, boolean newMessageChild) {
        return colorOS && !newMessageChild;
    }

    /**
     * Detail of a GROUP_ALERT event: only counts and flags, no chat ids or names.
     * alert=child means the new message's own notification alerted (banner possible when
     * child_importance is 4 or more); alert=summary means the fallback summary alert was used.
     */
    public static String eventDetail(int chats, boolean alertingChild, int childImportance, int summaryImportance,
                                     boolean story, int kept, int fallback, boolean lookupFailed) {
        return "chats=" + chats
                + " alert=" + (alertingChild ? "child" : "summary")
                + " child_imp=" + (alertingChild ? childImportance : -1)
                + " summary_imp=" + summaryImportance
                + " story=" + (story ? 1 : 0)
                + " kept=" + kept
                + " fallback=" + fallback
                + (lookupFailed ? " lookup=fail" : "");
    }

    /** Diagnostics status line for this device. */
    public static String statusLine(boolean active, String oplusRomVersion) {
        String rom = oplusRomVersion == null || oplusRomVersion.trim().isEmpty() ? "none" : oplusRomVersion.trim();
        return (active ? "ColorOS fix active" : "standard Android behaviour") + " (oplusrom " + rom + ")";
    }

    /**
     * Summarises GROUP_ALERT events from push-diagnostics history lines ("epochMillis|CODE|detail",
     * oldest first): how many alerted through the chat's own notification, how many of those in a
     * banner-capable channel, and how many fell back to the summary.
     */
    public static String summarizeEvents(String[] events) {
        int total = 0, child = 0, banner = 0, summary = 0, lookupFailed = 0;
        String last = null;
        if (events != null) {
            for (String line : events) {
                if (line == null) continue;
                String[] parts = line.split("\\|", 3);
                if (parts.length < 3 || !EVENT_CODE.equals(parts[1])) continue;
                total++;
                String detail = parts[2];
                last = detail;
                if (detail.contains("alert=child")) {
                    child++;
                    int imp = intField(detail, "child_imp=");
                    if (imp >= IMPORTANCE_HIGH) banner++;
                } else if (detail.contains("alert=summary")) {
                    summary++;
                }
                if (detail.contains("lookup=fail")) lookupFailed++;
            }
        }
        if (total == 0) {
            return "no grouped notifications logged";
        }
        return total + " grouped, " + child + " by chat (" + banner + " banner-capable), " + summary + " by summary"
                + (lookupFailed > 0 ? ", " + lookupFailed + " lookup failures" : "")
                + "; last: " + last;
    }

    private static int intField(String detail, String key) {
        int i = detail.indexOf(key);
        if (i < 0) return -1;
        int start = i + key.length(), end = start;
        if (end < detail.length() && detail.charAt(end) == '-') end++;
        while (end < detail.length() && Character.isDigit(detail.charAt(end)) && end - start < 6) end++;
        try {
            return Integer.parseInt(detail.substring(start, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Channel of a ColorOS child. The new message's child uses the main (its own chat's) channel.
     * Other children keep the channel they are currently shown in, unless that channel is the
     * importance 3 "other notifications" channel or no longer exists. Returns null when the child
     * must take the summary's channel once all children are known.
     */
    public static String colorOSChildChannel(boolean useSummary, boolean newMessageChild, String mainChannelId,
                                             String activeChannelId, boolean activeChannelExists,
                                             String otherNotificationsChannelId) {
        if (!useSummary || newMessageChild) {
            return mainChannelId;
        }
        if (activeChannelId != null && activeChannelExists && !activeChannelId.equals(otherNotificationsChannelId)) {
            return activeChannelId;
        }
        return null;
    }
}
