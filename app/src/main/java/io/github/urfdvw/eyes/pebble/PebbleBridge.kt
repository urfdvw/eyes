package io.github.urfdvw.eyes.pebble

import android.content.Context
import io.github.urfdvw.eyes.core.AlertLevel
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the watchapp up to date while the service is in the foreground: about once a second
 * while monitoring, only on changes in standby, and at once when something happens. Alerts open
 * the watchapp if another app is showing on the watch.
 */
class PebbleBridge(context: Context) {

    private val link = PebbleLink.get(context)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val openNext = AtomicBoolean(false)

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val state = MonitorBus.state.value
            val open = openNext.getAndSet(false) || isAlerting(state)
            link.send(PebbleProtocol.status(state), openIfClosed = open)
            if (MonitorBus.state.value.running) {
                withTimeoutOrNull(STATUS_INTERVAL_MS) { wake.receive() }
            } else {
                wake.receive()
            }
        }
    }

    /**
     * Sends the current status now instead of waiting for the next second. With
     * [openWatchApp], the watchapp is opened if another app is showing on the watch.
     */
    fun sendNow(openWatchApp: Boolean = false) {
        if (openWatchApp) openNext.set(true)
        wake.trySend(Unit)
    }

    /** A one-off alert (warning, stalled camera): the watch vibrates once. */
    fun sendEvent(scope: CoroutineScope, event: Int) {
        scope.launch {
            link.send(PebbleProtocol.status(MonitorBus.state.value, event), openIfClosed = true)
        }
    }

    /** Tells the watch that the service is gone. Runs outside the service, which is ending. */
    fun sendStopped() {
        stoppedScope.launch { link.send(PebbleProtocol.status(MonitorUiState())) }
    }

    private fun isAlerting(state: MonitorUiState): Boolean =
        state.snapshot?.level == AlertLevel.ALARM

    private companion object {
        const val STATUS_INTERVAL_MS = 1_000L
        val stoppedScope = MainScope()
    }
}
