package com.voicenav.ui
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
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
import com.voicenav.navigation.Guidance
import com.voicenav.telemetry.TelemetryData

private const val MIN_ZOOM = 0.005f
private const val MAX_ZOOM = 25f
private const val HIGHWAY_MIN_LENGTH = 140f
private const val CITY_MIN_LENGTH = 45f
private const val SHOW_CITY_ZOOM = 0.045f
private const val SHOW_LOCAL_ZOOM = 0.18f
private const val SHOW_LINKS_ZOOM = 0.45f
private const val SHOW_POI_ZOOM = 0.22f
private const val SHOW_CITY_LABEL_ZOOM = 0.16f
private const val SPEED_BUCKET_KMH = 5f
private const val MANEUVER_BUCKET_M = 25f
private const val MANEUVER_ZOOM_RANGE_M = 180f

private data class MapPalette(
    val bgTop: Color,
    val bgBottom: Color,
    val highway: Color,
    val highwayOutline: Color,
    val cityRoad: Color,
    val cityRoadOutline: Color,
    val localRoad: Color,
    val route: Color,
    val routeOutline: Color,
    val cityLabel: Color,
    val labelShadow: Color,
    val destination: Color,
    val fuel: Color,
    val parking: Color,
    val service: Color,
    val garage: Color,
    val marker: Color,
    val pulse: Color
)

private val DAY_PALETTE = MapPalette(
    bgTop = Color(0xFF24272C),
    bgBottom = Color(0xFF0B0D10),
    highway = Color(0xFFD7DADF),
    highwayOutline = Color(0xFF090B0D),
    cityRoad = Color(0xFF8C929B),
    cityRoadOutline = Color(0xFF0B0D10),
    localRoad = Color(0xFF4E545C),
    route = Color(0xFF2F8BFF),
    routeOutline = Color(0xFFF8FAFF),
    cityLabel = Color.White,
    labelShadow = Color.Black,
    destination = Color(0xFFFF6B4A),
    fuel = Color(0xFFFF9F1C),
    parking = Color(0xFF3B82F6),
    service = Color(0xFF34C759),
    garage = Color(0xFFA855F7),
    marker = Color(0xFF2F8BFF),
    pulse = Color(0xFF2F8BFF)
)

private val NIGHT_PALETTE = MapPalette(
    bgTop = Color(0xFF080A0D),
    bgBottom = Color(0xFF11151B),
    highway = Color(0xFFC4C9D0),
    highwayOutline = Color(0xFF020304),
    cityRoad = Color(0xFF79808B),
    cityRoadOutline = Color(0xFF040506),
    localRoad = Color(0xFF3D424A),
    route = Color(0xFF3D9DFF),
    routeOutline = Color(0xFFF5F8FF),
    cityLabel = Color.White,
    labelShadow = Color.Black,
    destination = Color(0xFFFFA726),
    fuel = Color(0xFFFFA726),
    parking = Color(0xFF5B9CFF),
    service = Color(0xFF4CD964),
    garage = Color(0xFFBF7CFF),
    marker = Color(0xFF3D9DFF),
    pulse = Color(0xFF3D9DFF)
)

