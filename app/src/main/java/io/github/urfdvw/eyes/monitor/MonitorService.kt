package io.github.urfdvw.eyes.monitor

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.urfdvw.eyes.alert.AlarmPlayer
import io.github.urfdvw.eyes.alert.Notifier
import io.github.urfdvw.eyes.core.AlertLevel
import io.github.urfdvw.eyes.pebble.PebbleBridge
import io.github.urfdvw.eyes.pebble.PebbleProtocol
import io.github.urfdvw.eyes.settings.AppSettings
import io.github.urfdvw.eyes.settings.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Owns the camera while monitoring, so detection keeps running when the app is in the
 * background or the screen is locked. Must be started while the app is in the foreground.
 */
class MonitorService : LifecycleService() {

    private lateinit var notifier: Notifier
    private lateinit var alarm: AlarmPlayer
    private lateinit var settingsRepository: SettingsRepository

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var analyzer: FaceAnalyzer? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var boundFront: Boolean? = null
    private var orientationListener: OrientationEventListener? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var pebble: PebbleBridge? = null
    private val jobs = mutableListOf<Job>()

    @Volatile
    private var lastFrameAt = 0L
    private var lastLevel = AlertLevel.NORMAL
    private var warnSeconds = AppSettings().warnSeconds

    override fun onCreate() {
        super.onCreate()
        notifier = Notifier(this).also { it.createChannels() }
        alarm = AlarmPlayer(this)
        settingsRepository = SettingsRepository(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> stopMonitoring()
            ACTION_ACK_ALARM -> acknowledgeAlarm()
            ACTION_RECALIBRATE -> analyzer?.let { current -> analysisExecutor.execute { current.recalibrate() } }
            else -> startMonitoring()
        }
        // An action sent while not monitoring must not leave a background service behind.
        if (analyzer == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun startMonitoring() {
        try {
            ServiceCompat.startForeground(
                this,
                Notifier.ID_MONITOR,
                notifier.monitoringNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            )
        } catch (e: Exception) {
            // Missing camera permission, or started from the background.
            Log.e(TAG, "Could not start in the foreground", e)
            MonitorBus.update { it.copy(running = false, problem = "无法启动监测：${e.message}") }
            stopSelf()
            return
        }
        if (analyzer != null) return

        MonitorBus.update { it.copy(running = true, problem = null, snapshot = null) }
        acquireWakeLock()
        lastFrameAt = SystemClock.elapsedRealtime()

        val newAnalyzer = FaceAnalyzer(AppSettings().toDetectionConfig()) { snapshot ->
            lastFrameAt = SystemClock.elapsedRealtime()
            MonitorBus.update { it.copy(snapshot = snapshot) }
        }
        analyzer = newAnalyzer

        jobs += lifecycleScope.launch {
            val provider = try {
                awaitCameraProvider()
            } catch (e: Exception) {
                Log.e(TAG, "Camera unavailable", e)
                MonitorBus.update { it.copy(problem = "摄像头不可用：${e.message}") }
                return@launch
            }
            cameraProvider = provider
            settingsRepository.settings.collect { applySettings(provider, newAnalyzer, it) }
        }
        jobs += lifecycleScope.launch {
            MonitorBus.state
                .map { it.snapshot?.level ?: AlertLevel.NORMAL }
                .distinctUntilChanged()
                .collect { onLevelChanged(it) }
        }
        jobs += lifecycleScope.launch { watchForStalledCamera() }
        pebble = PebbleBridge(this).also { jobs += it.start(lifecycleScope) }
        startOrientationListener()
    }

    private fun applySettings(provider: ProcessCameraProvider, analyzer: FaceAnalyzer, settings: AppSettings) {
        warnSeconds = settings.warnSeconds
        val config = settings.toDetectionConfig()
        analysisExecutor.execute { analyzer.setConfig(config) }
        if (boundFront != settings.useFrontCamera) {
            val switching = boundFront != null
            bindCamera(provider, analyzer, settings.useFrontCamera)
            if (switching) analysisExecutor.execute { analyzer.recalibrate() }
        }
    }

    private fun bindCamera(provider: ProcessCameraProvider, analyzer: FaceAnalyzer, front: Boolean) {
        provider.unbindAll()
        boundFront = front
        analyzer.frontCamera = front
        MonitorBus.update { it.copy(frontCamera = front) }

        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!runCatching { provider.hasCamera(selector) }.getOrDefault(false)) {
            MonitorBus.update { it.copy(problem = if (front) "没有前置摄像头" else "没有后置摄像头") }
            return
        }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(analysisExecutor, analyzer)
        imageAnalysis = analysis
        try {
            provider.bindToLifecycle(this, selector, analysis)
            MonitorBus.update { it.copy(problem = null) }
        } catch (e: Exception) {
            Log.e(TAG, "Could not bind the camera", e)
            MonitorBus.update { it.copy(problem = "无法打开摄像头：${e.message}") }
        }
    }

    private fun onLevelChanged(level: AlertLevel) {
        val previous = lastLevel
        lastLevel = level
        when (level) {
            AlertLevel.ALARM -> {
                notifier.cancelWarning()
                notifier.showAlarm()
                alarm.start()
                pebble?.sendNow()
            }
            AlertLevel.WARNING -> {
                if (previous == AlertLevel.ALARM) stopAlarm()
                notifier.showWarning(warnSeconds)
                if (previous == AlertLevel.NORMAL) pebble?.sendEvent(lifecycleScope, PebbleProtocol.EVENT_WARNING)
            }
            AlertLevel.NORMAL -> {
                if (previous == AlertLevel.ALARM) stopAlarm()
                notifier.cancelWarning()
            }
        }
    }

    private fun acknowledgeAlarm() {
        stopAlarm()
        val current = analyzer ?: return
        analysisExecutor.execute {
            current.acknowledgeAlarm()
            MonitorBus.update { state ->
                state.copy(snapshot = state.snapshot?.copy(level = AlertLevel.NORMAL, eyesClosedMs = 0, drowsyMs = 0))
            }
            pebble?.sendNow()
        }
    }

    private fun stopAlarm() {
        alarm.stop()
        notifier.cancelAlarm()
    }

    /** Without frames nothing can raise an alarm, so the user is told when they stop coming. */
    private suspend fun watchForStalledCamera() {
        var stalled = false
        while (lifecycleScope.isActive) {
            delay(2_000)
            val nowStalled = SystemClock.elapsedRealtime() - lastFrameAt > STALL_AFTER_MS
            if (nowStalled == stalled) continue
            stalled = nowStalled
            if (stalled) {
                notifier.showStalled()
                MonitorBus.update { it.copy(problem = "超过 5 秒没有收到画面，现在不会报警", stalled = true) }
                pebble?.sendEvent(lifecycleScope, PebbleProtocol.EVENT_STALLED)
            } else {
                notifier.cancelStalled()
                MonitorBus.update { it.copy(problem = null, stalled = false) }
            }
        }
    }

    /** Keeps frames upright when the phone is turned, since a service has no display rotation. */
    private fun startOrientationListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                imageAnalysis?.targetRotation = rotation
            }
        }.also { it.enable() }
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eyes:monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun stopMonitoring() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        orientationListener?.disable()
        orientationListener = null
        cameraProvider?.unbindAll()
        cameraProvider = null
        imageAnalysis = null
        boundFront = null
        analyzer?.let { old -> analysisExecutor.execute { old.close() } }
        analyzer = null
        alarm.stop()
        notifier.cancelAll()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        lastLevel = AlertLevel.NORMAL
        MonitorBus.reset()
        pebble?.sendStopped()
        pebble = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (analyzer != null) stopMonitoring()
        analysisExecutor.shutdown()
        super.onDestroy()
    }

    private suspend fun awaitCameraProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { continuation ->
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener(
                {
                    try {
                        continuation.resume(future.get())
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                },
                ContextCompat.getMainExecutor(this),
            )
        }

    companion object {
        private const val TAG = "MonitorService"
        private const val STALL_AFTER_MS = 5_000L

        const val ACTION_START = "io.github.urfdvw.eyes.START"
        const val ACTION_STOP = "io.github.urfdvw.eyes.STOP"
        const val ACTION_ACK_ALARM = "io.github.urfdvw.eyes.ACK_ALARM"
        const val ACTION_RECALIBRATE = "io.github.urfdvw.eyes.RECALIBRATE"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, MonitorService::class.java).setAction(ACTION_START),
            )
        }

        fun send(context: Context, action: String) {
            context.startService(Intent(context, MonitorService::class.java).setAction(action))
        }
    }
}
