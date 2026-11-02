package ai.nords.sdk

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.util.UUID

/** Wire values are shared with Unity, React Native and Swift. */
enum class Environment(val wire: String) { DEVELOPMENT("development"), STAGING("staging"), PRODUCTION("production") }
enum class Consent(val wire: String) { UNKNOWN("unknown"), GRANTED("granted"), DENIED("denied") }
enum class ActivityState { IDLE, ACTIVE, LOADING, INTERRUPTED }
enum class TrackResult { ACCEPTED, CONSENT_REQUIRED, PRIVACY_REQUIRED, MODULE_DISABLED, INVALID_EVENT, INVALID_STATE, QUEUE_FULL, STORAGE_ERROR, CLOSED }
enum class Feature(val wire: String, val defaultEnabled: Boolean = false, val required: Boolean = false, val available: Boolean = true) {
    CONSENT("consent", true, true), IDENTITY_QUEUE("identity_queue", true, true), SESSIONS("sessions", true, true),
    APP_LIFECYCLE("app_lifecycle", true), SCREENS("screens", true), ACTIONS("actions", true), ONBOARDING("onboarding", true),
    CUSTOM_EVENTS("custom_events", true), LOADING("loading", true), HANDLED_ERRORS("handled_errors", true),
    PURCHASES("purchases"), AD_REVENUE("ad_revenue"), ATTRIBUTION("attribution"), DEEP_LINKS("deep_links"), EXPERIMENTS("experiments"),
    AD_MEDIATION("ad_mediation", available = false), ATTRIBUTION_SERVICE("attribution_service", available = false),
    PURCHASE_VERIFICATION("purchase_verification", available = false), NATIVE_CRASHES("native_crashes", available = false)
}

data class NordsOptions(
    val appId: String, val environment: Environment, val appVersion: String, val buildNumber: String,
    val maxEvents: Int = 2048, val maxBufferBytes: Int = 8 * 1024 * 1024,
    val sessionTimeoutMs: Long = 1_800_000, val maxSessionAgeMs: Long = 86_400_000,
    val checkpointIntervalMs: Long = 15_000, val configRefreshIntervalMs: Long = 900_000,
    val modules: Map<Feature, Boolean> = emptyMap(), val requireFeatureConfig: Boolean = false,
    val requirePrivacyDecision: Boolean = false, val requiredPrivacyNoticeVersion: String? = null
) {
    internal fun validate() {
        require(listOf(appId, appVersion, buildNumber).all { it.isNotBlank() && it.length <= 128 })
        require(maxEvents in 1..20_000 && maxBufferBytes in 1024..64 * 1024 * 1024)
        require(sessionTimeoutMs in 1000..86_400_000 && maxSessionAgeMs in 1000..86_400_000)
        require(checkpointIntervalMs in 1000..300_000 && configRefreshIntervalMs in 1000..86_400_000)
        require(modules.all { (f, v) -> (!f.required || v) && (!v || f.available) })
        require(!requirePrivacyDecision || requiredPrivacyNoticeVersion != null)
        require(requiredPrivacyNoticeVersion == null || Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}").matches(requiredPrivacyNoticeVersion))
    }
}
data class DeliveryOptions(val baseUrl: String, val publicKey: String, val flushIntervalMs: Long = 10_000, val enabled: Boolean = true) {
    internal fun validate(environment: Environment) {
        val u = URI(baseUrl)
        require(u.host != null && (u.scheme == "https" || (environment == Environment.DEVELOPMENT && u.scheme == "http" && u.host in setOf("localhost", "127.0.0.1", "[::1]"))))
        require(u.userInfo == null && u.query == null && u.fragment == null && u.path in listOf("", "/"))
        require(Regex("[A-Za-z0-9_.-]{8,256}").matches(publicKey) && flushIntervalMs in 1000..300_000)
    }
    internal val binding: String get() = sha256((baseUrl.trimEnd('/') + "|" + publicKey).toByteArray())
}

