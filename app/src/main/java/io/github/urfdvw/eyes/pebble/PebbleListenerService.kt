package io.github.urfdvw.eyes.pebble

import android.util.Log
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorService
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Receives the watchapp's messages: "I'm awake" and requests for the current status. */
class PebbleListenerService : BasePebbleListenerService() {

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != PebbleProtocol.WATCHAPP_UUID) return ReceiveResult.Nack

        if (data.containsKey(PebbleProtocol.KEY_ACK) && MonitorBus.state.value.running) {
            runCatching { MonitorService.send(this, MonitorService.ACTION_ACK_ALARM) }
                .onFailure { Log.w(TAG, "Could not pass on the acknowledgement", it) }
        }
        if (data.containsKey(PebbleProtocol.KEY_HELLO)) {
            // Answer after this message has been acknowledged.
            coroutineScope.launch {
                delay(REPLY_DELAY_MS)
                PebbleLink.get(this@PebbleListenerService).send(PebbleProtocol.status(MonitorBus.state.value))
            }
        }
        return ReceiveResult.Ack
    }

    private companion object {
        const val TAG = "PebbleListener"
        const val REPLY_DELAY_MS = 200L
    }
}
