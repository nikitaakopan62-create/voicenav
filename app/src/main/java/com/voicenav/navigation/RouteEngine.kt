package com.voicenav.navigation
import com.voicenav.settings.NavProfile
import com.voicenav.settings.Settings
import com.voicenav.telemetry.LatLon
import com.voicenav.telemetry.TelemetryData
import java.util.Locale
import kotlin.math.*
enum class TurnDirection { STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, UTURN, SHARP_RIGHT, RIGHT, SLIGHT_RIGHT, ARRIVAL }
data class Guidance(val instruction: String, val maneuver: TurnDirection, val distanceMeters: Float, val relativeAngle: Float, val remainingMeters: Float, val progress: Float, val arrived: Boolean, val route: List<LatLon>, val announce: String? = null)
class RouteEngine {
    private enum class Mode { NONE, LOCAL, ROUTE }
    private var mode = Mode.NONE
    private var lastInput: List<LatLon> = emptyList()
    private var cancelled: List<LatLon>? = null
    private var targetIndex = -1
    private var announcedInitial = false
    private var announcedClose = false
    private var arrivedAnnounced = false
    private var lastAnnounceAt = 0L
    private var startPending = false
    private var routeTotal = -1f
    fun cancelRoute() {
        if (lastInput.isEmpty()) return
        cancelled = lastInput; mode = Mode.LOCAL; startPending = false; targetIndex = -1; announcedInitial = false; announcedClose = false; arrivedAnnounced = false; routeTotal = -1f
    }
    fun update(t: TelemetryData, s: Settings, now: Long = System.currentTimeMillis()): Guidance {
        val en = s.language == "en"
        val input = t.route
        if (input.isEmpty()) cancelled = null
        val suppressed = input.isNotEmpty() && input == cancelled
        val useRoute = input.isNotEmpty() && !suppressed
        if (useRoute && input != lastInput) {
            mode = Mode.ROUTE; targetIndex = -1; announcedInitial = false; announcedClose = false; arrivedAnnounced = false; lastAnnounceAt = 0L; startPending = true; routeTotal = -1f
        }
        if (!useRoute && mode != Mode.LOCAL) {
            mode = Mode.LOCAL; startPending = !suppressed; targetIndex = -1; routeTotal = -1f
        }
        lastInput = if (input.isNotEmpty()) input else emptyList()
        val pos = LatLon(t.lat, t.lon)
        if (!useRoute) {
            val ahead = offset(pos, t.heading.toDouble(), 1200.0)
            val announce = if (startPending) straight(en) else null
            startPending = false
            return Guidance(straight(en), TurnDirection.STRAIGHT, 0f, 0f, 0f, 0f, false, listOf(pos, ahead), announce)
        }
        val route = if (input.size == 1) listOf(pos, input[0]) else input
        val n = route.size
        val segLen = DoubleArray(n - 1) { distanceMeters(route[it], route[it + 1]) }
        if (routeTotal < 0f) routeTotal = segLen.sum().toFloat()
        var bestSeg = 0; var bestT = 0.0; var bestDist = Double.MAX_VALUE
        val cosLat = cos(Math.toRadians(pos.lat))
        for (k in 0 until n - 1) {
            val ax = (route[k].lon - pos.lon) * cosLat * 111320.0
            val ay = (route[k].lat - pos.lat) * 111320.0
            val dx = (route[k + 1].lon - route[k].lon) * cosLat * 111320.0
            val dy = (route[k + 1].lat - route[k].lat) * 111320.0
            val l2 = dx * dx + dy * dy
            val p = if (l2 < 1e-9) 0.0 else ((-ax * dx - ay * dy) / l2).coerceIn(0.0, 1.0)
            val cx = ax + dx * p; val cy = ay + dy * p; val d = cx * cx + cy * cy
            if (d < bestDist) { bestDist = d; bestSeg = k; bestT = p }
        }
        var j = bestSeg + 1
        while (j < n - 1) {
            val delta = normAngle((bearingDeg(route[j], route[j + 1]) - bearingDeg(route[j - 1], route[j])).toFloat())
            if (abs(delta) >= 20f) break
            j++
        }
        var remaining = (1.0 - bestT) * segLen[bestSeg]
        for (k in bestSeg + 1 until n - 1) remaining += segLen[k]
        var toTarget = (1.0 - bestT) * segLen[bestSeg]
        for (k in bestSeg + 1 until j) toTarget += segLen[k]
        val arrival = j == n - 1
        val maneuver = if (arrival) TurnDirection.ARRIVAL else classifyTurn(normAngle((bearingDeg(route[j], route[j + 1]) - bearingDeg(route[j - 1], route[j])).toFloat()))
        if (j != targetIndex) { targetIndex = j; announcedInitial = false; announcedClose = false; arrivedAnnounced = false; lastAnnounceAt = 0L }
        val warn = (s.warnDistance * warnFactor(s.profile)).coerceIn(80f, 1200f)
        val close = maxOf(50f, minOf(warn, t.speedKmh.coerceAtLeast(0f) / 3.6f * 2.2f))
        val dt = toTarget.toFloat()
        val distText = formatDistance(dt, en)
        var announce: String? = null
        if (arrival && dt <= 25f) {
            val text = if (en) "You have arrived at your destination" else "Вы прибыли в пункт назначения"
            if (!arrivedAnnounced) { announce = text; arrivedAnnounced = true }
            startPending = false
            return Guidance(text, TurnDirection.ARRIVAL, 0f, 0f, 0f, 1f, true, route, announce)
        }
        val closeText: String; val farText: String
        if (arrival) {
            closeText = if (en) "You are almost there" else "Вы почти на месте"
            farText = if (en) "In $distText you will arrive at your destination" else "Через $distText вы прибудете в пункт назначения"
        } else {
            closeText = turnPhrase(maneuver, en).replaceFirstChar { it.uppercase() }
            farText = if (en) "In $distText, ${turnPhrase(maneuver, en)}" else "Через $distText ${turnPhrase(maneuver, en)}"
        }
        val isClose = dt <= close
        val instruction = if (isClose) closeText else farText
        if (dt <= warn) {
            announce = when {
                !announcedInitial -> { announcedInitial = true; if (isClose) { announcedClose = true; closeText } else farText }
                isClose && !announcedClose -> { announcedClose = true; closeText }
                now - lastAnnounceAt >= repeatMs(s.profile) -> if (isClose) closeText else farText
                else -> null
            }
            if (announce != null) lastAnnounceAt = now
        }
        if (startPending) {
            startPending = false
            if (announce == null) announce = (if (en) "Route started: " else "Маршрут построен: ") + formatDistance(routeTotal, en)
        }
        val arrowBearing = if (!arrival && dt <= warn) bearingDeg(route[j], route[j + 1]) else bearingDeg(pos, route[j])
        val rel = normAngle((arrowBearing - t.heading).toFloat())
        val progress = if (routeTotal > 0f) (1f - remaining.toFloat() / routeTotal).coerceIn(0f, 1f) else 0f
        return Guidance(instruction, maneuver, dt, rel, remaining.toFloat(), progress, false, route, announce)
    }
    private fun straight(en: Boolean) = if (en) "Continue straight" else "Двигайтесь прямо"
    private fun warnFactor(p: NavProfile) = when (p) { NavProfile.CITY -> 1f; NavProfile.HIGHWAY -> 1.5f; NavProfile.NIGHT -> 1.25f }
    private fun repeatMs(p: NavProfile) = when (p) { NavProfile.CITY -> 7000L; NavProfile.HIGHWAY -> 18000L; NavProfile.NIGHT -> 11000L }
}
private fun classifyTurn(d: Float): TurnDirection = when {
    d >= 170f || d <= -170f -> TurnDirection.UTURN; d >= 135f -> TurnDirection.SHARP_RIGHT; d >= 45f -> TurnDirection.RIGHT; d >= 20f -> TurnDirection.SLIGHT_RIGHT
    d <= -135f -> TurnDirection.SHARP_LEFT; d <= -45f -> TurnDirection.LEFT; d <= -20f -> TurnDirection.SLIGHT_LEFT; else -> TurnDirection.STRAIGHT
}
private fun turnPhrase(m: TurnDirection, en: Boolean): String = when (m) {
    TurnDirection.LEFT -> if (en) "turn left" else "поверните налево"; TurnDirection.RIGHT -> if (en) "turn right" else "поверните направо"
    TurnDirection.SLIGHT_LEFT -> if (en) "bear left" else "плавно поверните налево"; TurnDirection.SLIGHT_RIGHT -> if (en) "bear right" else "плавно поверните направо"
    TurnDirection.SHARP_LEFT -> if (en) "turn sharply left" else "резко поверните налево"; TurnDirection.SHARP_RIGHT -> if (en) "turn sharply right" else "резко поверните направо"
    TurnDirection.UTURN -> if (en) "make a U-turn" else "развернитесь"; else -> if (en) "continue straight" else "продолжайте движение прямо"
}
private fun formatDistance(m: Float, en: Boolean): String {
    if (m >= 1000f) { val km = String.format(Locale.US, "%.1f", m / 1000f).let { if (en) it else it.replace('.', ',') }; return "$km ${if (en) "km" else "км"}" }
    val step = if (m < 50f) 5 else 10; return "${((m / step).roundToInt() * step).coerceAtLeast(step)} ${if (en) "m" else "м"}"
}
private fun offset(p: LatLon, bearing: Double, meters: Double): LatLon {
    val d = meters / EARTH_R; val br = Math.toRadians(bearing); val la1 = Math.toRadians(p.lat); val lo1 = Math.toRadians(p.lon)
    val la2 = asin(sin(la1) * cos(d) + cos(la1) * sin(d) * cos(br)); val lo2 = lo1 + atan2(sin(br) * sin(d) * cos(la1), cos(d) - sin(la1) * sin(la2))
    return LatLon(Math.toDegrees(la2), ((Math.toDegrees(lo2) + 540.0) % 360.0) - 180.0)
}
private const val EARTH_R = 6371000.0
private fun distanceMeters(a: LatLon, b: LatLon): Double {
    val la1 = Math.toRadians(a.lat); val la2 = Math.toRadians(b.lat)
    val s1 = sin(Math.toRadians(b.lat - a.lat) / 2); val s2 = sin(Math.toRadians(b.lon - a.lon) / 2)
    return 2 * EARTH_R * asin(min(1.0, sqrt(s1 * s1 + cos(la1) * cos(la2) * s2 * s2)))
}
private fun bearingDeg(a: LatLon, b: LatLon): Double {
    val la1 = Math.toRadians(a.lat); val la2 = Math.toRadians(b.lat); val dl = Math.toRadians(b.lon - a.lon)
    val y = sin(dl) * cos(la2); val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dl)
    return ((Math.toDegrees(atan2(y, x)) % 360.0) + 360.0) % 360.0
}
private fun normAngle(deg: Float): Float { var d = deg % 360f; if (d > 180f) d -= 360f; if (d < -180f) d += 360f; return d }
