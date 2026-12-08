package io.github.urfdvw.eyes.core

/**
 * Learns the person's normal head pitch. Where the phone stands changes the pitch ML Kit reports
 * for a person looking straight ahead, so "head down" is measured from this baseline, not from 0.
 */
class PitchCalibrator(var config: DetectionConfig) {

    private val samples = mutableListOf<Float>()
    private var firstSampleMs: Long? = null

    var baseline: Float? = null
        private set

    val isDone: Boolean get() = baseline != null

    fun add(pitch: Float, nowMs: Long) {
        if (isDone) return
        val first = firstSampleMs ?: nowMs.also { firstSampleMs = it }
        samples += pitch
        if (nowMs - first >= config.calibrationMs && samples.size >= config.minCalibrationSamples) {
            baseline = median(samples)
            samples.clear()
        }
    }

    fun reset() {
        samples.clear()
        firstSampleMs = null
        baseline = null
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }
}
