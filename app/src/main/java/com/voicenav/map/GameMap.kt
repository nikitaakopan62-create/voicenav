package com.voicenav.map
import android.content.Context
import java.util.Locale
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
data class GamePoi(val type: String, val name: String, val x: Float, val z: Float)
class GameMap(
    val centerX: Float,
    val centerZ: Float,
    val radius: Float,
    val nodeX: FloatArray,
    val nodeZ: FloatArray,
    val roadA: IntArray,
    val roadB: IntArray,
    val roadLen: FloatArray,
    val linkA: IntArray,
    val linkB: IntArray,
    val linkLen: FloatArray,
    val pois: List<GamePoi>
) {
    val router: GameRouter by lazy { GameRouter(this) }
    companion object {
        private fun edges(a: JSONArray?): Triple<IntArray, IntArray, FloatArray> {
            if (a == null) return Triple(IntArray(0), IntArray(0), FloatArray(0))
            val n = a.length()
            val x = IntArray(n)
            val y = IntArray(n)
            val l = FloatArray(n)
            for (i in 0 until n) {
                val r = a.getJSONArray(i)
                x[i] = r.optInt(0)
                y[i] = r.optInt(1)
                l[i] = r.optDouble(2, 0.0).toFloat()
            }
            return Triple(x, y, l)
        }
        fun parse(json: String): GameMap {
            val o = JSONObject(json)
            val c = o.optJSONArray("center")
            val centerX = c?.optDouble(0, 0.0)?.toFloat() ?: 0f
            val centerZ = c?.optDouble(1, 0.0)?.toFloat() ?: 0f
            val radius = o.optDouble("radius", 30000.0).toFloat()
            val na = o.getJSONArray("nodes")
            val n = na.length()
            val nx = FloatArray(n)
            val nz = FloatArray(n)
            for (i in 0 until n) {
                val p = na.getJSONArray(i)
                nx[i] = p.optDouble(0, 0.0).toFloat()
                nz[i] = p.optDouble(1, 0.0).toFloat()
            }
            val roads = edges(o.optJSONArray("roads"))
            val links = edges(o.optJSONArray("links"))
            val pa = o.optJSONArray("pois") ?: JSONArray()
            val pois = ArrayList<GamePoi>(pa.length())
            for (i in 0 until pa.length()) {
                val p = pa.getJSONArray(i)
                pois.add(GamePoi(p.optString(0), p.optString(1), p.optDouble(2, 0.0).toFloat(), p.optDouble(3, 0.0).toFloat()))
            }
            return GameMap(centerX, centerZ, radius, nx, nz, roads.first, roads.second, roads.third, links.first, links.second, links.third, pois)
        }
        fun loadAsset(context: Context): GameMap? = runCatching {
            context.assets.open("ets2_map.json").bufferedReader(Charsets.UTF_8).use { parse(it.readText()) }
        }.getOrNull()
        fun fetch(client: OkHttpClient, host: String, port: Int, x: Float, z: Float): GameMap? {
            val url = "http://$host:$port/map.json?x=" + String.format(Locale.US, "%.2f", x) + "&z=" + String.format(Locale.US, "%.2f", z)
            return runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()?.let { parse(it) }
                }
            }.getOrNull()
        }
    }
}
