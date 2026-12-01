// [TGPLUS-PARAKEET] Telegram Plus: our on-device Parakeet model (sherpa-onnx) under Telegram's own speech features.
//
// DictationAsr stays the one entry point the dictation, the voice recording's live transcript and on-device voice
// transcription use. With the Parakeet engine selected (Telegram Plus default; see DictationAsr.usesParakeet), its
// model list is this one model, so routes, the speech settings' rows, downloads and readiness all go through here, and
// its Session / file transcription run Parakeet instead of tinyasr.
//
// Parakeet is an offline model: it hears a whole piece of audio at once. Live dictation is therefore cut into phrases at
// pauses (PauseSegmenter) and each phrase is recognized once it ends: the text appears at pauses, not word by word.
// Parakeet picks the language itself (25 European languages); tinylid isn't used with it. Call captions and story / video
// captions stay on tinyasr only.
package org.telegram.ui.Dictation;

import android.os.SystemClock;
import android.util.Log;

import org.telegram.messenger.tgplus.TgPlusSettings;
import org.telegram.messenger.tgplus.asr.AudioChunker;
import org.telegram.messenger.tgplus.asr.ParakeetEngine;
import org.telegram.messenger.tgplus.asr.ParakeetModel;
import org.telegram.messenger.tgplus.asr.ParakeetModelManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class ParakeetAsr {

    private static final String TAG = "Dictation";
    static final int SAMPLE_RATE = 16000;

    /** Parakeet TDT 0.6B v3's languages (base codes, as the speech settings name them). */
    static final String[] LANGS = {
        "en", "de", "fr", "es", "it", "pt", "nl", "pl", "ru", "uk", "cs", "sk", "sl", "hr", "bg",
        "ro", "hu", "fi", "sv", "da", "et", "lv", "lt", "el", "mt"
    };

    static final DictationAsr.Model MODEL = new DictationAsr.Model("parakeet", LANGS, LANGS, ParakeetModel.ARCHIVE_BYTES);

    // Live dictation: a phrase ends after this much silence; shorter sounds than minSpeech aren't a phrase; a phrase
    // without a pause is cut before maxSegment (the recognizer then gets at most this much at once).
    static final int PAUSE_MS = 700;
    static final int MIN_SPEECH_MS = 250;
    static final int MAX_SEGMENT_MS = 20_000;

    private static final long RECOGNIZE_TIMEOUT_MS = 120_000;
    private static final long INSTALLED_CACHE_MS = 2000;

    private static volatile boolean installed;
    private static volatile long installedCheckedAt;
    private static boolean hooked;

    private ParakeetAsr() {}

    static boolean is(DictationAsr.Model m) {
        return m == MODEL;
    }

    static boolean isSelected() {
        return !TgPlusSettings.SPEECH_ENGINE_TELEGRAM.equals(TgPlusSettings.getSpeechEngine());
    }

    /** {@code changed} whenever the model's download state changes (once; DictationAsr's own listeners hear it). */
    static synchronized void hook(Runnable changed) {
        if (hooked) return;
        hooked = true;
        ParakeetModelManager.getInstance().addListener(() -> {
            installedCheckedAt = 0;
            changed.run();
        });
    }

    /** The model's files are on the device (checked on disk at most every 2 s: this is asked while things draw). */
    static boolean isInstalled() {
        final long now = SystemClock.elapsedRealtime();
        if (installedCheckedAt == 0 || now - installedCheckedAt > INSTALLED_CACHE_MS) {
            installed = ParakeetModelManager.getInstance().isInstalled();
            installedCheckedAt = now;
        }
        return installed;
    }

    static boolean isDownloading() {
        final ParakeetModelManager.State s = ParakeetModelManager.getInstance().state();
        return s == ParakeetModelManager.State.DOWNLOADING || s == ParakeetModelManager.State.UNPACKING;
    }

    static float progress() {
        return Math.max(0, Math.min(100, ParakeetModelManager.getInstance().percent())) / 100f;
    }

    static boolean isLoaded() {
        return ParakeetEngine.getInstance().isLoaded();
    }

    /** Asked for by hand (the speech settings' Download): on any network, like Telegram's own manual downloads. */
    static void download() {
        final ParakeetModelManager manager = ParakeetModelManager.getInstance();
        String code = manager.start(false);
        if (ParakeetModelManager.ERROR_WIFI_REQUIRED.equals(code)) code = manager.start(true);
        if (code != null) Log.d(TAG, "parakeet: download not started: " + code);
        installedCheckedAt = 0;
    }

    static void delete() {
        ParakeetModelManager.getInstance().delete();
        installedCheckedAt = 0;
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
}
