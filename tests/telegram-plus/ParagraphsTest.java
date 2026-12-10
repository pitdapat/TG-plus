import org.telegram.messenger.tgplus.asr.Paragraphs;
import org.telegram.messenger.tgplus.asr.PauseSegmenter;

public class ParagraphsTest {
    private static final int RATE = 16000;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    /** {@code n} sentences of about 60 characters, numbered from {@code from}. */
    private static String sentences(int from, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < from + n; i++) {
            if (b.length() > 0) b.append(' ');
            b.append("Sentence number ").append(i).append(" talks about something for a while.");
        }
        return b.toString();
    }

    private static int paragraphs(String text) {
        return text.split("\n\n", -1).length;
    }

    /** {@code ms} of tone ("speech", amp > 0) or near silence, as float samples. */
    private static float[] audio(int ms, float amp, long seed) {
        int n = RATE * ms / 1000;
        float[] out = new float[n];
        java.util.Random r = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            boolean gap = amp > 0 && (i % (RATE * 260 / 1000)) >= RATE * 200 / 1000;
            double a = gap ? amp * 0.02 : amp;
            out[i] = (float) (a * Math.sin(2 * Math.PI * 220 * i / RATE) + 0.001 * r.nextGaussian());
        }
        return out;
    }

    private static float[] concat(float[]... parts) {
        int n = 0;
        for (float[] p : parts) n += p.length;
        float[] out = new float[n];
        int at = 0;
        for (float[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }

    public static void main(String[] args) {
        int checks = 0;

        // short text: untouched, whatever the pauses
        String shortText = sentences(1, 3);
        check(shortText.length() <= Paragraphs.MIN_TEXT_CHARS, "short text is short");
        check(new Paragraphs.Builder().add(sentences(1, 2), false).add(sentences(3, 1), true).build()
            .equals(shortText), "short text stays one paragraph");
        checks += 2;

        // long text without pauses: capped by sentences, nothing lost but spaces turned into breaks
        String longText = sentences(1, 12);
        String laid = Paragraphs.bySentences(longText);
        check(paragraphs(laid) >= 2, "long text gets paragraphs: " + laid);
        check(laid.replace("\n\n", " ").equals(longText), "only the spaces between paragraphs change");
        for (String p : laid.split("\n\n")) {
            check(p.endsWith("."), "a paragraph ends a sentence: " + p);
            check(!p.startsWith(" ") && !p.endsWith(" "), "no stray spaces: [" + p + "]");
        }
        checks += 4;

        // a long pause at a sentence end starts a paragraph there, even before the cap
        String a = sentences(1, 2), b = sentences(3, 6);
        String paused = new Paragraphs.Builder().add(a, false).add(b, true).build();
        check(paused.startsWith(a + "\n\n"), "paragraph at the pause: " + paused);
        checks++;

        // the sentence cap waits one sentence for a pause just after it
        String six = sentences(1, 6), more = sentences(7, 3);
        String waited = new Paragraphs.Builder().add(six, false).add(more, true).build();
        check(waited.startsWith(six + "\n\n"), "break at the pause after six sentences: " + waited);
        checks++;

        // a pause in the middle of a sentence doesn't break it
        String mid = new Paragraphs.Builder().add("This sentence goes on and", false).add("on after a pause. " + sentences(1, 3), true).build();
        check(!mid.contains("and\n\n"), "no break mid-sentence: " + mid);
        checks++;

        // abbreviations / decimals / lowercase continuations aren't sentence ends
        String tricky = "We paid 3.5 dollars, approx. two more than e.g. yesterday. " + sentences(1, 8);
        String trickyLaid = Paragraphs.bySentences(tricky);
        check(!trickyLaid.contains("3.\n\n") && !trickyLaid.contains("approx.\n\n") && !trickyLaid.contains("e.g.\n\n"),
            "no break inside: " + trickyLaid);
        checks++;

        // no tiny last paragraph
        String tail = Paragraphs.bySentences(sentences(1, 5) + " Bye.");
        check(!tail.endsWith("\n\nBye."), "no tiny last paragraph: " + tail);
        checks++;

        // the joined text has no space after a paragraph break when more is appended
        StringBuilder sb = new StringBuilder(laid);
        org.telegram.messenger.tgplus.asr.TextJoin.append(sb, "More.");
        check(sb.toString().endsWith(". More."), "append after laid-out text: " + sb);
        checks++;

        // long pauses in audio: found in a 2 s pause, not in a 0.8 s one, not for length
        float[] rec = concat(audio(300, 0f, 1), audio(3000, 0.3f, 2), audio(800, 0f, 3), audio(3000, 0.3f, 4),
            audio(2000, 0f, 5), audio(25000, 0.3f, 6));
        int[] cuts = PauseSegmenter.longPauses(rec, RATE, Paragraphs.LONG_PAUSE_MS, 250);
        check(cuts.length == 1, "one long pause: " + java.util.Arrays.toString(cuts));
        int speechEnd = RATE * (300 + 3000 + 800 + 3000) / 1000;
        check(cuts[0] > speechEnd && cuts[0] <= speechEnd + RATE * 300 / 1000, "cut just after the speech: " + cuts[0]);
        checks += 2;

        // the audio split at that pause: one piece ends there and the next starts there; no audio lost
        java.util.List<int[]> chunks = org.telegram.messenger.tgplus.asr.AudioChunker.split(rec, RATE, cuts);
        check(org.telegram.messenger.tgplus.asr.AudioChunker.startsAt(cuts[0], cuts), "a piece starts at the pause");
        boolean starts = false;
        int covered = 0;
        for (int[] c : chunks) {
            check(c[0] == covered, "pieces are contiguous");
            covered = c[1];
            starts |= c[0] == cuts[0];
            check(c[1] - c[0] <= 30 * RATE, "pieces of at most 30 s");
        }
        check(starts && covered == rec.length, "split at the pause, all audio covered");
        // without cuts: the same pieces as before
        java.util.List<int[]> plain = org.telegram.messenger.tgplus.asr.AudioChunker.split(rec, RATE);
        java.util.List<int[]> none = org.telegram.messenger.tgplus.asr.AudioChunker.split(rec, RATE, (int[]) null);
        check(plain.size() == none.size() && plain.get(plain.size() - 1)[1] == none.get(none.size() - 1)[1], "no cuts: unchanged");
        checks += 4;

        System.out.println(checks + " paragraph checks passed");
    }
}
