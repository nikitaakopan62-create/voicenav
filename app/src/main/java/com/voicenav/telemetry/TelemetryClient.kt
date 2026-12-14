package com.voicenav.telemetry
import android.content.Context
import android.net.wifi.WifiManager
import com.voicenav.settings.Settings
import com.voicenav.settings.SettingsStore
import java.net.*
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import org.json.*
data class LatLon(val lat: Double, val lon: Double)
data class TelemetryData(val lat: Double, val lon: Double, val heading: Float, val speedKmh: Float, val route: List<LatLon> = emptyList(), val receivedAt: Long = System.currentTimeMillis())
class TelemetryClient(context: Context, private val store: SettingsStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _data = MutableStateFlow<TelemetryData?>(null)
    val data: StateFlow<TelemetryData?> = _data.asStateFlow()
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val lock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("voicenav")?.apply { setReferenceCounted(false) }
    @Volatile private var running = false
    @Volatile private var settings = Settings()
    @Volatile private var host = ""
    @Volatile private var lastPacketAt = 0L
    @Volatile private var lastUdpAt = 0L
    @Volatile private var lastWsAt = 0L
    @Volatile private var wsStartedAt = 0L
    @Volatile private var wsKey = ""
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var ws: WebSocket? = null
    fun start() {
        if (running) return
        running = true
        runCatching { lock?.acquire() }
        scope.launch { runCatching { store.settings.collect { s -> host = s.host; settings = s } } }
        scope.launch { udpLoop() }
        scope.launch { wsLoop() }
        scope.launch { while (running) { delay(250); _connected.value = lastPacketAt > 0 && System.currentTimeMillis() - lastPacketAt <= 3000 } }
    }
    fun stop() {
        running = false
        runCatching { udpSocket?.close() }
        runCatching { ws?.close(1000, "stop") }
        runCatching { lock?.release() }
        _connected.value = false
        scope.cancel()
        runCatching { http.dispatcher.executorService.shutdown() }
    }
    private fun handle(text: String, source: String, viaUdp: Boolean) {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (o.optString("voicenav") == "discover") return
        val lat = o.optDouble("lat", Double.NaN)
        val lon = o.optDouble("lon", Double.NaN)
        val hasPos = lat in -90.0..90.0 && lon in -180.0..180.0
        if (!hasPos && !o.has("voicenav")) return
        val ip = source.trim()
        if (viaUdp && settings.autoDiscover && ip.isNotEmpty() && ip != host) {
            host = ip
            scope.launch { runCatching { store.update { if (it.host == ip) it else it.copy(host = ip) } } }
        }
        if (!hasPos) return
        val now = System.currentTimeMillis()
        val heading = ((o.optDouble("heading", 0.0).toFloat() % 360f) + 360f) % 360f
        val data = TelemetryData(lat, lon, heading, o.optDouble("speed", 0.0).toFloat().coerceAtLeast(0f), parseRoute(o.optJSONArray("route")), now)
        lastPacketAt = now
        if (viaUdp) lastUdpAt = now else lastWsAt = now
        _connected.value = true
        _data.value = data
    }
    private fun parseRoute(a: JSONArray?): List<LatLon> {
        if (a == null) return emptyList()
        val out = ArrayList<LatLon>(a.length())
        for (i in 0 until a.length()) {
            val v = a.opt(i)
            val p = when (v) {
                is JSONArray -> if (v.length() >= 2) LatLon(v.optDouble(0, Double.NaN), v.optDouble(1, Double.NaN)) else null
                is JSONObject -> LatLon(v.optDouble("lat", Double.NaN), v.optDouble("lon", Double.NaN))
                else -> null
            }
            if (p != null && p.lat.isFinite() && p.lon.isFinite() && p.lat in -90.0..90.0 && p.lon in -180.0..180.0) out.add(p)
        }
        return out
    }
    private suspend fun udpLoop() {
        while (running) {
            val port = settings.port
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(port)) }
                udpSocket = socket
                socket.soTimeout = 500
                val buf = ByteArray(65535)
                var lastProbe = 0L
                while (running && settings.port == port) {
                    val now = System.currentTimeMillis()
                    if (settings.autoDiscover && (host.isBlank() || now - lastPacketAt > 2000) && now - lastProbe > 1500) { lastProbe = now; sendDiscovery(socket, port) }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        handle(String(p.data, p.offset, p.length, Charsets.UTF_8), p.address.hostAddress.orEmpty(), true)
                    } catch (_: SocketTimeoutException) { }
                }
            } catch (_: Exception) { if (running) delay(1500) } finally { runCatching { socket?.close() }; if (udpSocket === socket) udpSocket = null }
        }
    }
    private fun sendDiscovery(socket: DatagramSocket, port: Int) {
        val payload = "{\"voicenav\":\"discover\"}".toByteArray(Charsets.UTF_8)
        val targets = HashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        runCatching { for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) if (ni.isUp && !ni.isLoopback) for (ia in ni.interfaceAddresses) ia.broadcast?.let { targets.add(it) } }
        for (t in targets) runCatching { socket.send(DatagramPacket(payload, payload.size, t, port)) }
    }
    private suspend fun wsLoop() {
        while (running) {
            delay(1000)
            val h = host
            val port = settings.port
            val now = System.currentTimeMillis()
            if (h.isBlank()) { closeWs(); continue }
            if (now - lastUdpAt <= 2000) { closeWs(); continue }
            val key = "$h:$port"
            if (ws != null) {
                if (wsKey == key && now - maxOf(wsStartedAt, lastWsAt) <= 6000) continue
                closeWs()
            }
            wsKey = key
            wsStartedAt = now
            ws = http.newWebSocket(Request.Builder().url("ws://$h:${port + 1}/").build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { if (!running || wsKey != key || host != h) webSocket.close(1000, null) }
                override fun onMessage(webSocket: WebSocket, text: String) { if (running && ws === webSocket) handle(text, h, false) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (ws === webSocket) { ws = null; wsKey = "" } }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (ws === webSocket) { ws = null; wsKey = "" } }
            })
        }
    }
    private fun closeWs() { ws?.close(1000, "switch"); ws = null; wsKey = "" }
}
