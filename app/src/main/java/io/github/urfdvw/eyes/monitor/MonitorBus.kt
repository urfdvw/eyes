package io.github.urfdvw.eyes.monitor

import android.graphics.Bitmap
import io.github.urfdvw.eyes.core.MonitorSnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MonitorUiState(
    /** The service is in the foreground with the camera open, so the watch can start and stop detection. */
    val ready: Boolean = false,
    /** Detection is on. */
    val running: Boolean = false,
    val frontCamera: Boolean = true,
    val snapshot: MonitorSnapshot? = null,
    /** A problem the user should see, such as a missing camera or frames that stopped coming. */
    val problem: String? = null,
    /** No camera frames for a while: nothing can raise an alarm. */
    val stalled: Boolean = false,
    /** Another app took the camera; it is reopened when that app lets go. */
    val cameraInUse: Boolean = false,
)

/** Requests from the watch, handled by the running service. */
enum class MonitorCommand { START, STOP, ACK_ALARM }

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

    private val _commands = MutableSharedFlow<MonitorCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<MonitorCommand> = _commands.asSharedFlow()

    /**
     * Passes [command] to the running service. Returns false when there is none: the camera
     * can only be opened while the app is visible, so the watch cannot start one.
     */
    fun command(command: MonitorCommand): Boolean =
        _state.value.ready && _commands.tryEmit(command)

    fun update(transform: (MonitorUiState) -> MonitorUiState) = _state.update(transform)

    fun publishPreview(frame: PreviewFrame?) {
        _preview.value = frame
    }

    fun reset() {
        _state.value = MonitorUiState()
        _preview.value = null
    }
}
