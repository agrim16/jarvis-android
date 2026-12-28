package com.agrim.jarvis

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.agrim.jarvis.brain.CommandEngine
import com.agrim.jarvis.brain.CommandResult
import com.agrim.jarvis.voice.AssistantService

class MainActivity : ComponentActivity() {
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) startAssistantService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                var active by remember { mutableStateOf(false) }
                var transcript by remember { mutableStateOf(intent.getStringExtra(AssistantService.EXTRA_WAKE_TEXT).orEmpty()) }
                var result by remember { mutableStateOf<CommandResult?>(null) }
                var settings by remember { mutableStateOf(false) }

                DisposableEffect(Unit) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            val spoken = intent?.getStringExtra(AssistantService.EXTRA_COMMAND).orEmpty()
                            transcript = spoken
                            result = CommandEngine.execute(this@MainActivity, spoken)
                            this@MainActivity.getSharedPreferences("jarvis_state", Context.MODE_PRIVATE).edit().remove("pending_command").apply()
                        }
                    }
                    val filter = IntentFilter(AssistantService.ACTION_COMMAND)
                    if (Build.VERSION.SDK_INT >= 33) {
                        registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    } else {
                        @Suppress("DEPRECATION")
                        registerReceiver(receiver, filter)
                    }
                    val pending = getSharedPreferences("jarvis_state", MODE_PRIVATE).getString("pending_command", null)
                    if (!pending.isNullOrBlank()) {
                        transcript = pending
                        result = CommandEngine.execute(this@MainActivity, pending)
                        getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().remove("pending_command").apply()
                    }
                    onDispose { unregisterReceiver(receiver) }
                }

                JarvisScreen(
                    active = active,
                    transcript = transcript,
                    result = result,
                    onStart = { requestPermissionsAndStart(); active = true },
                    onStop = {
                        stopService(Intent(this, AssistantService::class.java).setAction(AssistantService.ACTION_STOP))
                        active = false
                    },
                    onSettings = { settings = true }
                )
                if (settings) AlertDialog(
                    onDismissRequest = { settings = false },
                    title = { Text("Voice settings") },
                    text = { Text("Wake phrase: Hey Jarvis\nSpeech engine: Android recognition service\nOffline recognition is requested when supported.\nKeep the ongoing notification enabled while listening.") },
                    confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) startAssistantService() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun startAssistantService() {
        ContextCompat.startForegroundService(this, Intent(this, AssistantService::class.java))
    }
}

@Composable
private fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF42D9FF),
            secondary = Color(0xFF00A6C8),
            background = Color(0xFF050B16),
            surface = Color(0xFF101C2D)
        ),
        content = content
    )
}

@Composable
private fun JarvisScreen(
    active: Boolean,
    transcript: String,
    result: CommandResult?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSettings: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "pulse"
    )
    val cyan = Color(0xFF42D9FF)
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF0B1B30), Color(0xFF050A13)))
        )
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("J.A.R.V.I.S", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("PERSONAL AI SYSTEM", color = cyan.copy(alpha = .8f), fontSize = 10.sp, letterSpacing = 2.sp)
                }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings", tint = cyan) }
            }
            Spacer(Modifier.height(34.dp))
            Box(Modifier.size(218.dp).scale(pulse), contentAlignment = Alignment.Center) {
                Box(Modifier.size(208.dp).border(1.dp, cyan.copy(alpha = .25f), CircleShape).padding(12.dp).border(1.dp, cyan.copy(alpha = .45f), CircleShape))
                Box(
                    Modifier.size(158.dp)
                        .background(Brush.radialGradient(listOf(Color(0xFF1D789A), Color(0xFF0B2942), Color(0xFF081323))), CircleShape)
                        .border(1.dp, cyan.copy(alpha = .8f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("J", color = Color.White, fontSize = 78.sp, fontWeight = FontWeight.Light)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(if (active) "SYSTEM ONLINE" else "SYSTEM STANDBY", color = if (active) cyan else Color(0xFF9AAABD), fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
            Text(if (active) "Say “Hey Jarvis”" else "Your assistant is ready", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(20.dp))
            InfoPanel(title = "LIVE TRANSCRIPT", body = transcript.ifBlank { if (active) "Listening for the wake phrase…" else "Start voice mode to begin." })
            Spacer(Modifier.height(12.dp))
            InfoPanel(
                title = "ACTIVITY",
                body = result?.let { "${it.title}\n${it.detail}" } ?: "Awaiting your command\nTry: “open calculator” • “what is 5 plus 5”"
            )
            Spacer(Modifier.weight(1f))
            Button(
                onClick = if (active) onStop else onStart,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (active) Color(0xFF8B3346) else Color(0xFF087F9F)),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(if (active) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text(if (active) "STOP LISTENING" else "ACTIVATE JARVIS", fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text("Local commands • No subscription required", color = Color(0xFF71869D), fontSize = 11.sp)
        }
    }
}

@Composable
private fun InfoPanel(title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF101C2D)),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(17.dp)) {
            Text(title, color = Color(0xFF42D9FF), fontSize = 10.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(body, color = Color(0xFFD7E7F4), fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}
