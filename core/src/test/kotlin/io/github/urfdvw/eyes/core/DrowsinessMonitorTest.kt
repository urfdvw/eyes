package io.github.urfdvw.eyes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class DrowsinessMonitorTest {

    private val frameMs = 100L

    private fun face(
        pitch: Float = 0f,
        yaw: Float = 0f,
        eyes: Float? = 0.9f,
        id: Int? = 1,
        x: Float = 0.5f,
        y: Float = 0.4f,
        size: Float = 0.3f,
    ) = FaceSample(
        trackingId = id,
        bounds = NormRect(x - size / 2, y - size / 2, x + size / 2, y + size / 2),
        pitchDegrees = pitch,
        yawDegrees = yaw,
        leftEyeOpen = eyes,
        rightEyeOpen = eyes,
    )

    private val shoulders = ShoulderSample(centerX = 0.5f, centerY = 0.8f, width = 0.6f)

    /** Feeds frames 100 ms apart and returns the last snapshot. */
    private class Feeder(val monitor: DrowsinessMonitor, val frameMs: Long) {
        var now = 0L
        lateinit var last: MonitorSnapshot

        fun run(
            durationMs: Long,
            faces: List<FaceSample>,
            shoulders: ShoulderSample? = null,
        ): MonitorSnapshot {
            val end = now + durationMs
            while (now < end) {
                now += frameMs
                last = monitor.update(now, faces) { shoulders }
            }
            return last
        }
    }

    /** A monitor that has finished calibrating at pitch 0. */
    private fun calibrated(config: DetectionConfig = DetectionConfig()): Feeder {
        val feeder = Feeder(DrowsinessMonitor(config), frameMs)
        val snapshot = feeder.run(3_200, listOf(face()))
        assertEquals(0f, snapshot.baselinePitch)
        return feeder
    }

    @Test
    fun calibratesBeforeTiming() {
        val feeder = Feeder(DrowsinessMonitor(), frameMs)
        val first = feeder.run(1_000, listOf(face(eyes = 0.0f)))
        assertEquals(FrameState.CALIBRATING, first.state)
        assertEquals(0L, first.drowsyMs)
        assertNull(first.baselinePitch)
    }

    @Test
    fun baselineIsMedianPitch() {
        val feeder = Feeder(DrowsinessMonitor(), frameMs)
        feeder.run(1_500, listOf(face(pitch = 10f)))
        feeder.run(100, listOf(face(pitch = 40f)))
        val snapshot = feeder.run(1_600, listOf(face(pitch = 10f)))
        assertEquals(10f, snapshot.baselinePitch)
    }

    @Test
    fun eyesClosedFiveSecondsWarns() {
        val feeder = calibrated()
        assertEquals(AlertLevel.NORMAL, feeder.run(4_900, listOf(face(eyes = 0.1f))).level)
        assertEquals(AlertLevel.WARNING, feeder.run(200, listOf(face(eyes = 0.1f))).level)
    }

    @Test
    fun eyesClosedTwentySecondsAlarms() {
        val feeder = calibrated()
        assertEquals(AlertLevel.WARNING, feeder.run(19_900, listOf(face(eyes = 0.1f))).level)
        assertEquals(AlertLevel.ALARM, feeder.run(200, listOf(face(eyes = 0.1f))).level)
    }

    @Test
    fun headDownTwentySecondsAlarmsWithoutWarning() {
        val feeder = calibrated()
        val before = feeder.run(19_900, listOf(face(pitch = -30f)))
        assertEquals(FrameState.HEAD_DOWN, before.state)
        assertEquals(AlertLevel.NORMAL, before.level)
        assertEquals(AlertLevel.ALARM, feeder.run(200, listOf(face(pitch = -30f))).level)
    }

    @Test
    fun smallPitchIsNotHeadDown() {
        val feeder = calibrated()
        assertEquals(FrameState.AWAKE, feeder.run(1_000, listOf(face(pitch = -20f))).state)
    }

    @Test
    fun closedEyesThenHeadDownShareTheAlarmTimer() {
        val feeder = calibrated()
        feeder.run(10_000, listOf(face(eyes = 0.1f)))
        val snapshot = feeder.run(10_100, listOf(face(pitch = -40f)))
        assertEquals(AlertLevel.ALARM, snapshot.level)
    }

    @Test
    fun briefOpeningDoesNotReset() {
        val feeder = calibrated()
        feeder.run(4_000, listOf(face(eyes = 0.1f)))
        feeder.run(500, listOf(face(eyes = 0.9f)))
        val snapshot = feeder.run(1_100, listOf(face(eyes = 0.1f)))
        assertEquals(AlertLevel.WARNING, snapshot.level)
    }

    @Test
    fun oneSecondAwakeResets() {
        val feeder = calibrated()
        feeder.run(6_000, listOf(face(eyes = 0.1f)))
        val snapshot = feeder.run(1_100, listOf(face(eyes = 0.9f)))
        assertEquals(AlertLevel.NORMAL, snapshot.level)
        assertEquals(0L, snapshot.drowsyMs)
    }

    @Test
    fun inBetweenProbabilityKeepsPreviousEyeState() {
        val feeder = calibrated()
        feeder.run(1_000, listOf(face(eyes = 0.1f)))
        assertEquals(FrameState.EYES_CLOSED, feeder.run(500, listOf(face(eyes = 0.45f))).state)
        feeder.run(1_000, listOf(face(eyes = 0.9f)))
        assertEquals(FrameState.AWAKE, feeder.run(500, listOf(face(eyes = 0.45f))).state)
    }

    @Test
    fun alarmStaysWhileEyesStayClosed() {
        val feeder = calibrated()
        feeder.run(20_100, listOf(face(eyes = 0.1f)))
        assertEquals(AlertLevel.ALARM, feeder.run(60_000, listOf(face(eyes = 0.1f))).level)
    }

    @Test
    fun alarmEndsOnceEyesStayOpen() {
        val feeder = calibrated()
        feeder.run(20_100, listOf(face(eyes = 0.1f)))
        // A glance does not end it.
        assertEquals(AlertLevel.ALARM, feeder.run(500, listOf(face(eyes = 0.9f))).level)
        assertEquals(AlertLevel.ALARM, feeder.run(500, listOf(face(eyes = 0.1f))).level)
        val awake = feeder.run(1_000, listOf(face(eyes = 0.9f)))
        assertEquals(AlertLevel.NORMAL, awake.level)
        assertEquals(0L, awake.drowsyMs)
    }

    @Test
    fun headDownAlarmEndsOnceHeadIsUpWithEyesOpen() {
        val feeder = calibrated()
        feeder.run(20_100, listOf(face(pitch = -40f)))
        assertEquals(AlertLevel.ALARM, feeder.run(2_000, listOf(face(pitch = -40f))).level)
        assertEquals(AlertLevel.NORMAL, feeder.run(1_000, listOf(face())).level)
    }

    @Test
    fun alarmStaysWhileFaceIsGone() {
        val feeder = calibrated()
        feeder.run(20_100, listOf(face(eyes = 0.1f)))
        assertEquals(AlertLevel.ALARM, feeder.run(5_000, emptyList()).level)
    }

    @Test
    fun alarmCanBeAcknowledged() {
        val feeder = calibrated()
        feeder.run(20_100, listOf(face(eyes = 0.1f)))
        feeder.monitor.acknowledgeAlarm()
        assertEquals(AlertLevel.NORMAL, feeder.run(100, listOf(face(eyes = 0.1f))).level)
    }

    @Test
    fun lostFaceWithShouldersCountsAsHeadDown() {
        val feeder = calibrated()
        val snapshot = feeder.run(20_100, emptyList(), shoulders)
        assertEquals(FrameState.HEAD_DOWN, snapshot.state)
        assertEquals(AlertLevel.ALARM, snapshot.level)
    }

    @Test
    fun lostFaceWithoutShouldersIsAbsentAndPauses() {
        val feeder = calibrated()
        feeder.run(10_000, listOf(face(eyes = 0.1f)))
        val absent = feeder.run(5_000, emptyList(), null)
        assertEquals(FrameState.ABSENT, absent.state)
        assertEquals(10_000L, absent.drowsyMs)
    }

    @Test
    fun shouldersElsewhereAreAbsent() {
        val feeder = calibrated()
        val snapshot = feeder.run(1_000, emptyList(), shoulders.copy(centerX = 1.0f))
        assertEquals(FrameState.ABSENT, snapshot.state)
    }

    @Test
    fun lostWhileTurnedAwayIsUnknownAndPausesAfterGrace() {
        val feeder = calibrated()
        feeder.run(1_000, listOf(face(yaw = 40f)))
        val snapshot = feeder.run(30_000, emptyList(), shoulders)
        assertEquals(FrameState.UNKNOWN, snapshot.state)
        assertEquals(AlertLevel.NORMAL, snapshot.level)
    }

    @Test
    fun unknownContinuesLastStateDuringGrace() {
        val feeder = calibrated()
        feeder.run(3_000, listOf(face(eyes = 0.1f)))
        val during = feeder.run(2_000, listOf(face(eyes = null)))
        assertEquals(FrameState.UNKNOWN, during.state)
        assertEquals(5_000L, during.drowsyMs)
        val after = feeder.run(3_000, listOf(face(eyes = null)))
        assertEquals(5_000L, after.drowsyMs)
    }

    @Test
    fun otherFacesAreIgnored() {
        val feeder = calibrated()
        val colleague = face(id = 7, x = 0.85f, size = 0.15f, eyes = 0.9f)
        val snapshot = feeder.run(5_100, listOf(face(eyes = 0.1f), colleague))
        assertEquals(AlertLevel.WARNING, snapshot.level)
        assertEquals(1, snapshot.target?.trackingId)
        assertEquals(listOf(colleague), snapshot.otherFaces)
    }

    @Test
    fun nearbyColleagueDoesNotTakeOverWhileHeadIsDown() {
        val feeder = calibrated()
        val colleague = face(id = 7, x = 0.9f, size = 0.3f, eyes = 0.9f)
        val snapshot = feeder.run(20_100, listOf(colleague), shoulders)
        assertNull(snapshot.target)
        assertEquals(FrameState.HEAD_DOWN, snapshot.state)
        assertEquals(AlertLevel.ALARM, snapshot.level)
    }

    @Test
    fun returningFaceWithNewIdIsReacquired() {
        val feeder = calibrated()
        val snapshot = feeder.run(500, listOf(face(id = 2, x = 0.55f)))
        assertNotNull(snapshot.target)
        assertEquals(2, snapshot.target?.trackingId)
    }

    @Test
    fun targetIsReleasedAfterLongAbsence() {
        val feeder = calibrated()
        feeder.run(10_200, emptyList(), null)
        val stranger = face(id = 9, x = 0.15f, size = 0.2f)
        val snapshot = feeder.run(100, listOf(stranger))
        assertSame(stranger, snapshot.target)
    }

    @Test
    fun recalibrateStartsOver() {
        val feeder = calibrated()
        feeder.run(6_000, listOf(face(eyes = 0.1f)))
        feeder.monitor.recalibrate()
        val snapshot = feeder.run(100, listOf(face(eyes = 0.1f)))
        assertEquals(FrameState.CALIBRATING, snapshot.state)
        assertEquals(AlertLevel.NORMAL, snapshot.level)
    }

    @Test
    fun frameGapIsCapped() {
        val monitor = DrowsinessMonitor()
        val feeder = Feeder(monitor, frameMs)
        feeder.run(3_200, listOf(face()))
        feeder.run(100, listOf(face(eyes = 0.1f)))
        val snapshot = monitor.update(feeder.now + 60_000, listOf(face(eyes = 0.1f))) { null }
        assertEquals(1_100L, snapshot.drowsyMs)
    }

    @Test
    fun configChangesApply() {
        val feeder = calibrated()
        feeder.monitor.config = DetectionConfig(warnAfterMs = 2_000, alarmAfterMs = 4_000)
        assertEquals(AlertLevel.WARNING, feeder.run(2_100, listOf(face(eyes = 0.1f))).level)
        assertEquals(AlertLevel.ALARM, feeder.run(2_000, listOf(face(eyes = 0.1f))).level)
    }
}
