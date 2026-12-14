package com.voicenav.voice
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.voicenav.settings.Settings
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
enum class EngineState { INITIALIZING, READY, UNAVAILABLE }
enum class SpeechPriority(val value: Int) { LOW(0), NORMAL(1), HIGH(2) }
data class VoiceOption(val name: String, val label: String)
class VoiceEngine(context: Context) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(audioAttributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { }
        .build()
    private val _state = MutableStateFlow(EngineState.INITIALIZING)
    val state: StateFlow<EngineState> = _state.asStateFlow()
    private val _voiceOptions = MutableStateFlow<List<VoiceOption>>(emptyList())
    val voiceOptions: StateFlow<List<VoiceOption>> = _voiceOptions.asStateFlow()
    private var tts: TextToSpeech? = null
    private var settings = Settings()
    private var lastText = ""
    private var seq = 0L
    private var currentId: String? = null
    private var currentPriority = SpeechPriority.LOW
    private val queue = mutableListOf<Pair<String, SpeechPriority>>()
    private var focusHeld = false
    private val femaleNames = listOf("irina", "svetlana", "katya", "alena", "milena", "yana", "olga", "tatyana", "elena", "anna", "masha", "nina", "ksenia", "alisa", "vera")
    init {
        tts = TextToSpeech(appContext) { status -> handler.post { onInit(status) } }
    }
    fun applySettings(s: Settings) {
        handler.post { settings = s; if (_state.value == EngineState.READY) applyTtsSettings() }
    }
    fun speak(text: String, priority: SpeechPriority = SpeechPriority.NORMAL) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        handler.post {
            if (_state.value == EngineState.UNAVAILABLE) return@post
            lastText = clean
            if (priority.value > currentPriority.value && currentId != null) { currentId = null; tts?.stop() }
            queue.add(clean to priority)
            next()
        }
    }
    fun repeatLast() { handler.post { if (lastText.isNotBlank()) speak(lastText, SpeechPriority.HIGH) } }
    fun stop() {
        handler.post {
            queue.clear()
            currentId = null
            currentPriority = SpeechPriority.LOW
            tts?.stop()
            releaseFocus()
        }
    }
    fun shutdown() {
        handler.post {
            queue.clear()
            currentId = null
            lastText = ""
            tts?.stop()
            tts?.shutdown()
            tts = null
            releaseFocus()
        }
    }
    private fun onInit(status: Int) {
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) { queue.clear(); _state.value = EngineState.UNAVAILABLE; return }
        engine.setAudioAttributes(audioAttributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { handler.post { finished(utteranceId) } }
            override fun onError(utteranceId: String?) { handler.post { finished(utteranceId) } }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { handler.post { finished(utteranceId) } }
        })
        applyTtsSettings()
        _state.value = EngineState.READY
        next()
    }
    private fun finished(id: String?) {
        if (id == null || id != currentId) return
        currentId = null
        currentPriority = SpeechPriority.LOW
        next()
    }
    private fun next() {
        if (currentId != null || _state.value != EngineState.READY) return
        val engine = tts ?: return
        val item = queue.maxByOrNull { it.second.value }
        if (item == null) { releaseFocus(); return }
        queue.remove(item)
        val id = "vn-${++seq}"
        currentId = id
        currentPriority = item.second
        if (!focusHeld) focusHeld = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, settings.volume.coerceIn(0f, 1f)) }
        if (engine.speak(item.first, TextToSpeech.QUEUE_FLUSH, params, id) == TextToSpeech.ERROR) { currentId = null; currentPriority = SpeechPriority.LOW; next() }
    }
    private fun releaseFocus() {
        if (focusHeld) { audioManager.abandonAudioFocusRequest(focusRequest); focusHeld = false }
    }
    private fun applyTtsSettings() {
        val engine = tts ?: return
        engine.setSpeechRate(settings.speechRate.coerceIn(0.5f, 2.0f))
        engine.setPitch(settings.pitch.coerceIn(0.5f, 2.0f))
        val locale = localeFor(settings.language)
        val voices = engine.voices.orEmpty()
        val langVoices = voices.filter { it.locale.language.equals(locale.language, true) }
        val local = langVoices.filter { !it.isNetworkConnectionRequired }.ifEmpty { langVoices }
        val ordered = local.sortedByDescending { it.quality }
        val selected = langVoices.firstOrNull { settings.voiceName.isNotBlank() && it.name == settings.voiceName }
            ?: ordered.firstOrNull { isFemale(it) } ?: ordered.firstOrNull()
        if (selected != null) { runCatching { engine.language = selected.locale }; runCatching { engine.voice = selected } }
        else runCatching { engine.language = locale }
        _voiceOptions.value = listOf(VoiceOption("", "Авто (женский)")) + langVoices
            .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality })
            .map { VoiceOption(it.name, it.name + if (it.isNetworkConnectionRequired) " (сеть)" else "") }
    }
    private fun isFemale(v: Voice): Boolean {
        val n = v.name.lowercase()
        return n.contains("female") || n.contains("woman") || n.contains("жен") || FEMALE_RE.containsMatchIn(n) || femaleNames.any { n.contains(it) }
    }
    private fun localeFor(lang: String) = Locale.forLanguageTag(if (lang == "en") "en-US" else "ru-RU")
    companion object { private val FEMALE_RE = Regex("[a-z]f(?:-|_|$)") }
}
