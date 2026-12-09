package io.github.urfdvw.eyes.alert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.urfdvw.eyes.AlarmActivity
import io.github.urfdvw.eyes.MainActivity
import io.github.urfdvw.eyes.R
import io.github.urfdvw.eyes.monitor.MonitorService

class Notifier(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_MONITOR, "待命和监测", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "待命和监测时常驻的通知"
                },
                NotificationChannel(CHANNEL_WARNING, "闭眼提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "闭眼达到设定秒数时提醒"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400)
                },
                NotificationChannel(CHANNEL_ALARM, "报警", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "报警时弹出全屏页面。声音由应用自己播放"
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        )
    }

    fun serviceNotification(monitoring: Boolean): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setOngoing(true)
            .setContentIntent(openApp())
        return if (monitoring) {
            builder
                .setContentTitle("正在监测")
                .setContentText("闭眼或低头过久会提醒并报警")
                .addAction(0, "停止", serviceAction(MonitorService.ACTION_STOP, REQUEST_STOP))
                .build()
        } else {
            builder
                .setContentTitle("待命中，摄像头已打开")
                .setContentText("在 Pebble 手表上按中键开始监测")
                .addAction(0, "退出", serviceAction(MonitorService.ACTION_EXIT, REQUEST_EXIT))
                .build()
        }
    }

    fun updateServiceNotification(monitoring: Boolean) {
        manager.notify(ID_MONITOR, serviceNotification(monitoring))
    }

    /** The watch asked to start while the app was not in standby; a tap on the phone is needed. */
    fun showStartRequest() {
        val start = PendingIntent.getActivity(
            context,
            REQUEST_START,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_START_MONITORING)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_WARNING)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setContentTitle("手表请求开始监测")
            .setContentText("点按开始")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(start)
            .setAutoCancel(true)
            .build()
        manager.notify(ID_START_REQUEST, notification)
    }

    fun cancelStartRequest() = manager.cancel(ID_START_REQUEST)

    fun showWarning(closedSeconds: Int) {
        val notification = NotificationCompat.Builder(context, CHANNEL_WARNING)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setContentTitle("检测到闭眼")
            .setContentText("已经闭眼 $closedSeconds 秒")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        manager.notify(ID_WARNING, notification)
    }

    fun cancelWarning() = manager.cancel(ID_WARNING)

    fun showAlarm() {
        val fullScreen = PendingIntent.getActivity(
            context,
            REQUEST_ALARM_SCREEN,
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setContentTitle("醒醒！")
            .setContentText("闭眼或低头太久了")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .addAction(0, "我醒了", serviceAction(MonitorService.ACTION_ACK_ALARM, REQUEST_ACK))
            .build()
        manager.notify(ID_ALARM, notification)
    }

    fun cancelAlarm() = manager.cancel(ID_ALARM)

    fun showStalled() {
        val notification = NotificationCompat.Builder(context, CHANNEL_WARNING)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setContentTitle("检测中断")
            .setContentText("摄像头没有画面，现在不会报警")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp())
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(ID_STALLED, notification)
    }

    fun cancelStalled() = manager.cancel(ID_STALLED)

    fun cancelAll() {
        cancelWarning()
        cancelAlarm()
        cancelStalled()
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
        const val ID_WARNING = 2
        const val ID_ALARM = 3
        const val ID_STALLED = 4
        const val ID_START_REQUEST = 5

        private const val CHANNEL_MONITOR = "monitor"
        private const val CHANNEL_WARNING = "warning"
        private const val CHANNEL_ALARM = "alarm"

        private const val REQUEST_OPEN = 10
        private const val REQUEST_STOP = 11
        private const val REQUEST_ACK = 12
        private const val REQUEST_ALARM_SCREEN = 13
        private const val REQUEST_EXIT = 14
        private const val REQUEST_START = 15
    }
}
