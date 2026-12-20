package org.telegram.messenger.tgplus;

/**
 * Decides whether a per-chat (child) notification has to be posted again.
 *
 * Every change to the notification set (a chat read, a message deleted, a new message in
 * another chat) rebuilds and reposts every chat's notification. Some launchers, ColorOS among
 * them, then show each reposted notification as a heads-up banner again, even with
 * only-alert-once set, so opening one of five notified chats replays the other four one by one.
 * A chat's notification that is still shown and whose content has not changed is therefore
 * left alone.
 *
 * Pure Java (no Android types) so it can be tested on a plain JVM.
 */
public final class ChildRepostPolicy {

    private ChildRepostPolicy() {
    }

    /**
     * What a chat's notification shows. Two equal signatures mean reposting it would change
     * nothing the user can see (apart from a re-downloaded avatar).
     */
    public static String signature(String channelId, boolean grouped, boolean story, int maxId, int maxDate,
                                   int count, CharSequence name, CharSequence text) {
        return (channelId == null ? "" : channelId)
                + '|' + (grouped ? 1 : 0)
                + '|' + (story ? 1 : 0)
                + '|' + maxId
                + '|' + maxDate
                + '|' + count
                + '|' + (name == null ? 0 : name.length()) + ':' + (name == null ? "" : name)
                + '|' + (text == null ? "" : text);
    }

    /**
     * Whether the child is posted. The new message's own child is always posted, so it can alert
     * (also for a repeat reminder of an unchanged message). Any other child is posted unless it is
     * still shown with the same signature as when it was last posted.
     */
    public static boolean shouldPost(boolean newMessageChild, boolean stillShown, String postedSignature, String signature) {
        if (newMessageChild || !stillShown || postedSignature == null) {
            return true;
        }
        return !postedSignature.equals(signature);
    }
}