@Composable
fun GameMapView(
    map: GameMap?,
    truck: TelemetryData?,
    route: GameRoute? = null,
    onDestination: (GamePoint) -> Unit = {},
    modifier: Modifier = Modifier,
    guidance: Guidance? = null,
    recenterKey: Int = 0
) {
    val night = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = if (night) NIGHT_PALETTE else DAY_PALETTE
    val density = LocalDensity.current
    val currentOnDestination by rememberUpdatedState(onDestination)
    val labelPaint = remember(density, palette) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.cityLabel.toArgb()
            typeface = Typeface.DEFAULT_BOLD
            textSize = with(density) { 13.sp.toPx() }
        }
    }
    val labelShadowPaint = remember(labelPaint, palette) {
        Paint(labelPaint).apply { color = palette.labelShadow.copy(alpha = 0.85f).toArgb() }
    }
    // В JSON карты нет класса дороги: магистраль/город/дворы различаем по длине сегмента; links — префабы.
    val roadClass = remember(map) {
        map?.roadLen?.let { len ->
            ByteArray(len.size) { i ->
                when {
                    len[i] >= HIGHWAY_MIN_LENGTH -> 2.toByte()
                    len[i] >= CITY_MIN_LENGTH -> 1.toByte()
                    else -> 0.toByte()
                }
            }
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
    LaunchedEffect(recenterKey) {
        follow = true
        autoZoom = true
        when {
            truck != null -> { camX = truck.x.toFloat(); camZ = truck.z.toFloat() }
            map != null -> { camX = map.centerX; camZ = map.centerZ }
        }
    }
    val speedBucket = truck?.speedKmh?.let { (it / SPEED_BUCKET_KMH).toInt() } ?: -1
    val maneuverDistance = guidance?.takeIf { !it.arrived }?.distanceMeters
    val maneuverBucket = maneuverDistance?.let { (it / MANEUVER_BUCKET_M).toInt() } ?: -1
    LaunchedEffect(canvasW, canvasH, autoZoom, speedBucket, maneuverBucket, map) {
        if (canvasW == 0 || canvasH == 0 || !autoZoom) return@LaunchedEffect
        zoom = when {
            truck != null -> autoZoomFor(truck.speedKmh, maneuverDistance, canvasW, canvasH)
            map != null -> fitZoom(map, canvasW, canvasH)
            else -> zoom
        }
    }

    Box(
        modifier
            .clipToBounds()
            .background(Brush.verticalGradient(listOf(palette.bgTop, palette.bgBottom)))
    ) {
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
            val classes = roadClass ?: return@Canvas
            val w = size.width
            val h = size.height
            val z = zoom
            if (z <= 0f) return@Canvas
            val cx = w / 2f
            val cy = h / 2f
            val halfW = w / (2f * z)
            val halfH = h / (2f * z)
            val minX = camX - halfW
            val maxX = camX + halfW
            val minZ = camZ - halfH
            val maxZ = camZ + halfH
            val nx = m.nodeX
            val nz = m.nodeZ

            // Толщины 6–8 / 3–4 / 1–2 dp, плавно растут с зумом.
            val zoomT = ((z - 0.15f) / 1.8f).coerceIn(0f, 1f)
            val highwayW = (6f + 2f * zoomT).dp.toPx()
            val cityW = (3f + 1f * zoomT).dp.toPx()
            val localW = (1.2f + 0.8f * zoomT).dp.toPx()
            val highwayOutlineW = highwayW + 2.6.dp.toPx()
            val cityOutlineW = cityW + 1.4.dp.toPx()

            if (z >= SHOW_LINKS_ZOOM) {
                for (i in m.linkA.indices) {
                    val ai = m.linkA[i]
                    val bi = m.linkB[i]
                    val ax = nx[ai]; val az = nz[ai]
                    val bx = nx[bi]; val bz = nz[bi]
                    if (maxOf(ax, bx) < minX || minOf(ax, bx) > maxX || maxOf(az, bz) < minZ || minOf(az, bz) > maxZ) continue
                    drawLine(palette.localRoad, Offset((ax - camX) * z + cx, (az - camZ) * z + cy), Offset((bx - camX) * z + cx, (bz - camZ) * z + cy), strokeWidth = localW, cap = StrokeCap.Round)
                }
            }
            if (z >= SHOW_LOCAL_ZOOM) {
                for (i in m.roadA.indices) {
                    if (classes[i] != 0.toByte()) continue
                    val ai = m.roadA[i]
                    val bi = m.roadB[i]
                    val ax = nx[ai]; val az = nz[ai]
                    val bx = nx[bi]; val bz = nz[bi]
                    if (maxOf(ax, bx) < minX || minOf(ax, bx) > maxX || maxOf(az, bz) < minZ || minOf(az, bz) > maxZ) continue
                    drawLine(palette.localRoad, Offset((ax - camX) * z + cx, (az - camZ) * z + cy), Offset((bx - camX) * z + cx, (bz - camZ) * z + cy), strokeWidth = localW, cap = StrokeCap.Round)
                }
            }
            if (z >= SHOW_CITY_ZOOM) {
                for (i in m.roadA.indices) {
                    if (classes[i] != 1.toByte()) continue
                    val ai = m.roadA[i]
                    val bi = m.roadB[i]
                    val ax = nx[ai]; val az = nz[ai]
                    val bx = nx[bi]; val bz = nz[bi]
                    if (maxOf(ax, bx) < minX || minOf(ax, bx) > maxX || maxOf(az, bz) < minZ || minOf(az, bz) > maxZ) continue
                    val p1 = Offset((ax - camX) * z + cx, (az - camZ) * z + cy)
                    val p2 = Offset((bx - camX) * z + cx, (bz - camZ) * z + cy)
                    drawLine(palette.cityRoadOutline, p1, p2, strokeWidth = cityOutlineW, cap = StrokeCap.Round)
                    drawLine(palette.cityRoad, p1, p2, strokeWidth = cityW, cap = StrokeCap.Round)
                }
            }
            for (i in m.roadA.indices) {
                if (classes[i] != 2.toByte()) continue
                val ai = m.roadA[i]
                val bi = m.roadB[i]
                val ax = nx[ai]; val az = nz[ai]
                val bx = nx[bi]; val bz = nz[bi]
                if (maxOf(ax, bx) < minX || minOf(ax, bx) > maxX || maxOf(az, bz) < minZ || minOf(az, bz) > maxZ) continue
                val p1 = Offset((ax - camX) * z + cx, (az - camZ) * z + cy)
                val p2 = Offset((bx - camX) * z + cx, (bz - camZ) * z + cy)
                drawLine(palette.highwayOutline, p1, p2, strokeWidth = highwayOutlineW, cap = StrokeCap.Round)
                drawLine(palette.highway, p1, p2, strokeWidth = highwayW, cap = StrokeCap.Round)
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
                drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, palette.routeOutline, style = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, palette.route, style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            val showPoi = z >= SHOW_POI_ZOOM
            val showCityLabels = z >= SHOW_CITY_LABEL_ZOOM
            val poiR = 8.5.dp.toPx()
            val canvas = drawContext.canvas.nativeCanvas
            val textShadow = 1.5.dp.toPx()
            for (p in m.pois) {
                if (p.x < minX || p.x > maxX || p.z < minZ || p.z > maxZ) continue
                val sx = (p.x - camX) * z + cx
                val sy = (p.z - camZ) * z + cy
                when (p.type) {
                    "city" -> {
                        if (!showCityLabels) continue
                        drawCircle(palette.labelShadow.copy(alpha = 0.7f), 3.4.dp.toPx(), Offset(sx + 1.dp.toPx(), sy + 1.2.dp.toPx()))
                        drawCircle(palette.cityLabel, 2.4.dp.toPx(), Offset(sx, sy))
                        if (p.name.isNotBlank()) {
                            val tx = sx + 6.dp.toPx()
                            val ty = sy - 4.dp.toPx()
                            canvas.drawText(p.name, tx + textShadow, ty + textShadow, labelShadowPaint)
                            canvas.drawText(p.name, tx, ty, labelPaint)
                        }
                    }
                    else -> if (showPoi) drawPoiBadge(p.type, Offset(sx, sy), poiR, palette)
                }
            }

            val dest = route?.waypoints?.lastOrNull() ?: route?.points?.lastOrNull()
            if (dest != null) {
                val dx = (dest.x.toFloat() - camX) * z + cx
                val dy = (dest.z.toFloat() - camZ) * z + cy
                if (dx >= 0f && dx <= w && dy >= 0f && dy <= h) {
                    val r = 9.dp.toPx()
                    drawCircle(Color.Black.copy(alpha = 0.35f), r + 2.5.dp.toPx(), Offset(dx, dy + 2.dp.toPx()))
                    drawCircle(palette.destination, r, Offset(dx, dy))
                    drawCircle(Color.White, r, Offset(dx, dy), style = Stroke(width = 2.5.dp.toPx()))
                    drawCircle(Color.White, 2.6.dp.toPx(), Offset(dx, dy))
                    route?.label?.takeIf { it.isNotBlank() }?.let { text ->
                        val tx = dx + 14.dp.toPx()
                        val ty = dy + 5.dp.toPx()
                        canvas.drawText(text, tx + textShadow, ty + textShadow, labelShadowPaint)
                        canvas.drawText(text, tx, ty, labelPaint)
                    }
                }
            }
        }
        if (map != null) {
            TruckMarkerLayer(truck, camX, camZ, zoom, palette, Modifier.fillMaxSize())
        }
        if (map == null) {
            Text(
                "Карта не загружена…",
                color = palette.cityLabel.copy(alpha = 0.72f),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

@Composable
private fun TruckMarkerLayer(
    truck: TelemetryData?,
    camX: Float,
    camZ: Float,
    zoom: Float,
    palette: MapPalette,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "truckPulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "truckPulseValue"
    )
    Canvas(modifier) {
        val t = truck ?: return@Canvas
        if (zoom <= 0f) return@Canvas
        val sx = (t.x.toFloat() - camX) * zoom + size.width / 2f
        val sy = (t.z.toFloat() - camZ) * zoom + size.height / 2f
        if (sx < -60f || sx > size.width + 60f || sy < -60f || sy > size.height + 60f) return@Canvas
        val center = Offset(sx, sy)
        val base = 12.dp.toPx()
        if (t.speedKmh > 2f) {
            val r1 = base + 4.dp.toPx() + pulse * 26.dp.toPx()
            drawCircle(palette.pulse.copy(alpha = (1f - pulse) * 0.35f), radius = r1, center = center, style = Stroke(width = 2.dp.toPx()))
            val phase2 = (pulse + 0.5f) % 1f
            val r2 = base + 4.dp.toPx() + phase2 * 26.dp.toPx()
            drawCircle(palette.pulse.copy(alpha = (1f - phase2) * 0.20f), radius = r2, center = center, style = Stroke(width = 1.5.dp.toPx()))
        }
        drawCircle(Color.Black.copy(alpha = 0.35f), radius = base + 3.dp.toPx(), center = Offset(sx, sy + 2.5.dp.toPx()))
        drawCircle(Color.White, radius = base + 1.5.dp.toPx(), center = center)
        drawCircle(palette.marker, radius = base, center = center, style = Stroke(width = 4.dp.toPx()))
        drawCircle(Color.White, radius = base - 2.dp.toPx(), center = center)
        rotate(degrees = t.heading, pivot = center) {
            val arrow = Path().apply {
                moveTo(center.x, center.y - base * 0.55f)
                lineTo(center.x - base * 0.32f, center.y + base * 0.40f)
                lineTo(center.x, center.y + base * 0.20f)
                lineTo(center.x + base * 0.32f, center.y + base * 0.40f)
                close()
            }
            drawPath(arrow, palette.marker)
        }
    }
}

private fun DrawScope.drawPoiBadge(type: String, center: Offset, radius: Float, palette: MapPalette) {
    val color = when (type) {
        "fuel" -> palette.fuel
        "parking" -> palette.parking
        "service" -> palette.service
        "garage" -> palette.garage
        else -> return
    }
    val cx = center.x
    val cy = center.y
    val s = radius * 0.92f
    drawCircle(Color.Black.copy(alpha = 0.35f), radius = radius + 1.5.dp.toPx(), center = Offset(cx, cy + 1.5.dp.toPx()))
    drawCircle(color, radius = radius, center = center)
    drawCircle(Color.White.copy(alpha = 0.82f), radius = radius, center = center, style = Stroke(width = 1.dp.toPx()))
    when (type) {
        "fuel" -> {
            drawRoundRect(Color.White, topLeft = Offset(cx - 0.38f * s, cy - 0.60f * s), size = Size(0.54f * s, 1.0f * s), cornerRadius = CornerRadius(0.10f * s))
            drawRect(color, topLeft = Offset(cx - 0.25f * s, cy - 0.45f * s), size = Size(0.28f * s, 0.22f * s))
            val hose = Path().apply {
                moveTo(cx + 0.16f * s, cy - 0.32f * s)
                lineTo(cx + 0.50f * s, cy - 0.02f * s)
                lineTo(cx + 0.50f * s, cy + 0.40f * s)
            }
            drawPath(hose, Color.White, style = Stroke(width = 0.15f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawRoundRect(Color.White, topLeft = Offset(cx + 0.38f * s, cy + 0.32f * s), size = Size(0.25f * s, 0.20f * s), cornerRadius = CornerRadius(0.05f * s))
        }
        "parking" -> {
            val x = cx - 0.30f * s
            drawLine(Color.White, Offset(x, cy - 0.55f * s), Offset(x, cy + 0.58f * s), strokeWidth = 0.26f * s, cap = StrokeCap.Round)
            drawArc(Color.White, startAngle = -90f, sweepAngle = 180f, useCenter = false, topLeft = Offset(x, cy - 0.55f * s), size = Size(0.68f * s, 0.62f * s), style = Stroke(width = 0.26f * s, cap = StrokeCap.Round))
        }
        "service" -> {
            drawCircle(Color.White, radius = 0.29f * s, center = Offset(cx - 0.34f * s, cy - 0.34f * s), style = Stroke(width = 0.22f * s))
            drawLine(Color.White, Offset(cx - 0.12f * s, cy - 0.12f * s), Offset(cx + 0.50f * s, cy + 0.50f * s), strokeWidth = 0.28f * s, cap = StrokeCap.Round)
        }
        "garage" -> {
            val house = Path().apply {
                moveTo(cx, cy - 0.62f * s)
                lineTo(cx - 0.68f * s, cy - 0.02f * s)
                lineTo(cx - 0.52f * s, cy - 0.02f * s)
                lineTo(cx - 0.52f * s, cy + 0.56f * s)
                lineTo(cx + 0.52f * s, cy + 0.56f * s)
                lineTo(cx + 0.52f * s, cy - 0.02f * s)
                lineTo(cx + 0.68f * s, cy - 0.02f * s)
                close()
            }
            drawPath(house, Color.White)
            drawRect(color, topLeft = Offset(cx - 0.20f * s, cy + 0.14f * s), size = Size(0.40f * s, 0.42f * s))
        }
    }
}

private fun autoZoomFor(speedKmh: Float, approachMeters: Float?, w: Int, h: Int): Float {
    val speed = speedKmh.coerceIn(0f, 130f)
    var half = 150f + speed * 5.4f
    if (approachMeters != null) {
        val near = 1f - (approachMeters / MANEUVER_ZOOM_RANGE_M).coerceIn(0f, 1f)
        half *= 1f - 0.40f * near
    }
    return (minOf(w, h) * 0.5f / half).coerceIn(MIN_ZOOM, MAX_ZOOM)
}

private fun fitZoom(map: GameMap, w: Int, h: Int): Float =
    (minOf(w, h) * 0.45f / map.radius).coerceIn(MIN_ZOOM, MAX_ZOOM)
