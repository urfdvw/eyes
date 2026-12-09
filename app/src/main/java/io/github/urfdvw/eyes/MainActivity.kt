package io.github.urfdvw.eyes

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorCommand
import io.github.urfdvw.eyes.monitor.MonitorService
import io.github.urfdvw.eyes.pebble.PebbleLink
import io.github.urfdvw.eyes.pebble.PebbleProtocol
import io.github.urfdvw.eyes.pebble.WatchMessages
import io.github.urfdvw.eyes.settings.AppSettings
import io.github.urfdvw.eyes.settings.SettingsRepository
import io.github.urfdvw.eyes.ui.MainActions
import io.github.urfdvw.eyes.ui.MainScreen
import io.github.urfdvw.eyes.ui.PebbleUiState
import io.rebble.pebblekit2.client.DefaultPebbleAndroidAppPicker
import io.rebble.pebblekit2.client.DefaultPebbleInfoRetriever
import io.rebble.pebblekit2.model.ConnectedWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var settingsRepository: SettingsRepository

    /** Bumped on resume and after the permission request, so the permission is read again. */
    private val permissionTick = mutableIntStateOf(0)

    private val cameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionTick.intValue++
        if (granted) MonitorService.standby(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)
        if (savedInstanceState == null && !cameraAllowed()) {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }

        setContent {
            MaterialTheme {
                val state by MonitorBus.state.collectAsStateWithLifecycle()
                val preview by MonitorBus.preview.collectAsStateWithLifecycle()
                val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
                val watchLog by WatchMessages.log.collectAsStateWithLifecycle()
                val tick by permissionTick
                val cameraAllowed = remember(tick) { cameraAllowed() }
                val scope = rememberCoroutineScope()
                val pebbleInstalled = remember(tick) {
                    DefaultPebbleAndroidAppPicker.getInstance(this).getAllEligibleApps().isNotEmpty()
                }
                val watchesFlow = remember(pebbleInstalled) { connectedWatches() }
                val watches by watchesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                var pebbleMessage by remember { mutableStateOf<String?>(null) }

                KeepScreenOn(state.running && settings.keepScreenOn)

                MainScreen(
                    state = state,
                    preview = preview,
                    settings = settings,
                    cameraAllowed = cameraAllowed,
                    pebble = PebbleUiState(
                        phoneAppInstalled = pebbleInstalled,
                        watches = watches.map { it.name },
                        message = pebbleMessage,
                        log = watchLog,
                    ),
                    actions = MainActions(
                        start = {
                            if (!MonitorBus.command(MonitorCommand.START)) MonitorService.start(this)
                        },
                        stop = { MonitorBus.command(MonitorCommand.STOP) },
                        grantCamera = { cameraPermission.launch(Manifest.permission.CAMERA) },
                        exit = { MonitorService.send(this, MonitorService.ACTION_EXIT) },
                        recalibrate = { MonitorService.send(this, MonitorService.ACTION_RECALIBRATE) },
                        acknowledge = { MonitorBus.command(MonitorCommand.ACK_ALARM) },
                        changeSettings = { transform -> scope.launch { settingsRepository.update(transform) } },
                        openOnWatch = {
                            scope.launch {
                                val opened = PebbleLink.get(this@MainActivity).openApp()
                                pebbleMessage = if (opened) "已在手表上打开" else "打开失败：手表未连接或未安装手表应用"
                            }
                        },
                        testWatch = {
                            scope.launch {
                                pebbleMessage = "发送中…"
                                val sent = PebbleLink.get(this@MainActivity).send(
                                    PebbleProtocol.status(MonitorBus.state.value, PebbleProtocol.EVENT_TEST),
                                    openIfClosed = true,
                                )
                                pebbleMessage = if (sent) "手表应已振动" else "发送失败：手表未连接或未安装手表应用"
                            }
                        },
                    ),
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        MonitorBus.previewEnabled = true
    }

    override fun onResume() {
        super.onResume()
        permissionTick.intValue++
        // Visible now, so the camera may be opened. It stays open after the app is left.
        if (cameraAllowed()) MonitorService.standby(this)
    }

    override fun onStop() {
        MonitorBus.previewEnabled = false
        super.onStop()
    }

    private fun connectedWatches(): Flow<List<ConnectedWatch>> =
        DefaultPebbleInfoRetriever(applicationContext).getConnectedWatches()
            .flowOn(Dispatchers.IO)
            .catch { emit(emptyList()) }

    private fun cameraAllowed() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
