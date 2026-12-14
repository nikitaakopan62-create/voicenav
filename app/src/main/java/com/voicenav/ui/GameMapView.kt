package com.voicenav.ui
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voicenav.map.GameMap
import com.voicenav.map.GamePoint
import com.voicenav.map.GameRoute
import com.voicenav.telemetry.TelemetryData
private const val MIN_ZOOM = 0.005f
private const val MAX_ZOOM = 25f
private val MAP_BG = Color(0xFF0B1220)
private val ROAD_COLOR = Color(0xFF9FB3D1)
private val CITY_COLOR = Color(0xFFE6EDF7)
private val ROUTE_COLOR = Color(0xFF35C4FF)
@Composable
fun GameMapView(map: GameMap?, truck: TelemetryData?, route: GameRoute? = null, onDestination: (GamePoint) -> Unit = {}, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val currentOnDestination by rememberUpdatedState(onDestination)
    val labelPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CITY_COLOR.toArgb()
            textSize = with(density) { 11.sp.toPx() }
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(3f, 0f, 0f, android.graphics.Color.BLACK)
        }
    }
    var follow by remember { mutableStateOf(true) }
    var autoZoom by remember { mutableStateOf(true) }
    var camX by remember { mutableFloatStateOf(0f) }
    var camZ by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var canvasW by remember { mutableIntStateOf(0) }
    var canvasH by remember { mutableIntStateOf(0) }
    LaunchedEffect(truck?.x, truck?.z, follow) {
        if (follow && truck != null) { camX = truck.x.toFloat(); camZ = truck.z.toFloat() }
    }
    LaunchedEffect(map) {
        if (truck == null && map != null) { camX = map.centerX; camZ = map.centerZ }
    }
    LaunchedEffect(canvasW, canvasH, autoZoom, truck?.speedKmh, map) {
        if (canvasW == 0 || canvasH == 0 || !autoZoom) return@LaunchedEffect
        zoom = when {
            truck != null -> autoZoomFor(truck.speedKmh, canvasW, canvasH)
            map != null -> fitZoom(map, canvasW, canvasH)
            else -> zoom
        }
    }
    Box(modifier.background(MAP_BG)) {
        Canvas(
            Modifier.fillMaxSize()
                .onSizeChanged { canvasW = it.width; canvasH = it.height }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        val oldZoom = zoom.coerceAtLeast(0.0001f)
                        val newZoom = (oldZoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val worldX = camX + (centroid.x - cx) / oldZoom
                        val worldZ = camZ + (centroid.y - cy) / oldZoom
                        camX = worldX - (centroid.x - cx) / newZoom - pan.x / newZoom
                        camZ = worldZ - (centroid.y - cy) / newZoom - pan.y / newZoom
                        zoom = newZoom
                        follow = false
                        autoZoom = false
                    }
                }
                .pointerInput(map) {
                    detectTapGestures(onLongPress = { pos ->
                        if (map != null && zoom > 0f) {
                            val wx = camX + (pos.x - size.width / 2f) / zoom
                            val wz = camZ + (pos.y - size.height / 2f) / zoom
                            currentOnDestination(GamePoint(wx.toDouble(), wz.toDouble()))
                        }
                    })
                }
        ) {
            val m = map ?: return@Canvas
            val w = size.width
            val h = size.height
            val z = zoom
            val cx = w / 2f
            val cy = h / 2f
            val halfW = w / (2f * z)
            val halfH = h / (2f * z)
            val minX = camX - halfW
            val maxX = camX + halfW
            val minZ = camZ - halfH
            val maxZ = camZ + halfH
            val roadWidth = (1f + z * 0.8f).coerceIn(1f, 5f).dp.toPx()
            val nx = m.nodeX
            val nz = m.nodeZ
            for (i in m.roadA.indices) {
                val ai = m.roadA[i]
                val bi = m.roadB[i]
                val ax = nx[ai]
                val az = nz[ai]
                val bx = nx[bi]
                val bz = nz[bi]
                if (maxOf(ax, bx) < minX || minOf(ax, bx) > maxX || maxOf(az, bz) < minZ || minOf(az, bz) > maxZ) continue
                if (z < 0.15f && m.roadLen[i] < 40f) continue
                drawLine(ROAD_COLOR, Offset((ax - camX) * z + cx, (az - camZ) * z + cy), Offset((bx - camX) * z + cx, (bz - camZ) * z + cy), strokeWidth = roadWidth, cap = StrokeCap.Round)
            }
            val routePoints = route?.points
            if (routePoints != null && routePoints.size >= 2) {
                val path = Path()
                var started = false
                for (pt in routePoints) {
                    val sx = (pt.x.toFloat() - camX) * z + cx
                    val sy = (pt.z.toFloat() - camZ) * z + cy
                    if (!started) { path.moveTo(sx, sy); started = true } else path.lineTo(sx, sy)
                }
                drawPath(path, Color(0xCC0B1220), style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, ROUTE_COLOR, style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (z >= 0.06f) {
                val poiR = 3.5.dp.toPx()
                for (p in m.pois) {
                    if (p.x < minX || p.x > maxX || p.z < minZ || p.z > maxZ) continue
                    val sx = (p.x - camX) * z + cx
                    val sy = (p.z - camZ) * z + cy
                    when (p.type) {
                        "city" -> if (z >= 0.1f) {
                            drawCircle(CITY_COLOR, 2.5.dp.toPx(), Offset(sx, sy))
                            drawContext.canvas.nativeCanvas.drawText(p.name, sx + 5.dp.toPx(), sy - 3.dp.toPx(), labelPaint)
                        }
                        "fuel" -> drawCircle(Color(0xFFFFA726), poiR, Offset(sx, sy))
                        "parking" -> drawCircle(Color(0xFF42A5F5), poiR, Offset(sx, sy))
                        "garage" -> drawCircle(Color(0xFFAB47BC), poiR, Offset(sx, sy))
                        "service" -> drawCircle(Color(0xFF66BB6A), poiR, Offset(sx, sy))
                    }
                }
            }
            val dest = route?.waypoints?.lastOrNull() ?: route?.points?.lastOrNull()
            if (dest != null) {
                val dx = (dest.x.toFloat() - camX) * z + cx
                val dy = (dest.z.toFloat() - camZ) * z + cy
                if (dx >= 0f && dx <= w && dy >= 0f && dy <= h) {
                    drawCircle(Color(0xFF0B1220), 10.dp.toPx(), Offset(dx, dy))
                    drawCircle(Color(0xFFFF5252), 7.dp.toPx(), Offset(dx, dy))
                    drawCircle(Color.White, 2.5.dp.toPx(), Offset(dx, dy))
                    route?.label?.takeIf { it.isNotBlank() }?.let { text ->
                        drawContext.canvas.nativeCanvas.drawText(text, dx + 13.dp.toPx(), dy + 4.dp.toPx(), labelPaint)
                    }
                }
            }
            if (truck != null && truck.x.toFloat() >= minX && truck.x.toFloat() <= maxX && truck.z.toFloat() >= minZ && truck.z.toFloat() <= maxZ) {
                val tx = (truck.x.toFloat() - camX) * z + cx
                val ty = (truck.z.toFloat() - camZ) * z + cy
                rotate(degrees = truck.heading, pivot = Offset(tx, ty)) {
                    val p = Path().apply {
                        moveTo(tx, ty - 16.dp.toPx())
                        lineTo(tx - 10.dp.toPx(), ty + 12.dp.toPx())
                        lineTo(tx + 10.dp.toPx(), ty + 12.dp.toPx())
                        close()
                    }
                    drawPath(p, Color(0xFF39FF14))
                    drawPath(p, Color.Black, style = Stroke(width = 1.5.dp.toPx()))
                }
            }
        }
        if (map == null) {
            Text("Карта не загружена…", color = ROAD_COLOR, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.align(Alignment.Center))
        }
        if (!follow) {
            Button(
                onClick = {
                    follow = true
                    autoZoom = true
                    if (truck != null) { camX = truck.x.toFloat(); camZ = truck.z.toFloat() }
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            ) { Text("Центр") }
        }
    }
}
private fun autoZoomFor(speedKmh: Float, w: Int, h: Int): Float {
    val visibleHalfMeters = 250f + speedKmh.coerceIn(0f, 130f) * 5f
    return (minOf(w, h) * 0.5f / visibleHalfMeters).coerceIn(MIN_ZOOM, MAX_ZOOM)
}
private fun fitZoom(map: GameMap, w: Int, h: Int): Float =
    (minOf(w, h) * 0.45f / map.radius).coerceIn(MIN_ZOOM, MAX_ZOOM)
