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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorService
import io.github.urfdvw.eyes.settings.AppSettings
import io.github.urfdvw.eyes.settings.SettingsRepository
import io.github.urfdvw.eyes.ui.MainActions
import io.github.urfdvw.eyes.ui.MainScreen
import io.github.urfdvw.eyes.ui.PermissionState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var settingsRepository: SettingsRepository

    /** Bumped on resume and after permission requests, so the permission list is read again. */
    private val permissionTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)

        setContent {
            MaterialTheme {
                val state by MonitorBus.state.collectAsStateWithLifecycle()
                val preview by MonitorBus.preview.collectAsStateWithLifecycle()
                val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
                val tick by permissionTick
                val permissions = remember(tick) { readPermissions() }
                val scope = rememberCoroutineScope()

                val startLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { result ->
                    permissionTick.intValue++
                    if (result[Manifest.permission.CAMERA] == true) MonitorService.start(this)
                }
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
                    actions = MainActions(
                        start = {
                            if (permissions.camera) {
                                MonitorService.start(this)
                            } else {
                                startLauncher.launch(startPermissions())
                            }
                        },
                        stop = { MonitorService.send(this, MonitorService.ACTION_STOP) },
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

    override fun onResume() {
        super.onResume()
        permissionTick.intValue++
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

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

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
