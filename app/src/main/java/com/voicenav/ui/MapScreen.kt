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
import androidx.compose.ui.viewinterop.AndroidView
import com.voicenav.navigation.*
import com.voicenav.telemetry.TelemetryData
import com.voicenav.settings.*
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import kotlin.math.roundToInt
@Composable
fun MapScreen(settings: Settings, micListening: Boolean, onOpenSettings: () -> Unit, onOpenHud: () -> Unit, onMic: () -> Unit) {
    val telemetry by NavState.telemetry.collectAsState()
    val connected by NavState.connected.collectAsState()
    val guidance by NavState.guidance.collectAsState()
    var graceOver by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(3000); graceOver = true }
    val offline = !connected && graceOver
    val dotColor = when { connected -> Color(0xFF2E7D32); offline -> Color(0xFFC62828); else -> Color(0xFFF9A825) }
    val status = when { connected -> "Связь с ПК"; offline -> "Нет связи"; else -> "Подключение…" }
    val speed = telemetry?.let { if (settings.units == Units.MPH) it.speedKmh * 0.621371f else it.speedKmh }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("VoiceNav", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(status, style = MaterialTheme.typography.labelLarge, color = dotColor)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(guidance?.instruction ?: "Ожидание телеметрии…", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(speed?.let { "${it.roundToInt()} ${settings.units.label}" } ?: "-- ${settings.units.label}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
        MapCanvas(telemetry, guidance, Modifier.weight(1f).fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) { Text("Настройки") }
            OutlinedButton(onClick = onOpenHud, modifier = Modifier.weight(1f)) { Text("HUD") }
            Button(onClick = onMic, modifier = Modifier.weight(1f), colors = if (micListening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors()) { Text(if (micListening) "Слушаю…" else "Голос") }
        }
    }
}
@Composable
private fun MapCanvas(telemetry: TelemetryData?, guidance: Guidance?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val mapView = remember(context) {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            osmdroidBasePath = context.filesDir.resolve("osmdroid")
            osmdroidTileCache = context.filesDir.resolve("osmdroid/tiles")
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(16.0)
            controller.setCenter(GeoPoint(55.7558, 37.6173))
        }
    }
    val routeLine = remember(mapView) { Polyline(mapView).apply { outlinePaint.color = android.graphics.Color.parseColor("#2979FF"); outlinePaint.strokeWidth = 10f } }
    val marker = remember(mapView) { Marker(mapView).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Вы" } }
    LaunchedEffect(mapView) { mapView.onResume(); mapView.overlays.add(routeLine); mapView.overlays.add(marker) }
    LaunchedEffect(telemetry, guidance) {
        telemetry?.let { t ->
            val p = GeoPoint(t.lat, t.lon)
            marker.position = p
            mapView.controller.setCenter(p)
        }
        routeLine.setPoints(guidance?.route.orEmpty().map { GeoPoint(it.lat, it.lon) })
        mapView.invalidate()
    }
    DisposableEffect(Unit) { onDispose { mapView.onPause(); mapView.onDetach() } }
    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}
