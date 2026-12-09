package io.github.urfdvw.eyes.pebble

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends messages to the watchapp through the Pebble phone app. One instance per process;
 * sends are serialized because the watch handles one message at a time.
 */
class PebbleLink private constructor(context: Context) {

    private val sender = DefaultPebbleSender(context)
    private val mutex = Mutex()

    /**
     * Sends [data] to the watchapp and returns whether a watch got it.
     *
     * Only the app in the foreground on the watch receives messages. With [openIfClosed], the
     * watchapp is opened when another app is showing, and the message is sent again.
     */
    suspend fun send(data: PebbleDictionary, openIfClosed: Boolean = false): Boolean = mutex.withLock {
        val first = trySend(data) ?: return@withLock false
        if (first.values.any { it == TransmissionResult.Success }) return@withLock true
        if (!openIfClosed || first.values.none { it == TransmissionResult.FailedDifferentAppOpen }) {
            return@withLock false
        }
        startApp()
        delay(APP_START_DELAY_MS)
        trySend(data)?.values?.any { it == TransmissionResult.Success } == true
    }

    suspend fun openApp(): Boolean = mutex.withLock { startApp() }

    private suspend fun startApp(): Boolean = guarded {
        sender.startAppOnTheWatch(PebbleProtocol.WATCHAPP_UUID)
    }?.values?.any { it == TransmissionResult.Success } == true

    private suspend fun trySend(data: PebbleDictionary): Map<WatchIdentifier, TransmissionResult>? = guarded {
        sender.sendDataToPebble(PebbleProtocol.WATCHAPP_UUID, data)
    }

    /** No Pebble app, no watch, or a hung connection must never stop the monitor. */
    private suspend fun <T> guarded(block: suspend () -> T?): T? = try {
        withTimeoutOrNull(TIMEOUT_MS) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Pebble request failed", e)
        null
    }

    companion object {
        private const val TAG = "PebbleLink"
        private const val TIMEOUT_MS = 10_000L
        private const val APP_START_DELAY_MS = 2_000L

        @Volatile
        private var instance: PebbleLink? = null

        fun get(context: Context): PebbleLink =
            instance ?: synchronized(this) {
                instance ?: PebbleLink(context.applicationContext).also { instance = it }
            }
    }
}
