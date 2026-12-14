package com.voicenav.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicenav.map.GameMap
import com.voicenav.map.GamePoint
import com.voicenav.navigation.*
import com.voicenav.settings.*
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlin.math.hypot
import okhttp3.OkHttpClient
@Composable
fun MapScreen(settings: Settings, micListening: Boolean, onOpenSettings: () -> Unit, onOpenHud: () -> Unit, onOpenDashboard: () -> Unit, onMic: () -> Unit) {
    val telemetry by NavState.telemetry.collectAsState()
    val connected by NavState.connected.collectAsState()
    val guidance by NavState.guidance.collectAsState()
    val route by NavState.route.collectAsState()
    val routeError by NavState.routeError.collectAsState()
    val currentRoute = route
    val context = LocalContext.current
    val routeScope = rememberCoroutineScope()
    val routeGen = remember { longArrayOf(0L) }
    var gameMap by remember { mutableStateOf<GameMap?>(null) }
    var graceOver by remember { mutableStateOf(false) }
    var showPlanner by remember { mutableStateOf(false) }
    val en = settings.language == "en"
    LaunchedEffect(Unit) { delay(3000); graceOver = true }
    LaunchedEffect(Unit) {
        val asset = withContext(Dispatchers.IO) { GameMap.loadAsset(context) }
        if (asset != null && gameMap == null) gameMap = asset
    }
    LaunchedEffect(settings.host, settings.port) {
        val host = settings.host
        if (host.isBlank()) return@LaunchedEffect
        val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        while (isActive) {
            val t = NavState.telemetry.value
            val m = gameMap
            if (t != null && (m == null || hypot(t.x - m.centerX.toDouble(), t.z - m.centerZ.toDouble()) > m.radius.toDouble() * 0.55)) {
                val fetched = withContext(Dispatchers.IO) { GameMap.fetch(http, host, settings.port + 2, t.x.toFloat(), t.z.toFloat()) }
                if (fetched != null) gameMap = fetched
            }
            delay(2500)
        }
    }
    fun requestRoute(waypoints: List<GamePoint>, label: String?, onResult: ((String?) -> Unit)? = null) {
        val m = gameMap
        val t = telemetry
        if (m == null || t == null) {
            val message = if (en) "No map or telemetry" else "Нет карты или телеметрии"
            NavState.routeError.value = message
            onResult?.invoke(message)
            return
        }
        routeGen[0]++
        val gen = routeGen[0]
        NavState.route.value = null
        NavState.routeError.value = null
        routeScope.launch {
            val result = withContext(Dispatchers.Default) {
                m.router.findRoute(GamePoint(t.x, t.z), waypoints, label = label)
            }
            if (routeGen[0] == gen) {
                if (result != null) {
                    NavState.route.value = result
                    NavState.routeError.value = null
                    onResult?.invoke(null)
                } else {
                    val message = if (en) "Route not found" else "Маршрут не найден"
                    NavState.routeError.value = message
                    onResult?.invoke(message)
                }
            } else {
                onResult?.invoke(if (en) "Canceled" else "Отменено")
            }
        }
    }
    val onDestination: (GamePoint) -> Unit = { point -> requestRoute(listOf(point), if (en) "Map point" else "Точка на карте") }
    if (showPlanner) {
        RoutePlannerScreen(
            settings = settings,
            map = gameMap,
            onBack = { showPlanner = false },
            onBuild = { stops, name, done -> requestRoute(stops.map { GamePoint(it.x, it.z) }, name, done) }
        )
        return
    }
    val offline = !connected && graceOver
    val dotColor = when { connected -> Color(0xFF2E7D32); offline -> Color(0xFFC62828); else -> Color(0xFFF9A825) }
    val status = when { connected -> "Связь с ПК"; offline -> "Нет связи"; else -> "Подключение…" }
    val speed = telemetry?.let { if (settings.units == Units.MPH) it.speedKmh * 0.621371f else it.speedKmh }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("VoiceNav", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenDashboard, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Dash" else "Щиток") }
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(status, style = MaterialTheme.typography.labelLarge, color = dotColor)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(guidance?.instruction ?: "Ожидание телеметрии…", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(speed?.let { "${it.toInt()} ${settings.units.label}" } ?: "-- ${settings.units.label}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            guidance?.laneHint?.let {
                Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            }
            if (currentRoute != null) {
                Spacer(Modifier.height(2.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${currentRoute.label ?: if (en) "Route" else "Маршрут"} · ${routeDistance(currentRoute.totalMeters, en)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        routeGen[0]++
                        NavState.route.value = null
                        NavState.routeError.value = null
                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Clear" else "Сбросить") }
                }
            }
            routeError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            GameMapView(gameMap, telemetry, route, onDestination, Modifier.fillMaxSize())
            Button(onClick = { showPlanner = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) { Text(if (en) "Route" else "Маршрут") }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) { Text("Настройки") }
            OutlinedButton(onClick = onOpenHud, modifier = Modifier.weight(1f)) { Text("HUD") }
            Button(onClick = onMic, modifier = Modifier.weight(1f), colors = if (micListening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors()) { Text(if (micListening) "Слушаю…" else "Голос") }
        }
    }
}
private fun routeDistance(meters: Float, en: Boolean): String {
    val km = meters / 1000f
    val s = if (km >= 10f) String.format(Locale.US, "%.0f", km) else String.format(Locale.US, "%.1f", km)
    return if (en) "$s km" else "${s.replace('.', ',')} км"
}
