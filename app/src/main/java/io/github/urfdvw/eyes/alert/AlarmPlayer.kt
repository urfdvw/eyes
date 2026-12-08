package io.github.urfdvw.eyes.alert

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import io.github.urfdvw.eyes.R

/**
 * Plays the alarm as loud as the phone allows.
 *
 * - Alarm usage: the alarm stream is not muted by the ringer's silent or vibrate mode.
 * - The alarm volume is raised to its maximum while playing and restored afterwards.
 * - The built-in speaker is chosen even when headphones or Bluetooth are connected.
 * - If the user granted Do Not Disturb access and Do Not Disturb blocks alarms, it is lifted
 *   while playing and restored afterwards.
 */
class AlarmPlayer(private val context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    private var player: MediaPlayer? = null
    private var savedAlarmVolume: Int? = null
    private var savedInterruptionFilter: Int? = null

    val isPlaying: Boolean get() = player != null

    fun start() {
        if (player != null) return
        liftDoNotDisturb()
        raiseVolume()
        player = try {
            createPlayer().also { it.start() }
        } catch (e: Exception) {
            Log.e(TAG, "Could not play the alarm sound", e)
            null
        }
        vibrate()
    }

    fun stop() {
        player?.let {
            runCatching { it.stop() }
            it.release()
        }
        player = null
        vibrator.cancel()
        restoreVolume()
        restoreDoNotDisturb()
    }

    private fun createPlayer(): MediaPlayer {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        return MediaPlayer().apply {
            setAudioAttributes(attributes)
            context.resources.openRawResourceFd(R.raw.alarm).use { setDataSource(it) }
            isLooping = true
            builtInSpeaker()?.let { setPreferredDevice(it) }
            prepare()
        }
    }

    private fun builtInSpeaker(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    private fun raiseVolume() {
        runCatching {
            savedAlarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
        }.onFailure { Log.w(TAG, "Could not raise the alarm volume", it) }
    }

    private fun restoreVolume() {
        val volume = savedAlarmVolume ?: return
        savedAlarmVolume = null
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0) }
    }

    private fun liftDoNotDisturb() {
        if (!notificationManager.isNotificationPolicyAccessGranted) return
        val current = notificationManager.currentInterruptionFilter
        val blocksAlarms = when (current) {
            NotificationManager.INTERRUPTION_FILTER_NONE -> true
            NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
                (notificationManager.notificationPolicy.priorityCategories and
                    NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) == 0
            else -> false
        }
        if (!blocksAlarms) return
        runCatching {
            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            savedInterruptionFilter = current
        }.onFailure { Log.w(TAG, "Could not lift Do Not Disturb", it) }
    }

    private fun restoreDoNotDisturb() {
        val filter = savedInterruptionFilter ?: return
        savedInterruptionFilter = null
        runCatching { notificationManager.setInterruptionFilter(filter) }
    }

    private fun vibrate() {
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(
                effect,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
            )
        }
    }

    private companion object {
        const val TAG = "AlarmPlayer"
    }
}
