package org.telegram.utils.recorder.round;

import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.os.Build;
import android.util.Range;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * "Motion priority" exposure: keeps the shutter at or below a flicker-safe limit so moving
 * subjects stay sharp, raising ISO instead.
 *
 * <p>The camera starts in regular auto exposure. Only when auto exposure keeps choosing an
 * exposure time longer than the limit does this switch to:
 * <ul>
 *     <li>{@code PRIORITY}: Android 16 exposure-time-priority AE, where the camera keeps metering
 *     and only adjusts ISO (preferred, fully automatic);</li>
 *     <li>{@code MANUAL}: manual sensor control seeded from the last auto-exposure result with the
 *     same overall brightness. Manual mode does not re-meter, so it is reset whenever lighting is
 *     changed by the app (flash) and on every camera switch.</li>
 * </ul>
 * Also requests FAST noise reduction, which avoids multi-frame noise reduction ghosting.
 *
 * <p>Not thread-safe: use from the camera handler thread only.
 */
final class RoundVideoExposureController {

    // Limits are whole multiples of the light's half-cycle (10 ms at 50 Hz, 8.33 ms at 60 Hz),
    // so mains-powered lights do not cause banding.
    /** STRONG: 1/100 s under 50 Hz light. */
    static final long STRONG_50HZ_NS = 10_000_000L;
    /** STRONG: 1/120 s under 60 Hz light. */
    static final long STRONG_60HZ_NS = 8_333_333L;
    /** BALANCED: 1/50 s under 50 Hz light. */
    static final long BALANCED_50HZ_NS = 20_000_000L;
    /** BALANCED: 1/60 s under 60 Hz light. */
    static final long BALANCED_60HZ_NS = 16_666_667L;

    private static final float ENTER_MARGIN = 1.1f;
    private static final int ENTER_FRAMES = 6;
    private static final int EXIT_FRAMES = 30;
    /** Manual exposure does not follow lighting changes; re-meter with regular AE this often. */
    private static final int MANUAL_REMETER_FRAMES = 60;
    /**
     * "Light need": exposure x ISO the scene asks for, relative to a full 1/fps frame at the
     * camera's maximum ISO. 1.0 means the camera is completely out of headroom at this fps.
     */
    private static final float LOW_LIGHT_ENTER_NEED = 0.6f;
    private static final float LOW_LIGHT_EXIT_NEED = 0.25f;
    private static final int LOW_LIGHT_ENTER_FRAMES = 20;
    private static final int LOW_LIGHT_EXIT_FRAMES = 45;
    /** Shadow lift strength (see the round video shaders) in low light / very low light. */
    static final float LIFT_LOW_LIGHT = 0.3f;
    static final float LIFT_VERY_LOW_LIGHT = 0.45f;

    enum Strategy { NONE, PRIORITY, MANUAL }

    enum Mode { AUTO, PRIORITY, MANUAL }

    private final boolean enabled;
    private final boolean lowLightBoost;
    @Nullable private final Range<Integer> lowLightFpsRange;
    private boolean lowLight;
    private int darkFrames;
    private int litFrames;
    private int manualFrames;
    private float liftTarget;
    private final boolean strong;
    private final Strategy strategy;
    private final int frameRate;
    private final boolean fastNoiseReductionSupported;
    private final boolean highQualityNoiseReductionSupported;
    @Nullable private final Range<Long> exposureRange;
    @Nullable private final Range<Integer> sensitivityRange;
    private final int maxManualSensitivity;

    private Mode mode = Mode.AUTO;
    private int overLimitFrames;
    private int brightFrames;
    private int lastFlicker = -1;
    private long fixedExposureNs;
    private int fixedSensitivity;
    private long modeChanges;

    private long statFrames;
    private long statExposureTotalNs;
    private long statExposureMaxNs;
    private long statSensitivityTotal;
    private int statSensitivityMax;

