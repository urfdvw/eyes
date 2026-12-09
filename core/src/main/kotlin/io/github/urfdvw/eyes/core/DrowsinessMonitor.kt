package io.github.urfdvw.eyes.core

import kotlin.math.abs

/**
 * Turns per-frame detections into alert levels.
 *
 * Rules:
 *  1. Eyes closed for [DetectionConfig.warnAfterMs] -> [AlertLevel.WARNING] (notification).
 *  2. and 3. Eyes closed or head down, together, for [DetectionConfig.alarmAfterMs] -> [AlertLevel.ALARM].
 *
 * Eyes closed and head down share one timer because falling asleep usually goes from closed
 * eyes to a nodding head; separate timers would restart at that moment.
 * A drowsy episode ends only after [DetectionConfig.awakeResetMs] of continuous awake frames
 * (eyes open, head up). The alarm stays on until then, or until [acknowledgeAlarm] is called;
 * a face that cannot be seen does not end it.
 *
 * Not thread safe: call everything from one thread.
 */
class DrowsinessMonitor(config: DetectionConfig = DetectionConfig()) {

    var config: DetectionConfig = config
        set(value) {
            field = value
            tracker.config = value
            calibrator.config = value
        }

    private val tracker = TargetTracker(config)
    private val calibrator = PitchCalibrator(config)

    private var lastTimestampMs: Long? = null
    private var eyesClosed = false
    private var lastDefinite: FrameState? = null
    private var unknownMs = 0L
    private var absentMs = 0L
    private var awakeMs = 0L
    private var eyesClosedMs = 0L
    private var drowsyMs = 0L
    private var alarmLatched = false

    /**
     * Processes one frame.
     *
     * @param faces every face found in the frame.
     * @param shoulders runs pose detection; called only when the locked person's face is not found.
     */
    fun update(
        timestampMs: Long,
        faces: List<FaceSample>,
        shoulders: () -> ShoulderSample?,
    ): MonitorSnapshot {
        val dt = lastTimestampMs?.let { (timestampMs - it).coerceIn(0L, config.maxFrameGapMs) } ?: 0L
        lastTimestampMs = timestampMs

        val target = tracker.select(faces)
        var shoulderSample: ShoulderSample? = null
        val state = when {
            target != null -> classifyFace(target, timestampMs)
            tracker.hasTarget -> {
                shoulderSample = shoulders()
                classifyLostFace(tracker.lastTarget!!, shoulderSample)
            }
            else -> FrameState.ABSENT
        }

        trackAbsence(state, dt)
        advanceTimers(state, dt)

        if (!alarmLatched && drowsyMs >= config.alarmAfterMs) alarmLatched = true
        val level = when {
            alarmLatched -> AlertLevel.ALARM
            eyesClosedMs >= config.warnAfterMs -> AlertLevel.WARNING
            else -> AlertLevel.NORMAL
        }

        return MonitorSnapshot(
            timestampMs = timestampMs,
            state = state,
            level = level,
            eyesClosedMs = eyesClosedMs,
            drowsyMs = drowsyMs,
            baselinePitch = calibrator.baseline,
            target = target,
            otherFaces = faces.filter { it !== target },
            shoulders = shoulderSample,
        )
    }

    /** The person pressed "I'm awake": stop the alarm and start over. */
    fun acknowledgeAlarm() {
        alarmLatched = false
        resetEpisode()
    }

    /** Forget the locked person and the baseline pitch, e.g. after switching cameras. */
    fun recalibrate() {
        tracker.release()
        calibrator.reset()
        eyesClosed = false
        lastDefinite = null
        unknownMs = 0
        absentMs = 0
        resetEpisode()
    }

    private fun classifyFace(face: FaceSample, nowMs: Long): FrameState {
        if (!calibrator.isDone) {
            calibrator.add(face.pitchDegrees, nowMs)
            return FrameState.CALIBRATING
        }
        val baseline = calibrator.baseline!!
        if (face.pitchDegrees < baseline - config.headDownDegrees) return FrameState.HEAD_DOWN

        val openness = listOfNotNull(face.leftEyeOpen, face.rightEyeOpen).maxOrNull()
            ?: return FrameState.UNKNOWN
        eyesClosed = when {
            openness < config.eyesClosedBelow -> true
            openness > config.eyesOpenAbove -> false
            else -> eyesClosed
        }
        return if (eyesClosed) FrameState.EYES_CLOSED else FrameState.AWAKE
    }

    private fun classifyLostFace(last: FaceSample, shoulders: ShoulderSample?): FrameState {
        if (!calibrator.isDone) return FrameState.CALIBRATING
        if (shoulders == null) return FrameState.ABSENT
        val maxOffset = last.bounds.width * config.shoulderMatchFactor
        if (abs(shoulders.centerX - last.bounds.centerX) > maxOffset) return FrameState.ABSENT
        // Still there but the face cannot be seen: head down, unless it was last seen turning away.
        if (abs(last.yawDegrees) >= config.turnedAwayYawDegrees) return FrameState.UNKNOWN
        return FrameState.HEAD_DOWN
    }

    private fun trackAbsence(state: FrameState, dt: Long) {
        if (state == FrameState.ABSENT && tracker.hasTarget) {
            absentMs += dt
            if (absentMs > config.releaseTargetAfterMs) {
                tracker.release()
                absentMs = 0
            }
        } else {
            absentMs = 0
        }
    }

    private fun advanceTimers(state: FrameState, dt: Long) {
        val effective = if (state == FrameState.UNKNOWN) {
            unknownMs += dt
            if (unknownMs <= config.unknownGraceMs) lastDefinite else null
        } else {
            unknownMs = 0
            state
        }
        when (state) {
            FrameState.AWAKE, FrameState.EYES_CLOSED, FrameState.HEAD_DOWN -> lastDefinite = state
            FrameState.ABSENT, FrameState.CALIBRATING -> lastDefinite = null
            FrameState.UNKNOWN -> Unit
        }

        when (effective) {
            FrameState.EYES_CLOSED -> {
                awakeMs = 0
                drowsyMs += dt
                eyesClosedMs += dt
            }
            FrameState.HEAD_DOWN -> {
                awakeMs = 0
                drowsyMs += dt
            }
            FrameState.AWAKE -> {
                awakeMs += dt
                if (awakeMs >= config.awakeResetMs) {
                    alarmLatched = false
                    resetEpisode()
                }
            }
            // Absent, calibrating, or unknown for too long: the timers pause.
            else -> Unit
        }
    }

    private fun resetEpisode() {
        awakeMs = 0
        eyesClosedMs = 0
        drowsyMs = 0
    }
}
