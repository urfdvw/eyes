package io.github.urfdvw.eyes.pebble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import org.json.JSONArray
import org.json.JSONException
import java.util.UUID

/**
 * Receives the watchapp's messages through the classic PebbleKit broadcast, as a second route
 * beside PebbleKit 2. Constants are those of the original PebbleKit Android library.
 *
 * Registered at runtime while the camera service runs: Android does not deliver implicit
 * broadcasts to receivers declared in the manifest. Any app could send this broadcast; the
 * worst it could do is start or stop detection.
 */
class ClassicPebbleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RECEIVE) return
        val uuid = IntentCompat.getSerializableExtra(intent, EXTRA_UUID, UUID::class.java)
        if (uuid != PebbleProtocol.WATCHAPP_UUID) return

        val transactionId = intent.getIntExtra(EXTRA_TRANSACTION_ID, -1)
        if (transactionId in 0..255) {
            context.sendBroadcast(Intent(ACTION_ACK).putExtra(EXTRA_TRANSACTION_ID, transactionId))
        }
        val keys = parseKeys(intent.getStringExtra(EXTRA_MSG_DATA)) ?: return
        WatchMessages.handle(context, keys, "（经典）")
    }

    /** msg_data is a JSON array of tuples: [{"key": 11, "type": "uint", "length": 1, "value": 1}]. */
    private fun parseKeys(json: String?): Set<UInt>? {
        if (json.isNullOrEmpty()) return null
        return try {
            val tuples = JSONArray(json)
            (0 until tuples.length()).map { tuples.getJSONObject(it).getLong("key").toUInt() }.toSet()
        } catch (e: JSONException) {
            Log.w(TAG, "Unreadable message from the watch", e)
            null
        }
    }

    companion object {
        private const val TAG = "ClassicPebble"
        private const val ACTION_RECEIVE = "com.getpebble.action.app.RECEIVE"
        private const val ACTION_ACK = "com.getpebble.action.app.ACK"
        private const val EXTRA_UUID = "uuid"
        private const val EXTRA_TRANSACTION_ID = "transaction_id"
        private const val EXTRA_MSG_DATA = "msg_data"

        fun register(context: Context): ClassicPebbleReceiver {
            val receiver = ClassicPebbleReceiver()
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(ACTION_RECEIVE),
                ContextCompat.RECEIVER_EXPORTED,
            )
            return receiver
        }
    }
}