    RoundVideoExposureController(
            @NonNull CameraCharacteristics characteristics,
            @NonNull RoundVideoSession.MotionPriority level,
            boolean lowLightBoost,
            int frameRate
    ) {
        this.enabled = level != RoundVideoSession.MotionPriority.OFF;
        this.lowLightBoost = lowLightBoost;
        this.lowLightFpsRange = chooseLowLightFpsRange(
                characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES),
                Math.max(1, frameRate)
        );
        this.strong = level == RoundVideoSession.MotionPriority.STRONG;
        this.frameRate = Math.max(1, frameRate);
        this.strategy = detectStrategy(characteristics);
        this.exposureRange = characteristics.get(
                CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
        );
        this.sensitivityRange = characteristics.get(
                CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE
        );
        // Never push manual ISO past analog gain into noisy digital gain.
        Integer maxAnalog = characteristics.get(
                CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY
        );
        if (sensitivityRange == null) {
            this.maxManualSensitivity = 0;
        } else if (maxAnalog != null && maxAnalog >= sensitivityRange.getLower()) {
            this.maxManualSensitivity = Math.min(sensitivityRange.getUpper(), maxAnalog);
        } else {
            this.maxManualSensitivity = sensitivityRange.getUpper();
        }
        int[] noiseModes = characteristics.get(
                CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
        );
        this.fastNoiseReductionSupported =
                contains(noiseModes, CameraMetadata.NOISE_REDUCTION_MODE_FAST);
        this.highQualityNoiseReductionSupported =
                contains(noiseModes, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
    }

