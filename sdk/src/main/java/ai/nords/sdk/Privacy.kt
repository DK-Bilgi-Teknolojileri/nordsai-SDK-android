package ai.nords.sdk

import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

/** Host assertions, not server-verified consent. Android tracking authorization is not_applicable. */
enum class Purpose(val wire: String) { ANALYTICS("analytics"), DIAGNOSTICS("diagnostics"), ADVERTISING_MEASUREMENT("advertising_measurement"), CROSS_APP_TRACKING("cross_app_tracking") }
enum class Audience(val wire: String) { UNKNOWN("unknown"), ADULT("adult"), UNDER_AGE_OF_CONSENT("under_age_of_consent") }
data class PrivacyDecisionInput(
    val noticeVersion: String, val validForMs: Long, val purposes: Map<Purpose, Consent>,
    val source: String = "host_ui", val audience: Audience = Audience.UNKNOWN,
    val parentalAuthorization: String = "not_provided", val saleOrShareOptOut: Boolean = true,
    val globalPrivacyControl: Boolean = false
)
data class PrivacyUpdate(val decisionJson: String, val evidenceJson: String, val collection: TrackResult)
class PrivacyContext internal constructor(internal val owner: NordsClient, internal val generation: Long)

internal class PrivacyDecision(val json: JSONObject) {
    val id: String get() = json.getString("decision_id")
    val expiry: Long get() = parseUtc(json.getString("expires_at_utc"))
    fun allows(purpose: Purpose, now: Long): Boolean {
        if (now >= expiry || json.getJSONObject("purposes").getString(purpose.wire) != "granted") return false
        if (json.getString("audience") == "under_age_of_consent") {
            if (purpose in setOf(Purpose.ADVERTISING_MEASUREMENT, Purpose.CROSS_APP_TRACKING) || json.getString("parental_authorization") != "host_verified") return false
        }
        if (purpose == Purpose.CROSS_APP_TRACKING) return json.getString("audience") == "adult" && !json.getBoolean("sale_or_share_opt_out") && !json.getBoolean("global_privacy_control")
        return true
    }
    companion object {
        fun create(input: PrivacyDecisionInput, options: NordsOptions, now: Long): PrivacyDecision {
            require(input.validForMs in 60_000..31_622_400_000L)
            return parse(obj("privacy_version" to 1, "decision_id" to uuid(), "app_id" to options.appId, "environment" to options.environment.wire,
                "notice_version" to input.noticeVersion, "occurred_at_utc" to utc(now), "expires_at_utc" to utc(now + input.validForMs), "source" to input.source,
                "purposes" to JSONObject().apply { Purpose.entries.forEach { put(it.wire, (input.purposes[it] ?: Consent.DENIED).wire) } },
                "audience" to input.audience.wire, "parental_authorization" to input.parentalAuthorization, "sale_or_share_opt_out" to (input.saleOrShareOptOut || input.globalPrivacyControl), "global_privacy_control" to input.globalPrivacyControl).toString(), options, now)
        }
        fun parse(text: String, options: NordsOptions, now: Long): PrivacyDecision {
            require(text.toByteArray().size <= 8192)
            val j = JSONObject(text)
            j.exact("privacy_version", "decision_id", "app_id", "environment", "notice_version", "occurred_at_utc", "expires_at_utc", "source", "purposes", "audience", "parental_authorization", "sale_or_share_opt_out", "global_privacy_control")
            require(j.longStrict("privacy_version") == 1L && java.util.UUID.fromString(j.stringStrict("decision_id")).toString() == j.getString("decision_id"))
            require(j.stringStrict("app_id") == options.appId && j.stringStrict("environment") == options.environment.wire)
            val notice = j.stringStrict("notice_version")
            require(Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}").matches(notice) && (options.requiredPrivacyNoticeVersion == null || options.requiredPrivacyNoticeVersion == notice))
            val at = parseUtc(j.stringStrict("occurred_at_utc")); val expiry = parseUtc(j.stringStrict("expires_at_utc"))
            require(at <= now + 300_000 && expiry > now && expiry > at && expiry - at <= 31_622_400_000L)
            require(j.stringStrict("source") in setOf("host_ui", "cmp") && j.stringStrict("audience") in Audience.entries.map { it.wire })
            require(j.stringStrict("parental_authorization") in setOf("not_provided", "host_verified"))
            val purposes = j.getJSONObject("purposes"); require(purposes.keysSet() == Purpose.entries.map { it.wire }.toSet())
            purposes.keysSet().forEach { require(purposes.stringStrict(it) in Consent.entries.map { c -> c.wire }) }
            require(!j.boolStrict("global_privacy_control") || j.boolStrict("sale_or_share_opt_out"))
            j.boolStrict("sale_or_share_opt_out")
            require(j.getString("audience") != "under_age_of_consent" || j.getString("parental_authorization") == "host_verified" || purposes.keysSet().none { purposes.getString(it) == "granted" })
            return PrivacyDecision(j)
        }
    }
}

/** Essential preference storage is deliberately separate from the analytics DB and excluded from backup. */
internal class PrivacyStorage(private val path: File) {
    private val pending = AtomicFile(File(path.path + ".pending"))
    private val file = AtomicFile(path)
    fun hasManagedState(): Boolean = listOf(path, File(path.path + ".bak"), pending.baseFile, File(pending.baseFile.path + ".bak")).any { it.exists() }
    fun beginUpdate() { check(path.parentFile!!.isDirectory || path.parentFile!!.mkdirs()); write(pending, "pending") }
    fun commit(decision: PrivacyDecision) {
        val text = decision.json.toString()
        write(file, obj("payload" to text, "sha256" to sha256(text.toByteArray())).toString())
        pending.delete()
    }
    fun read(): String? {
        if (pending.baseFile.exists() || File(pending.baseFile.path + ".bak").exists()) return null
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val bytes = file.openRead().use { stream ->
            val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(1024)
            while (true) { val n = stream.read(buffer); if (n < 0) break; check(out.size() + n <= 16_384); out.write(buffer, 0, n) }; out.toByteArray()
        }
        val root = JSONObject(String(bytes, Charsets.UTF_8)); root.exact("payload", "sha256")
        val text = root.stringStrict("payload"); check(sha256(text.toByteArray()) == root.stringStrict("sha256")); return text
    }
    private fun write(target: AtomicFile, text: String) {
        val stream = target.startWrite()
        try { stream.write(text.toByteArray()); target.finishWrite(stream) } catch (e: Exception) { target.failWrite(stream); throw e }
    }
}
