package com.agrim.jarvis

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.media.AudioAttributes
import android.provider.ContactsContract
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.agrim.jarvis.brain.AiClient
import com.agrim.jarvis.brain.ChatMessage
import com.agrim.jarvis.brain.CommandEngine
import com.agrim.jarvis.brain.ConversationStore
import com.agrim.jarvis.brain.SecureStore
import com.agrim.jarvis.voice.AssistantService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val activeState = mutableStateOf(false)
    private val wakeTextState = mutableStateOf("")
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val contactPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val selected = result.data?.data
            if (selected != null) {
                val number = contentResolver.query(selected, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                val pending = getSharedPreferences("jarvis_pending", MODE_PRIVATE)
                val body = pending.getString("body", "").orEmpty()
                val action = pending.getString("action", "message")
                if (!number.isNullOrBlank()) {
                    val next = when (action) {
                        "call" -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                        "whatsapp" -> {
                            val digits = number.filter { it.isDigit() }
                            val link = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(body))
                            Intent(Intent.ACTION_VIEW, link)
                        }
                        else -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).apply {
                            putExtra("sms_body", body)
                        }
                    }
                    try {
                        startActivity(next)
                        pending.edit().clear().apply()
                    } catch (_: Exception) {
                        if (action == "whatsapp") {
                            android.widget.Toast.makeText(this, "Couldn't open WhatsApp for this contact. Check that WhatsApp is installed and the contact has a valid number.", android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            android.widget.Toast.makeText(this, "Couldn't open the selected contact action.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            startAssistantService()
            activeState.value = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                val engine = tts
                engine?.setSpeechRate(0.94f)
                engine?.setPitch(1.0f)
                engine?.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                val preferred = Locale("en", "IN")
                val available = engine?.isLanguageAvailable(preferred) ?: TextToSpeech.LANG_NOT_SUPPORTED
                engine?.language = if (available >= TextToSpeech.LANG_AVAILABLE) preferred else Locale.US
            }
        }
        wakeTextState.value = intent.getStringExtra(AssistantService.EXTRA_WAKE_TEXT).orEmpty()
        activeState.value = getSharedPreferences("jarvis_state", MODE_PRIVATE).getBoolean("voice_active", false)
        setContent {
            JarvisTheme {
                val messages = remember {
                    mutableStateListOf<ChatMessage>().apply {
                        addAll(ConversationStore.load(this@MainActivity))
                    }
                }
                var draft by remember { mutableStateOf("") }
                var settingsOpen by remember { mutableStateOf(false) }
                var active by activeState
                var wakeText by wakeTextState
                val scope = rememberCoroutineScope()

                val speak: (String) -> Unit = { phrase ->
                    val enabled = getSharedPreferences("jarvis_settings", MODE_PRIVATE).getBoolean("voice_reply", true)
                    if (enabled && ttsReady) tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
                }

                val handleInput: (String) -> Unit = { raw ->
                    val prompt = raw.trim()
                    if (prompt.isNotEmpty()) {
                        val userMessage = ChatMessage("user", prompt)
                        messages.add(userMessage)
                        ConversationStore.append(this@MainActivity, userMessage)
                        val local = CommandEngine.execute(this@MainActivity, prompt)
                        if (local.title == "Choose contact") {
                            contactPicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                            val reply = ChatMessage("assistant", "${local.title}. ${local.detail}")
                            messages.add(reply)
                            ConversationStore.append(this@MainActivity, reply)
                            speak(reply.content)
                        } else if (local.title == "I heard you") {
                            val placeholder = ChatMessage("assistant", "Thinking…")
                            val placeholderIndex = messages.size
                            messages.add(placeholder)
                            scope.launch {
                                val answer = withContext(Dispatchers.IO) { AiClient.reply(this@MainActivity, prompt) }
                                val reply = ChatMessage("assistant", answer)
                                if (placeholderIndex < messages.size) messages[placeholderIndex] = reply else messages.add(reply)
                                ConversationStore.append(this@MainActivity, reply)
                                speak(answer)
                            }
                        } else {
                            val answer = "${local.title}. ${local.detail}"
                            val reply = ChatMessage("assistant", answer)
                            messages.add(reply)
                            ConversationStore.append(this@MainActivity, reply)
                            speak(answer)
                        }
                    }
                }

                DisposableEffect(Unit) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            val spoken = intent?.getStringExtra(AssistantService.EXTRA_COMMAND).orEmpty()
                            wakeText = spoken
                            if (intent?.action == AssistantService.ACTION_COMMAND) {
                                handleInput(spoken)
                                getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().remove("pending_command").apply()
                            }
                        }
                    }
                    val filter = IntentFilter().apply {
                        addAction(AssistantService.ACTION_COMMAND)
                        addAction(AssistantService.ACTION_PARTIAL)
                    }
                    if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    else {
                        @Suppress("DEPRECATION")
                        registerReceiver(receiver, filter)
                    }
                    val pending = getSharedPreferences("jarvis_state", MODE_PRIVATE).getString("pending_command", null)
                    if (!pending.isNullOrBlank()) {
                        wakeText = pending
                        handleInput(pending)
                        getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().remove("pending_command").apply()
                    }
                    onDispose { unregisterReceiver(receiver) }
                }

                JarvisScreen(
                    active = active,
                    wakeText = wakeText,
                    messages = messages,
                    draft = draft,
                    onDraftChange = { draft = it },
                    onSend = { handleInput(draft); draft = "" },
                    onStart = { requestPermissionsAndStart() },
                    onStop = {
                        stopService(Intent(this, AssistantService::class.java).setAction(AssistantService.ACTION_STOP))
                        activeState.value = false
                    },
                    onSettings = { settingsOpen = true },
                    onClear = {
                        messages.clear()
                        ConversationStore.clear(this@MainActivity)
                    }
                )

                if (settingsOpen) SettingsDialog(
                    onDismiss = { settingsOpen = false },
                    onEnableNotifications = {
                        try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) { }
                    },
                    onEnableOverlay = {
                        val overlayIntent = Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + packageName)
                        )
                        startActivity(overlayIntent)
                    },
                    onSave = { endpoint, model, key, voice ->
                        getSharedPreferences("jarvis_settings", MODE_PRIVATE).edit()
                            .putString("ai_endpoint", endpoint.trim())
                            .putString("ai_model", model.trim())
                            .putBoolean("voice_reply", voice)
                            .apply()
                        SecureStore.put(this@MainActivity, "api_key", key.trim())
                        settingsOpen = false
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        activeState.value = getSharedPreferences("jarvis_state", MODE_PRIVATE).getBoolean("voice_active", false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        activeState.value = true
        wakeTextState.value = intent.getStringExtra(AssistantService.EXTRA_WAKE_TEXT).orEmpty()
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            startAssistantService()
            activeState.value = true
        } else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun startAssistantService() {
        ContextCompat.startForegroundService(this, Intent(this, AssistantService::class.java))
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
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
    wakeText: String,
    messages: List<ChatMessage>,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSettings: () -> Unit,
    onClear: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.035f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
        label = "pulse"
    )
    val cyan = Color(0xFF42D9FF)
    Surface(Modifier.fillMaxSize(), color = Color(0xFF050B16)) {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B1B30), Color(0xFF050A13))))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("J.A.R.V.I.S", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("PERSONAL AI SYSTEM  /  ${if (active) "ONLINE" else "STANDBY"}", color = cyan, fontSize = 9.sp, letterSpacing = 1.4.sp)
                }
                IconButton(onClick = onClear) { Icon(Icons.Default.Delete, "Clear conversation", tint = Color(0xFF8DA4BA)) }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings", tint = cyan) }
            }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(76.dp).scale(pulse).border(1.dp, cyan.copy(alpha = .5f), CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(58.dp).background(Brush.radialGradient(listOf(Color(0xFF1D789A), Color(0xFF081323))), CircleShape).border(1.dp, cyan, CircleShape), contentAlignment = Alignment.Center) {
                        Text("J", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Light)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (active) "Listening for you" else "Ready when you are", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (wakeText.isBlank()) "Say “Hey Jarvis” or type a request." else "Last heard: $wakeText", color = Color(0xFF9CB3C9), fontSize = 11.sp, maxLines = 2)
                }
                FilledTonalIconButton(onClick = if (active) onStop else onStart) {
                    Icon(if (active) Icons.Default.Stop else Icons.Default.Mic, if (active) "Stop listening" else "Start listening")
                }
            }

            Text("CONVERSATION", color = cyan, fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                reverseLayout = false,
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        MessageBubble(ChatMessage("assistant", "Hello. I'm JARVIS. I can launch apps, calculate, save notes, set alarms, search the web and answer questions when an AI provider is configured."), cyan)
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("QUICK COMMANDS", color = Color(0xFF718BA5), fontSize = 9.sp, letterSpacing = 1.5.sp)
                            Text("“Open calculator”  ·  “Do five plus five”  ·  “Take a note: buy milk”", color = Color(0xFF9CB3C9), fontSize = 11.sp)
                            Text("“Set alarm for 7 am”  ·  “Search for space news”", color = Color(0xFF9CB3C9), fontSize = 11.sp)
                        }
                    }
                }
                items(messages) { message -> MessageBubble(message, cyan) }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ask JARVIS anything…", color = Color(0xFF7890A8)) },
                    shape = RoundedCornerShape(18.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = cyan,
                        unfocusedBorderColor = Color(0xFF28435B),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = cyan
                    )
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onSend, enabled = draft.isNotBlank(), modifier = Modifier.size(50.dp).background(Color(0xFF087F9F), CircleShape)) {
                    Icon(Icons.Default.Send, "Send", tint = Color.White)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Local actions work without an API key  •  AI is optional", color = Color(0xFF607990), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, cyan: Color) {
    val isUser = message.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (isUser) Color(0xFF0A526A) else Color(0xFF122338),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                Text(if (isUser) "YOU" else "JARVIS", color = if (isUser) Color(0xFFBDEEFF) else cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Spacer(Modifier.height(4.dp))
                Text(message.content, color = Color(0xFFE1EDF7), fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
private fun SettingsDialog(
    onDismiss: () -> Unit,
    onEnableOverlay: () -> Unit,
    onEnableNotifications: () -> Unit,
    onSave: (String, String, String, Boolean) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE) }
    var endpoint by remember { mutableStateOf(prefs.getString("ai_endpoint", "https://openrouter.ai/api/v1") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("ai_model", null)?.takeIf { it.isNotBlank() } ?: "openrouter/free") }
    var key by remember { mutableStateOf(SecureStore.get(context, "api_key")) }
    var voice by remember { mutableStateOf(prefs.getBoolean("voice_reply", true)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("JARVIS settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("OpenRouter free model default: openrouter/free. Add your API key below.", color = Color(0xFF9CB3C9), fontSize = 12.sp)
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text("API base URL") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model ID") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speak replies aloud", modifier = Modifier.weight(1f))
                    Switch(checked = voice, onCheckedChange = { voice = it })
                }
                Text("Floating wake panel: ${if (android.provider.Settings.canDrawOverlays(context)) "enabled" else "not enabled"}", color = Color(0xFF9CB3C9), fontSize = 11.sp)
                OutlinedButton(onClick = onEnableOverlay, modifier = Modifier.fillMaxWidth()) { Text("Enable floating wake panel") }
                OutlinedButton(onClick = onEnableNotifications, modifier = Modifier.fillMaxWidth()) { Text("Enable WhatsApp message access") }
                Text("WhatsApp access reads notification previews delivered after you enable it; it cannot fetch old chat history.", color = Color(0xFF829BB2), fontSize = 10.sp)
                Text("The API key is encrypted using Android Keystore. Provider usage may incur charges; check its pricing before enabling it.", color = Color(0xFF829BB2), fontSize = 10.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(endpoint, model, key, voice) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
