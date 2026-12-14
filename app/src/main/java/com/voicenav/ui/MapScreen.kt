package com.voicenav.ui
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voicenav.map.GameMap
import com.voicenav.map.GamePoint
import com.voicenav.navigation.*
import com.voicenav.settings.*
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlin.math.hypot
import kotlin.math.roundToInt
import okhttp3.OkHttpClient

private val HEADER_BG = Color(0xCC0B0D10)
private val FAB_BG = Color(0xFF1C2128)
private val SECTION_BG = Color(0xFF2F8BFF)
private val LANE_COLOR = Color(0xFF72B7FF)
private val ERROR_COLOR = Color(0xFFFF6B6B)

@Composable
fun MapScreen(settings: Settings, micListening: Boolean, onOpenSettings: () -> Unit, onOpenHud: () -> Unit, onOpenDashboard: () -> Unit, onMic: () -> Unit) {
    val telemetry by NavState.telemetry.collectAsState()
    val connected by NavState.connected.collectAsState()
    val guidance by NavState.guidance.collectAsState()
    val route by NavState.route.collectAsState()
    val routeError by NavState.routeError.collectAsState()
    val currentRoute = route
    val guide = guidance
    val context = LocalContext.current
    val routeScope = rememberCoroutineScope()
    val routeGen = remember { longArrayOf(0L) }
    var gameMap by remember { mutableStateOf<GameMap?>(null) }
    var graceOver by remember { mutableStateOf(false) }
    var showPlanner by remember { mutableStateOf(false) }
    var recenterKey by remember { mutableIntStateOf(0) }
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
    val dotColor = when { connected -> Color(0xFF4CAF50); offline -> Color(0xFFFF5252); else -> Color(0xFFFFC107) }
    val status = when {
        connected -> if (en) "PC link" else "Связь с ПК"
        offline -> if (en) "No link" else "Нет связи"
        else -> if (en) "Connecting…" else "Подключение…"
    }
    val speed = telemetry?.let { if (settings.units == Units.MPH) it.speedKmh * 0.621371f else it.speedKmh }
    val speedText = speed?.roundToInt()?.toString() ?: "--"
    val speedUnit = if (settings.units == Units.MPH) "mph" else if (en) "km/h" else "км/ч"
    val limitRaw = telemetry?.dashboard?.speedLimitKmh?.takeIf { it > 0 }
    val limitValue = limitRaw?.let { if (settings.units == Units.MPH) (it * 0.621371f).roundToInt() else it }
    val limitText = limitValue?.toString() ?: "--"
    val maneuver = if (currentRoute != null) (guide?.maneuver ?: TurnDirection.STRAIGHT) else TurnDirection.STRAIGHT
    val distanceTitle = when {
        currentRoute == null -> if (telemetry == null) {
            if (en) "Waiting…" else "Ожидание…"
        } else {
            if (en) "No route" else "Без маршрута"
        }
        guide == null -> if (en) "Route" else "Маршрут"
        guide.arrived -> if (en) "Arrived" else "Прибытие"
        else -> if (en) "In ${guidanceDistance(guide.distanceMeters, true)}" else "Через ${guidanceDistance(guide.distanceMeters, false)}"
    }
    val actionTitle = when {
        currentRoute == null -> if (telemetry == null) {
            if (en) "Waiting for telemetry…" else "Ожидание телеметрии…"
        } else {
            if (en) "Continue straight" else "Двигайтесь прямо"
        }
        guide == null -> if (en) "Waiting for telemetry…" else "Ожидание телеметрии…"
        guide.arrived -> if (en) "You have arrived" else "Вы прибыли"
        else -> maneuverAction(guide.maneuver, en)
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0D10))) {
        GameMapView(
            map = gameMap,
            truck = telemetry,
            route = route,
            onDestination = onDestination,
            modifier = Modifier.fillMaxSize(),
            guidance = if (currentRoute != null) guide else null,
            recenterKey = recenterKey
        )
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp)
                .background(HEADER_BG, RoundedCornerShape(22.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(dotColor, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(status, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.82f), maxLines = 1)
                if (currentRoute != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${currentRoute.label ?: if (en) "Route" else "Маршрут"} · ${routeDistance(currentRoute.totalMeters, en)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.62f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).clickable {
                            routeGen[0]++
                            NavState.route.value = null
                            NavState.routeError.value = null
                        }.semantics { contentDescription = if (en) "Clear route" else "Сбросить маршрут" },
                        contentAlignment = Alignment.Center
                    ) { NavIcon(MapIcon.CLOSE, Color.White.copy(alpha = 0.78f), Modifier.size(15.dp)) }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).background(SECTION_BG, CircleShape), contentAlignment = Alignment.Center) {
                    ManeuverIcon(maneuver, Color.White, Modifier.size(36.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(distanceTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(actionTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.90f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(speedText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                        Text(speedUnit, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.68f), maxLines = 1)
                    }
                    SpeedLimitBadge(limitText, limitValue != null)
                }
            }
            if (currentRoute != null) {
                guide?.laneHint?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = LANE_COLOR, modifier = Modifier.padding(top = 4.dp))
                }
            }
            routeError?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = ERROR_COLOR, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MapFab(MapIcon.CENTER, if (en) "Center" else "Центр") { recenterKey++ }
            MapFab(MapIcon.ROUTE, if (en) "Route" else "Маршрут") { showPlanner = true }
            MapFab(MapIcon.VOICE, if (en) "Voice" else "Голос", active = micListening) { onMic() }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
                .background(HEADER_BG, RoundedCornerShape(28.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomIconButton(MapIcon.DASHBOARD, if (en) "Dashboard" else "Щиток") { onOpenDashboard() }
            BottomIconButton(MapIcon.HUD, "HUD") { onOpenHud() }
            BottomIconButton(MapIcon.SETTINGS, if (en) "Settings" else "Настройки") { onOpenSettings() }
        }
    }
}

