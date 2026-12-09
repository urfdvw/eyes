package io.github.urfdvw.eyes.pebble

import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID

/** Receives the watchapp's messages through PebbleKit 2. */
class PebbleListenerService : BasePebbleListenerService() {

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != PebbleProtocol.WATCHAPP_UUID) return ReceiveResult.Nack
        WatchMessages.handle(this, data.keys, "")
        return ReceiveResult.Ack
    }

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == PebbleProtocol.WATCHAPP_UUID) WatchMessages.appOpened(this)
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == PebbleProtocol.WATCHAPP_UUID) WatchMessages.note("手表上关闭了 Eyes")
    }
}
