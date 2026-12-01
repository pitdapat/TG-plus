// [TGPLUS-PARAKEET] Telegram Plus: our on-device models (sherpa-onnx) under Telegram's own speech features.
//
// DictationAsr stays the one entry point the dictation, the voice recording's live transcript and on-device voice
// transcription use. With a local engine selected (Telegram Plus default: Parakeet; see DictationAsr.localEngine), its
// model list is that engine's one model, so routes, the speech settings' rows, downloads and readiness all go through
// here, and its Session / file transcription run the local engine instead of tinyasr.
//
// Two engines:
//  - Parakeet (offline, most accurate, 25 European languages): live dictation is cut into phrases at pauses
//    (PauseSegmenter) and each phrase is recognized once it ends — the text appears at pauses.
//  - Nemotron 3.5 (streaming, [TGPLUS-NEMOTRON]): the words appear while you speak and turn final at each pause;
//    ~28 languages including Mandarin, picked automatically unless one is chosen in the dictation's language menu.
// Both pick the language themselves: tinylid isn't used with them. Call captions and story / video captions stay on
// tinyasr only.
package org.telegram.ui.Dictation;

import android.os.SystemClock;
import android.util.Log;

import org.telegram.messenger.tgplus.TgPlusSettings;
import org.telegram.messenger.tgplus.asr.AudioChunker;
import org.telegram.messenger.tgplus.asr.NemotronEngine;
import org.telegram.messenger.tgplus.asr.NemotronModel;
import org.telegram.messenger.tgplus.asr.ParakeetEngine;
import org.telegram.messenger.tgplus.asr.ParakeetModel;
import org.telegram.messenger.tgplus.asr.ParakeetModelManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class LocalAsr {

    private static final String TAG = "Dictation";
    static final int SAMPLE_RATE = 16000;

    /** One local engine: its model as DictationAsr knows it, and the manager that downloads it. */
    static final class Engine {
        final String id;
        final DictationAsr.Model model;
        final DictationAsr.Model[] models;
        final boolean streaming;
        private final boolean nemotron;
        private volatile boolean installed;
        private volatile long installedCheckedAt;

        private Engine(String id, String[] langs, long bytes, boolean streaming, boolean nemotron) {
            this.id = id;
            this.model = new DictationAsr.Model(id, langs, langs, bytes);
            this.models = new DictationAsr.Model[] {model};
            this.streaming = streaming;
            this.nemotron = nemotron;
        }

        ParakeetModelManager manager() {
            return nemotron ? ParakeetModelManager.nemotron() : ParakeetModelManager.getInstance();
        }

        /** The model's files are on the device (checked on disk at most every 2 s: this is asked while things draw). */
        boolean isInstalled() {
            final long now = SystemClock.elapsedRealtime();
            if (installedCheckedAt == 0 || now - installedCheckedAt > INSTALLED_CACHE_MS) {
                installed = manager().isInstalled();
                installedCheckedAt = now;
            }
            return installed;
        }

        boolean isDownloading() {
            final ParakeetModelManager.State s = manager().state();
            return s == ParakeetModelManager.State.DOWNLOADING || s == ParakeetModelManager.State.UNPACKING;
        }

        float progress() {
            return Math.max(0, Math.min(100, manager().percent())) / 100f;
        }

        boolean isLoaded() {
            return nemotron ? NemotronEngine.getInstance().isLoaded() : ParakeetEngine.getInstance().isLoaded();
        }

        /** Asked for by hand (the speech settings' Download): on any network, like Telegram's own manual downloads.
         *  Only one of our models is kept: the other one (there or downloading) goes first — switching engines asked. */
        void download() {
            final Engine other = this == PARAKEET ? NEMOTRON : PARAKEET;
            if (other.isInstalled() || other.isDownloading() || other.manager().partialBytes() > 0) {
                Log.d(TAG, id + ": deleting " + other.id + " first (one model at a time)");
                other.manager().delete(this::startDownload); // its space is free before ours is checked
                other.installedCheckedAt = 0;
                return;
            }
            startDownload();
        }

        private void startDownload() {
            final ParakeetModelManager manager = manager();
            String code = manager.start(false);
            if (ParakeetModelManager.ERROR_WIFI_REQUIRED.equals(code)) code = manager.start(true);
            if (code != null) Log.d(TAG, id + ": download not started: " + code);
            installedCheckedAt = 0;
        }

        void delete() {
            manager().delete();
            installedCheckedAt = 0;
        }

        /** A voice recording starts: a streaming model loads now, so the first words don't wait for it. */
        void preload() {
            if (nemotron) NemotronEngine.getInstance().preload();
        }
    }

    /** Parakeet TDT 0.6B v3's languages (base codes, as the speech settings name them). */
    static final String[] PARAKEET_LANGS = {
        "en", "de", "fr", "es", "it", "pt", "nl", "pl", "ru", "uk", "cs", "sk", "sl", "hr", "bg",
        "ro", "hu", "fi", "sv", "da", "et", "lv", "lt", "el", "mt"
    };

    static final Engine PARAKEET = new Engine("parakeet", PARAKEET_LANGS, ParakeetModel.ARCHIVE_BYTES, false, false);
    static final Engine NEMOTRON = new Engine("nemotron", NemotronModel.LANGUAGES, NemotronModel.ARCHIVE_BYTES, true, true);

    // Parakeet's live dictation: a phrase ends after this much silence; shorter sounds than minSpeech aren't a phrase;
    // a phrase without a pause is cut before maxSegment (the recognizer then gets at most this much at once).
    static final int PAUSE_MS = 700;
    static final int MIN_SPEECH_MS = 250;
    static final int MAX_SEGMENT_MS = 20_000;

    private static final long RECOGNIZE_TIMEOUT_MS = 120_000;
    private static final long INSTALLED_CACHE_MS = 2000;

    private static boolean hooked;

    private LocalAsr() {}

    /** The engine of {@code m}, or null: a tinyasr model. */
    static Engine of(DictationAsr.Model m) {
        return m == null ? null : m == PARAKEET.model ? PARAKEET : m == NEMOTRON.model ? NEMOTRON : null;
    }

    /** The local engine picked in the settings; null: Telegram's. */
    static Engine picked() {
        final String e = TgPlusSettings.getSpeechEngine();
        return TgPlusSettings.SPEECH_ENGINE_TELEGRAM.equals(e) ? null
            : TgPlusSettings.SPEECH_ENGINE_NEMOTRON.equals(e) ? NEMOTRON : PARAKEET;
    }

    /** {@code changed} whenever a model's download state changes (once; DictationAsr's own listeners hear it). */
    static synchronized void hook(Runnable changed) {
        if (hooked) return;
        hooked = true;
        for (Engine e : new Engine[] {PARAKEET, NEMOTRON}) {
            e.manager().addListener(() -> {
                e.installedCheckedAt = 0;
                changed.run();
            });
        }
    }

    /**
     * On a background thread (never the main one: the engine answers there): the text of 16 kHz PCM16 bytes
     * {@code [from, to)} of {@code pcm16}, recognized in pieces of at most 30 s; "" for silence, null if it failed.
     */
    static String recognizePcm16(byte[] pcm16, int from, int to, boolean[] cancelled) {
        final int n = Math.max(0, (to - from) / 2);
        final short[] pcm = new short[n];
        for (int i = 0; i < n; i++) pcm[i] = (short) ((pcm16[from + 2 * i] & 0xff) | (pcm16[from + 2 * i + 1] << 8));
        return recognize(pcm, cancelled, null);
    }

    /** {@link #recognizePcm16} for float samples (-1..1); {@code progress} gets the text so far after each piece. */
    static String recognizeFloat(float[] samples, boolean[] cancelled, PieceListener progress) {
        final short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) pcm[i] = (short) Math.max(-32768, Math.min(32767, Math.round(samples[i] * 32767f)));
        return recognize(pcm, cancelled, progress);
    }

    interface PieceListener {
        void onPiece(String textSoFar);
    }

    private static String recognize(short[] pcm, boolean[] cancelled, PieceListener progress) {
        if (pcm.length == 0) return "";
        final org.telegram.messenger.tgplus.asr.DictationAudio.Prepared prepared =
            org.telegram.messenger.tgplus.asr.DictationAudio.prepare(pcm, pcm.length, SAMPLE_RATE);
        if (prepared.silent()) return "";
        final float[] samples = prepared.samples;
        final List<int[]> chunks = AudioChunker.split(samples, SAMPLE_RATE);
        final List<String> texts = new ArrayList<>();
        for (int[] range : chunks) {
            if (cancelled != null && cancelled[0]) return null;
            final float[] piece = org.telegram.messenger.tgplus.asr.DictationAudio.pad(samples, range[0], range[1], SAMPLE_RATE);
            final String text = recognizeOnce(piece);
            if (text == null) return null;
            texts.add(text);
            if (progress != null) progress.onPiece(AudioChunker.join(texts));
        }
        return AudioChunker.join(texts);
    }

    /** One engine call, waited for. Null: the engine failed (model missing, out of memory…), or it took too long. */
    private static String recognizeOnce(float[] samples) {
        final CountDownLatch done = new CountDownLatch(1);
        final String[] out = {null};
        final long t0 = SystemClock.elapsedRealtime();
        ParakeetEngine.getInstance().transcribeSamples(samples, SAMPLE_RATE, null, result -> {
            if (result.ok()) {
                out[0] = result.text == null ? "" : result.text.trim();
            } else {
                Log.e(TAG, "parakeet: " + result.error + (result.detail != null ? " (" + result.detail + ")" : ""));
            }
            done.countDown();
        });
        try {
            if (!done.await(RECOGNIZE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                Log.e(TAG, "parakeet: no answer in " + RECOGNIZE_TIMEOUT_MS + " ms");
                return null;
            }
        } catch (InterruptedException e) {
            return null;
        }
        Log.d(TAG, "parakeet: " + (samples.length / 16) + " ms of audio in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        return out[0];
    }

    // ---------------------------------------------------------------- [TGPLUS-NEMOTRON] streaming

    /**
     * On a background thread: the text of 16 kHz float samples through Nemotron, fed as if live (fast: no waiting);
     * {@code progress} gets the text so far at each pause. Null if it failed (model missing, low memory…).
     */
    static String streamFloat(float[] samples, boolean[] cancelled, PieceListener progress) {
        final NemotronEngine.Stream stream;
        try {
            stream = NemotronEngine.getInstance().open(null);
        } catch (NemotronEngine.EngineException e) {
            Log.e(TAG, "nemotron: " + e.getMessage());
            return null;
        }
        final StringBuilder text = new StringBuilder();
        try {
            final int step = SAMPLE_RATE; // a second at a time
            for (int i = 0; i < samples.length; i += step) {
                if (cancelled != null && cancelled[0]) return null;
                final int n = Math.min(step, samples.length - i);
                final float[] piece = new float[n];
                System.arraycopy(samples, i, piece, 0, n);
                stream.accept(piece);
                final String done = stream.takeEndpoint();
                if (done != null && !done.isEmpty()) {
                    append(text, done);
                    if (progress != null) progress.onPiece(text.toString());
                }
            }
            append(text, stream.finish());
            return text.toString();
        } finally {
            stream.close();
        }
    }

    /** {@code more} after {@code text}: with a space, except between two CJK characters (Chinese, Japanese). */
    static void append(StringBuilder text, String more) {
        if (more == null || more.isEmpty()) return;
        if (text.length() > 0 && !joinsWithoutSpace(text.charAt(text.length() - 1), more.charAt(0))) text.append(' ');
        text.append(more);
    }

    /** No space between {@code a} and {@code b}: both are CJK (ideographs, kana, CJK punctuation). */
    static boolean joinsWithoutSpace(char a, char b) {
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
