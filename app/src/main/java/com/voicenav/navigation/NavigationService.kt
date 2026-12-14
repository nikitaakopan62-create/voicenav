package com.voicenav.navigation
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.*
import com.voicenav.MainActivity
import com.voicenav.map.GameRoute
import com.voicenav.settings.*
import com.voicenav.telemetry.*
import com.voicenav.voice.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.roundToInt
object NavState {
    val telemetry = MutableStateFlow<TelemetryData?>(null)
    val connected = MutableStateFlow(false)
    val guidance = MutableStateFlow<Guidance?>(null)
    val route = MutableStateFlow<GameRoute?>(null)
    val routeError = MutableStateFlow<String?>(null)
    val ttsState = MutableStateFlow(EngineState.INITIALIZING)
    val voiceOptions = MutableStateFlow(listOf(VoiceOption("", "Авто (женский)")))
    val running = MutableStateFlow(false)
    var speakTest: ((String) -> Unit)? = null
}
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var store: SettingsStore
    private lateinit var voice: VoiceEngine
    private lateinit var client: TelemetryClient
    private val routeEngine = RouteEngine()
    private var settings = Settings()
    private var lostNotified = false
    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundCompat()
        store = SettingsStore(applicationContext)
        voice = VoiceEngine(applicationContext)
        NavState.speakTest = { voice.speak(it, SpeechPriority.HIGH) }
        client = TelemetryClient(applicationContext, store)
        NavState.running.value = true
        scope.launch { runCatching { store.settings.collect { s -> settings = s; voice.applySettings(s) } } }
        scope.launch { client.data.collect { t -> if (t != null) processTelemetry(t) } }
        scope.launch {
            client.connected.collect { c ->
                NavState.connected.value = c
                if (c && lostNotified) { lostNotified = false; voice.speak(msg("Связь с ПК восстановлена", "Connection to PC restored"), SpeechPriority.NORMAL) }
            }
        }
        scope.launch { voice.state.collect { NavState.ttsState.value = it } }
        scope.launch { voice.voiceOptions.collect { if (it.isNotEmpty()) NavState.voiceOptions.value = it } }
        scope.launch {
            delay(3000)
            while (isActive) {
                if (!NavState.connected.value && !lostNotified) { lostNotified = true; voice.speak(msg("Нет связи с ПК", "No connection to PC"), SpeechPriority.HIGH) }
                delay(250)
            }
        }
        client.start()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPEAT -> voice.repeatLast()
            ACTION_VOLUME_UP -> adjustVolume(0.1f)
            ACTION_VOLUME_DOWN -> adjustVolume(-0.1f)
            ACTION_CANCEL_ROUTE -> cancelRoute()
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
        }
        return START_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        scope.cancel()
        client.stop()
        voice.shutdown()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        NavState.running.value = false
        NavState.connected.value = false
        NavState.telemetry.value = null
        NavState.guidance.value = null
        NavState.route.value = null
        NavState.routeError.value = null
        super.onDestroy()
    }
    private fun processTelemetry(t: TelemetryData) {
        NavState.telemetry.value = t
        val g = routeEngine.update(t, settings, NavState.route.value)
        NavState.guidance.value = g
        if (g.announce != null) voice.speak(g.announce, SpeechPriority.NORMAL)
    }
    private fun cancelRoute() {
        routeEngine.cancelRoute()
        NavState.route.value = null
        NavState.routeError.value = null
        NavState.telemetry.value?.let { processTelemetry(it) }
        voice.speak(msg("Маршрут отменён", "Route canceled"), SpeechPriority.HIGH)
    }
    private fun adjustVolume(delta: Float) {
        scope.launch {
            val cur = store.settings.first()
            val v = (cur.volume + delta).coerceIn(0f, 1f)
            voice.applySettings(cur.copy(volume = v))
            store.update { it.copy(volume = v) }
            val pct = (v * 100).roundToInt()
            voice.speak(if (cur.language == "en") "Volume $pct%" else "Громкость $pct%", SpeechPriority.HIGH)
        }
    }
    private fun msg(ru: String, en: String) = if (settings.language == "en") en else ru
    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "VoiceNav", NotificationManager.IMPORTANCE_LOW))
    }
    private fun startForegroundCompat() {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val content = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).apply { this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP }, flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, NavigationService::class.java).setAction(ACTION_STOP), flags)
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("VoiceNav")
            .setContentText("Голосовая навигация")
            .setContentIntent(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Остановить", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIF_ID, n)
    }
    companion object {
        const val ACTION_START = "com.voicenav.action.START"
        const val ACTION_REPEAT = "com.voicenav.action.REPEAT"
        const val ACTION_VOLUME_UP = "com.voicenav.action.VOLUME_UP"
        const val ACTION_VOLUME_DOWN = "com.voicenav.action.VOLUME_DOWN"
        const val ACTION_CANCEL_ROUTE = "com.voicenav.action.CANCEL_ROUTE"
        const val ACTION_STOP = "com.voicenav.action.STOP"
        private const val CHANNEL_ID = "voicenav_nav"
        private const val NOTIF_ID = 1001
        fun start(context: Context) { context.startForegroundService(Intent(context, NavigationService::class.java).setAction(ACTION_START)) }
        fun command(context: Context, action: String) { context.startService(Intent(context, NavigationService::class.java).setAction(action)) }
    }
}
