package io.github.urfdvw.eyes.pebble

import android.content.Context
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorCommand
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles messages from the watchapp, whichever way they arrived: PebbleKit 2 or the classic
 * PebbleKit broadcast. The same message may arrive both ways; every action is safe to repeat.
 *
 * Also keeps a short log of what came in, shown on the phone, so a broken link can be told
 * apart from a message that arrived and was not acted on.
 */
object WatchMessages {

    private val scope = MainScope()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    fun handle(context: Context, keys: Set<UInt>, route: String) {
        note("收到$route：" + keys.joinToString("、") { keyName(it) })
        var reply = PebbleProtocol.KEY_HELLO in keys
        if (PebbleProtocol.KEY_ACK in keys && MonitorBus.state.value.running) {
            MonitorBus.command(MonitorCommand.ACK_ALARM)
        }
        if (PebbleProtocol.KEY_START in keys && !MonitorBus.command(MonitorCommand.START)) {
            note("手机未待命，无法开始：请先打开 Eyes")
            reply = true
        }
        if (PebbleProtocol.KEY_STOP in keys && !MonitorBus.command(MonitorCommand.STOP)) {
            reply = true
        }
        if (reply) sendStatusSoon(context)
    }

    /** The watchapp was opened: show it the current state right away. */
    fun appOpened(context: Context) {
        note("手表上打开了 Eyes")
        sendStatusSoon(context)
    }

    fun note(text: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        _log.update { (listOf("$time $text") + it).take(LOG_SIZE) }
    }

    private fun sendStatusSoon(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            // After the incoming message has been acknowledged.
            delay(REPLY_DELAY_MS)
            PebbleLink.get(appContext).send(PebbleProtocol.status(MonitorBus.state.value))
        }
    }

    private fun keyName(key: UInt): String = when (key) {
        PebbleProtocol.KEY_START -> "开始"
        PebbleProtocol.KEY_STOP -> "停止"
        PebbleProtocol.KEY_ACK -> "我醒了"
        PebbleProtocol.KEY_HELLO -> "查询状态"
        else -> "键 $key"
    }

    private const val LOG_SIZE = 6
    private const val REPLY_DELAY_MS = 200L
}
