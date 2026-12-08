package io.github.urfdvw.eyes.core

/** Rectangle in normalized coordinates (0..1) of the upright camera image, origin top-left. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = width * height
}

/** One face found in a frame. */
data class FaceSample(
    val trackingId: Int?,
    val bounds: NormRect,
    /** Head pitch in degrees (ML Kit headEulerAngleX): positive is looking up, negative is looking down. */
    val pitchDegrees: Float,
    /** Head yaw in degrees (ML Kit headEulerAngleY). */
    val yawDegrees: Float,
    /** Probability that the eye is open, or null when it could not be classified. */
    val leftEyeOpen: Float?,
    val rightEyeOpen: Float?,
)

/** Both shoulders found by pose detection, in normalized coordinates. */
data class ShoulderSample(val centerX: Float, val centerY: Float, val width: Float)

/** What the monitored person is doing in one frame. */
enum class FrameState {
    /** Recording the normal head pitch; nothing is timed yet. */
    CALIBRATING,
    AWAKE,
    EYES_CLOSED,
    HEAD_DOWN,
    /** The person is there but their state cannot be read (eye probabilities missing, turned away). */
    UNKNOWN,
    /** No person in view. */
    ABSENT,
}

enum class AlertLevel { NORMAL, WARNING, ALARM }

data class DetectionConfig(
    /** Eyes closed this long within one drowsy episode: notification. */
    val warnAfterMs: Long = 5_000,
    /** Eyes closed or head down this long without waking: alarm. */
    val alarmAfterMs: Long = 20_000,
    /** Pitch this many degrees below the calibrated baseline counts as head down. */
    val headDownDegrees: Float = 25f,
    /** Both eyes below this open-probability: closed. */
    val eyesClosedBelow: Float = 0.3f,
    /** At least one eye above this open-probability: open. In between, the previous reading is kept. */
    val eyesOpenAbove: Float = 0.6f,
    /** Awake frames must last this long before the drowsy timers are cleared. */
    val awakeResetMs: Long = 1_000,
    /** Length of the pitch calibration after start. */
    val calibrationMs: Long = 3_000,
    val minCalibrationSamples: Int = 5,
    /** Unknown frames continue the last definite state for this long, then pause the timers. */
    val unknownGraceMs: Long = 2_000,
    /** Longer gaps between frames are counted as this much, so a stalled camera cannot jump a timer. */
    val maxFrameGapMs: Long = 1_000,
    /** A face lost while turned at least this far sideways is treated as turned away, not head down. */
    val turnedAwayYawDegrees: Float = 30f,
    /** After this long with nobody in view, the locked person is released and the largest face is taken next. */
    val releaseTargetAfterMs: Long = 10_000,
    /** A lost face is matched again within this many face widths of where it was last seen. */
    val reacquireDistanceFactor: Float = 1.0f,
    /** Shoulders count as the same person if their center is within this many face widths of the last face. */
    val shoulderMatchFactor: Float = 1.5f,
)

data class MonitorSnapshot(
    val timestampMs: Long,
    val state: FrameState,
    val level: AlertLevel,
    /** Eyes-closed time in the current drowsy episode. */
    val eyesClosedMs: Long,
    /** Eyes-closed plus head-down time in the current drowsy episode. */
    val drowsyMs: Long,
    val baselinePitch: Float?,
    val target: FaceSample?,
    val otherFaces: List<FaceSample>,
    val shoulders: ShoulderSample?,
)
