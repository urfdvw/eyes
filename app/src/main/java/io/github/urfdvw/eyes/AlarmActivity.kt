package io.github.urfdvw.eyes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.urfdvw.eyes.core.AlertLevel
import io.github.urfdvw.eyes.monitor.MonitorBus
import io.github.urfdvw.eyes.monitor.MonitorService

/** Full-screen alarm, shown over the lock screen. The alarm only stops from here or the notification. */
class AlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        setContent {
            MaterialTheme {
                val state by MonitorBus.state.collectAsStateWithLifecycle()
                val alarming = state.running && state.snapshot?.level == AlertLevel.ALARM
                LaunchedEffect(alarming) { if (!alarming) finish() }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFC62828))
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("醒醒！", color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Bold)
                    Text("闭眼或低头太久了", color = Color.White, fontSize = 22.sp)
                    Button(
                        onClick = {
                            MonitorService.send(this@AlarmActivity, MonitorService.ACTION_ACK_ALARM)
                            finish()
                        },
                        modifier = Modifier
                            .padding(top = 64.dp)
                            .fillMaxWidth()
                            .height(96.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFFC62828),
                        ),
                    ) {
                        Text("我醒了", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
