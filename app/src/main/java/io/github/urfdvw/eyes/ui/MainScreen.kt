package io.github.urfdvw.eyes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.urfdvw.eyes.core.AlertLevel
import io.github.urfdvw.eyes.core.FrameState
import io.github.urfdvw.eyes.core.MonitorSnapshot
import io.github.urfdvw.eyes.core.NormRect
import io.github.urfdvw.eyes.monitor.MonitorUiState
import io.github.urfdvw.eyes.monitor.PreviewFrame
import io.github.urfdvw.eyes.settings.AppSettings
import java.util.Locale
import kotlin.math.roundToInt

data class PebbleUiState(
    val phoneAppInstalled: Boolean = false,
    val watches: List<String> = emptyList(),
    /** Result of the last test, shown under the buttons. */
    val message: String? = null,
    /** Recent messages from the watch, newest first. */
    val log: List<String> = emptyList(),
)

class MainActions(
    val start: () -> Unit,
    val stop: () -> Unit,
    val grantCamera: () -> Unit,
    val exit: () -> Unit,
    val recalibrate: () -> Unit,
    val acknowledge: () -> Unit,
    val changeSettings: ((AppSettings) -> AppSettings) -> Unit,
    val openOnWatch: () -> Unit,
    val testWatch: () -> Unit,
)

@Composable
fun MainScreen(
    state: MonitorUiState,
    preview: PreviewFrame?,
    settings: AppSettings,
    cameraAllowed: Boolean,
    pebble: PebbleUiState,
    actions: MainActions,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Eyes", style = MaterialTheme.typography.headlineMedium)

            val snapshot = state.snapshot.takeIf { state.running }
            if (snapshot?.level == AlertLevel.ALARM) AlarmBanner(actions.acknowledge)

            state.problem?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
            if (state.cameraInUse) {
                Text(
                    "摄像头正被其他应用使用，对方用完后会自动重新打开",
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }

            StatusCard(state, snapshot, cameraAllowed)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.running) {
                    Button(onClick = actions.stop) { Text("停止监测") }
                    OutlinedButton(onClick = actions.recalibrate) { Text("重新校准") }
                } else if (cameraAllowed) {
                    Button(onClick = actions.start) { Text("开始监测") }
                    if (state.ready) OutlinedButton(onClick = actions.exit) { Text("退出待命") }
                }
            }

            if (state.ready && preview != null) {
                DebugPreview(preview, snapshot)
            }

            HorizontalDivider()
            CameraChoice(settings.useFrontCamera) { front ->
                actions.changeSettings { it.copy(useFrontCamera = front) }
            }

            HorizontalDivider()
            SettingSlider("闭眼提醒", "秒", settings.warnSeconds, 2..30) { v ->
                actions.changeSettings { it.copy(warnSeconds = v) }
            }
            SettingSlider("报警（闭眼或低头）", "秒", settings.alarmSeconds, 5..120) { v ->
                actions.changeSettings { it.copy(alarmSeconds = v) }
            }
            SettingSlider("低头判定：比校准姿势低", "度", settings.headDownDegrees, 10..45) { v ->
                actions.changeSettings { it.copy(headDownDegrees = v) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("监测时保持亮屏", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.keepScreenOn,
                    onCheckedChange = { on -> actions.changeSettings { it.copy(keepScreenOn = on) } },
                )
            }

            HorizontalDivider()
            PebbleSection(pebble, actions)

            HorizontalDivider()
            PermissionSection(cameraAllowed, actions)
        }
    }
}

@Composable
private fun AlarmBanner(onAcknowledge: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFC62828))) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("报警中", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Button(
                onClick = onAcknowledge,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFC62828)),
            ) { Text("我醒了") }
        }
    }
}

@Composable
private fun StatusCard(state: MonitorUiState, snapshot: MonitorSnapshot?, cameraAllowed: Boolean) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!state.running) {
                if (state.ready) {
                    Text("待命中", style = MaterialTheme.typography.titleLarge)
                    Text("摄像头已打开。点“开始监测”或在手表上按中键开始；手表上长按中键停止。")
                } else {
                    Text("未就绪", style = MaterialTheme.typography.titleLarge)
                    if (!cameraAllowed) Text("需要摄像头权限，见下方“权限”。")
                }
                return@Column
            }
            if (snapshot == null) {
                Text("正在打开摄像头…", style = MaterialTheme.typography.titleLarge)
                return@Column
            }
            Text(
                stateLabel(snapshot.state),
                color = stateColor(snapshot.state),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text("级别：${levelLabel(snapshot.level)}")
            Text("闭眼 ${seconds(snapshot.eyesClosedMs)} 秒 · 闭眼或低头 ${seconds(snapshot.drowsyMs)} 秒")
            snapshot.target?.let { face ->
                val baseline = snapshot.baselinePitch?.let { "，基线 ${it.roundToInt()}°" } ?: ""
                Text("俯仰角 ${face.pitchDegrees.roundToInt()}°$baseline，偏航 ${face.yawDegrees.roundToInt()}°")
                Text("睁眼概率 左 ${probability(face.leftEyeOpen)} / 右 ${probability(face.rightEyeOpen)}")
            }
            if (snapshot.otherFaces.isNotEmpty()) {
                Text("画面中另有 ${snapshot.otherFaces.size} 张脸（已忽略）")
            }
        }
    }
}

