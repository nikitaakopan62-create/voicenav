package com.voicenav.map
import kotlin.math.hypot
data class GamePoint(val x: Double, val z: Double)
data class GameRoute(
    val points: List<GamePoint>,
    val totalMeters: Float,
    val waypoints: List<GamePoint> = emptyList(),
    val label: String? = null
)
enum class RouteAlgorithm { A_STAR, DIJKSTRA }
class GameRouter(private val map: GameMap) {
    private val n = map.nodeX.size
    private val start: IntArray
    private val adjTo: IntArray
    private val adjW: FloatArray
    private val mainNodes: IntArray
    init {
        val edgeCount = map.roadA.size + map.linkA.size
        val ea = IntArray(edgeCount)
        val eb = IntArray(edgeCount)
        val ew = FloatArray(edgeCount)
        var k = 0
        for (i in map.roadA.indices) {
            val a = map.roadA[i]
            val b = map.roadB[i]
            if (a != b && a in 0 until n && b in 0 until n) {
                ea[k] = a; eb[k] = b; ew[k] = dist(a, b); k++
            }
        }
        for (i in map.linkA.indices) {
            val a = map.linkA[i]
            val b = map.linkB[i]
            if (a != b && a in 0 until n && b in 0 until n) {
                ea[k] = a; eb[k] = b; ew[k] = dist(a, b); k++
            }
        }
        val deg = IntArray(n)
        for (i in 0 until k) { deg[ea[i]]++; deg[eb[i]]++ }
        start = IntArray(n + 1)
        for (i in 0 until n) start[i + 1] = start[i] + deg[i]
        adjTo = IntArray(start[n])
        adjW = FloatArray(start[n])
        val cur = start.copyOf()
        for (i in 0 until k) {
            val a = ea[i]; val b = eb[i]; val w = ew[i]
            adjTo[cur[a]] = b; adjW[cur[a]] = w; cur[a]++
            adjTo[cur[b]] = a; adjW[cur[b]] = w; cur[b]++
        }
        val comp = IntArray(n) { -1 }
        val sizes = ArrayList<Int>()
        val stack = IntArray(n)
        var cid = 0
        for (i in 0 until n) {
            if (comp[i] != -1) continue
            var top = 0
            stack[top++] = i
            comp[i] = cid
            var size = 0
            while (top > 0) {
                val u = stack[--top]
                size++
                for (e in start[u] until start[u + 1]) {
                    val v = adjTo[e]
                    if (comp[v] == -1) { comp[v] = cid; stack[top++] = v }
                }
            }
            sizes.add(size)
            cid++
        }
        val main = sizes.indices.maxByOrNull { sizes[it] } ?: 0
        val mainList = ArrayList<Int>()
        for (i in 0 until n) if (comp[i] == main) mainList.add(i)
        mainNodes = mainList.toIntArray()
    }
    fun findRoute(from: GamePoint, to: GamePoint, label: String? = null, algorithm: RouteAlgorithm = RouteAlgorithm.A_STAR): GameRoute? =
        findRoute(from, listOf(to), label, algorithm)
    fun findRoute(from: GamePoint, waypoints: List<GamePoint>, label: String? = null, algorithm: RouteAlgorithm = RouteAlgorithm.A_STAR): GameRoute? {
        if (waypoints.isEmpty() || mainNodes.isEmpty()) return null
        val all = ArrayList<GamePoint>()
        var current = from
        for (wp in waypoints) {
            val s = nearestMain(current)
            val g = nearestMain(wp)
            if (s < 0 || g < 0) return null
            val path = search(s, g, algorithm) ?: return null
            if (all.isEmpty()) all.add(current)
            for (idx in path) all.add(GamePoint(map.nodeX[idx].toDouble(), map.nodeZ[idx].toDouble()))
            all.add(wp)
            current = wp
        }
        val pts = ArrayList<GamePoint>(all.size)
        for (p in all) if (pts.isEmpty() || pts.last() != p) pts.add(p)
        var total = 0.0
        for (i in 1 until pts.size) {
            total += hypot(pts[i].x - pts[i - 1].x, pts[i].z - pts[i - 1].z)
        }
        return GameRoute(pts, total.toFloat(), waypoints, label)
    }
    private fun nearestMain(p: GamePoint): Int {
        var best = -1
        var bestD = Double.MAX_VALUE
        for (i in mainNodes) {
            val dx = map.nodeX[i].toDouble() - p.x
            val dz = map.nodeZ[i].toDouble() - p.z
            val d = dx * dx + dz * dz
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }
    private fun search(s: Int, g: Int, algorithm: RouteAlgorithm): IntArray? {
        if (s == g) return intArrayOf(s)
        val useH = algorithm == RouteAlgorithm.A_STAR
        val gs = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val came = IntArray(n) { -1 }
        val closed = BooleanArray(n)
        val heap = MinHeap(1024)
        gs[s] = 0.0
        heap.push(s, if (useH) heuristic(s, g) else 0.0)
        while (heap.size > 0) {
            val u = heap.pop()
            if (closed[u]) continue
            if (u == g) break
            closed[u] = true
            for (e in start[u] until start[u + 1]) {
                val v = adjTo[e]
                if (closed[v]) continue
                val ng = gs[u] + adjW[e]
                if (ng < gs[v]) {
                    gs[v] = ng
                    came[v] = u
                    heap.push(v, ng + if (useH) heuristic(v, g) else 0.0)
                }
            }
        }
        if (came[g] == -1) return null
        val path = ArrayList<Int>()
        var cur = g
        while (cur != -1) {
            path.add(cur)
            if (cur == s) break
            cur = came[cur]
        }
        if (path.last() != s) return null
        path.reverse()
        return path.toIntArray()
    }
    private fun heuristic(a: Int, b: Int): Double = hypot(
        map.nodeX[a].toDouble() - map.nodeX[b].toDouble(),
        map.nodeZ[a].toDouble() - map.nodeZ[b].toDouble()
    )
    private fun dist(a: Int, b: Int): Float {
        val dx = map.nodeX[a].toDouble() - map.nodeX[b].toDouble()
        val dz = map.nodeZ[a].toDouble() - map.nodeZ[b].toDouble()
        return hypot(dx, dz).toFloat()
    }
    private class MinHeap(capacity: Int) {
        private var nodes = IntArray(capacity)
        private var keys = DoubleArray(capacity)
        var size = 0
            private set
        fun push(node: Int, key: Double) {
            if (size == nodes.size) {
                val cap = nodes.size * 2
                nodes = nodes.copyOf(cap)
                keys = keys.copyOf(cap)
            }
            var i = size++
            nodes[i] = node
            keys[i] = key
            while (i > 0) {
                val p = (i - 1) / 2
                if (keys[p] <= keys[i]) break
                swap(p, i)
                i = p
            }
        }
        fun pop(): Int {
            val result = nodes[0]
            size--
            if (size > 0) {
                nodes[0] = nodes[size]
                keys[0] = keys[size]
                var i = 0
                while (true) {
                    val l = i * 2 + 1
                    if (l >= size) break
                    val r = l + 1
                    var m = l
                    if (r < size && keys[r] < keys[l]) m = r
                    if (keys[i] <= keys[m]) break
                    swap(i, m)
                    i = m
                }
            }
            return result
        }
        private fun swap(a: Int, b: Int) {
            val tn = nodes[a]; nodes[a] = nodes[b]; nodes[b] = tn
            val tk = keys[a]; keys[a] = keys[b]; keys[b] = tk
        }
    }
}
