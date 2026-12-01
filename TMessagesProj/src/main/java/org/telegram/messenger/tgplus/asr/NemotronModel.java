package org.telegram.messenger.tgplus.asr;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * NVIDIA Nemotron 3.5 ASR Streaming 0.6B (multilingual, cache-aware FastConformer transducer), the int8 ONNX export
 * sherpa-onnx publishes with a 560 ms chunk: the live (word-by-word) speech engine. Its language is set per stream
 * ("en", "zh", … or "auto"); it adds punctuation and capitals itself.
 *
 * Sizes and SHA-256 values were measured from the published release asset; only the files listed here are unpacked.
 */
public final class NemotronModel {

    public static final String ID = "nemotron-3.5-asr-streaming-0.6b-560ms-int8";
    public static final String DISPLAY_NAME = "Nemotron 3.5 ASR Streaming";

    public static final String ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11.tar.bz2";
    public static final String ARCHIVE_NAME = "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11.tar.bz2";
    public static final long ARCHIVE_BYTES = 475271763L;
    public static final String ARCHIVE_SHA256 = "c6bf5e0df765f9d5b43bc9e0536d4b4b3e7d40bdf5ecf13e45f134c51c05ae3a";

    private static final String DIR = "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11/";

    public static final ParakeetModel.Entry ENCODER = new ParakeetModel.Entry(DIR + "encoder.int8.onnx", "encoder.int8.onnx", 657601403L,
        "012e9321373af99021415e0b0eb3ec827b4be3153be6f30d9b448fe65e896e68");
    public static final ParakeetModel.Entry DECODER = new ParakeetModel.Entry(DIR + "decoder.int8.onnx", "decoder.int8.onnx", 14978075L,
        "19f9c98fc6d0a2c33a65a43b36fdb2e914c26c0aa9764be3aebc502a1e982fb0");
    public static final ParakeetModel.Entry JOINER = new ParakeetModel.Entry(DIR + "joiner.int8.onnx", "joiner.int8.onnx", 9504438L,
        "4101c7c679a0bc30483794b27a059e34e79232aa2068d78d51231a22c8b0d7ce");
    public static final ParakeetModel.Entry TOKENS = new ParakeetModel.Entry(DIR + "tokens.txt", "tokens.txt", 131440L,
        "729cc103155bafa785f9cd45746cd41cabe97eab7182fc04d594129587958f8a");

    public static final List<ParakeetModel.Entry> FILES = Collections.unmodifiableList(Arrays.asList(ENCODER, DECODER, JOINER, TOKENS));

    public static final ModelPackage PACKAGE = new ModelPackage(ID, DISPLAY_NAME, ARCHIVE_URL, ARCHIVE_NAME, ARCHIVE_BYTES,
        ARCHIVE_SHA256, FILES);

    /**
     * Base language codes it transcribes: NVIDIA's "transcription-ready" locales, then the "broad-coverage" ones
     * (usable, with more errors; Mandarin is among these). The "adaptation-ready" ones need fine-tuning and are left out.
     */
    public static final String[] LANGUAGES = {
        "en", "es", "fr", "it", "pt", "nl", "de", "tr", "ru", "ar", "hi", "ja", "ko", "vi", "uk",
        "zh", "pl", "sv", "cs", "nb", "da", "bg", "fi", "hr", "sk", "hu", "ro", "et"
    };

    private NemotronModel() {}
}
