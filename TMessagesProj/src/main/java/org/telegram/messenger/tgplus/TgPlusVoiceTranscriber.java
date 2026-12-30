package org.telegram.messenger.tgplus;

import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.tgplus.asr.AsrEngine;
import org.telegram.messenger.tgplus.asr.AudioChunker;
import org.telegram.messenger.tgplus.asr.NemotronEngine;
import org.telegram.messenger.tgplus.asr.ParakeetModelManager;
import org.telegram.messenger.tgplus.asr.DictationAudio;
import org.telegram.messenger.tgplus.asr.ParakeetEngine;
import org.telegram.messenger.tgplus.asr.Paragraphs;
import org.telegram.messenger.tgplus.asr.PauseSegmenter;
import org.telegram.messenger.tgplus.asr.TranscriptionRouting;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Transcribes voice messages and round videos on the phone with the Parakeet model. The result is handed back as plain
 * text, so the chat shows it exactly as it shows a transcript from Telegram.
 */
public final class TgPlusVoiceTranscriber {

    public interface Callback {
        /** Called on the main thread. Exactly one of text and error is non-null. */
        void onDone(String text, String error);
    }

    private static final String ACTION_VOICE_NOTE = "voice_note";
    private static final String ACTION_DICTATION = "dictation";
    private static final int SAMPLE_RATE = 16000;
    /** Shorter sounds than this are no speech when looking for pauses (as in live dictation). */
    private static final int MIN_SPEECH_MS = 250;
    private static final long DOWNLOAD_TIMEOUT_MS = 2 * 60 * 1000;

    private TgPlusVoiceTranscriber() {}

    /** True if this voice message is transcribed on the phone under the current setting. */
    public static boolean useOnDevice(MessageObject message) {
        if (message == null || message.messageOwner == null || !(message.isVoice() || message.isRoundVideo())) return false;
        // With Telegram's engine (tinyasr), Telegram's own path handles both voice messages and round videos.
        if (!org.telegram.ui.Dictation.DictationAsr.usesLocalEngine()) return false;
        // With Nemotron as the engine, Telegram's own on-device path transcribes voice messages on it; round videos
        // (which that path doesn't handle) stay here and run on Nemotron too.
        if (message.isVoice() && usesNemotron()) return false;
        boolean premium = UserConfig.getInstance(message.currentAccount).isPremium();
        return TranscriptionRouting.useOnDevice(TgPlusSettings.getTranscriptionRoute(), premium);
    }

    /** True if the user can ask for this message to be transcribed again (it has a transcript and the phone does the work). */
    public static boolean canRetranscribe(MessageObject message) {
        return useOnDevice(message) && message.isSent() && message.messageOwner.voiceTranscriptionFinal
            && message.messageOwner.voiceTranscription != null && !message.messageOwner.voiceTranscription.isEmpty();
    }

    /** Nemotron is the speech engine (one model at a time: Parakeet isn't on the phone then). */
    private static boolean usesNemotron() {
        return TgPlusSettings.SPEECH_ENGINE_NEMOTRON.equals(org.telegram.ui.Dictation.DictationAsr.engineInUse());
    }

    public static void transcribe(MessageObject message, Callback callback) {
        final long start = SystemClock.elapsedRealtime();
        AsrEngine.Status status = ParakeetEngine.getInstance().getStatus();
        if (usesNemotron()) {
            if (!ParakeetModelManager.nemotron().isInstalled()) {
                finish(ACTION_VOICE_NOTE, callback, start, 0, 0, null, "MODEL_MISSING");
                return;
            }
        } else if (!status.isReady()) {
            finish(ACTION_VOICE_NOTE, callback, start, 0, 0, null, status.state == AsrEngine.State.ERROR ? status.code : "MODEL_MISSING");
            return;
        }
        withFile(message, (file, downloadError) -> {
            if (file == null) {
                finish(ACTION_VOICE_NOTE, callback, start, 0, 0, null, downloadError);
                return;
            }
            Utilities.globalQueue.postRunnable(() -> decodeAndRecognize(message, file, callback, start));
        });
    }

    private interface FileCallback {
        void onFile(File file, String error);
    }

