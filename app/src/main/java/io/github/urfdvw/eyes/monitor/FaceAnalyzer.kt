package io.github.urfdvw.eyes.monitor

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import io.github.urfdvw.eyes.core.DetectionConfig
import io.github.urfdvw.eyes.core.DrowsinessMonitor
import io.github.urfdvw.eyes.core.FaceSample
import io.github.urfdvw.eyes.core.MonitorSnapshot
import io.github.urfdvw.eyes.core.NormRect
import io.github.urfdvw.eyes.core.ShoulderSample
import kotlin.math.abs

/**
 * Receives every camera frame while the camera is open. Between [startDetection] and
 * [stopDetection] it runs ML Kit on each frame and feeds the results to [DrowsinessMonitor];
 * otherwise frames only feed the preview.
 *
 * Every call, including [startDetection], [acknowledgeAlarm], [recalibrate] and config changes,
 * must happen on the single analysis thread; the service posts them there.
 */
class FaceAnalyzer(
    private var config: DetectionConfig,
    /** Called for every frame, detecting or not, so stalled cameras can be noticed. */
    private val onFrame: () -> Unit,
    private val onSnapshot: (MonitorSnapshot) -> Unit,
) : ImageAnalysis.Analyzer {

    /** Null while detection is paused. Each start begins with a fresh calibration. */
    private var monitor: DrowsinessMonitor? = null

    @Volatile
    var frontCamera: Boolean = true

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.1f)
            .enableTracking()
            .build()
    )

    private val poseDetector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build()
    )

    private var frameCount = 0L

    fun setConfig(config: DetectionConfig) {
        this.config = config
        monitor?.config = config
    }

    fun startDetection() {
        monitor = DrowsinessMonitor(config)
    }

    fun stopDetection() {
        monitor = null
    }

    fun acknowledgeAlarm() {
        monitor?.acknowledgeAlarm()
    }

    fun recalibrate() {
        monitor?.recalibrate()
    }

    override fun analyze(imageProxy: ImageProxy) {
        try {
            onFrame()
            val rotation = imageProxy.imageInfo.rotationDegrees
            val current = monitor
            if (current != null) detect(current, imageProxy, rotation)

            frameCount++
            if (MonitorBus.previewEnabled && frameCount % 2 == 0L) {
                MonitorBus.publishPreview(
                    PreviewFrame(imageProxy.toBitmap().rotated(rotation), frontCamera)
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame analysis failed", e)
        } finally {
            imageProxy.close()
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun detect(monitor: DrowsinessMonitor, imageProxy: ImageProxy, rotation: Int) {
        val mediaImage = imageProxy.image ?: return
        val input = InputImage.fromMediaImage(mediaImage, rotation)
        // ML Kit reports coordinates in the upright image.
        val width: Float
        val height: Float
        if (rotation % 180 == 0) {
            width = imageProxy.width.toFloat()
            height = imageProxy.height.toFloat()
        } else {
            width = imageProxy.height.toFloat()
            height = imageProxy.width.toFloat()
        }

        val faces = Tasks.await(faceDetector.process(input)).map { it.toSample(width, height) }
        val snapshot = monitor.update(SystemClock.elapsedRealtime(), faces) {
            Tasks.await(poseDetector.process(input)).toShoulders(width, height)
        }
        onSnapshot(snapshot)
    }

    fun close() {
        faceDetector.close()
        poseDetector.close()
    }

    private fun Face.toSample(width: Float, height: Float): FaceSample {
        val box = boundingBox
        return FaceSample(
            trackingId = trackingId,
            bounds = NormRect(box.left / width, box.top / height, box.right / width, box.bottom / height),
            pitchDegrees = headEulerAngleX,
            yawDegrees = headEulerAngleY,
            leftEyeOpen = leftEyeOpenProbability,
            rightEyeOpen = rightEyeOpenProbability,
        )
    }

    private fun Pose.toShoulders(width: Float, height: Float): ShoulderSample? {
        val left = getPoseLandmark(PoseLandmark.LEFT_SHOULDER) ?: return null
        val right = getPoseLandmark(PoseLandmark.RIGHT_SHOULDER) ?: return null
        if (left.inFrameLikelihood < MIN_LIKELIHOOD || right.inFrameLikelihood < MIN_LIKELIHOOD) return null
        val shoulderWidth = abs(left.position.x - right.position.x) / width
        if (shoulderWidth < MIN_SHOULDER_WIDTH) return null
        return ShoulderSample(
            centerX = (left.position.x + right.position.x) / 2f / width,
            centerY = (left.position.y + right.position.y) / 2f / height,
            width = shoulderWidth,
        )
    }

    private fun Bitmap.rotated(degrees: Int): Bitmap {
        if (degrees == 0) return this
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    }

    private companion object {
        const val TAG = "FaceAnalyzer"
        const val MIN_LIKELIHOOD = 0.5f
        const val MIN_SHOULDER_WIDTH = 0.05f
    }
}
