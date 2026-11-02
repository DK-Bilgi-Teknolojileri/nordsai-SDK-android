package ai.nords.sdk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class FakeClock(var wall: Long = 1_798_761_599_500, var mono: Long = 1000) : NordsClock {
    override fun utcMs() = wall
    override fun monotonicMs() = mono
    fun advance(ms: Long) { wall += ms; mono += ms }
}
class ContractTest {
    private val options = NordsOptions("test-app", Environment.DEVELOPMENT, "1.0", "1")
    private fun config(revision: Long = 1, modules: JSONObject = obj(), expiry: String = "2027-01-01T00:00:00Z") = obj("config_version" to 1, "catalog_version" to 1, "app_id" to "test-app", "environment" to "development", "revision" to revision, "expires_at_utc" to expiry, "modules" to modules, "settings" to obj())
    private fun fails(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }
    @Test fun usageSplitsAtUtcMidnightAndIgnoresWallJumps() {
        val c = FakeClock(java.time.Instant.parse("2026-11-02T23:59:59.500Z").toEpochMilli())
        val u = UsageTracker(c, true, ActivityState.ACTIVE)
        c.advance(1000); c.wall -= 999_999_999
        val s = u.snapshot(true)
        assertEquals(1000, s.getLong("active_ms")); assertEquals(2, s.getJSONArray("days").length())
        assertEquals(500, s.getJSONArray("days").getJSONObject(0).getLong("active_ms"))
        assertEquals("2026-11-03", s.getJSONArray("days").getJSONObject(1).getString("date_utc"))
    }
    @Test fun backgroundIsExcludedAndCategoriesSum() {
        val c = FakeClock(); val u = UsageTracker(c, true, ActivityState.IDLE)
        c.advance(100); u.setActivity(ActivityState.ACTIVE); c.advance(200); u.setActivity(ActivityState.LOADING)
        c.advance(300); u.setActivity(ActivityState.INTERRUPTED); c.advance(400); u.setForeground(false); c.advance(10_000)
        val s = u.snapshot(true)
        assertEquals(11_000, s.getLong("elapsed_ms")); assertEquals(1000, s.getLong("foreground_ms"))
        assertEquals(100, s.getLong("idle_ms")); assertEquals(200, s.getLong("active_ms")); assertEquals(300, s.getLong("loading_ms")); assertEquals(400, s.getLong("interrupted_ms"))
    }
    @Test fun backwardsMonotonicClockDoesNotSubtract() {
        val c = FakeClock(); val u = UsageTracker(c, true, ActivityState.ACTIVE)
        c.advance(200); u.snapshot(); c.mono -= 300
        assertEquals(200, u.snapshot(true).getLong("foreground_ms"))
    }
    @Test fun typedAttributesRetainLongAndDecimal() {
        val a = EventData().integer("count", Long.MAX_VALUE).decimal("price", "12.500").boolean("ok", true).json()
        assertEquals("9223372036854775807", a.getJSONObject(0).getString("value"))
        assertEquals("12.500", a.getJSONObject(2).getString("value"))
        fails { EventData().decimal("x", "79228162514264337593543950336") }
        fails { EventData().number("x", Double.NaN) }
        fails { EventData().string("email", "private") }
        fails { EventData().string("nords_privacy_id", uuid()) }
    }
    @Test fun attributesAreImmutableAndBounded() {
        val empty = EventData(); empty.string("x", "y"); assertEquals(0, empty.json().length())
        var data = empty; repeat(32) { data = data.integer("k$it", it.toLong()) }
        fails { data.string("overflow", "x") }; fails { data.json(uuid()) }
        fails { empty.string("a", "x".repeat(257)) }
    }
    @Test fun configNormalizesAndRespectsLocalOptOut() {
        val p = FeaturePolicy(options.copy(modules = mapOf(Feature.SCREENS to false)))
        p.commit(p.prepare(config(modules = obj("screens" to true, "purchases" to true)).toString(), 0))
        assertFalse(p.enabled(Feature.SCREENS, 0)); assertTrue(p.enabled(Feature.PURCHASES, 0))
        assertTrue(p.enabled(Feature.SESSIONS, Long.MAX_VALUE)); assertFalse(p.enabled(Feature.ACTIONS, Long.MAX_VALUE))
    }
    @Test fun configRejectsDowngradeMutationUnknownAndProvider() {
        val p = FeaturePolicy(options); p.commit(p.prepare(config(2).toString(), 0))
        fails { p.prepare(config(1).toString(), 0) }
        fails { p.prepare(config(2, obj("actions" to false)).toString(), 0) }
        fails { p.prepare(config(3, obj("injected" to true)).toString(), 0) }
        fails { p.prepare(config(3, obj("native_crashes" to true)).toString(), 0) }
        fails { p.prepare(config(3, obj("consent" to false)).toString(), 0) }
        fails { p.prepare(config(3).put("revision", 3.5).toString(), 0) }
        fails { p.prepare(config(3).put("app_id", "wrong").toString(), 0) }
    }
    @Test fun configRequiresConfigAndRejectsExpiredOrWrongTypes() {
        val p = FeaturePolicy(options.copy(requireFeatureConfig = true))
        assertFalse(p.enabled(Feature.ACTIONS, 0)); assertTrue(p.enabled(Feature.SESSIONS, 0))
        fails { p.prepare(config(expiry = "2020-01-01T00:00:00Z").toString(), System.currentTimeMillis()) }
        fails { p.prepare(config(modules = obj("actions" to "true")).toString(), 0) }
        fails { p.prepare(config().put("settings", obj("checkpoint_interval_ms" to 999)).toString(), 0) }
    }
    private fun batch(): JSONObject = obj("batch_id" to "batch", "events" to JSONArray(listOf(obj("event_id" to "a"), obj("event_id" to "b"))))
    private fun receipt(accepted: List<String>, rejects: List<JSONObject> = emptyList()) = obj("batch_id" to "batch", "accepted_event_ids" to JSONArray(accepted), "rejected_events" to JSONArray(rejects))
    @Test fun ackRequiresExactCoverageAndBatchId() {
        val b = batch()
        assertEquals(listOf("a", "b"), Receipt.parse(receipt(listOf("a", "b")).toString(), b).remove)
        fails { Receipt.parse(receipt(listOf("a")).toString(), b) }
        fails { Receipt.parse(receipt(listOf("a", "a")).toString(), b) }
        fails { Receipt.parse(receipt(listOf("a", "foreign")).toString(), b) }
        fails { Receipt.parse(receipt(listOf("a", "b")).put("batch_id", "other").toString(), b) }
        fails { Receipt.parse(receipt(listOf("a", "b")).put("extra", 1).toString(), b) }
    }
    @Test fun receiptHandlesTerminalTransientAndUnsupported() {
        val b = batch()
        val transient = obj("event_id" to "b", "code" to "transient_store_failure", "retryable" to true)
        val r = Receipt.parse(receipt(listOf("a"), listOf(transient)).toString(), b)
        assertTrue(r.retry); assertEquals(listOf("a"), r.remove)
        assertEquals(1, Receipt.parse(receipt(listOf("a"), listOf(transient.put("code", "invalid_event").put("retryable", false))).toString(), b).rejected)
        assertTrue(Receipt.parse(receipt(listOf("a"), listOf(transient.put("code", "unsupported_schema"))).toString(), b).unsupported)
        fails { Receipt.parse(receipt(listOf("a"), listOf(transient.put("code", "transient_store_failure"))).toString(), b) }
    }
    @Test fun retryAfterSecondsAndHttpDateAreBounded() {
        assertEquals(3000, retryAfter(HttpResponse(429, headers = mapOf("retry-after" to "3")), 0))
        assertEquals(86_400_000, retryAfter(HttpResponse(429, headers = mapOf("retry-after" to "999999999")), 0))
        assertEquals(4000, retryAfter(HttpResponse(429, headers = mapOf("retry-after" to "Mon, 02 Nov 2026 10:00:04 GMT", "date" to "Mon, 02 Nov 2026 10:00:00 GMT")), 9999))
    }
    @Test fun networkConfigurationRejectsUnsafeEndpoints() {
        DeliveryOptions("http://127.0.0.1:8080", "local-public-key").validate(Environment.DEVELOPMENT)
        fails { DeliveryOptions("http://example.org", "local-public-key").validate(Environment.DEVELOPMENT) }
        fails { DeliveryOptions("http://127.0.0.1", "local-public-key").validate(Environment.PRODUCTION) }
        fails { DeliveryOptions("https://user:pass@example.org", "local-public-key").validate(Environment.PRODUCTION) }
        fails { DeliveryOptions("https://example.org?key=secret", "local-public-key").validate(Environment.PRODUCTION) }
    }
    @Test fun privacyPurposesChildAndGpcAreEnforced() {
        val c = FakeClock()
        val d = PrivacyDecision.create(PrivacyDecisionInput("v1", 60_000, Purpose.entries.associateWith { Consent.GRANTED }, audience = Audience.ADULT, saleOrShareOptOut = false, globalPrivacyControl = true), options, c.wall)
        assertTrue(d.allows(Purpose.ANALYTICS, c.wall)); assertFalse(d.allows(Purpose.CROSS_APP_TRACKING, c.wall))
        assertFalse(d.allows(Purpose.ANALYTICS, c.wall + 60_000))
        fails { PrivacyDecision.create(PrivacyDecisionInput("v1", 60_000, mapOf(Purpose.ANALYTICS to Consent.GRANTED), audience = Audience.UNDER_AGE_OF_CONSENT), options, c.wall) }
        val child = PrivacyDecision.create(PrivacyDecisionInput("v1", 60_000, Purpose.entries.associateWith { Consent.GRANTED }, audience = Audience.UNDER_AGE_OF_CONSENT, parentalAuthorization = "host_verified"), options, c.wall)
        assertTrue(child.allows(Purpose.ANALYTICS, c.wall)); assertFalse(child.allows(Purpose.ADVERTISING_MEASUREMENT, c.wall))
    }
    @Test fun privacyDecisionValidatesNoticeScopeAndExpiry() {
        val c = FakeClock(); val d = PrivacyDecision.create(PrivacyDecisionInput("v1", 60_000, emptyMap()), options, c.wall)
        fails { PrivacyDecision.parse(d.json.toString(), options.copy(appId = "wrong"), c.wall) }
        fails { PrivacyDecision.parse(d.json.toString(), options.copy(requiredPrivacyNoticeVersion = "v2"), c.wall) }
        fails { PrivacyDecision.parse(d.json.toString(), options, c.wall + 60_000) }
        fails { PrivacyDecision.create(PrivacyDecisionInput("v1", 1000, emptyMap()), options, c.wall) }
    }
}
