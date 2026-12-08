package io.github.urfdvw.eyes.core

import kotlin.math.hypot

/**
 * Keeps watching the same person.
 *
 * The largest face is locked first. Afterwards the lock follows ML Kit's tracking id, and when
 * that id is lost (ML Kit gives a new id when a face comes back), a face of similar size close
 * to where the person was last seen. Other faces, such as colleagues walking past, are ignored.
 * ML Kit does not recognise identity, so "the same person" means a continuous position.
 */
class TargetTracker(var config: DetectionConfig) {

    /** The last face seen of the locked person, or null when nobody is locked. */
    var lastTarget: FaceSample? = null
        private set

    val hasTarget: Boolean get() = lastTarget != null

    fun select(faces: List<FaceSample>): FaceSample? {
        val last = lastTarget
        val chosen = if (last == null) {
            faces.maxByOrNull { it.bounds.area }
        } else {
            faces.firstOrNull { it.trackingId != null && it.trackingId == last.trackingId }
                ?: nearestMatch(last, faces)
        }
        if (chosen != null) lastTarget = chosen
        return chosen
    }

    fun release() {
        lastTarget = null
    }

    private fun nearestMatch(last: FaceSample, faces: List<FaceSample>): FaceSample? {
        val maxDistance = last.bounds.width * config.reacquireDistanceFactor
        return faces
            .filter { face ->
                val ratio = face.bounds.width / last.bounds.width
                ratio in (1f / 1.6f)..1.6f && distance(face.bounds, last.bounds) <= maxDistance
            }
            .minByOrNull { distance(it.bounds, last.bounds) }
    }

    private fun distance(a: NormRect, b: NormRect): Float =
        hypot(a.centerX - b.centerX, a.centerY - b.centerY)
}
