package com.voicenav.navigation
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
data class RouteStop(val x: Double, val z: Double, val name: String, val type: String)
data class RoutePlan(val name: String, val stops: List<RouteStop>)
class RoutePlanStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun load(): List<RoutePlan> {
        val raw = prefs.getString(KEY, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<RoutePlan>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sa = o.optJSONArray("stops") ?: JSONArray()
                val stops = ArrayList<RouteStop>(sa.length())
                for (j in 0 until minOf(sa.length(), MAX_STOPS)) {
                    val s = sa.getJSONObject(j)
                    stops.add(RouteStop(s.optDouble("x", 0.0), s.optDouble("z", 0.0), s.optString("name", ""), s.optString("type", "")))
                }
                out.add(RoutePlan(o.optString("name", ""), stops))
            }
            out
        }.getOrDefault(emptyList())
    }
    fun save(plan: RoutePlan) {
        val list = load().filter { it.name != plan.name }.toMutableList()
        list.add(plan.copy(stops = plan.stops.take(MAX_STOPS)))
        write(list)
    }
    fun delete(name: String) { write(load().filter { it.name != name }) }
    private fun write(plans: List<RoutePlan>) {
        val arr = JSONArray()
        for (plan in plans) {
            val o = JSONObject()
            o.put("name", plan.name)
            val sa = JSONArray()
            for (s in plan.stops.take(MAX_STOPS)) {
                sa.put(JSONObject().put("x", s.x).put("z", s.z).put("name", s.name).put("type", s.type))
            }
            o.put("stops", sa)
            arr.put(o)
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }
    companion object {
        private const val PREFS = "voicenav_route_plans"
        private const val KEY = "plans"
        private const val MAX_STOPS = 9
    }
}