@Composable
private fun MapFab(icon: MapIcon, label: String, active: Boolean = false, onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = if (active) Color(0xFFE53935) else FAB_BG,
        contentColor = Color.White,
        modifier = Modifier.semantics { contentDescription = label }
    ) { NavIcon(icon, Color.White, Modifier.size(26.dp)) }
}

@Composable
private fun BottomIconButton(icon: MapIcon, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(52.dp).semantics { contentDescription = label }) {
        NavIcon(icon, Color.White, Modifier.size(26.dp))
    }
}

@Composable
private fun SpeedLimitBadge(text: String, active: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(40.dp).background(Color.White, CircleShape)
            .border(3.dp, if (active) Color(0xFFD32F2F) else Color(0xFF9CA3AF), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.Black, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private enum class MapIcon { CENTER, ROUTE, VOICE, DASHBOARD, HUD, SETTINGS, CLOSE }

@Composable
private fun NavIcon(kind: MapIcon, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = minOf(w, h) * 0.10f
        when (kind) {
            MapIcon.CENTER -> {
                val c = Offset(w / 2f, h / 2f)
                drawCircle(color, radius = w * 0.34f, center = c, style = Stroke(width = sw))
                drawCircle(color, radius = w * 0.10f, center = c)
                drawLine(color, Offset(w * 0.5f, h * 0.06f), Offset(w * 0.5f, h * 0.20f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.5f, h * 0.80f), Offset(w * 0.5f, h * 0.94f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.06f, h * 0.5f), Offset(w * 0.20f, h * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.80f, h * 0.5f), Offset(w * 0.94f, h * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            MapIcon.ROUTE -> {
                val route = Path().apply {
                    moveTo(w * 0.24f, h * 0.76f)
                    lineTo(w * 0.38f, h * 0.55f)
                    lineTo(w * 0.60f, h * 0.60f)
                    lineTo(w * 0.76f, h * 0.32f)
                }
                drawPath(route, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(color, radius = w * 0.09f, center = Offset(w * 0.24f, h * 0.76f))
                drawCircle(color, radius = w * 0.11f, center = Offset(w * 0.76f, h * 0.32f))
            }
            MapIcon.VOICE -> {
                drawRoundRect(color, topLeft = Offset(w * 0.36f, h * 0.14f), size = Size(w * 0.28f, h * 0.46f), cornerRadius = CornerRadius(w * 0.14f))
                drawArc(color, startAngle = 0f, sweepAngle = 180f, useCenter = false, topLeft = Offset(w * 0.26f, h * 0.34f), size = Size(w * 0.48f, h * 0.46f), style = Stroke(width = sw, cap = StrokeCap.Round))
                drawLine(color, Offset(w * 0.5f, h * 0.74f), Offset(w * 0.5f, h * 0.86f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.32f, h * 0.88f), Offset(w * 0.68f, h * 0.88f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            MapIcon.DASHBOARD -> {
                drawArc(color, startAngle = 160f, sweepAngle = 220f, useCenter = false, topLeft = Offset(w * 0.14f, h * 0.20f), size = Size(w * 0.72f, h * 0.72f), style = Stroke(width = sw, cap = StrokeCap.Round))
                drawLine(color, Offset(w * 0.5f, h * 0.62f), Offset(w * 0.68f, h * 0.38f), strokeWidth = sw, cap = StrokeCap.Round)
                drawCircle(color, radius = w * 0.07f, center = Offset(w * 0.5f, h * 0.62f))
            }
            MapIcon.HUD -> {
                drawRoundRect(color, topLeft = Offset(w * 0.14f, h * 0.26f), size = Size(w * 0.72f, h * 0.48f), cornerRadius = CornerRadius(w * 0.10f), style = Stroke(width = sw))
                val arrow = Path().apply {
                    moveTo(w * 0.5f, h * 0.36f)
                    lineTo(w * 0.36f, h * 0.58f)
                    lineTo(w * 0.46f, h * 0.58f)
                    lineTo(w * 0.46f, h * 0.68f)
                    lineTo(w * 0.54f, h * 0.68f)
                    lineTo(w * 0.54f, h * 0.58f)
                    lineTo(w * 0.64f, h * 0.58f)
                    close()
                }
                drawPath(arrow, color)
            }
            MapIcon.SETTINGS -> {
                val ys = arrayOf(h * 0.30f, h * 0.50f, h * 0.70f)
                val xs = arrayOf(w * 0.40f, w * 0.62f, w * 0.46f)
                for (i in ys.indices) {
                    drawLine(color, Offset(w * 0.18f, ys[i]), Offset(w * 0.82f, ys[i]), strokeWidth = sw, cap = StrokeCap.Round)
                    drawCircle(color, radius = w * 0.085f, center = Offset(xs[i], ys[i]))
                }
            }
            MapIcon.CLOSE -> {
                drawLine(color, Offset(w * 0.26f, h * 0.26f), Offset(w * 0.74f, h * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.26f, h * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun ManeuverIcon(turn: TurnDirection, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = minOf(w, h) * 0.10f
        if (turn == TurnDirection.ARRIVAL) {
            drawLine(color, Offset(w * 0.32f, h * 0.82f), Offset(w * 0.32f, h * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
            val flag = Path().apply {
                moveTo(w * 0.32f, h * 0.20f)
                lineTo(w * 0.76f, h * 0.31f)
                lineTo(w * 0.32f, h * 0.44f)
                close()
            }
            drawPath(flag, color)
            drawLine(color, Offset(w * 0.22f, h * 0.86f), Offset(w * 0.48f, h * 0.86f), strokeWidth = sw, cap = StrokeCap.Round)
            return@Canvas
        }
        val angle = when (turn) {
            TurnDirection.SLIGHT_LEFT -> -30f
            TurnDirection.LEFT -> -90f
            TurnDirection.SHARP_LEFT -> -140f
            TurnDirection.UTURN -> 180f
            TurnDirection.SLIGHT_RIGHT -> 30f
            TurnDirection.RIGHT -> 90f
            TurnDirection.SHARP_RIGHT -> 140f
            else -> 0f
        }
        rotate(degrees = angle, pivot = Offset(w / 2f, h / 2f)) {
            drawLine(color, Offset(w * 0.5f, h * 0.82f), Offset(w * 0.5f, h * 0.32f), strokeWidth = sw, cap = StrokeCap.Round)
            val head = Path().apply {
                moveTo(w * 0.5f, h * 0.08f)
                lineTo(w * 0.34f, h * 0.35f)
                lineTo(w * 0.66f, h * 0.35f)
                close()
            }
            drawPath(head, color)
        }
    }
}

private fun guidanceDistance(meters: Float, en: Boolean): String {
    if (meters >= 1000f) {
        val s = String.format(Locale.US, "%.1f", meters / 1000f)
        return (if (en) s else s.replace('.', ',')) + if (en) " km" else " км"
    }
    val step = if (meters < 50f) 5 else 10
    val m = ((meters / step).roundToInt() * step).coerceAtLeast(step)
    return "$m ${if (en) "m" else "м"}"
}

private fun maneuverAction(turn: TurnDirection, en: Boolean): String = when (turn) {
    TurnDirection.STRAIGHT -> if (en) "Continue straight" else "Двигайтесь прямо"
    TurnDirection.SLIGHT_LEFT -> if (en) "Bear left" else "Плавно налево"
    TurnDirection.LEFT -> if (en) "Turn left" else "Поверните налево"
    TurnDirection.SHARP_LEFT -> if (en) "Sharp left" else "Резко налево"
    TurnDirection.UTURN -> if (en) "Make a U-turn" else "Развернитесь"
    TurnDirection.SLIGHT_RIGHT -> if (en) "Bear right" else "Плавно направо"
    TurnDirection.RIGHT -> if (en) "Turn right" else "Поверните направо"
    TurnDirection.SHARP_RIGHT -> if (en) "Sharp right" else "Резко направо"
    TurnDirection.ARRIVAL -> if (en) "You are almost there" else "Вы почти на месте"
}

private fun routeDistance(meters: Float, en: Boolean): String {
    val km = meters / 1000f
    val s = if (km >= 10f) String.format(Locale.US, "%.0f", km) else String.format(Locale.US, "%.1f", km)
    return if (en) "$s km" else "${s.replace('.', ',')} км"
}