    private static File localFile(MessageObject message) {
        String attach = message.messageOwner.attachPath;
        if (attach != null && !attach.isEmpty()) {
            File file = new File(attach);
            if (file.exists()) return file;
        }
        File file = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner);
        return file != null && file.exists() ? file : null;
    }

    /** Calls back on the main thread with the voice file, downloading it first if it is not on the phone. */
    private static void withFile(MessageObject message, FileCallback callback) {
        File local = localFile(message);
        if (local != null) {
            callback.onFile(local, null);
            return;
        }
        TLRPC.Document document = message.getDocument();
        if (document == null) {
            callback.onFile(null, "AUDIO_DOWNLOAD");
            return;
        }
        final int account = message.currentAccount;
        final String fileName = FileLoader.getAttachFileName(document);
        final NotificationCenter center = NotificationCenter.getInstance(account);
        final boolean[] finished = new boolean[1];
        final NotificationCenter.NotificationCenterDelegate[] observer = new NotificationCenter.NotificationCenterDelegate[1];
        final Runnable[] timeout = new Runnable[1];
        observer[0] = (id, acc, args) -> {
            if (finished[0] || args == null || args.length == 0 || !fileName.equals(args[0])) return;
            if (id != NotificationCenter.fileLoaded && id != NotificationCenter.fileLoadFailed) return;
            finished[0] = true;
            center.removeObserver(observer[0], NotificationCenter.fileLoaded);
            center.removeObserver(observer[0], NotificationCenter.fileLoadFailed);
            AndroidUtilities.cancelRunOnUIThread(timeout[0]);
            File file = id == NotificationCenter.fileLoaded ? localFile(message) : null;
            callback.onFile(file, file == null ? "AUDIO_DOWNLOAD" : null);
        };
        timeout[0] = () -> {
            if (finished[0]) return;
            finished[0] = true;
            center.removeObserver(observer[0], NotificationCenter.fileLoaded);
            center.removeObserver(observer[0], NotificationCenter.fileLoadFailed);
            callback.onFile(null, "AUDIO_DOWNLOAD");
        };
        center.addObserver(observer[0], NotificationCenter.fileLoaded);
        center.addObserver(observer[0], NotificationCenter.fileLoadFailed);
        AndroidUtilities.runOnUIThread(timeout[0], DOWNLOAD_TIMEOUT_MS);
        FileLoader.getInstance(account).loadFile(document, message, FileLoader.PRIORITY_NORMAL, 0);
    }

    /**
     * Transcribes dictated audio (16 kHz mono). Must be called on the main thread; the callback also runs
     * there. Long recordings are recognized in pieces.
     */
    public static void transcribeDictation(short[] pcm, int length, Callback callback) {
        final long start = SystemClock.elapsedRealtime();
        if (pcm == null || length <= 0) {
            finish(ACTION_DICTATION, callback, start, 0, 0, null, "AUDIO_DECODE");
            return;
        }
        AsrEngine.Status status = ParakeetEngine.getInstance().getStatus();
        if (!status.isReady()) {
            finish(ACTION_DICTATION, callback, start, 0, 0, null, status.state == AsrEngine.State.ERROR ? status.code : "MODEL_MISSING");
            return;
        }
        final DictationAudio.Prepared prepared = DictationAudio.prepare(pcm, length, SAMPLE_RATE);
        final float[] samples = prepared.samples;
        final long audioMs = length * 1000L / SAMPLE_RATE;
        TgPlusDiagnostics.log(DiagnosticsLog.event("speech", "dictation_audio").ok()
            .num("audio_ms", audioMs).num("peak_pct", Math.round(prepared.peak * 100)).num("gain_x10", Math.round(prepared.gain * 10)).build());
        if (prepared.silent()) {
            finish(ACTION_DICTATION, callback, start, audioMs, 0, null, "MIC_SILENT");
            return;
        }
        final int[] pauses = pauses(samples);
        final List<int[]> chunks = AudioChunker.split(samples, SAMPLE_RATE, pauses);
        recognizeChunk(ACTION_DICTATION, samples, chunks, pauses, 0, new ArrayList<>(), callback, start, audioMs);
    }

    private static void decodeAndRecognize(MessageObject message, File file, Callback callback, long start) {
        short[] pcm = null;
        try {
            if (message.isRoundVideo()) {
                pcm = TgPlusAudioDecoder.decodeTo16k(file);
            } else {
                if (MediaController.isOpusFile(file.getAbsolutePath()) != 1) {
                    finish(ACTION_VOICE_NOTE, callback, start, 0, 0, null, "AUDIO_UNSUPPORTED");
                    return;
                }
                pcm = MediaController.decodeOpusTo16k(file.getAbsolutePath());
            }
        } catch (Throwable t) {
            pcm = null;
        }
        if (pcm == null || pcm.length == 0) {
            finish(ACTION_VOICE_NOTE, callback, start, 0, 0, null, "AUDIO_DECODE");
            return;
        }
        if (pcm.length > (long) TranscriptionRouting.MAX_AUDIO_SECONDS * SAMPLE_RATE) {
            finish(ACTION_VOICE_NOTE, callback, start, pcm.length * 1000L / SAMPLE_RATE, 0, null, "AUDIO_TOO_LONG");
            return;
        }
        final float[] samples = DictationAudio.prepare(pcm, pcm.length, SAMPLE_RATE).samples;
        final long audioMs = pcm.length * 1000L / SAMPLE_RATE;
        if (usesNemotron()) { // streamed through Nemotron in one go (it takes long recordings by itself)
            new Thread(() -> {
                String text = null, error = null;
                try {
                    text = NemotronEngine.transcribe(samples, null, null);
                    if (text != null && paragraphs()) text = Paragraphs.bySentences(text); // [TGPLUS-PARAGRAPHS]
                } catch (NemotronEngine.EngineException e) {
                    error = e.code;
                } catch (Throwable t) {
                    error = "ENGINE";
                }
                finish(ACTION_VOICE_NOTE, callback, start, audioMs, 1, text, text == null && error == null ? "ENGINE" : error);
            }, "NemotronFile").start();
            return;
        }
        final int[] pauses = pauses(samples);
        final List<int[]> chunks = AudioChunker.split(samples, SAMPLE_RATE, pauses);
        final List<String> texts = new ArrayList<>();
        AndroidUtilities.runOnUIThread(() -> recognizeChunk(ACTION_VOICE_NOTE, samples, chunks, pauses, 0, texts, callback, start, audioMs));
    }

    /** [TGPLUS-PARAGRAPHS] The speech settings' "Divide into paragraphs" (Telegram's switch, for every engine). */
    private static boolean paragraphs() {
        return org.telegram.ui.Dictation.DictationAsr.isParagraphs();
    }

    /** [TGPLUS-PARAGRAPHS] Long pauses to split the audio at (each may end a paragraph); null with paragraphs off. */
    private static int[] pauses(float[] samples) {
        return paragraphs() ? PauseSegmenter.longPauses(samples, SAMPLE_RATE, Paragraphs.LONG_PAUSE_MS, MIN_SPEECH_MS) : null;
    }

    /** The pieces' text joined: in paragraphs when {@code pauses} (paragraphs on), else plainly. */
    private static String join(List<int[]> chunks, List<String> texts, int[] pauses) {
        if (pauses == null) return AudioChunker.join(texts);
        Paragraphs.Builder layout = new Paragraphs.Builder();
        for (int i = 0; i < texts.size(); i++) layout.add(texts.get(i), AudioChunker.startsAt(chunks.get(i)[0], pauses));
        return layout.build();
    }

    /** Runs the pieces one after the other; the engine delivers each result on the main thread. */
    private static void recognizeChunk(String action, float[] samples, List<int[]> chunks, int[] pauses, int index,
                                       List<String> texts, Callback callback, long start, long audioMs) {
        if (index >= chunks.size()) {
            finish(action, callback, start, audioMs, chunks.size(), join(chunks, texts, pauses), null);
            return;
        }
        int[] range = chunks.get(index);
        float[] piece = DictationAudio.pad(samples, range[0], range[1], SAMPLE_RATE);
        ParakeetEngine.getInstance().transcribeSamples(piece, SAMPLE_RATE, null, result -> {
            if (!result.ok()) {
                finish(action, callback, start, audioMs, chunks.size(), null, result.error == null ? "ENGINE" : result.error);
                return;
            }
            texts.add(result.text);
            recognizeChunk(action, samples, chunks, pauses, index + 1, texts, callback, start, audioMs);
        });
    }

    private static void finish(String action, Callback callback, long start, long audioMs, int chunks, String text, String error) {
        long total = SystemClock.elapsedRealtime() - start;
        DiagnosticsLog.Event.Builder event = DiagnosticsLog.event("speech", action);
        if (error == null) event.ok(); else event.fail(error);
        TgPlusDiagnostics.log(event.duration(total).num("audio_ms", audioMs).num("chunks", chunks)
            .num("chars", text == null ? 0 : text.length()).build());
        AndroidUtilities.runOnUIThread(() -> callback.onDone(text, error));
    }
}
