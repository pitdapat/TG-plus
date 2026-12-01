package org.telegram.messenger.tgplus.asr;

import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.EndpointConfig;
import com.k2fsa.sherpa.onnx.EndpointRule;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.tgplus.DiagnosticsLog;
import org.telegram.messenger.tgplus.TgPlusDiagnostics;

import java.io.File;

/**
 * The Nemotron streaming recognizer (sherpa-onnx OnlineRecognizer): words come out while audio goes in.
 *
 * The model (~680 MB) is loaded on first use, on the caller's (background) thread, and released after a minute
 * unused. Every call into the recognizer holds one lock: sherpa-onnx's online recognizer is shared by the streams.
 * Never call any of this on the main thread.
 */
public final class NemotronEngine {

    public static final int SAMPLE_RATE = 16000;
    static final long IDLE_RELEASE_MS = 60_000;
    /** Refuse to load the model when the phone has less than this available; the system would kill the app. */
    static final long MIN_AVAILABLE_BYTES = 1400L * 1024 * 1024;

    /** Thrown by {@link #open}: {@link #code} is one of ParakeetEngine's error codes. */
    public static final class EngineException extends Exception {
        public final String code;

        EngineException(String code, String detail) {
            super(detail == null ? code : code + ": " + detail);
            this.code = code;
        }
    }

    private static volatile NemotronEngine instance;

    public static NemotronEngine getInstance() {
        NemotronEngine local = instance;
        if (local == null) {
            synchronized (NemotronEngine.class) {
                local = instance;
                if (local == null) instance = local = new NemotronEngine();
            }
        }
        return local;
    }

    private final Object lock = new Object();
    private final DispatchQueue idleQueue = new DispatchQueue("tgplusNemotronIdle");
    private final Runnable idleRelease = this::releaseIfIdle;
    private OnlineRecognizer recognizer;
    private int openStreams;
    private volatile boolean loaded;
    private volatile String fatalCode;

    private NemotronEngine() {}

    public boolean isLoaded() {
        return loaded;
    }

    /** Loads the model now if it isn't (a voice recording is starting: the first words shouldn't wait for it). */
    public void preload() {
        if (loaded || fatalCode != null || !ParakeetModelManager.nemotron().isInstalled()) return;
        new Thread(() -> {
            try {
                synchronized (lock) {
                    ensureLoaded();
                }
                scheduleIdleRelease();
            } catch (EngineException ignore) {
            }
        }, "NemotronPreload").start();
    }

    /**
     * A new stream; {@code language} "en", "zh", … forces that language, null / "" / "auto" lets the model detect it.
     * Loads the model first if needed (seconds). Close the stream when done.
     */
    public Stream open(String language) throws EngineException {
        synchronized (lock) {
            ensureLoaded();
            idleQueue.cancelRunnable(idleRelease);
            final OnlineStream s = recognizer.createStream("");
            final String lang = language == null || language.isEmpty() ? "auto" : language;
            try {
                s.setOption("language", lang);
            } catch (Throwable t) {
                // an older runtime without per-stream options: the model detects the language itself
            }
            openStreams++;
            return new Stream(s);
        }
    }

    /** Text so far, at each pause of a recording being transcribed. */
    public interface Progress {
        void onText(String textSoFar);
    }

    /**
     * On a background thread: a whole recording (16 kHz samples, -1..1) through a stream, as fast as it decodes; null
     * if cancelled. {@code progress} (on this thread) gets the text so far at each pause.
     */
    public static String transcribe(float[] samples, boolean[] cancelled, Progress progress) throws EngineException {
        final Stream stream = getInstance().open(null);
        final StringBuilder text = new StringBuilder();
        try {
            for (int i = 0; i < samples.length; i += SAMPLE_RATE) { // a second at a time
                if (cancelled != null && cancelled[0]) return null;
                final int n = Math.min(SAMPLE_RATE, samples.length - i);
                final float[] piece = new float[n];
                System.arraycopy(samples, i, piece, 0, n);
                stream.accept(piece);
                final String done = stream.takeEndpoint();
                if (done != null && !done.isEmpty()) {
                    TextJoin.append(text, done);
                    if (progress != null) progress.onText(text.toString());
                }
            }
            TextJoin.append(text, stream.finish());
            return text.toString();
        } finally {
            stream.close();
        }
    }

    /** Frees the model's memory (deleted, or the app needs it); open streams keep it until they close. */
    public void release() {
        synchronized (lock) {
            if (openStreams == 0) releaseLocked();
        }
    }