@Composable
private fun DebugPreview(frame: PreviewFrame, snapshot: MonitorSnapshot?) {
    val bitmap = frame.bitmap
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .height(320.dp)
                .aspectRatio(bitmap.width.toFloat() / bitmap.height, matchHeightConstraintsFirst = true)
                // Front camera: mirror, like looking into a mirror.
                .graphicsLayer { if (frame.frontCamera) scaleX = -1f },
        ) {
            Image(
                bitmap = image,
                contentDescription = "摄像头画面",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (snapshot == null) return@Canvas
                snapshot.otherFaces.forEach { drawBox(it.bounds, Color.LightGray) }
                snapshot.target?.let { drawBox(it.bounds, stateColor(snapshot.state)) }
                snapshot.shoulders?.let { s ->
                    val y = s.centerY * size.height
                    drawLine(
                        color = stateColor(snapshot.state),
                        start = Offset((s.centerX - s.width / 2) * size.width, y),
                        end = Offset((s.centerX + s.width / 2) * size.width, y),
                        strokeWidth = 4.dp.toPx(),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawBox(rect: NormRect, color: Color) {
    drawRect(
        color = color,
        topLeft = Offset(rect.left * size.width, rect.top * size.height),
        size = Size(rect.width * size.width, rect.height * size.height),
        style = Stroke(width = 3.dp.toPx()),
    )
}

@Composable
private fun CameraChoice(front: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Text("摄像头", style = MaterialTheme.typography.titleMedium)
        Row {
            listOf(true to "前置", false to "后置").forEach { (value, label) ->
                Row(
                    modifier = Modifier
                        .selectable(selected = front == value, role = Role.RadioButton) { onChange(value) }
                        .padding(end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = front == value, onClick = null)
                    Spacer(Modifier.width(4.dp))
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun SettingSlider(label: String, unit: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var current by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Text("$label：${current.roundToInt()} $unit")
        Slider(
            value = current,
            onValueChange = { current = it },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = range.last - range.first - 1,
            onValueChangeFinished = { onChange(current.roundToInt()) },
        )
    }
}

@Composable
private fun PebbleSection(pebble: PebbleUiState, actions: MainActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Pebble 手表", style = MaterialTheme.typography.titleMedium)
        val status = when {
            !pebble.phoneAppInstalled -> "没有找到 Pebble 手机应用"
            pebble.watches.isEmpty() -> "手表未连接"
            else -> "已连接：" + pebble.watches.joinToString("、")
        }
        Text(status)
        Text(
            "提醒、报警和检测中断只通过手表振动，手机不响。手表上按中键开始监测，长按中键停止，" +
                "报警时按中键即为“我醒了”。手表应用不在前台时，有提醒或报警会自动打开它。" +
                "手表应用 eyes.pbw 需要先在 Pebble 手机应用里安装。",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = actions.openOnWatch, enabled = pebble.phoneAppInstalled) { Text("在手表上打开") }
            OutlinedButton(onClick = actions.testWatch, enabled = pebble.phoneAppInstalled) { Text("测试振动") }
        }
        pebble.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("收到的手表消息", style = MaterialTheme.typography.labelLarge)
        if (pebble.log.isEmpty()) {
            Text("还没有", style = MaterialTheme.typography.bodySmall)
        } else {
            pebble.log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun PermissionSection(cameraAllowed: Boolean, actions: MainActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("权限", style = MaterialTheme.typography.titleMedium)
        PermissionRow("摄像头（必需）", cameraAllowed, "授予", actions.grantCamera)
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, buttonLabel: String?, onClick: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        when {
            granted -> Text("已授予", color = Color(0xFF2E7D32))
            buttonLabel != null && onClick != null -> OutlinedButton(onClick = onClick) { Text(buttonLabel) }
            else -> Text("未授予", color = MaterialTheme.colorScheme.error)
        }
    }
}

fun stateLabel(state: FrameState): String = when (state) {
    FrameState.CALIBRATING -> "校准中，请保持正常坐姿"
    FrameState.AWAKE -> "清醒"
    FrameState.EYES_CLOSED -> "闭眼"
    FrameState.HEAD_DOWN -> "低头"
    FrameState.UNKNOWN -> "无法判断"
    FrameState.ABSENT -> "未检测到人"
}

fun stateColor(state: FrameState): Color = when (state) {
    FrameState.CALIBRATING -> Color(0xFF1565C0)
    FrameState.AWAKE -> Color(0xFF2E7D32)
    FrameState.EYES_CLOSED, FrameState.HEAD_DOWN -> Color(0xFFEF6C00)
    FrameState.UNKNOWN, FrameState.ABSENT -> Color(0xFF757575)
}

private fun levelLabel(level: AlertLevel): String = when (level) {
    AlertLevel.NORMAL -> "正常"
    AlertLevel.WARNING -> "已提醒"
    AlertLevel.ALARM -> "报警"
}

private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1f", ms / 1000f)

private fun probability(value: Float?): String =
    value?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "—"
