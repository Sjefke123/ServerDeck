package nl.serverhub.app.monitoring

import nl.serverhub.app.serverapi.MetricSample
import nl.serverhub.app.serverapi.SystemInfo

/** Pure berekeningen voor de tijdlijn. */
object HistoryMath {
    data class Segment(val from: Long, val to: Long, val up: Boolean)

    fun sample(t: Long, s: SystemInfo?): MetricSample =
        if (s == null) MetricSample(t, false) else MetricSample(t, true, s.cpuPercent, s.mem.percent, s.disks.maxOfOrNull { it.percent } ?: 0.0, s.net.rxRate, s.net.txRate)

    /** Groepeert samples in aaneengesloten up/down-stukken. Een gat groter dan [gapMs] (app niet actief) telt als 'onbekend' en wordt niet meegerekend. */
    fun segments(samples: List<MetricSample>, gapMs: Long = 10 * 60_000L): List<Segment> {
        val out = ArrayList<Segment>()
        samples.sortedBy { it.t }.forEachIndexed { i, s ->
            val prev = samples.getOrNull(i - 1)
            val end = samples.getOrNull(i + 1)?.t?.takeIf { it - s.t <= gapMs } ?: s.t
            if (out.isNotEmpty() && out.last().up == s.up && prev != null && s.t - prev.t <= gapMs) out[out.size - 1] = out.last().copy(to = end)
            else out += Segment(s.t, end, s.up)
        }
        return out
    }

    /** Percentage beschikbaar in het venster (alleen over gemeten tijd). */
    fun uptimePercent(samples: List<MetricSample>): Double? {
        val seg = segments(samples); val total = seg.sumOf { it.to - it.from }
        if (total <= 0) return if (samples.isEmpty()) null else if (samples.all { it.up }) 100.0 else 0.0
        return seg.filter { it.up }.sumOf { it.to - it.from } * 100.0 / total
    }

    /** Verkleint naar maximaal [n] punten door te middelen (voor grafieken). */
    fun downsample(samples: List<MetricSample>, n: Int): List<MetricSample> {
        if (samples.size <= n) return samples
        val size = samples.size.toDouble() / n
        return (0 until n).map { i ->
            val chunk = samples.subList((i * size).toInt(), ((i + 1) * size).toInt().coerceAtMost(samples.size).coerceAtLeast((i * size).toInt() + 1))
            val ups = chunk.filter { it.up }
            MetricSample(chunk.first().t, ups.isNotEmpty(), ups.map { it.cpu }.average().takeIf { !it.isNaN() } ?: 0.0, ups.map { it.ram }.average().takeIf { !it.isNaN() } ?: 0.0,
                ups.map { it.disk }.average().takeIf { !it.isNaN() } ?: 0.0, ups.map { it.rx }.average().takeIf { !it.isNaN() } ?: 0.0, ups.map { it.tx }.average().takeIf { !it.isNaN() } ?: 0.0)
        }
    }

    fun nearest(samples: List<MetricSample>, t: Long): MetricSample? = samples.minByOrNull { kotlin.math.abs(it.t - t) }
}