/** Immutable builder. Values retain Int64 / decimal precision as invariant strings. Never pass user secrets. */
class EventData private constructor(private val values: Map<String, Attribute>) {
    constructor() : this(emptyMap())
    data class Attribute(val key: String, val type: String, val value: String)
    fun string(key: String, value: String) = put(key, "string", value)
    fun integer(key: String, value: Long) = put(key, "integer", value.toString())
    fun boolean(key: String, value: Boolean) = put(key, "boolean", value.toString())
    fun number(key: String, value: Double): EventData { require(value.isFinite()); return put(key, "number", value.toString()) }
    fun decimal(key: String, value: String): EventData { require(validDecimal(value)); return put(key, "decimal", value) }
    private fun put(key: String, type: String, value: String): EventData {
        require(Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}").matches(key) && key.lowercase() !in sensitive && key != "nords_privacy_id")
        require(value.length <= 256 && (key in values || values.size < 32))
        return EventData(values + (key to Attribute(key, type, value)))
    }
    internal fun json(proof: String? = null): JSONArray {
        require(proof == null || values.size <= 31)
        val rows = values.values.sortedBy { it.key }.map { obj("key" to it.key, "type" to it.type, "value" to it.value) }.toMutableList()
        if (proof != null) rows.add(obj("key" to "nords_privacy_id", "type" to "string", "value" to proof))
        return JSONArray(rows)
    }
    companion object {
        private val sensitive = setOf("email", "phone", "password", "secret", "token", "idfa", "gaid", "advertising_id", "receipt", "stack_trace", "player_name")
        internal fun validDecimal(v: String): Boolean = try {
            v.length <= 256 && Regex("-?[0-9]+(\\.[0-9]+)?").matches(v) && BigDecimal(v).stripTrailingZeros().let { it.scale() <= 28 && it.unscaledValue().abs() <= java.math.BigInteger("79228162514264337593543950335") }
        } catch (_: NumberFormatException) { false }
    }
}

interface NordsClock { fun utcMs(): Long; fun monotonicMs(): Long }
internal object SystemNordsClock : NordsClock {
    override fun utcMs() = System.currentTimeMillis()
    override fun monotonicMs() = SystemClock.elapsedRealtime()
}
data class DeliverySnapshot(val status: String = "disabled", val lastError: String? = null, val attempts: Int = 0, val nextAttemptAtMs: Long = 0, val acceptedEvents: Long = 0, val rejectedEvents: Long = 0)
data class ConfigSnapshot(val status: String = "waiting_for_consent", val source: String = "defaults", val cacheStatus: String = "empty", val lastError: String? = null, val attempts: Int = 0, val nextRefreshAtMs: Long = 0)
data class NordsSnapshot(val consent: Consent, val installationId: String?, val sessionId: String?, val queuedEvents: Int, val foreground: Boolean, val activity: ActivityState, val usageJson: String?, val delivery: DeliverySnapshot, val config: ConfigSnapshot, val configRevision: Long, val modules: Map<Feature, Boolean>, val storageError: String?, val rejectedWrites: Long, val closed: Boolean, val privacyDecisionJson: String?)

internal fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
internal fun uuid() = UUID.randomUUID().toString()
internal fun utc(ms: Long): String = Instant.ofEpochMilli(ms).toString()
internal fun parseUtc(v: String): Long { require(Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,3})?Z").matches(v)); return Instant.parse(v).toEpochMilli() }
internal fun JSONObject.keysSet() = keys().asSequence().toSet()
internal fun JSONObject.exact(vararg names: String) { require(keysSet() == names.toSet()) }
internal fun JSONObject.longStrict(key: String): Long { val v = get(key); require(v is Int || v is Long); return (v as Number).toLong() }
internal fun JSONObject.boolStrict(key: String): Boolean { val v = get(key); require(v is Boolean); return v }
internal fun JSONObject.stringStrict(key: String): String { val v = get(key); require(v is String); return v }
internal fun sha256(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
internal fun validId(s: String) = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}").matches(s)
