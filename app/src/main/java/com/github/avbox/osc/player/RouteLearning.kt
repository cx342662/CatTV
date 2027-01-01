package com.github.avbox.osc.player

import android.os.SystemClock
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys

internal data class LineRecord(val wins: Int, val losses: Int, val ms: Int, val updated: Long, val unsupported: Boolean) {
    fun score() = (wins - losses) * 1000 / (wins + losses + 2) -
        ms.coerceIn(0, 12000) / 50 - if (unsupported) 900 else 0

    fun add(ok: Boolean, latency: Int, incompatible: Boolean, now: Long): LineRecord {
        val divisor = if (wins + losses >= 12) 2 else 1
        val average = if (!ok) ms else if (wins == 0) latency else (ms * 2 + latency) / 3
        return LineRecord(wins/divisor + (if (ok) 1 else 0), losses/divisor + (if (ok) 0 else 1),
            average, now, !ok && incompatible)
    }
}

internal object RouteLearning {
    private fun enabled() = !HistoryHelper.isIncognito() && KV.get(KVKeys.AUTO_SWITCH_LINE, true)
    private fun key(site: String, flag: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest("$site\u0000$flag".toByteArray())
        return java.math.BigInteger(1, bytes).toString(16)
    }

    internal fun read(raw: String, now: Long): LinkedHashMap<String, LineRecord> {
        val result = linkedMapOf<String, LineRecord>()
        for (line in raw.lineSequence().take(96)) {
            val p = line.split(',')
            if (p.size != 6) continue
            val w = p[1].toIntOrNull() ?: continue
            val l = p[2].toIntOrNull() ?: continue
            val ms = p[3].toIntOrNull() ?: continue
            val date = p[4].toLongOrNull() ?: continue
            if (now - date in 0L..604800000L && w in 0..12 && l in 0..12 && ms in 0..60000)
                result[p[0]] = LineRecord(w,l,ms,date,p[5]=="1")
        }
        return result
    }

    fun scores(site: String?, flags: List<String>): Map<String,Int> {
        if (site.isNullOrBlank() || flags.size < 2 || !enabled()) return emptyMap()
        val records = read(KV.get(KVKeys.LINE_METRICS, ""), System.currentTimeMillis())
        if (records.isEmpty()) return emptyMap()
        return flags.associateWith { records[key(site,it)]?.score() ?: 0 }
    }

    @Synchronized fun record(site: String, flag: String, ok: Boolean, ms: Int, unsupported: Boolean) {
        if (!enabled() || site.isBlank() || flag.isBlank()) return
        val now = System.currentTimeMillis()
        val records = read(KV.get(KVKeys.LINE_METRICS, ""), now)
        val id = key(site,flag)
        val prior = records.remove(id) ?: LineRecord(0,0,0,now,false)
        records[id] = prior.add(ok,ms.coerceIn(0,60000),unsupported,now)
        KV.put(KVKeys.LINE_METRICS, records.entries.toList().takeLast(96).joinToString("\n") { (k,v) ->
            "$k,${v.wins},${v.losses},${v.ms},${v.updated},${if(v.unsupported) 1 else 0}"
        })
    }
}

internal object PlaybackReport {
    enum class Stage { RESOLVE, TIMEOUT, PLAYER, DECODE, AUDIO, RECOVERED }
    private val entries = ArrayDeque<String>()
    @Synchronized fun event(stage: Stage, elapsed: Long, status: Int = 0, manual: Boolean = false) {
        if (entries.size >= 12) entries.removeFirst()
        entries.addLast("$stage  ${elapsed.coerceIn(0,3600000)} ms  HTTP ${status.takeIf { it in 100..599 } ?: "-"}  ${if(manual) "手动" else "自动"}")
    }
    @Synchronized fun network(trace: com.github.avbox.osc.net.StartupTrace, read: Boolean) {
        if (runCatching { HistoryHelper.isIncognito() }.getOrDefault(true)) return
        if (entries.size >= 12) entries.removeFirst()
        entries.addLast(trace.summary(read))
    }
    @Synchronized fun frame(preparedMs: Long, clickMs: Long, width: Int, height: Int, requestMs: Long, decoderMs: Long) {
        if (runCatching { HistoryHelper.isIncognito() }.getOrDefault(true)) return
        if (entries.size >= 12) entries.removeFirst()
        val click = if (clickMs < 0) "-" else clickMs.toString()
        val before = if (requestMs >= preparedMs) "请求到准备 ${requestMs - preparedMs} ms  " else ""
        val decoder = if (decoderMs >= 0) "解码器初始化 $decoderMs ms  " else ""
        entries.addLast("$before${decoder}首帧  ${width.coerceIn(0,16384)}×${height.coerceIn(0,16384)}  准备到首帧 $preparedMs ms  点击到首帧 $click ms")
    }
    @Synchronized fun text() = entries.joinToString("\n")
}

internal class RouteAttempt {
    private var site = ""
    private var line = ""
    private var start = 0L
    private var first = -1
    private var finished = true
    private var failure: PlaybackReport.Stage? = null
    fun begin(source: String?, flag: String?) {
        start = SystemClock.elapsedRealtime()
        first = -1
        failure = null
        site = source.orEmpty()
        line = flag.orEmpty()
        finished = HistoryHelper.isIncognito()
    }
    fun playing() {
        if (!finished && first < 0) first = (SystemClock.elapsedRealtime()-start).toInt()
    }
    fun failed(stage: PlaybackReport.Stage, status: Int, manual: Boolean) {
        if (start == 0L || HistoryHelper.isIncognito()) return
        if (failure != stage) PlaybackReport.event(stage,SystemClock.elapsedRealtime()-start,status,manual)
        failure = stage
    }
    fun finish(ok: Boolean) {
        if (finished || (ok && first < 0)) return
        finished = true
        if (HistoryHelper.isIncognito()) return
        if (ok && failure != null) PlaybackReport.event(PlaybackReport.Stage.RECOVERED,SystemClock.elapsedRealtime()-start)
        RouteLearning.record(site,line,ok,first,failure == PlaybackReport.Stage.DECODE || failure == PlaybackReport.Stage.AUDIO)
    }
}
