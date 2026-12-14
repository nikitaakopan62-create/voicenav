package com.voicenav.ui
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicenav.navigation.NavState
import com.voicenav.settings.*
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
@Composable
fun SettingsScreen(store: SettingsStore, onBack: () -> Unit) {
    val settings by store.settings.collectAsState(initial = Settings())
    val voices by NavState.voiceOptions.collectAsState()
    val scope = rememberCoroutineScope()
    fun update(t: (Settings) -> Settings) { scope.launch { store.update(t) } }
    var voiceExpanded by remember { mutableStateOf(false) }
    var host by remember(settings.host) { mutableStateOf(settings.host) }
    var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var hostFocused by remember { mutableStateOf(false) }
    var portFocused by remember { mutableStateOf(false) }
    LaunchedEffect(hostFocused) { if (!hostFocused && host.trim() != settings.host) update { it.copy(host = host.trim()) } }
    LaunchedEffect(portFocused) { if (!portFocused) { val p = portText.toIntOrNull(); if (p != null && p in 1..65535 && p != settings.port) update { it.copy(port = p) } } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("Назад") }
            Spacer(Modifier.width(12.dp))
            Text("Настройки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Section("Голос") {
                Text("Язык", style = MaterialTheme.typography.labelLarge)
                ChoiceChips(SettingsStore.LANGUAGES, settings.language) { v -> update { it.copy(language = v, voiceName = "") } }
                Spacer(Modifier.height(6.dp))
                Text("Голос", style = MaterialTheme.typography.labelLarge)
                Box {
                    OutlinedButton(onClick = { voiceExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(voices.firstOrNull { it.name == settings.voiceName }?.label ?: "Авто (женский)") }
                    DropdownMenu(expanded = voiceExpanded, onDismissRequest = { voiceExpanded = false }) {
                        voices.forEach { opt -> DropdownMenuItem(text = { Text(opt.label) }, onClick = { voiceExpanded = false; update { it.copy(voiceName = opt.name) } }) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { NavState.speakTest?.invoke("Проверка голоса") }, enabled = NavState.speakTest != null) { Text("Прослушать голос") }
                SettingSlider("Скорость речи", settings.speechRate, 0.5f..2.0f, { "%.2f".format(it) }) { v -> update { it.copy(speechRate = v) } }
                SettingSlider("Тон", settings.pitch, 0.5f..2.0f, { "%.2f".format(it) }) { v -> update { it.copy(pitch = v) } }
                SettingSlider("Громкость", settings.volume, 0f..1f, { "${(it * 100).roundToInt()}%" }) { v -> update { it.copy(volume = v) } }
                Text("Дистанция предупреждения", style = MaterialTheme.typography.labelLarge)
                ChoiceChips(SettingsStore.WARN_DISTANCES.map { it.toString() to "$it м" }, settings.warnDistance.toString()) { v -> v.toIntOrNull()?.let { d -> update { it.copy(warnDistance = d) } } }
            }
            Section("Навигация") {
                Text("Профиль", style = MaterialTheme.typography.labelLarge)
                ChoiceChips(NavProfile.entries.map { it.name to it.label }, settings.profile.name) { v -> update { it.copy(profile = NavProfile.valueOf(v)) } }
                Spacer(Modifier.height(6.dp))
                Text("Единицы скорости", style = MaterialTheme.typography.labelLarge)
                ChoiceChips(Units.entries.map { it.name to it.label }, settings.units.name) { v -> update { it.copy(units = Units.valueOf(v)) } }
            }
            Section("HUD") {
                SwitchRow("HUD-режим", settings.hud) { v -> update { it.copy(hud = v) } }
                SwitchRow("Зеркальный HUD (отражение)", settings.hudMirror) { v -> update { it.copy(hudMirror = v) } }
            }
            Section("Связь с ПК") {
                SwitchRow("Автопоиск ПК (UDP broadcast)", settings.autoDiscover) { v -> update { it.copy(autoDiscover = v) } }
                Text("Пусто — приложение найдёт ПК само. WebSocket fallback: порт UDP + 1.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = host, onValueChange = { v -> host = v }, label = { Text("IP ПК") }, placeholder = { Text("авто (broadcast)") }, singleLine = true, modifier = Modifier.fillMaxWidth().onFocusChanged { hostFocused = it.isFocused })
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = portText, onValueChange = { v -> portText = v.filter { it.isDigit() }.take(5) }, label = { Text("Порт UDP") }, singleLine = true, modifier = Modifier.fillMaxWidth().onFocusChanged { portFocused = it.isFocused })
            }
            Section("Оформление") {
                Text("Тема", style = MaterialTheme.typography.labelLarge)
                ChoiceChips(listOf("AUTO" to "Авто", "LIGHT" to "Светлая", "DARK" to "Тёмная"), settings.theme.name) { v -> update { it.copy(theme = AppTheme.valueOf(v)) } }
            }
            OutlinedButton(onClick = { scope.launch { store.reset() } }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Сбросить настройки") }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        content()
    }
}
@Composable
private fun ChoiceChips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            val pad = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            if (value == selected) Button(onClick = { onSelect(value) }, contentPadding = pad) { Text(label) } else OutlinedButton(onClick = { onSelect(value) }, contentPadding = pad) { Text(label) }
        }
    }
}
@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
@Composable
private fun SettingSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onChange: (Float) -> Unit) {
    var local by remember(value) { mutableStateOf(value.coerceIn(range.start, range.endInclusive)) }
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(format(local), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Slider(value = local, onValueChange = { local = it }, onValueChangeFinished = { onChange(local) }, valueRange = range, modifier = Modifier.fillMaxWidth())
    }
}
