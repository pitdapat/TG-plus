package org.telegram.messenger.tgplus.asr;

import java.util.ArrayList;

/**
 * [TGPLUS-PARAGRAPHS] Paragraphs for Parakeet's and Nemotron's transcriptions, which Telegram's tinypar can't format
 * (tinypar only works inside Telegram's own recognizer).
 *
 * The text comes in pieces, each marked when a long pause in the audio came before it. A paragraph ends only where a
 * sentence ends: at a long pause, or once it holds {@link #MAX_SENTENCES} sentences or {@link #TARGET_CHARS}
 * characters. Text of {@link #MIN_TEXT_CHARS} characters or less stays one paragraph, as with tinypar, and no
 * paragraph is left very short. Paragraphs are separated by "\n\n". Pure Java: no Android dependencies.
 */
public final class Paragraphs {

    /** Text up to this long stays one paragraph. */
    public static final int MIN_TEXT_CHARS = 300;
    /** A pause this long in the audio may end a paragraph. */
    public static final int LONG_PAUSE_MS = 1500;
    static final int MAX_SENTENCES = 5;
    /** A paragraph this long ends at its next sentence end. */
    static final int TARGET_CHARS = 450;
    /** No paragraph (first or last) shorter than this when it ends by size. */
    static final int MIN_PARAGRAPH_CHARS = 120;
    /** No paragraph shorter than this when it ends at a long pause. */
    static final int MIN_PAUSE_PARAGRAPH_CHARS = 40;

    private static final String SENTENCE_ENDS = ".!?…。！？";
    private static final String CLOSERS = "\"'”’»)]」』";

    private Paragraphs() {}

    /** One piece of text: a sentence cap alone (no pauses known, as with Nemotron). */
    public static String bySentences(String text) {
        return new Builder().add(text, false).build();
    }

    /** Collects the pieces in order. */
    public static final class Builder {
        private final StringBuilder plain = new StringBuilder();
        private final ArrayList<Integer> pauses = new ArrayList<>(); // where pieces after a long pause start in `plain`
        private boolean pendingPause;

        /** {@code text} after a long pause when {@code longPauseBefore} (ignored for the first piece). Empty: skipped,
         *  its pause kept for the next piece. */
        public Builder add(String text, boolean longPauseBefore) {
            pendingPause |= longPauseBefore;
            if (text == null) return this;
            final String t = text.trim();
            if (t.isEmpty()) return this;
            if (pendingPause && plain.length() > 0) pauses.add(plain.length());
            pendingPause = false;
            TextJoin.append(plain, t);
            return this;
        }

        /** The pieces joined, without paragraphs. */
        public String plain() {
            return plain.toString();
        }

        /** The pieces joined, in paragraphs. */
        public String build() {
            return format(plain.toString(), pauses);
        }
    }

    /** {@code text} in paragraphs; {@code pauses}: offsets in it where a long pause came. */
    static String format(String text, ArrayList<Integer> pauses) {
        if (text.length() <= MIN_TEXT_CHARS) return text;
        // sentence boundaries: [end of a sentence, start of the next)
        final ArrayList<int[]> bounds = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            if (SENTENCE_ENDS.indexOf(text.charAt(i)) < 0) continue;
            int end = i + 1;
            while (end < text.length() && (SENTENCE_ENDS.indexOf(text.charAt(end)) >= 0 || CLOSERS.indexOf(text.charAt(end)) >= 0)) end++;
            int next = end;
            while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
            if (next >= text.length()) break;
            final boolean cjk = isCjkEnd(text.charAt(i));
            if (next == end && !cjk) continue; // "3.5", "e.g": no space after it, not a sentence end
            if (Character.isLowerCase(text.charAt(next))) continue; // "approx. two": not a sentence end
            bounds.add(new int[] {end, next});
            i = next - 1;
        }
        if (bounds.isEmpty()) return text;

        final boolean[] paused = new boolean[bounds.size()];
        for (int k = 0; k < paused.length; k++) paused[k] = pausedAt(pauses, bounds.get(k)[0], bounds.get(k)[1]);
        final StringBuilder out = new StringBuilder(text.length() + 16);
        int paragraphStart = 0, sentences = 0, copied = 0;
        for (int k = 0; k < bounds.size(); k++) {
            final int[] b = bounds.get(k);
            sentences++;
            final int length = b[0] - paragraphStart;
            final int rest = text.length() - b[1];
            final boolean byPause = paused[k] && length >= MIN_PAUSE_PARAGRAPH_CHARS && rest >= MIN_PAUSE_PARAGRAPH_CHARS;
            boolean bySize = (sentences >= MAX_SENTENCES || length >= TARGET_CHARS)
                && length >= MIN_PARAGRAPH_CHARS && rest >= MIN_PARAGRAPH_CHARS;
            // a pause one sentence on ends the paragraph there instead (unless that makes it far too long)
            if (bySize && !paused[k] && k + 1 < bounds.size() && paused[k + 1]
                && bounds.get(k + 1)[0] - paragraphStart <= TARGET_CHARS * 3 / 2) {
                bySize = false;
            }
            if (!byPause && !bySize) continue;
            out.append(text, copied, b[0]).append("\n\n");
            copied = b[1];
            paragraphStart = b[1];
            sentences = 0;
        }
        out.append(text, copied, text.length());
        return out.toString();
    }

    private static boolean pausedAt(ArrayList<Integer> pauses, int from, int to) {
        if (pauses == null) return false;
        for (int p : pauses) {
            if (p >= from && p <= to) return true;
        }
        return false;
    }

    private static boolean isCjkEnd(char c) {
        return c == '。' || c == '！' || c == '？';
    }
}
