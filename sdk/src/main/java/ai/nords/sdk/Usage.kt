package ai.nords.sdk

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** All wire counters are cumulative. UTC is anchored once; wall-clock jumps never add usage. */
internal class UsageTracker(private val clock: NordsClock, private var foreground: Boolean, private var activity: ActivityState) {
    val startedAt = clock.monotonicMs()
    val anchorUtc = clock.utcMs()
    private var lastAt = startedAt
    private var index = 0L
    private var idleDeadline = Long.MAX_VALUE
    private val days = sortedMapOf<String, LongArray>()
    fun setForeground(value: Boolean) { accrue(); foreground = value }
    fun setActivity(value: ActivityState) { accrue(); activity = value; idleDeadline = Long.MAX_VALUE }
    fun setIdleDeadline(at: Long) { idleDeadline = at }
    fun snapshot(advance: Boolean = false): JSONObject {
        accrue()
        if (advance) index++
        val totals = LongArray(4)
        val rows = JSONArray()
        days.forEach { (date, values) ->
            values.forEachIndexed { i, v -> totals[i] += v }
            rows.put(counters(values).put("date_utc", date))
        }
        return counters(totals).put("usage_definition_version", 1).put("session_anchor_utc", utc(anchorUtc)).put("checkpoint_index", index).put("elapsed_ms", lastAt - startedAt).put("days", rows)
    }
    private fun counters(v: LongArray) = obj("foreground_ms" to v.sum(), "idle_ms" to v[0], "active_ms" to v[1], "loading_ms" to v[2], "interrupted_ms" to v[3])
    private fun accrue(boundary: Long = clock.monotonicMs()) {
        val now = maxOf(lastAt, boundary)
        if (foreground) {
            var cursor = lastAt
            while (cursor < now) {
                val at = anchorUtc + cursor - startedAt
                val until = (Math.floorDiv(at, 86_400_000) + 1) * 86_400_000
                if (activity == ActivityState.ACTIVE && cursor >= idleDeadline) activity = ActivityState.IDLE
                val stateBoundary = if (activity == ActivityState.ACTIVE) idleDeadline - cursor else Long.MAX_VALUE
                val duration = minOf(now - cursor, until - at, stateBoundary)
                val date = Instant.ofEpochMilli(at).toString().take(10)
                days.getOrPut(date) { LongArray(4) }[activity.ordinal] += duration
                cursor += duration
            }
        }
        if (activity == ActivityState.ACTIVE && now >= idleDeadline) activity = ActivityState.IDLE
        lastAt = now
    }
}
