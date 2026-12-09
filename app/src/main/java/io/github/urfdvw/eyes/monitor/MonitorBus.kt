package io.github.urfdvw.eyes.monitor

import android.graphics.Bitmap
import io.github.urfdvw.eyes.core.MonitorSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MonitorUiState(
    val running: Boolean = false,
    val frontCamera: Boolean = true,
    val snapshot: MonitorSnapshot? = null,
    /** A problem the user should see, such as a missing camera or frames that stopped coming. */
    val problem: String? = null,
    /** No camera frames for a while: nothing can raise an alarm. */
    val stalled: Boolean = false,
)

/** Debug frame: the upright camera image the snapshot was computed on. */
class PreviewFrame(val bitmap: Bitmap, val frontCamera: Boolean)

/** Shares the monitoring state between the service and the screens in the same process. */
object MonitorBus {
    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    private val _preview = MutableStateFlow<PreviewFrame?>(null)
    val preview: StateFlow<PreviewFrame?> = _preview.asStateFlow()

    /** Set while the main screen is visible, so frames are only converted when someone looks. */
    @Volatile
    var previewEnabled: Boolean = false

    fun update(transform: (MonitorUiState) -> MonitorUiState) = _state.update(transform)

    fun publishPreview(frame: PreviewFrame?) {
        _preview.value = frame
    }

    fun reset() {
        _state.value = MonitorUiState()
        _preview.value = null
    }
}