    @NonNull
    static Strategy detectStrategy(@NonNull CameraCharacteristics characteristics) {
        if (Build.VERSION.SDK_INT >= 36) {
            int[] priorityModes = characteristics.get(
                    CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES
            );
            if (contains(
                    priorityModes,
                    CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY
            )) {
                return Strategy.PRIORITY;
            }
        }
        int[] capabilities = characteristics.get(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
        );
        if (contains(capabilities, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
                && characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) != null
                && characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) != null) {
            return Strategy.MANUAL;
        }
        return Strategy.NONE;
    }

    @NonNull
    Strategy getStrategy() {
        return strategy;
    }

    @NonNull
    Mode getMode() {
        return mode;
    }

    boolean isEnabled() {
        return enabled;
    }

    /** Returns to regular auto exposure; used when re-metering, entering low light, or on errors. */
    void reset() {
        if (mode != Mode.AUTO) modeChanges++;
        mode = Mode.AUTO;
        overLimitFrames = 0;
        brightFrames = 0;
        manualFrames = 0;
    }

    /**
     * Full reset when lighting changes abruptly (flash/torch toggled): returns to regular auto
     * exposure and drops any active low-light slow-FPS / shadow-lift state immediately.
     */
    void resetForLightingChange() {
        reset();
        lowLight = false;
        liftTarget = 0f;
        darkFrames = 0;
        litFrames = 0;
    }

    /** True while the scene is too dark for a full-rate frame even at maximum ISO. */
    boolean isLowLight() {
        return lowLight;
    }

    /** Shadow lift to apply to the picture right now (0 = none). */
    float getLiftTarget() {
        return liftTarget;
    }

    /**
     * Range that lets auto exposure slow down to ~15 fps (1/15 s per frame) in the dark while
     * still running at full rate when there is light. Prefers ranges with lower bound >= 10 fps
     * (closest to 15 fps); if none are advertised (e.g. a camera that only offers [5, 30]),
     * falls back to the highest lower bound >= 5 fps.
     */
    @Nullable
    static Range<Integer> chooseLowLightFpsRange(@Nullable Range<Integer>[] ranges, int fps) {
        if (ranges == null) return null;
        Range<Integer> best = null;
        Range<Integer> lowFallback = null;
        for (Range<Integer> range : ranges) {
            if (range == null) continue;
            int lower = range.getLower();
            if (range.getUpper() != fps || lower > fps / 2) continue;
            if (lower >= 10) {
                if (best == null) {
                    best = range;
                    continue;
                }
                int error = Math.abs(lower - 15);
                int bestError = Math.abs(best.getLower() - 15);
                if (error < bestError || error == bestError && lower < best.getLower()) best = range;
            } else if (lower >= 5) {
                if (lowFallback == null || lower > lowFallback.getLower()) {
                    lowFallback = range;
                }
            }
        }
        return best != null ? best : lowFallback;
    }

    /** The fps range to request while in low light, or null to keep the normal range. */
    @Nullable
    Range<Integer> getLowLightFpsRange() {
        return lowLight ? lowLightFpsRange : null;
    }

    /** Applies noise-reduction and exposure keys. Call after AE mode and torch keys are set. */
    void apply(@NonNull CaptureRequest.Builder builder) {
        if (lowLight) {
            // Dark scenes: let auto exposure use the slower frame range, with full noise cleanup.
            if (highQualityNoiseReductionSupported) {
                builder.set(
                        CaptureRequest.NOISE_REDUCTION_MODE,
                        CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
                );
            }
            return;
        }
        if (!enabled) return;
        if (fastNoiseReductionSupported) {
            builder.set(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    CaptureRequest.NOISE_REDUCTION_MODE_FAST
            );
        }
        if (mode == Mode.PRIORITY && Build.VERSION.SDK_INT >= 36) {
            builder.set(
                    CaptureRequest.CONTROL_AE_PRIORITY_MODE,
                    CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY
            );
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, fixedExposureNs);
        } else if (mode == Mode.MANUAL) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, fixedExposureNs);
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, fixedSensitivity);
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, 1_000_000_000L / frameRate);
        }
    }

    /**
     * Feeds a capture result. Returns true when the repeating request must be rebuilt because
     * the exposure mode changed.
     */
    boolean onCaptureResult(@NonNull CaptureResult result) {
        Long exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        Integer sensitivity = result.get(CaptureResult.SENSOR_SENSITIVITY);
        Integer flicker = result.get(CaptureResult.STATISTICS_SCENE_FLICKER);
        if (flicker != null && flicker != CaptureResult.STATISTICS_SCENE_FLICKER_NONE) {
            lastFlicker = flicker;
        }
        if (exposureNs == null || sensitivity == null) return false;
        statFrames++;
        statExposureTotalNs += exposureNs;
        statExposureMaxNs = Math.max(statExposureMaxNs, exposureNs);
        statSensitivityTotal += sensitivity;
        statSensitivityMax = Math.max(statSensitivityMax, sensitivity);

        // Manual exposure ignores lighting changes: go back to auto exposure every ~2 s so the
        // camera can re-meter (and notice the room got darker).
        if (mode == Mode.MANUAL && ++manualFrames >= MANUAL_REMETER_FRAMES) {
            reset();
            return true;
        }
        if (mode != Mode.MANUAL && updateLowLight(exposureNs, sensitivity)) return true;
        if (lowLight) return false;
        if (!enabled || strategy == Strategy.NONE) return false;

        long limitNs = getExposureLimitNs();
        if (mode == Mode.AUTO) {
            overLimitFrames = exposureNs > limitNs * ENTER_MARGIN ? overLimitFrames + 1 : 0;
            if (overLimitFrames < ENTER_FRAMES) return false;
            overLimitFrames = 0;
            return enterLimitedMode(exposureNs, sensitivity, limitNs);
        }
        if (mode == Mode.PRIORITY && sensitivityRange != null) {
            // AE has dropped to base ISO: the scene is bright enough for regular AE again.
            boolean atBaseIso = sensitivity <= sensitivityRange.getLower() * 1.05f;
            brightFrames = atBaseIso ? brightFrames + 1 : 0;
            if (brightFrames >= EXIT_FRAMES) {
                reset();
                return true;
            }
        }
        return false;
    }

    /** Returns true when low light starts or ends (the request must be rebuilt). */
    private boolean updateLowLight(long exposureNs, int sensitivity) {
        if (!lowLightBoost || sensitivityRange == null) return false;
        double need = (double) exposureNs * sensitivity
                / ((1_000_000_000d / frameRate) * sensitivityRange.getUpper());
        if (lowLight) {
            liftTarget = need >= 1.0 ? LIFT_VERY_LOW_LIGHT : LIFT_LOW_LIGHT;
            litFrames = need < LOW_LIGHT_EXIT_NEED ? litFrames + 1 : 0;
            if (litFrames < LOW_LIGHT_EXIT_FRAMES) return false;
            lowLight = false;
            liftTarget = 0f;
            litFrames = 0;
            return true;
        }
        darkFrames = need >= LOW_LIGHT_ENTER_NEED ? darkFrames + 1 : 0;
        if (darkFrames < LOW_LIGHT_ENTER_FRAMES) return false;
        darkFrames = 0;
        lowLight = true;
        liftTarget = need >= 1.0 ? LIFT_VERY_LOW_LIGHT : LIFT_LOW_LIGHT;
        reset(); // motion priority would only make a dark picture darker
        return true;
    }

    private boolean enterLimitedMode(long exposureNs, int sensitivity, long limitNs) {
        if (strategy == Strategy.PRIORITY) {
            fixedExposureNs = clampExposure(limitNs);
            mode = Mode.PRIORITY;
            modeChanges++;
            return true;
        }
        if (sensitivityRange == null || sensitivity >= maxManualSensitivity) return false;
        // Keep exposure x ISO constant so brightness does not jump, staying within analog gain.
        double product = (double) exposureNs * sensitivity;
        int iso = (int) Math.ceil(product / limitNs);
        iso = Math.max(sensitivityRange.getLower(), Math.min(maxManualSensitivity, iso));
        long exposure = (long) (product / iso);
        // If ISO hit its maximum, exposure stays longer than the limit (never longer than AE chose).
        exposure = Math.min(exposureNs, Math.max(limitNs, exposure));
        fixedExposureNs = clampExposure(exposure);
        fixedSensitivity = iso;
        mode = Mode.MANUAL;
        modeChanges++;
        return true;
    }

    long getExposureLimitNs() {
        boolean sixtyHz = lastFlicker == CaptureResult.STATISTICS_SCENE_FLICKER_60HZ;
        if (strong) return sixtyHz ? STRONG_60HZ_NS : STRONG_50HZ_NS;
        return sixtyHz ? BALANCED_60HZ_NS : BALANCED_50HZ_NS;
    }

    private long clampExposure(long exposureNs) {
        long maxForFrame = 1_000_000_000L / frameRate;
        long value = Math.min(exposureNs, maxForFrame);
        if (exposureRange != null) {
            value = Math.max(exposureRange.getLower(), Math.min(exposureRange.getUpper(), value));
        }
        return value;
    }

    /** One-line summary of the last window of frames, then resets the window. */
    @NonNull
    String takeStatistics() {
        String text;
        if (statFrames == 0) {
            text = "exposure={n/a}";
        } else {
            text = String.format(
                    Locale.US,
                    "exposure={avgMs=%.2f, maxMs=%.2f, avgIso=%d, maxIso=%d, mode=%s, "
                            + "strategy=%s, limitMs=%.2f, fixedMs=%.2f, fixedIso=%d, "
                            + "flicker=%s, modeChanges=%d, lowLight=%s, lift=%.2f, lowLightFps=%s}",
                    statExposureTotalNs / (double) statFrames / 1_000_000d,
                    statExposureMaxNs / 1_000_000d,
                    statSensitivityTotal / statFrames,
                    statSensitivityMax,
                    mode,
                    enabled ? (strong ? "STRONG/" : "BALANCED/") + strategy : "OFF",
                    getExposureLimitNs() / 1_000_000d,
                    fixedExposureNs / 1_000_000d,
                    fixedSensitivity,
                    flickerName(lastFlicker),
                    modeChanges,
                    lowLight,
                    liftTarget,
                    lowLightFpsRange
            );
        }
        statFrames = 0;
        statExposureTotalNs = 0;
        statExposureMaxNs = 0;
        statSensitivityTotal = 0;
        statSensitivityMax = 0;
        return text;
    }

    @NonNull
    static String flickerName(int flicker) {
        if (flicker == CaptureResult.STATISTICS_SCENE_FLICKER_50HZ) return "50Hz";
        if (flicker == CaptureResult.STATISTICS_SCENE_FLICKER_60HZ) return "60Hz";
        if (flicker == CaptureResult.STATISTICS_SCENE_FLICKER_NONE) return "none";
        return "unknown";
    }

    private static boolean contains(@Nullable int[] values, int target) {
        if (values == null) return false;
        for (int value : values) if (value == target) return true;
        return false;
    }
}
