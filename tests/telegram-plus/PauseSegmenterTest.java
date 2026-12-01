import org.telegram.messenger.tgplus.asr.PauseSegmenter;

import java.util.ArrayList;
import java.util.List;

public class PauseSegmenterTest {
    private static final int RATE = 16000;

    /** {@code ms} of "speech" at {@code amp} (0..1): a tone in 200 ms syllables with 60 ms near-silent gaps between them,
     *  over a little noise, as PCM16 bytes. amp 0: the noise alone. */
    private static byte[] audio(int ms, float amp, long seed) {
        return audio(ms, amp, 0f, seed);
    }

    /** As above, with a steady hum of {@code hum} under it all (a fan in the room). */
    private static byte[] audio(int ms, float amp, float hum, long seed) {
        final int n = RATE * ms / 1000;
        final byte[] out = new byte[n * 2];
        java.util.Random r = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            final boolean gap = amp > 0 && (i % (RATE * 260 / 1000)) >= RATE * 200 / 1000;
            final double a = gap ? amp * 0.02 : amp;
            double v = a * Math.sin(2 * Math.PI * 220 * i / RATE) + hum * Math.sin(2 * Math.PI * 50 * i / RATE) + 0.001 * r.nextGaussian();
            int s = (int) Math.max(-32768, Math.min(32767, Math.round(v * 32767)));
            out[2 * i] = (byte) s;
            out[2 * i + 1] = (byte) (s >> 8);
        }
        return out;
    }

    private static List<Integer> feed(PauseSegmenter seg, byte[]... parts) {
        List<Integer> cuts = new ArrayList<>();
        for (byte[] p : parts) {
            // in uneven pieces, as the live capture delivers it
            for (int off = 0; off < p.length; ) {
                int n = Math.min(p.length - off, 2 * 1234);
                seg.push(p, off, n);
                off += n;
                for (int c; (c = seg.nextCut()) >= 0; ) cuts.add(c);
            }
        }
        return cuts;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        int checks = 0;

        // two phrases separated by a pause: one cut inside the pause, the second phrase still open
        PauseSegmenter seg = new PauseSegmenter(RATE, 700, 300, 20000, 0);
        List<Integer> cuts = feed(seg, audio(500, 0f, 1), audio(1500, 0.3f, 2), audio(1000, 0f, 3), audio(1200, 0.3f, 4), audio(200, 0f, 5));
        check(cuts.size() == 1, "one pause, one cut: " + cuts);
        int speechEnd = RATE * 2000 / 1000;
        check(cuts.get(0) > speechEnd && cuts.get(0) <= speechEnd + RATE * 300 / 1000, "cut just after the speech: " + cuts);
        check(seg.hasSpeech(), "the second phrase is pending");
        check(seg.segmentStart() == cuts.get(0), "the next phrase starts at the cut");
        checks += 4;

        // a short pause (less than pauseMs) doesn't cut
        seg = new PauseSegmenter(RATE, 700, 300, 20000, 0);
        cuts = feed(seg, audio(1000, 0.3f, 6), audio(400, 0f, 7), audio(1000, 0.3f, 8));
        check(cuts.isEmpty(), "short pause: no cut " + cuts);
        checks++;

        // silence alone: no phrase, no cut, nothing to recognize
        seg = new PauseSegmenter(RATE, 700, 300, 20000, 0);
        cuts = feed(seg, audio(5000, 0f, 9));
        check(cuts.isEmpty() && !seg.hasSpeech(), "silence: nothing");
        checks++;

        // a click shorter than the minimum speech doesn't make a phrase
        seg = new PauseSegmenter(RATE, 700, 300, 20000, 0);
        cuts = feed(seg, audio(1000, 0f, 10), audio(60, 0.5f, 11), audio(1500, 0f, 12));
        check(cuts.isEmpty(), "a click is not a phrase: " + cuts);
        checks++;

        // non-stop speech is cut before maxSegmentMs
        seg = new PauseSegmenter(RATE, 700, 300, 5000, 0);
        cuts = feed(seg, audio(12000, 0.3f, 13));
        check(cuts.size() >= 2, "long speech is cut: " + cuts);
        int prev = 0;
        for (int c : cuts) {
            check(c > prev && c - prev <= RATE * 5, "each piece at most 5 s: " + cuts);
            prev = c;
        }
        check(RATE * 12 - prev <= RATE * 5 && seg.hasSpeech(), "the rest is under 5 s and still pending: " + cuts);
        checks += 2;

        // positions are absolute: a segmenter started later reports cuts after its start
        int start = RATE * 3;
        seg = new PauseSegmenter(RATE, 700, 300, 20000, start);
        cuts = feed(seg, audio(1000, 0.3f, 14), audio(1000, 0f, 15));
        check(cuts.size() == 1 && cuts.get(0) > start + RATE, "absolute positions: " + cuts);
        checks++;

        // a steady hum (a fan) is not taken for speech
        seg = new PauseSegmenter(RATE, 700, 300, 20000, 0);
        cuts = feed(seg, audio(2000, 0f, 0.02f, 16), audio(1000, 0.3f, 0.02f, 17), audio(1000, 0f, 0.02f, 18));
        check(cuts.size() == 1, "speech over a quiet hum: " + cuts);
        checks++;

        System.out.println(checks + " pause segmenter checks passed");
    }
}
