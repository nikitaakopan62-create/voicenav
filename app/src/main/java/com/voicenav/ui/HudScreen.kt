package com.voicenav.ui
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voicenav.navigation.NavState
import com.voicenav.settings.*
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt
private val HudCyan = Color(0xFF00E5FF)
private val HudRed = Color(0xFFFF453A)
private val HudAmber = Color(0xFFFFD60A)
@Composable
fun HudScreen(settings: Settings, onExit: () -> Unit, onToggleMirror: () -> Unit) {
    val telemetry by NavState.telemetry.collectAsState()
    val connected by NavState.connected.collectAsState()
    val guidance by NavState.guidance.collectAsState()
    val view = LocalView.current
    var graceOver by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(3000); graceOver = true }
    DisposableEffect(view) { val prev = view.keepScreenOn; view.keepScreenOn = true; onDispose { view.keepScreenOn = prev } }
    val en = settings.language == "en"
    val offline = !connected && graceOver
    val statusColor = when { connected -> HudCyan; offline -> HudRed; else -> HudAmber }
    val status = when { connected -> if (en) "PC LINK" else "СВЯЗЬ С ПК"; offline -> if (en) "NO LINK" else "НЕТ СВЯЗИ"; else -> if (en) "CONNECTING…" else "ПОДКЛЮЧЕНИЕ…" }
    val speed = telemetry?.let { if (settings.units == Units.MPH) it.speedKmh * 0.621371f else it.speedKmh }
    val speedText = speed?.let { "${it.roundToInt()} ${settings.units.label}" } ?: "-- ${settings.units.label}"
    val distText = guidance?.takeIf { !it.arrived && it.distanceMeters > 0f }?.let { hudDistance(it.distanceMeters, en) }.orEmpty()
    val instruction = guidance?.instruction ?: if (en) "Waiting for telemetry…" else "Ожидание телеметрии…"
    val laneHint = guidance?.laneHint?.takeIf { it.isNotBlank() }
    val angle = if (guidance?.arrived == true) 0f else guidance?.relativeAngle ?: 0f
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().graphicsLayer { scaleX = if (settings.hudMirror) -1f else 1f }.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Text(status, color = statusColor, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Canvas(Modifier.weight(1f).fillMaxWidth()) {
                val side = minOf(size.width, size.height)
                val cx = size.width / 2f
                val cy = size.height / 2f
                rotate(degrees = angle) {
                    val p = Path().apply {
                        moveTo(cx, cy - side * 0.44f)
                        lineTo(cx + side * 0.36f, cy + side * 0.02f)
                        lineTo(cx + side * 0.10f, cy + side * 0.02f)
                        lineTo(cx + side * 0.10f, cy + side * 0.44f)
                        lineTo(cx - side * 0.10f, cy + side * 0.44f)
                        lineTo(cx - side * 0.10f, cy + side * 0.02f)
                        lineTo(cx - side * 0.36f, cy + side * 0.02f)
                        close()
                    }
                    drawPath(p, HudCyan)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (distText.isNotEmpty()) Text(distText, color = HudCyan, fontSize = 64.sp, fontWeight = FontWeight.Bold)
                Text(instruction, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                laneHint?.let { Text(it, color = HudAmber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
            }
            Text(speedText, color = HudCyan, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onToggleMirror, colors = ButtonDefaults.outlinedButtonColors(contentColor = HudCyan)) { Text(if (settings.hudMirror) "Зеркало: вкл" else "Зеркало: выкл") }
            Button(onClick = onExit, colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = Color.Black)) { Text("Карта") }
        }
    }
}
private fun hudDistance(m: Float, en: Boolean): String {
    if (m >= 1000f) {
        val km = String.format(Locale.US, "%.1f", m / 1000f).let { if (en) it else it.replace('.', ',') }
        return "$km ${if (en) "km" else "км"}"
    }
    val step = if (m < 50f) 5 else 10
    return "${((m / step).roundToInt() * step).coerceAtLeast(step)} ${if (en) "m" else "м"}"
}
