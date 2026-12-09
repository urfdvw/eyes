package io.github.urfdvw.eyes.pebble

import io.github.urfdvw.eyes.alert.Notifier
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorCommand
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Receives the watchapp's messages: start, stop, "I'm awake" and requests for the current status. */
class PebbleListenerService : BasePebbleListenerService() {

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != PebbleProtocol.WATCHAPP_UUID) return ReceiveResult.Nack

        var reply = data.containsKey(PebbleProtocol.KEY_HELLO)
        if (data.containsKey(PebbleProtocol.KEY_ACK) && MonitorBus.state.value.running) {
            MonitorBus.command(MonitorCommand.ACK_ALARM)
        }
        if (data.containsKey(PebbleProtocol.KEY_START) && !MonitorBus.command(MonitorCommand.START)) {
            // Not in standby: the camera may only be opened after the user taps on the phone.
            Notifier(this).apply { createChannels() }.showStartRequest()
            reply = true
        }
        if (data.containsKey(PebbleProtocol.KEY_STOP) && !MonitorBus.command(MonitorCommand.STOP)) {
            reply = true
        }
        if (reply) {
            // Answer after this message has been acknowledged.
            coroutineScope.launch {
                delay(REPLY_DELAY_MS)
                PebbleLink.get(this@PebbleListenerService).send(PebbleProtocol.status(MonitorBus.state.value))
            }
        }
        return ReceiveResult.Ack
    }

    private companion object {
        const val REPLY_DELAY_MS = 200L
    }
}
