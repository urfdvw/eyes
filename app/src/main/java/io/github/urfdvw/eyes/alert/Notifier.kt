package io.github.urfdvw.eyes.alert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.urfdvw.eyes.MainActivity
import io.github.urfdvw.eyes.R
import io.github.urfdvw.eyes.monitor.MonitorService

/**
 * Only the notification Android requires for the camera service. Alerts go to the watch, so the
 * app does not ask for the notification permission; without it, Android 13 and later keep this
 * notification out of the shade but the service runs all the same.
 */
class Notifier(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MONITOR, "待命和监测", NotificationManager.IMPORTANCE_LOW).apply {
                description = "摄像头打开期间常驻的通知"
            }
        )
        // Channels of earlier versions, which alerted on the phone.
        OLD_CHANNELS.forEach { manager.deleteNotificationChannel(it) }
    }

    fun serviceNotification(monitoring: Boolean): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setOngoing(true)
            .setContentIntent(openApp())
        return if (monitoring) {
            builder
                .setContentTitle("正在监测")
                .setContentText("闭眼或低头过久时手表振动")
                .addAction(0, "停止", serviceAction(MonitorService.ACTION_STOP, REQUEST_STOP))
                .build()
        } else {
            builder
                .setContentTitle("待命中，摄像头已打开")
                .setContentText("在手表或手机上开始监测")
                .addAction(0, "退出", serviceAction(MonitorService.ACTION_EXIT, REQUEST_EXIT))
                .build()
        }
    }

    fun updateServiceNotification(monitoring: Boolean) {
        manager.notify(ID_MONITOR, serviceNotification(monitoring))
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun serviceAction(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        context,
        requestCode,
        Intent(context, MonitorService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ID_MONITOR = 1

        private const val CHANNEL_MONITOR = "monitor"
        private val OLD_CHANNELS = listOf("warning", "alarm")

        private const val REQUEST_OPEN = 10
        private const val REQUEST_STOP = 11
        private const val REQUEST_EXIT = 14
    }
}
