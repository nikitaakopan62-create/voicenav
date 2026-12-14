package com.voicenav
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.speech.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import com.voicenav.navigation.*
import com.voicenav.settings.*
import com.voicenav.ui.*
import com.voicenav.voice.EngineState
import kotlinx.coroutines.launch
class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private val micState = mutableStateOf(false)
    private var speech: SpeechRecognizer? = null
    private var micWanted = true
    private var resumed = false
    private var lang = "ru"
    private val handler = Handler(Looper.getMainLooper())
    private val restart = Runnable { if (micWanted && resumed && hasMic()) startVoice() }
    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onError(error: Int) {
            micState.value = false
            if (error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && error != SpeechRecognizer.ERROR_CLIENT) schedule(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200L else 700L)
        }
        override fun onResults(results: Bundle?) {
            micState.value = false
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.forEach { handle(it) }
            schedule(700L)
        }
    }
    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun startVoice() {
        if (!micWanted || !resumed || !hasMic() || micState.value) return
        val r = speech ?: runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()?.also { it.setRecognitionListener(listener); speech = it } ?: return
        handler.removeCallbacks(restart)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang == "en") "en-US" else "ru-RU")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        micState.value = true
        runCatching { r.startListening(intent) }.onFailure { micState.value = false; schedule(1000L) }
    }
    private fun stopVoice() { handler.removeCallbacks(restart); micState.value = false; runCatching { speech?.cancel() } }
    private fun schedule(ms: Long) { if (!micWanted || !resumed) return; handler.removeCallbacks(restart); handler.postDelayed(restart, ms) }
    private fun handle(text: String) {
        val t = text.lowercase()
        when {
            t.contains("отмен") || t.contains("cancel") -> NavigationService.command(this, NavigationService.ACTION_CANCEL_ROUTE)
            t.contains("повтор") || t.contains("repeat") -> NavigationService.command(this, NavigationService.ACTION_REPEAT)
            t.contains("громче") || t.contains("louder") || t.contains("volume up") -> NavigationService.command(this, NavigationService.ACTION_VOLUME_UP)
            t.contains("тише") || t.contains("quieter") || t.contains("volume down") -> NavigationService.command(this, NavigationService.ACTION_VOLUME_DOWN)
        }
    }
    override fun onResume() { super.onResume(); resumed = true; if (micWanted && hasMic()) startVoice() }
    override fun onPause() { resumed = false; stopVoice(); super.onPause() }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); speech?.destroy(); speech = null; super.onDestroy() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(applicationContext)
        NavigationService.start(this)
        setContent {
            val settings by store.settings.collectAsState(initial = Settings())
            val tts by NavState.ttsState.collectAsState()
            val scope = rememberCoroutineScope()
            var showSettings by remember { mutableStateOf(false) }
            var showDashboard by remember { mutableStateOf(false) }
            var ttsDismissed by remember { mutableStateOf(false) }
            val context = LocalContext.current
            var micGranted by remember { mutableStateOf(hasMic()) }
            val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
                if (res[Manifest.permission.RECORD_AUDIO] == true || hasMic()) { micGranted = true; micWanted = true; startVoice() }
            }
            LaunchedEffect(Unit) {
                val need = buildList {
                    if (!hasMic()) add(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (need.isNotEmpty()) permLauncher.launch(need.toTypedArray())
            }
            LaunchedEffect(settings.language) { lang = settings.language }
            BackHandler(enabled = showSettings || settings.hud || showDashboard) {
                when {
                    settings.hud -> { showSettings = false; scope.launch { store.update { it.copy(hud = false) } } }
                    showDashboard -> showDashboard = false
                    else -> showSettings = false
                }
            }
            VoiceNavTheme(settings.theme) {
                Box(Modifier.fillMaxSize()) {
                    when {
                        settings.hud -> HudScreen(settings, onExit = { showSettings = false; scope.launch { store.update { it.copy(hud = false) } } }, onToggleMirror = { scope.launch { store.update { it.copy(hudMirror = !it.hudMirror) } } })
                        showDashboard -> DashboardScreen(settings, onBack = { showDashboard = false })
                        showSettings -> SettingsScreen(store, onBack = { showSettings = false })
                        else -> MapScreen(settings, micState.value, onOpenSettings = { showSettings = true }, onOpenHud = { showSettings = false; scope.launch { store.update { it.copy(hud = true) } } }, onOpenDashboard = { showDashboard = true }, onMic = {
                            when {
                                micState.value -> { micWanted = false; stopVoice() }
                                micGranted -> { micWanted = true; startVoice() }
                                else -> permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            }
                        })
                    }
                    if (tts == EngineState.UNAVAILABLE && !ttsDismissed) {
                        AlertDialog(onDismissRequest = { ttsDismissed = true }, title = { Text("TTS не установлен") }, text = { Text("Для голосовых подсказок установите Google TTS.") }, confirmButton = { TextButton(onClick = { ttsDismissed = true; openStore(context) }) { Text("Установить TTS") } })
                    }
                }
            }
        }
    }
    private fun openStore(context: Context) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: ActivityNotFoundException) { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
@Composable
private fun VoiceNavTheme(theme: AppTheme, content: @Composable () -> Unit) {
    val dark = when (theme) { AppTheme.LIGHT -> false; AppTheme.DARK -> true; AppTheme.AUTO -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme(), content = content)
}
