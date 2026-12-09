package io.github.urfdvw.eyes

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorService
import io.github.urfdvw.eyes.pebble.PebbleLink
import io.github.urfdvw.eyes.pebble.PebbleProtocol
import io.github.urfdvw.eyes.settings.AppSettings
import io.github.urfdvw.eyes.settings.SettingsRepository
import io.github.urfdvw.eyes.ui.MainActions
import io.github.urfdvw.eyes.ui.MainScreen
import io.github.urfdvw.eyes.ui.PebbleUiState
import io.github.urfdvw.eyes.ui.PermissionState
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

    /** Bumped on resume and after permission requests, so the permission list is read again. */
    private val permissionTick = mutableIntStateOf(0)

    /** The watch asked to start while the app was not in standby, and the user tapped the notification. */
    private var startRequested = false

    /** Monitoring was requested before the camera was allowed. */
    private var startAfterPermission = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionTick.intValue++
        if (result[Manifest.permission.CAMERA] == true) {
            if (startAfterPermission) MonitorService.start(this) else MonitorService.standby(this)
        }
        startAfterPermission = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)
        if (savedInstanceState == null) {
            startRequested = intent?.action == ACTION_START_MONITORING
            if (!granted(Manifest.permission.CAMERA)) {
                startAfterPermission = startRequested
                startRequested = false
                permissionLauncher.launch(startPermissions())
            }
        }

        setContent {
            MaterialTheme {
                val state by MonitorBus.state.collectAsStateWithLifecycle()
                val preview by MonitorBus.preview.collectAsStateWithLifecycle()
                val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
                val tick by permissionTick
                val permissions = remember(tick) { readPermissions() }
                val scope = rememberCoroutineScope()
                val pebbleInstalled = remember(tick) {
                    DefaultPebbleAndroidAppPicker.getInstance(this).getAllEligibleApps().isNotEmpty()
                }
                val watchesFlow = remember(pebbleInstalled) { connectedWatches() }
                val watches by watchesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                var pebbleMessage by remember { mutableStateOf<String?>(null) }

                val notificationLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    permissionTick.intValue++
                    if (!granted) openNotificationSettings()
                }

                KeepScreenOn(state.running && settings.keepScreenOn)

                MainScreen(
                    state = state,
                    preview = preview,
                    settings = settings,
                    permissions = permissions,
                    pebble = PebbleUiState(
                        phoneAppInstalled = pebbleInstalled,
                        watches = watches.map { it.name },
                        message = pebbleMessage,
                    ),
                    actions = MainActions(
                        grantCamera = { permissionLauncher.launch(startPermissions()) },
                        exit = { MonitorService.send(this, MonitorService.ACTION_EXIT) },
                        recalibrate = { MonitorService.send(this, MonitorService.ACTION_RECALIBRATE) },
                        acknowledge = { MonitorService.send(this, MonitorService.ACTION_ACK_ALARM) },
                        changeSettings = { transform -> scope.launch { settingsRepository.update(transform) } },
                        requestNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings()
                            }
                        },
                        openDoNotDisturbAccess = {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        },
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
                        openFullScreenIntentAccess = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                        Uri.parse("package:$packageName"),
                                    )
                                )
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_START_MONITORING) startRequested = true
    }

    override fun onResume() {
        super.onResume()
        permissionTick.intValue++
        // Visible now, so the camera service may start. Standby lets the watch start monitoring.
        when {
            !granted(Manifest.permission.CAMERA) -> {
                if (startRequested) {
                    startAfterPermission = true
                    permissionLauncher.launch(startPermissions())
                }
            }
            startRequested -> MonitorService.start(this)
            else -> MonitorService.standby(this)
        }
        startRequested = false
    }

    override fun onStop() {
        MonitorBus.previewEnabled = false
        super.onStop()
    }

    private fun startPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.CAMERA)
        }

    private fun readPermissions(): PermissionState {
        val notificationManager = getSystemService(NotificationManager::class.java)
        return PermissionState(
            camera = granted(Manifest.permission.CAMERA),
            notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                granted(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                NotificationManagerCompat.from(this).areNotificationsEnabled()
            },
            doNotDisturbAccess = notificationManager.isNotificationPolicyAccessGranted,
            fullScreenIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                notificationManager.canUseFullScreenIntent()
            } else {
                true
            },
        )
    }

    private fun connectedWatches(): Flow<List<ConnectedWatch>> =
        DefaultPebbleInfoRetriever(applicationContext).getConnectedWatches()
            .flowOn(Dispatchers.IO)
            .catch { emit(emptyList()) }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_START_MONITORING = "io.github.urfdvw.eyes.START_MONITORING"
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
