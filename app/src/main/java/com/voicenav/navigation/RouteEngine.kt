package com.voicenav.navigation
import com.voicenav.map.GamePoint
import com.voicenav.map.GameRoute
import com.voicenav.settings.NavProfile
import com.voicenav.settings.Settings
import com.voicenav.telemetry.TelemetryData
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.toDegrees
enum class TurnDirection { STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, UTURN, SHARP_RIGHT, RIGHT, SLIGHT_RIGHT, ARRIVAL }
data class Guidance(
    val instruction: String,
    val maneuver: TurnDirection,
    val distanceMeters: Float,
    val relativeAngle: Float,
    val remainingMeters: Float,
    val progress: Float,
    val arrived: Boolean,
    val route: List<GamePoint> = emptyList(),
    val announce: String? = null,
    val laneHint: String? = null
)
private const val RDP_TOLERANCE = 10.0
private const val TURN_THRESHOLD = 30.0
private const val MIN_MANEUVER_DISTANCE = 35.0
private const val ARRIVAL_RADIUS = 20.0
private const val ARRIVAL_REMAINING = 25.0
private const val MID_THRESHOLD = 100.0
private const val CLOSE_THRESHOLD = 30.0
private const val VOICE_MIN_INTERVAL_MS = 5000L
private const val VOICE_MIN_DELTA_M = 20.0
private const val REPEAT_CITY_MS = 15000L
private const val REPEAT_HIGHWAY_MS = 30000L
private const val REPEAT_NIGHT_MS = 20000L
class RouteEngine {
    private data class Maneuver(val pointIndex: Int, val atDistance: Double, val direction: TurnDirection)
    private var currentRoute: GameRoute? = null
    private var points: List<GamePoint> = emptyList()
    private var cumulative: DoubleArray = DoubleArray(0)
    private var maneuvers: List<Maneuver> = emptyList()
    private var total: Double = 0.0
    private var targetKey: Int = -2
    private val announcedThresholds = HashSet<Double>()
    private var lastSpokenDistance: Double? = null
    private var lastManeuverSpokenAt = 0L
    private var arrivedAnnounced = false
    private var arrived = false
    private var startPending = false
    private var localAnnounced = false
    fun cancelRoute() {
        currentRoute = null
        points = emptyList()
        cumulative = DoubleArray(0)
        maneuvers = emptyList()
        total = 0.0
        targetKey = -2
        resetVoiceForManeuver()
        lastManeuverSpokenAt = 0L
        arrivedAnnounced = false
        arrived = false
        startPending = false
        localAnnounced = true
    }
    fun update(t: TelemetryData, s: Settings, route: GameRoute?, now: Long = System.currentTimeMillis()): Guidance {
        val en = s.language == "en"
        if (route !== currentRoute) {
            currentRoute = route
            if (route != null) {
                prepare(route)
                localAnnounced = true
                arrived = false
                arrivedAnnounced = false
                startPending = true
                targetKey = -2
                resetVoiceForManeuver()
                lastManeuverSpokenAt = 0L
            } else {
                points = emptyList()
                cumulative = DoubleArray(0)
                maneuvers = emptyList()
                total = 0.0
                targetKey = -2
                resetVoiceForManeuver()
                lastManeuverSpokenAt = 0L
                arrivedAnnounced = false
                arrived = false
                startPending = false
            }
        }
        if (route == null || points.size < 2) return localGuidance(en)
        val truck = GamePoint(t.x, t.z)
        val along = match(truck)
        val remaining = (total - along).coerceAtLeast(0.0)
        val dest = points.last()
        val destDist = hypot(truck.x - dest.x, truck.z - dest.z)
        val next = maneuvers.firstOrNull { it.atDistance > along + 1.0 }
        if (!arrived && next == null && (remaining <= ARRIVAL_REMAINING || destDist <= ARRIVAL_RADIUS)) {
            arrived = true
            startPending = false
            val text = if (en) "You have arrived at your destination" else "Вы прибыли в пункт назначения"
            val announce = if (!arrivedAnnounced) { arrivedAnnounced = true; text } else null
            return Guidance(instruction = text, maneuver = TurnDirection.ARRIVAL, distanceMeters = 0f, relativeAngle = 0f, remainingMeters = 0f, progress = 1f, arrived = true, route = points, announce = announce, laneHint = null)
        }
        if (arrived) {
            val text = if (en) "You have arrived at your destination" else "Вы прибыли в пункт назначения"
            return Guidance(instruction = text, maneuver = TurnDirection.ARRIVAL, distanceMeters = 0f, relativeAngle = 0f, remainingMeters = 0f, progress = 1f, arrived = true, route = points, announce = null, laneHint = null)
        }
        val key = next?.pointIndex ?: -1
        if (key != targetKey) {
            targetKey = key
            resetVoiceForManeuver()
        }
        val dt = (next?.atDistance?.minus(along) ?: remaining).coerceAtLeast(0.0).toFloat()
        val warn = s.warnDistance.toFloat()
        val isClose = dt <= CLOSE_THRESHOLD.toFloat()
        val distText = formatDistance(dt, en)
        val maneuver = next?.direction ?: TurnDirection.ARRIVAL
        // В JSON карты нет per-lane данных, поэтому полоса выбирается по стороне манёвра.
        val laneHint = if (next != null && dt <= warn) lanePhrase(maneuver, en) else null
        val closeText: String
        val farText: String
        if (next == null) {
            closeText = if (en) "You are almost there" else "Вы почти на месте"
            farText = if (en) "In $distText you will arrive at your destination" else "Через $distText вы прибудете в пункт назначения"
        } else {
            closeText = turnPhrase(maneuver, en).replaceFirstChar { it.uppercase() }
            farText = if (en) "In $distText, ${turnPhrase(maneuver, en)}" else "Через $distText ${turnPhrase(maneuver, en)}"
        }
        val instruction = if (isClose) closeText else farText
        // Голос: пороги warnDistance/100/30; close — один раз; напоминания по профилю, не чаще 5 с.
        // Прибытие озвучивается один раз в ветке выше; до него — только старт и манёвры.
        var voice: String? = null
        if (next != null) {
            val threshold = thresholds(s.warnDistance).firstOrNull { dt.toDouble() <= it } ?: 0.0
            if (threshold > 0.0) {
                val closePhase = threshold <= CLOSE_THRESHOLD
                val cooldownOk = lastManeuverSpokenAt == 0L || now - lastManeuverSpokenAt >= VOICE_MIN_INTERVAL_MS
                val deltaOk = lastSpokenDistance?.let { abs(dt.toDouble() - it) >= VOICE_MIN_DELTA_M } ?: true
                if (threshold !in announcedThresholds) {
                    if (cooldownOk && (closePhase || deltaOk)) {
                        voice = if (closePhase) closeText else farText
                        announcedThresholds.add(threshold)
                        lastManeuverSpokenAt = now
                        lastSpokenDistance = dt.toDouble()
                    }
                } else if (!closePhase && cooldownOk && deltaOk && now - lastManeuverSpokenAt >= repeatMs(s.profile)) {
                    voice = farText
                    lastManeuverSpokenAt = now
                    lastSpokenDistance = dt.toDouble()
                }
            }
        }
        var announce = voice
        val baseVoice = announce
        if (baseVoice != null && laneHint != null) announce = "$baseVoice. $laneHint"
        if (startPending) {
            startPending = false
            val routeTotal = route.totalMeters.takeIf { it > 0f } ?: total.toFloat()
            val startText = (if (en) "Route started: " else "Маршрут построен: ") + formatDistance(routeTotal, en)
            val current = announce
            announce = if (current == null) startText else "$startText. $current"
        }
        val arrowBearing = when {
            next != null && dt <= warn -> bearing(points[next.pointIndex], points[(next.pointIndex + 1).coerceAtMost(points.lastIndex)])
            next != null -> bearing(truck, points[next.pointIndex])
            else -> bearing(truck, points.last())
        }
        val rel = normAngle(arrowBearing - t.heading.toDouble()).toFloat()
        val progress = if (total > 0.0) (along / total).coerceIn(0.0, 1.0).toFloat() else 0f
        return Guidance(instruction = instruction, maneuver = maneuver, distanceMeters = dt, relativeAngle = rel, remainingMeters = remaining.toFloat(), progress = progress, arrived = false, route = points, announce = announce, laneHint = laneHint)
    }
    private fun localGuidance(en: Boolean): Guidance {
        val announce = if (!localAnnounced) { localAnnounced = true; straight(en) } else null
        return Guidance(instruction = straight(en), maneuver = TurnDirection.STRAIGHT, distanceMeters = 0f, relativeAngle = 0f, remainingMeters = 0f, progress = 0f, arrived = false, route = emptyList(), announce = announce, laneHint = null)
    }
    private fun prepare(route: GameRoute) {
        val cleaned = ArrayList<GamePoint>(route.points.size)
        for (p in route.points) if (cleaned.isEmpty() || cleaned.last() != p) cleaned.add(p)
        points = if (cleaned.size > 2) simplify(cleaned, RDP_TOLERANCE) else cleaned
        cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + dist(points[i - 1], points[i])
        total = cumulative.lastOrNull() ?: 0.0
        val list = ArrayList<Maneuver>()
        if (points.size >= 3) {
            for (i in 1 until points.size - 1) {
                if (cumulative[i] < MIN_MANEUVER_DISTANCE) continue
                val delta = normAngle(bearing(points[i - 1], points[i]) - bearing(points[i], points[i + 1]))
                if (abs(delta) >= TURN_THRESHOLD) {
                    val dir = classifyTurn(delta.toFloat())
                    if (dir != TurnDirection.STRAIGHT) {
                        if (dir == TurnDirection.UTURN && cumulative[i] < 100.0) continue
                        list.add(Maneuver(i, cumulative[i], dir))
                    }
                }
            }
        }
        maneuvers = list
    }
    private fun match(truck: GamePoint): Double {
        if (points.size < 2) return 0.0
        var bestAlong = 0.0
        var bestDist = Double.MAX_VALUE
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val dx = b.x - a.x
            val dz = b.z - a.z
            val l2 = dx * dx + dz * dz
            if (l2 < 1e-9) continue
            val t = (((truck.x - a.x) * dx + (truck.z - a.z) * dz) / l2).coerceIn(0.0, 1.0)
            val cx = a.x + dx * t
            val cz = a.z + dz * t
            val d = (truck.x - cx) * (truck.x - cx) + (truck.z - cz) * (truck.z - cz)
            if (d < bestDist) {
                bestDist = d
                bestAlong = cumulative[i] + sqrt(l2) * t
            }
        }
        return bestAlong
    }
    private fun thresholds(warnDistance: Int): List<Double> =
        listOf(warnDistance.toDouble(), MID_THRESHOLD, CLOSE_THRESHOLD)
            .filter { it > 0.0 }
            .distinct()
            .sortedDescending()
    private fun resetVoiceForManeuver() {
        announcedThresholds.clear()
        lastSpokenDistance = null
    }
    private fun repeatMs(p: NavProfile) = when (p) { NavProfile.CITY -> REPEAT_CITY_MS; NavProfile.HIGHWAY -> REPEAT_HIGHWAY_MS; NavProfile.NIGHT -> REPEAT_NIGHT_MS }
}
private fun straight(en: Boolean) = if (en) "Continue straight" else "Двигайтесь прямо"
private fun classifyTurn(d: Float): TurnDirection = when {
    d >= 170f || d <= -170f -> TurnDirection.UTURN
    d >= 135f -> TurnDirection.SHARP_RIGHT
    d >= 45f -> TurnDirection.RIGHT
    d >= 30f -> TurnDirection.SLIGHT_RIGHT
    d <= -135f -> TurnDirection.SHARP_LEFT
    d <= -45f -> TurnDirection.LEFT
    d <= -30f -> TurnDirection.SLIGHT_LEFT
    else -> TurnDirection.STRAIGHT
}
private fun turnPhrase(m: TurnDirection, en: Boolean): String = when (m) {
    TurnDirection.LEFT -> if (en) "turn left" else "поверните налево"
    TurnDirection.RIGHT -> if (en) "turn right" else "поверните направо"
    TurnDirection.SLIGHT_LEFT -> if (en) "bear left" else "плавно поверните налево"
    TurnDirection.SLIGHT_RIGHT -> if (en) "bear right" else "плавно поверните направо"
    TurnDirection.SHARP_LEFT -> if (en) "turn sharply left" else "резко поверните налево"
    TurnDirection.SHARP_RIGHT -> if (en) "turn sharply right" else "резко поверните направо"
    TurnDirection.UTURN -> if (en) "make a U-turn" else "развернитесь"
    else -> if (en) "continue straight" else "продолжайте движение прямо"
}
private fun lanePhrase(m: TurnDirection, en: Boolean): String? = when (m) {
    TurnDirection.LEFT -> if (en) "Keep to the left lane" else "Держитесь левой полосы"
    TurnDirection.SLIGHT_LEFT -> if (en) "Keep left" else "Держитесь левее"
    TurnDirection.SHARP_LEFT -> if (en) "Use the far left lane" else "Займите крайнюю левую полосу"
    TurnDirection.RIGHT -> if (en) "Keep to the right lane" else "Держитесь правой полосы"
    TurnDirection.SLIGHT_RIGHT -> if (en) "Keep right" else "Держитесь правее"
    TurnDirection.SHARP_RIGHT -> if (en) "Use the far right lane" else "Займите крайнюю правую полосу"
    TurnDirection.UTURN -> if (en) "Prepare to make a U-turn" else "Приготовьтесь к развороту"
    else -> null
}
private fun formatDistance(m: Float, en: Boolean): String {
    if (m >= 1000f) {
        val km = String.format(Locale.US, "%.1f", m / 1000f).let { if (en) it else it.replace('.', ',') }
        return "$km ${if (en) "km" else "км"}"
    }
    val step = if (m < 50f) 5 else 10
    return "${((m / step).roundToInt() * step).coerceAtLeast(step)} ${if (en) "m" else "м"}"
}
private fun bearing(a: GamePoint, b: GamePoint): Double {
    val deg = toDegrees(atan2(b.x - a.x, -(b.z - a.z)))
    return (deg % 360.0 + 360.0) % 360.0
}
private fun normAngle(deg: Double): Double {
    var d = deg % 360.0
    if (d > 180.0) d -= 360.0
    if (d < -180.0) d += 360.0
    return d
}
private fun dist(a: GamePoint, b: GamePoint): Double = hypot(b.x - a.x, b.z - a.z)
private fun perpDistance(p: GamePoint, a: GamePoint, b: GamePoint): Double {
    val dx = b.x - a.x
    val dz = b.z - a.z
    val l2 = dx * dx + dz * dz
    if (l2 < 1e-9) return hypot(p.x - a.x, p.z - a.z)
    val t = (((p.x - a.x) * dx + (p.z - a.z) * dz) / l2).coerceIn(0.0, 1.0)
    return hypot(p.x - (a.x + dx * t), p.z - (a.z + dz * t))
}
private fun simplify(src: List<GamePoint>, tolerance: Double): List<GamePoint> {
    if (src.size <= 2) return src
    val keep = BooleanArray(src.size)
    keep[0] = true
    keep[src.lastIndex] = true
    val stack = ArrayDeque<IntArray>()
    stack.addLast(intArrayOf(0, src.lastIndex))
    while (stack.isNotEmpty()) {
        val ab = stack.removeLast()
        val a = ab[0]
        val b = ab[1]
        var best = -1
        var bestD = 0.0
        for (i in a + 1 until b) {
            val d = perpDistance(src[i], src[a], src[b])
            if (d > bestD) { bestD = d; best = i }
        }
        if (best != -1 && bestD > tolerance) {
            keep[best] = true
            stack.addLast(intArrayOf(a, best))
            stack.addLast(intArrayOf(best, b))
        }
    }
    val out = ArrayList<GamePoint>(src.size)
    for (i in src.indices) if (keep[i]) out.add(src[i])
    return out
}
