package io.github.urfdvw.eyes.pebble

import io.github.urfdvw.eyes.core.AlertLevel
import io.github.urfdvw.eyes.core.FrameState
import io.github.urfdvw.eyes.monitor.MonitorUiState
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import java.util.UUID

/** Messages exchanged with the watchapp. Keys and values must match watch/package.json and watch/src/c/main.c. */
object PebbleProtocol {
    val WATCHAPP_UUID: UUID = UUID.fromString("af46ace4-f0c5-4001-a1b3-6975ec601d6c")

    // Phone to watch.
    const val KEY_RUNNING = 1u
    const val KEY_STATE = 2u
    const val KEY_LEVEL = 3u
    const val KEY_CLOSED_DS = 4u
    const val KEY_DROWSY_DS = 5u
    const val KEY_STALLED = 6u
    const val KEY_EVENT = 7u

    const val KEY_READY = 10u

    // Watch to phone.
    const val KEY_ACK = 8u
    const val KEY_HELLO = 9u
    const val KEY_START = 11u
    const val KEY_STOP = 12u

    const val EVENT_WARNING = 1
    const val EVENT_STALLED = 3
    const val EVENT_TEST = 4

    fun status(state: MonitorUiState, event: Int? = null): PebbleDictionary {
        val snapshot = state.snapshot
        val message = mutableMapOf<UInt, PebbleDictionaryItem>(
            KEY_READY to PebbleDictionaryItem.UInt8(if (state.ready) 1 else 0),
            KEY_RUNNING to PebbleDictionaryItem.UInt8(if (state.running) 1 else 0),
            KEY_STATE to PebbleDictionaryItem.UInt8(stateCode(snapshot?.state ?: FrameState.CALIBRATING)),
            KEY_LEVEL to PebbleDictionaryItem.UInt8(levelCode(snapshot?.level ?: AlertLevel.NORMAL)),
            KEY_CLOSED_DS to PebbleDictionaryItem.UInt16(deciseconds(snapshot?.eyesClosedMs ?: 0)),
            KEY_DROWSY_DS to PebbleDictionaryItem.UInt16(deciseconds(snapshot?.drowsyMs ?: 0)),
            KEY_STALLED to PebbleDictionaryItem.UInt8(if (state.stalled) 1 else 0),
        )
        if (event != null) message[KEY_EVENT] = PebbleDictionaryItem.UInt8(event)
        return message
    }

    private fun stateCode(state: FrameState): Int = when (state) {
        FrameState.CALIBRATING -> 0
        FrameState.AWAKE -> 1
        FrameState.EYES_CLOSED -> 2
        FrameState.HEAD_DOWN -> 3
        FrameState.UNKNOWN -> 4
        FrameState.ABSENT -> 5
    }

    private fun levelCode(level: AlertLevel): Int = when (level) {
        AlertLevel.NORMAL -> 0
        AlertLevel.WARNING -> 1
        AlertLevel.ALARM -> 2
    }

    private fun deciseconds(ms: Long): Int = (ms / 100).coerceIn(0, 9_999).toInt()
}
