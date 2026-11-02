package ai.nords.sdk

import org.json.JSONObject

internal class FeaturePolicy(private val options: NordsOptions) {
    var current: JSONObject? = null
        private set
    val revision: Long get() = current?.getLong("revision") ?: 0
    val interval: Long get() = current?.getJSONObject("settings")?.getLong("checkpoint_interval_ms") ?: options.checkpointIntervalMs
    fun enabled(feature: Feature, now: Long): Boolean {
        if (feature.required) return true
        if (!feature.available || options.modules[feature] == false) return false
        current?.let {
            return now < parseUtc(it.getString("expires_at_utc")) && it.getJSONObject("modules").getBoolean(feature.wire)
        }
        return !options.requireFeatureConfig && (options.modules[feature] ?: feature.defaultEnabled)
    }
    fun prepare(text: String, now: Long, allowExpired: Boolean = false): JSONObject {
        require(text.toByteArray().size <= 65_536)
        val c = JSONObject(text)
        c.exact("config_version", "catalog_version", "app_id", "environment", "revision", "expires_at_utc", "modules", "settings")
        require(c.longStrict("config_version") == 1L && c.longStrict("catalog_version") == 1L)
        require(c.stringStrict("app_id") == options.appId && c.stringStrict("environment") == options.environment.wire)
        require(c.longStrict("revision") in maxOf(1, revision)..9_007_199_254_740_991L)
        val expiry = parseUtc(c.stringStrict("expires_at_utc")); require(allowExpired || expiry > now)
        val m = c.getJSONObject("modules")
        m.keysSet().forEach { key ->
            val f = (Feature.entries.firstOrNull { it.wire == key } ?: throw IllegalArgumentException("unknown_module")); val v = m.boolStrict(key)
            require((!f.required || v) && (!v || f.available))
        }
        val settings = c.getJSONObject("settings")
        require(settings.keysSet().all { it == "checkpoint_interval_ms" })
        val interval = if (settings.has("checkpoint_interval_ms")) settings.longStrict("checkpoint_interval_ms") else options.checkpointIntervalMs
        require(interval in 1000..300_000)
        val normalized = obj("config_version" to 1, "catalog_version" to 1, "app_id" to options.appId, "environment" to options.environment.wire, "revision" to c.getLong("revision"), "expires_at_utc" to utc(expiry), "modules" to JSONObject().apply { Feature.entries.forEach { put(it.wire, if (m.has(it.wire)) m.getBoolean(it.wire) else it.defaultEnabled) } }, "settings" to obj("checkpoint_interval_ms" to interval))
        require(revision != c.getLong("revision") || canonical(current!!) == canonical(normalized))
        return normalized
    }
    fun commit(config: JSONObject) { current = config }
    fun clear() { current = null }
}
internal fun canonical(value: Any): String = when (value) {
    is JSONObject -> value.keysSet().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
    is org.json.JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
    is String -> JSONObject.quote(value)
    else -> value.toString()
}
