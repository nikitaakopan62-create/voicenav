package com.voicenav.ui
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicenav.navigation.NavState
import com.voicenav.settings.*
import java.util.Locale
import kotlin.math.roundToInt
@Composable
fun DashboardScreen(settings: Settings, onBack: () -> Unit) {
    val telemetry by NavState.telemetry.collectAsState()
    val connected by NavState.connected.collectAsState()
    val guidance by NavState.guidance.collectAsState()
    val en = settings.language == "en"
    val imperial = settings.units == Units.MPH
    val dash = telemetry?.dashboard
    val hasDash = dash?.available == true
    val speedRaw = telemetry?.let { if (imperial) it.speedKmh * 0.621371f else it.speedKmh }
    val speedText = speedRaw?.roundToInt()?.toString() ?: "—"
    val speedUnit = if (imperial) "mph" else if (en) "km/h" else "км/ч"
    val limitValue = dash?.speedLimitKmh?.takeIf { it > 0 }?.let { if (imperial) (it * 0.621371f).roundToInt() else it }
    val limitText = limitValue?.toString() ?: "—"
    val gearText = if (hasDash) {
        val g = dash?.gear ?: 0
        when { g < 0 -> "R"; g == 0 -> "N"; else -> g.toString() }
    } else "—"
    val fuel = dash?.fuelLiters ?: 0f
    val fuelCapacity = dash?.fuelCapacityLiters ?: 0f
    val fuelFraction = if (fuelCapacity > 0f) (fuel / fuelCapacity).coerceIn(0f, 1f) else 0f
    val fuelUnit = if (imperial) "gal" else if (en) "L" else "л"
    val fuelText = if (hasDash && fuelCapacity > 0f) {
        val f = if (imperial) fuel * 0.264172f else fuel
        val c = if (imperial) fuelCapacity * 0.264172f else fuelCapacity
        "${formatDecimal(f, 1, en)} / ${formatDecimal(c, 1, en)} $fuelUnit"
    } else "—"
    val odometerValue = dash?.odometerKm?.let { if (imperial) it * 0.621371f else it }
    val odometerText = if (hasDash && odometerValue != null) formatDecimal(odometerValue, 1, en) else "—"
    val odometerUnit = if (imperial) "mi" else if (en) "km" else "км"
    val cargoName = if (hasDash) dash?.cargoName?.takeIf { it.isNotBlank() } ?: "—" else "—"
    val cargoMassText = if (hasDash) {
        val kg = dash?.cargoMassKg ?: 0f
        if (imperial) "${grouped((kg * 2.20462f).roundToInt().toLong())} lb"
        else "${formatDecimal(kg / 1000f, 1, en)} ${if (en) "t" else "т"}"
    } else "—"
    val jobRoute = if (hasDash) listOfNotNull(
        dash?.jobSource?.takeIf { it.isNotBlank() },
        dash?.jobDestination?.takeIf { it.isNotBlank() }
    ).joinToString(" → ") else ""
    val income = dash?.jobIncome ?: 0
    val incomeText = if (hasDash && income > 0) "${grouped(income.toLong())} €" else "—"
    val activeRoute = guidance?.takeIf { !it.arrived && it.remainingMeters > 1f }
    val navRemaining = dash?.navDistanceMeters?.takeIf { it > 0f }
    val remainingMeters = activeRoute?.remainingMeters?.takeIf { it > 0f } ?: navRemaining
    val profileSpeed = when (settings.profile) { NavProfile.CITY -> 40f; NavProfile.HIGHWAY -> 80f; NavProfile.NIGHT -> 60f }
    val etaSpeed = telemetry?.speedKmh?.takeIf { it > 10f } ?: profileSpeed
    val navEta = dash?.navEtaSeconds ?: 0
    val etaSeconds: Int? = when {
        activeRoute != null && remainingMeters != null -> (remainingMeters / (etaSpeed / 3.6f)).roundToInt()
        navEta > 0 -> navEta
        remainingMeters != null -> (remainingMeters / (etaSpeed / 3.6f)).roundToInt()
        else -> null
    }
    val etaText = etaSeconds?.let { formatDuration(it, en) } ?: "—"
    val remainingText = remainingMeters?.let { formatRemaining(it, imperial, en) } ?: "—"
    val rest = dash?.restSeconds ?: 0
    val restText = if (hasDash && rest > 0) formatDuration(rest, en) else "—"
    val restColor = if (hasDash && rest in 1 until 3600) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val heading = ((telemetry?.heading ?: 0f) % 360f + 360f) % 360f
    val compassText = if (telemetry != null) "${cardinal(heading, en)} · ${heading.roundToInt()}°" else "—"
    val statusColor = if (connected) Color(0xFF2E7D32) else Color(0xFFC62828)
    val statusText = if (connected) (if (en) "PC link" else "Связь с ПК") else (if (en) "No link" else "Нет связи")
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Map" else "Карта") }
            Text(if (en) "Dashboard" else "Щиток", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(10.dp).background(statusColor, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(statusText, style = MaterialTheme.typography.labelLarge, color = statusColor)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (en) "Speed" else "Скорость", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(speedText, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(6.dp))
                            Text(speedUnit, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (en) "Limit" else "Лимит", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        SpeedLimitSign(limitText, limitValue != null)
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (en) "Gear" else "Передача", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Text(gearText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashCard(Modifier.weight(1f), if (en) "Compass" else "Компас") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        CompassDial(heading, Modifier.size(92.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(compassText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
                DashCard(Modifier.weight(1f), if (en) "Odometer" else "Одометр") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(odometerText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(odometerUnit, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            DashCard(Modifier.fillMaxWidth(), if (en) "Fuel" else "Топливо") {
                Text(fuelText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxWidth(fuelFraction).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
            }
            Spacer(Modifier.height(10.dp))
            DashCard(Modifier.fillMaxWidth(), if (en) "Cargo" else "Груз") {
                Text(cargoName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(cargoMassText, style = MaterialTheme.typography.bodyLarge)
                if (jobRoute.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(jobRoute, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashCard(Modifier.weight(1f), if (en) "Payment" else "Оплата") {
                    Text(incomeText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                DashCard(Modifier.weight(1f), "ETA") {
                    Text(etaText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text("${if (en) "Left: " else "Осталось: "}$remainingText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            DashCard(Modifier.fillMaxWidth(), if (en) "Fatigue" else "Усталость") {
                Text(restText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = restColor)
                Spacer(Modifier.height(2.dp))
                Text(if (en) "Time until rest" else "До отдыха", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable
private fun DashCard(modifier: Modifier = Modifier, title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}
@Composable
private fun SpeedLimitSign(text: String, active: Boolean) {
    val ring = if (active) Color(0xFFD32F2F) else MaterialTheme.colorScheme.outline
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(Color.White).border(4.dp, ring, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.Black, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun CompassDial(heading: Float, modifier: Modifier = Modifier) {
    val dialFill = MaterialTheme.colorScheme.surface
    val ring = MaterialTheme.colorScheme.outline
    val needle = MaterialTheme.colorScheme.error
    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2f
        drawCircle(dialFill, r, c)
        drawCircle(ring, r, c, style = Stroke(width = 2.dp.toPx()))
        for (i in 0 until 12) {
            val a = Math.toRadians((i * 30).toDouble())
            val si = Math.sin(a).toFloat()
            val co = Math.cos(a).toFloat()
            val outer = r * 0.86f
            val inner = if (i % 3 == 0) r * 0.68f else r * 0.78f
            drawLine(ring, Offset(c.x + si * outer, c.y - co * outer), Offset(c.x + si * inner, c.y - co * inner), strokeWidth = if (i % 3 == 0) 2.5.dp.toPx() else 1.5.dp.toPx(), cap = StrokeCap.Round)
        }
        rotate(degrees = heading, pivot = c) {
            val p = Path().apply {
                moveTo(c.x, c.y - r * 0.62f)
                lineTo(c.x - r * 0.12f, c.y + r * 0.16f)
                lineTo(c.x, c.y + r * 0.06f)
                lineTo(c.x + r * 0.12f, c.y + r * 0.16f)
                close()
            }
            drawPath(p, needle)
        }
        drawCircle(ring, r * 0.07f, c)
    }
}
private val COMPASS_RU = arrayOf("С", "СВ", "В", "ЮВ", "Ю", "ЮЗ", "З", "СЗ")
private val COMPASS_EN = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private fun cardinal(deg: Float, en: Boolean): String {
    val idx = (((deg % 360f) + 360f) % 360f / 45f).roundToInt() % 8
    return (if (en) COMPASS_EN else COMPASS_RU)[idx]
}
private fun formatDecimal(value: Float, decimals: Int, en: Boolean): String {
    val s = String.format(Locale.US, "%.${decimals}f", value)
    return if (en) s else s.replace('.', ',')
}
private fun grouped(value: Long): String = String.format(Locale.US, "%,d", value).replace(',', ' ')
private fun formatDuration(seconds: Int, en: Boolean): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    return when {
        h > 0 -> if (en) "$h h $m min" else "$h ч $m мин"
        m > 0 -> if (en) "$m min" else "$m мин"
        else -> if (en) "$s s" else "$s с"
    }
}
private fun formatRemaining(meters: Float, imperial: Boolean, en: Boolean): String {
    val value = if (imperial) meters / 1609.344f else meters / 1000f
    return formatDecimal(value, 1, en) + " " + (if (imperial) "mi" else if (en) "km" else "км")
}
