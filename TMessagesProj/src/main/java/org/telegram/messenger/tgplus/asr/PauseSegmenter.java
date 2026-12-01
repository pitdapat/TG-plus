package org.telegram.messenger.tgplus.asr;

import java.util.ArrayDeque;

/**
 * Cuts live 16-bit PCM into spoken phrases at pauses, so an offline recognizer (Parakeet) can be run once per phrase
 * while the user is still talking.
 *
 * The audio is looked at in 20 ms frames. A frame is speech when its level is clearly above the background noise: the
 * quietest frame of the last 1.5 s (speech always has short gaps between syllables, so the floor stays low while
 * someone talks and follows a steady hum). A phrase ends once it holds enough speech and is followed by {@code pauseMs} of
 * silence; the cut is placed a little after the last speech, inside the pause. A phrase that runs past
 * {@code maxSegmentMs} without a pause is cut at its quietest frame of the last few seconds, so a recognizer call never
 * gets too long.
 *
 * Positions are absolute sample indexes (from the start of the capture). Pure Java: no Android dependencies.
 */
public final class PauseSegmenter {

    private static final int FRAME_MS = 20;
    /** How far after the last speech the cut goes (the rest of the pause starts the next phrase). */
    private static final int CUT_AFTER_SPEECH_MS = 200;
    /** A forced cut looks for the quietest frame in this much of the end of the phrase. */
    private static final int FORCED_CUT_WINDOW_MS = 3000;
    /** Speech must stand this far above the noise floor, and above an absolute minimum. */
    private static final float SPEECH_OVER_FLOOR = 3f;
    private static final float MIN_SPEECH_LEVEL = 0.006f;
    private static final float MIN_FLOOR = 0.0002f;
    private static final int FLOOR_WINDOW_MS = 1500;

    private final int frameSamples;
    private final int pauseFrames;
    private final int minSpeechFrames;
    private final int maxSegmentSamples;
    private final int cutAfterSpeechSamples;
    private final int forcedWindowFrames;

    private final short[] frame;
    private int frameFill;
    private int framePos;           // absolute sample index of the frame being filled

    private int segmentStart;
    private int speechFrames;       // speech frames in the current phrase
    private int silentRun;          // silent frames since the last speech frame
    private int lastSpeechEnd = -1; // absolute end of the last speech frame of the current phrase
    private final float[] floorLevels;
    private int floorCount, floorHead;

    // the quietest frame of the phrase's recent end, for a forced cut
    private final float[] recentLevel;
    private final int[] recentPos;
    private final boolean[] recentSpeech;
    private int recentCount, recentHead;

    private final ArrayDeque<Integer> cuts = new ArrayDeque<>();

    public PauseSegmenter(int sampleRate, int pauseMs, int minSpeechMs, int maxSegmentMs, int startSample) {
        frameSamples = sampleRate * FRAME_MS / 1000;
        pauseFrames = Math.max(1, pauseMs / FRAME_MS);
        minSpeechFrames = Math.max(1, minSpeechMs / FRAME_MS);
        maxSegmentSamples = (int) ((long) sampleRate * maxSegmentMs / 1000);
        cutAfterSpeechSamples = sampleRate * CUT_AFTER_SPEECH_MS / 1000;
        forcedWindowFrames = Math.max(1, FORCED_CUT_WINDOW_MS / FRAME_MS);
        frame = new short[frameSamples];
        recentLevel = new float[forcedWindowFrames];
        recentPos = new int[forcedWindowFrames];
        recentSpeech = new boolean[forcedWindowFrames];
        floorLevels = new float[Math.max(1, FLOOR_WINDOW_MS / FRAME_MS)];
        framePos = startSample;
        segmentStart = startSample;
    }

    /** Feeds little-endian PCM16 bytes ({@code length} even); cuts found are queued for {@link #nextCut()}. */
    public void push(byte[] pcm, int offset, int length) {
        for (int i = offset; i + 1 < offset + length; i += 2) {
            frame[frameFill++] = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            if (frameFill == frameSamples) {
                onFrame();
                framePos += frameSamples;
                frameFill = 0;
            }
        }
    }

    /** The next cut found (an absolute sample index), or -1. Each cut ends one phrase and starts the next. */
    public int nextCut() {
        final Integer c = cuts.pollFirst();
        return c == null ? -1 : c;
    }

    /** The current (unfinished) phrase has speech in it: worth recognizing when the capture stops. */
    public boolean hasSpeech() {
        return speechFrames > 0;
    }

    /** Where the current phrase starts (an absolute sample index). */
    public int segmentStart() {
        return segmentStart;
    }

    private void onFrame() {
        double sum = 0;
        for (short s : frame) sum += (double) s * s;
        final float level = (float) Math.sqrt(sum / frameSamples) / 32768f;
        floorLevels[floorHead] = level;
        floorHead = (floorHead + 1) % floorLevels.length;
        if (floorCount < floorLevels.length) floorCount++;
        float floor = Float.MAX_VALUE;
        for (int k = 0; k < floorCount; k++) floor = Math.min(floor, floorLevels[k]);
        floor = Math.max(MIN_FLOOR, floor);
        final boolean speech = level > Math.max(MIN_SPEECH_LEVEL, floor * SPEECH_OVER_FLOOR);
        final int frameEnd = framePos + frameSamples;

        recentLevel[recentHead] = level;
        recentPos[recentHead] = frameEnd;
        recentSpeech[recentHead] = speech;
        recentHead = (recentHead + 1) % forcedWindowFrames;
        if (recentCount < forcedWindowFrames) recentCount++;

        if (speech) {
            speechFrames++;
            silentRun = 0;
            lastSpeechEnd = frameEnd;
        } else {
            silentRun++;
        }

        if (speechFrames >= minSpeechFrames && silentRun >= pauseFrames) {
            cut(Math.min(frameEnd, lastSpeechEnd + cutAfterSpeechSamples));
        } else if (frameEnd - segmentStart >= maxSegmentSamples) {
            if (speechFrames == 0) {
                cut(frameEnd); // nothing but silence so far: just move on, no phrase to recognize
                cuts.pollLast();
            } else {
                final int at = quietestRecent(frameEnd);
                int after = 0; // speech already heard past the cut belongs to the next phrase
                for (int k = 0; k < recentCount; k++) {
                    if (recentPos[k] > at && recentSpeech[k]) after++;
                }
                cut(at);
                speechFrames = after;
            }
        }
    }

    private int quietestRecent(int fallback) {
        int best = -1;
        float bestLevel = Float.MAX_VALUE;
        for (int k = 0; k < recentCount; k++) {
            final int idx = (recentHead - 1 - k + forcedWindowFrames) % forcedWindowFrames;
            if (recentPos[idx] <= segmentStart) continue;
            if (recentLevel[idx] < bestLevel) {
                bestLevel = recentLevel[idx];
                best = recentPos[idx];
            }
        }
        return best > segmentStart ? best : fallback;
    }

    private void cut(int at) {
        cuts.addLast(at);
        segmentStart = at;
        speechFrames = 0;
        silentRun = 0;
        lastSpeechEnd = -1;
        recentCount = 0;
        recentHead = 0;
    }
}