    private void ensureLoaded() throws EngineException {
        if (recognizer != null) return;
        if (fatalCode != null) throw new EngineException(fatalCode, null);
        final ParakeetModelManager manager = ParakeetModelManager.nemotron();
        if (!manager.isInstalled()) throw new EngineException(ParakeetEngine.ERROR_MODEL_MISSING, null);
        final long available = ParakeetEngine.availableMemory();
        if (available >= 0 && available < MIN_AVAILABLE_BYTES) {
            TgPlusDiagnostics.log(DiagnosticsLog.event("speech", "load").fail(ParakeetEngine.ERROR_LOW_MEMORY)
                .tag("model", "nemotron").num("avail_mb", available >> 20).build());
            throw new EngineException(ParakeetEngine.ERROR_LOW_MEMORY, "available " + (available >> 20) + " MB");
        }
        final long t0 = SystemClock.elapsedRealtime();
        final int threads = ParakeetEngine.threadCount();
        try {
            recognizer = create(manager.dir(), threads);
        } catch (Throwable t) {
            recognizer = null;
            final String code = ParakeetEngine.classify(t);
            if (ParakeetEngine.ERROR_NATIVE_LOAD.equals(code)) fatalCode = code;
            TgPlusDiagnostics.log(DiagnosticsLog.event("speech", "load").fail(code).tag("model", "nemotron")
                .duration(SystemClock.elapsedRealtime() - t0).tag("cause", t.getClass().getSimpleName()).build());
            throw new EngineException(code, ParakeetEngine.describe(t));
        }
        loaded = true;
        TgPlusDiagnostics.log(DiagnosticsLog.event("speech", "load").ok().tag("model", "nemotron")
            .duration(SystemClock.elapsedRealtime() - t0).num("threads", threads)
            .num("rss_mb", ParakeetEngine.memoryMb()).num("avail_mb", available >> 20).build());
    }

    private static OnlineRecognizer create(File dir, int threads) {
        final OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
        transducer.setEncoder(new File(dir, NemotronModel.ENCODER.fileName).getAbsolutePath());
        transducer.setDecoder(new File(dir, NemotronModel.DECODER.fileName).getAbsolutePath());
        transducer.setJoiner(new File(dir, NemotronModel.JOINER.fileName).getAbsolutePath());

        final OnlineModelConfig model = new OnlineModelConfig();
        model.setTransducer(transducer);
        model.setTokens(new File(dir, NemotronModel.TOKENS.fileName).getAbsolutePath());
        model.setNumThreads(threads);
        model.setProvider("cpu");
        model.setDebug(false);

        final FeatureConfig feature = new FeatureConfig();
        feature.setSampleRate(SAMPLE_RATE);
        feature.setFeatureDim(80);

        // An utterance ends after 0.8 s of silence following speech (or 20 s without one): its text is final then.
        final EndpointConfig endpoint = new EndpointConfig(
            new EndpointRule(false, 2.4f, 0f),
            new EndpointRule(true, 0.8f, 0f),
            new EndpointRule(false, 0f, 20f));

        final OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setFeatConfig(feature);
        config.setModelConfig(model);
        config.setEndpointConfig(endpoint);
        config.setEnableEndpoint(true);
        config.setDecodingMethod("greedy_search");
        return new OnlineRecognizer(null, config); // no AssetManager: the model is read from files
    }

    private void scheduleIdleRelease() {
        idleQueue.cancelRunnable(idleRelease);
        idleQueue.postRunnable(idleRelease, IDLE_RELEASE_MS);
    }

    private void releaseIfIdle() {
        synchronized (lock) {
            if (openStreams == 0) releaseLocked();
        }
    }

    private void releaseLocked() {
        if (recognizer == null) return;
        try {
            recognizer.release();
        } catch (Throwable ignore) {
        }
        recognizer = null;
        loaded = false;
        TgPlusDiagnostics.log(DiagnosticsLog.event("speech", "release").ok().tag("model", "nemotron").num("rss_mb", ParakeetEngine.memoryMb()).build());
    }

    /** One live recognition: feed 16 kHz audio, read the utterance in progress, take the finished ones. */
    public final class Stream {
        private OnlineStream stream;

        Stream(OnlineStream stream) {
            this.stream = stream;
        }

        /** Feeds samples (-1..1) and decodes whatever is ready. */
        public void accept(float[] samples) {
            synchronized (lock) {
                if (stream == null || recognizer == null) return;
                stream.acceptWaveform(samples, SAMPLE_RATE);
                while (recognizer.isReady(stream)) recognizer.decode(stream);
            }
        }

        /** The text of the utterance in progress (may still change). */
        public String partial() {
            synchronized (lock) {
                if (stream == null || recognizer == null) return "";
                return clean(recognizer.getResult(stream).getText());
            }
        }

        /** The utterance ended (a pause): its final text, and a fresh utterance starts; null while it goes on. */
        public String takeEndpoint() {
            synchronized (lock) {
                if (stream == null || recognizer == null || !recognizer.isEndpoint(stream)) return null;
                final String text = clean(recognizer.getResult(stream).getText());
                recognizer.reset(stream);
                return text;
            }
        }

        /** No more audio: the rest is decoded; the last utterance's final text. */
        public String finish() {
            synchronized (lock) {
                if (stream == null || recognizer == null) return "";
                // a little silence after the end, so the last word isn't cut by the chunked encoder
                stream.acceptWaveform(new float[SAMPLE_RATE * 6 / 10], SAMPLE_RATE);
                stream.inputFinished();
                while (recognizer.isReady(stream)) recognizer.decode(stream);
                return clean(recognizer.getResult(stream).getText());
            }
        }

        public void close() {
            synchronized (lock) {
                if (stream == null) return;
                try {
                    stream.release();
                } catch (Throwable ignore) {
                }
                stream = null;
                openStreams--;
            }
            scheduleIdleRelease();
        }
    }

    static String clean(String text) {
        return text == null ? "" : text.trim();
    }
}
