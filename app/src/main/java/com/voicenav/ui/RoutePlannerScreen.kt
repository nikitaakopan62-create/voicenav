package com.voicenav.ui
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicenav.map.GameMap
import com.voicenav.map.GamePoi
import com.voicenav.navigation.NavState
import com.voicenav.navigation.RoutePlan
import com.voicenav.navigation.RoutePlanStore
import com.voicenav.navigation.RouteStop
import com.voicenav.settings.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
private const val MAX_PLAN_STOPS = 9
private enum class PlannerMode { STOPS, SEARCH, SAVED }
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutePlannerScreen(
    settings: Settings,
    map: GameMap?,
    onBack: () -> Unit,
    onBuild: (List<RouteStop>, String, (String?) -> Unit) -> Unit
) {
    val en = settings.language == "en"
    val imperial = settings.units == Units.MPH
    val context = LocalContext.current
    val store = remember { RoutePlanStore(context) }
    val telemetry by NavState.telemetry.collectAsState()
    var mode by remember { mutableStateOf(PlannerMode.STOPS) }
    val stops = remember { mutableStateListOf<RouteStop>() }
    var planName by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    var building by remember { mutableStateOf(false) }
    var savedPlans by remember { mutableStateOf(emptyList<RoutePlan>()) }
    fun clearNotice() { notice = null; noticeError = false }
    fun backToStops() { clearNotice(); mode = PlannerMode.STOPS }
    fun handleBack() { if (mode == PlannerMode.STOPS) onBack() else backToStops() }
    BackHandler(enabled = true) { handleBack() }
    LaunchedEffect(mode) { if (mode == PlannerMode.SAVED) savedPlans = store.load() }
    val originX = telemetry?.x ?: map?.centerX?.toDouble() ?: 0.0
    val originZ = telemetry?.z ?: map?.centerZ?.toDouble() ?: 0.0
    val results = remember(map, filter, query, originX, originZ, en) {
        val m = map
        if (m == null) emptyList() else {
            val q = query.trim()
            m.pois.asSequence()
                .filter { filter == null || it.type == filter }
                .filter { q.isEmpty() || it.name.contains(q, true) || poiTypeLabel(it.type, en).contains(q, true) }
                .map { it to hypot(it.x.toDouble() - originX, it.z.toDouble() - originZ) }
                .sortedBy { it.second }
                .take(100)
                .toList()
        }
    }
    fun addPoi(poi: GamePoi) {
        if (stops.size >= MAX_PLAN_STOPS) { notice = if (en) "Maximum 9 stops" else "Максимум 9 точек"; noticeError = true; return }
        if (stops.any { abs(it.x - poi.x.toDouble()) < 0.5 && abs(it.z - poi.z.toDouble()) < 0.5 }) { notice = if (en) "Already added" else "Уже добавлено"; noticeError = true; return }
        stops.add(RouteStop(poi.x.toDouble(), poi.z.toDouble(), poi.name, poi.type))
        clearNotice()
    }
    fun savePlan() {
        if (stops.isEmpty()) { notice = if (en) "Add at least one stop" else "Добавьте хотя бы одну точку"; noticeError = true; return }
        val name = planName.trim().ifEmpty {
            (if (en) "Route " else "Маршрут ") + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
        }
        store.save(RoutePlan(name, stops.toList()))
        planName = name
        notice = if (en) "Saved" else "Сохранено"
        noticeError = false
    }
    fun buildRoute() {
        if (stops.isEmpty() || building) return
        building = true
        clearNotice()
        val label = planName.trim().ifEmpty { if (en) "Route" else "Маршрут" }
        onBuild(stops.toList(), label) { error ->
            building = false
            if (error == null) { clearNotice(); onBack() } else { notice = error; noticeError = true }
        }
    }
    fun loadPlan(plan: RoutePlan) {
        stops.clear()
        stops.addAll(plan.stops.take(MAX_PLAN_STOPS))
        planName = plan.name
        mode = PlannerMode.STOPS
        notice = if (en) "Loaded" else "Загружено"
        noticeError = false
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { handleBack() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text(if (mode == PlannerMode.STOPS) (if (en) "Map" else "Карта") else (if (en) "Back" else "Назад"))
            }
            Text(
                when (mode) {
                    PlannerMode.STOPS -> if (en) "Route" else "Маршрут"
                    PlannerMode.SEARCH -> if (en) "POI search" else "Поиск POI"
                    PlannerMode.SAVED -> if (en) "Saved" else "Сохранённые"
                },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            if (mode != PlannerMode.SAVED) Text("${stops.size}/$MAX_PLAN_STOPS", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (mode) {
            PlannerMode.STOPS -> {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    OutlinedTextField(value = planName, onValueChange = { planName = it }, label = { Text(if (en) "Route name" else "Название маршрута") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (en) "Stops" else "Точки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        if (stops.isNotEmpty()) TextButton(onClick = { stops.clear(); clearNotice() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Clear" else "Очистить") }
                    }
                    if (stops.isEmpty()) {
                        Text(if (en) "No stops yet. Add a POI or load a saved route." else "Точек пока нет. Добавьте POI или загрузите сохранённый маршрут.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        stops.forEachIndexed { index, stop ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${index + 1}.", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(24.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stop.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(poiTypeLabel(stop.type, en), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("▲", color = if (index > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), modifier = Modifier.clickable(enabled = index > 0) {
                                    val tmp = stops[index]; stops[index] = stops[index - 1]; stops[index - 1] = tmp; clearNotice()
                                }.padding(8.dp))
                                Text("▼", color = if (index < stops.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), modifier = Modifier.clickable(enabled = index < stops.lastIndex) {
                                    val tmp = stops[index]; stops[index] = stops[index + 1]; stops[index + 1] = tmp; clearNotice()
                                }.padding(8.dp))
                                Text("✕", color = MaterialTheme.colorScheme.error, modifier = Modifier.clickable {
                                    stops.removeAt(index); clearNotice()
                                }.padding(8.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    notice?.let { Text(it, color = if (noticeError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { savePlan() }, modifier = Modifier.fillMaxWidth()) { Text(if (en) "Save route" else "Сохранить маршрут") }
                    Spacer(Modifier.height(12.dp))
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { clearNotice(); query = ""; mode = PlannerMode.SEARCH }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) { Text(if (en) "Add" else "Добавить") }
                    OutlinedButton(onClick = { clearNotice(); mode = PlannerMode.SAVED }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) { Text(if (en) "Load" else "Загрузить") }
                    Button(onClick = { buildRoute() }, enabled = stops.isNotEmpty() && !building, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) { Text(if (building) "…" else if (en) "Build" else "Построить") }
                }
            }
            PlannerMode.SEARCH -> {
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf<String?>(null, "fuel", "parking", "service", "garage", "city").forEach { t ->
                            FilterChip(selected = filter == t, onClick = { filter = t }, label = { Text(if (t == null) (if (en) "All" else "Все") else poiTypeLabel(t, en)) })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(if (en) "Search by name" else "Поиск по названию") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    notice?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, color = if (noticeError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(4.dp))
                    if (map == null) {
                        Text(if (en) "Map is not loaded yet" else "Карта ещё не загружена", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                    } else if (results.isEmpty()) {
                        Text(if (en) "Nothing found" else "Ничего не найдено", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                    } else {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(results) { (poi, dist) ->
                                val added = stops.any { abs(it.x - poi.x.toDouble()) < 0.5 && abs(it.z - poi.z.toDouble()) < 0.5 }
                                Row(Modifier.fillMaxWidth().clickable { addPoi(poi) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(poi.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text("${poiTypeLabel(poi.type, en)} · ${plannerDistance(dist, imperial, en)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(if (added) "✓" else "+", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                    }
                }
            }
            PlannerMode.SAVED -> {
                if (savedPlans.isEmpty()) {
                    Text(if (en) "No saved routes" else "Нет сохранённых маршрутов", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp))
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                        items(savedPlans) { plan ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(plan.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                    Text("${plan.stops.size}/$MAX_PLAN_STOPS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { loadPlan(plan) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Load" else "Загрузить") }
                                TextButton(onClick = { store.delete(plan.name); savedPlans = store.load() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(if (en) "Delete" else "Удалить", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
}
private fun poiTypeLabel(type: String, en: Boolean): String = when (type) {
    "fuel" -> if (en) "Fuel" else "Заправка"
    "parking" -> if (en) "Parking" else "Стоянка"
    "service" -> if (en) "Service" else "Сервис"
    "garage" -> if (en) "Garage" else "Гараж"
    "city" -> if (en) "City" else "Город"
    else -> type
}
private fun plannerDistance(meters: Double, imperial: Boolean, en: Boolean): String {
    if (imperial) {
        val feet = meters / 0.3048
        if (feet < 5280.0) return "${feet.roundToInt()} ft"
        val mi = meters / 1609.344
        val s = String.format(Locale.US, "%.1f", mi)
        return "${if (en) s else s.replace('.', ',')} mi"
    }
    if (meters < 1000.0) return "${meters.roundToInt()} ${if (en) "m" else "м"}"
    val km = meters / 1000.0
    val s = String.format(Locale.US, "%.1f", km)
    return "${if (en) s else s.replace('.', ',')} ${if (en) "km" else "км"}"
}
