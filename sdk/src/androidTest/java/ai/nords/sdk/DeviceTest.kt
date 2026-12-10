@file:Suppress("DEPRECATION")
package ai.nords.sdk

import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CompletableFuture

private class DeviceClock(var wall: Long = 1_800_000_000_000, var mono: Long = 1000) : NordsClock {
    override fun utcMs() = wall
    override fun monotonicMs() = mono
    fun advance(ms: Long) { wall += ms; mono += ms }
}
private class StubTransport : Transport {
    var status = 200
    var mutate: ((JSONObject) -> String)? = null
    var config = ""
    var calls = 0
    var gate: CountDownLatch? = null
    val entered = CountDownLatch(1)
    override fun send(url: String, key: String, body: String?): HttpResponse {
        calls++; entered.countDown(); gate?.await(10, TimeUnit.SECONDS)
        if (body == null) return HttpResponse(status, config)
        val batch = JSONObject(body)
        val ids = (0 until batch.getJSONArray("events").length()).map { batch.getJSONArray("events").getJSONObject(it).getString("event_id") }
        return HttpResponse(status, mutate?.invoke(batch) ?: obj("batch_id" to batch.getString("batch_id"), "accepted_event_ids" to JSONArray(ids), "rejected_events" to JSONArray()).toString())
    }
}
class DeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val clients = mutableListOf<NordsClient>()
    private val clock = DeviceClock()
    private val transport = StubTransport()
    private lateinit var options: NordsOptions
    private fun <T> CompletableFuture<T>.done(): T = get(20, TimeUnit.SECONDS)
    @Before fun setUp() { options = NordsOptions("test-${uuid()}", Environment.DEVELOPMENT, "1.0", "1") }
    @After fun tearDown() { clients.forEach { runCatching { it.shutdown().done() } } }
    private fun client(o: NordsOptions = options, http: Transport = transport): NordsClient = NordsClient(instrumentation.targetContext, o, DeliveryOptions("http://127.0.0.1:8765", "local-public-key"), clock, http, false).also { clients.add(it) }
    private fun config(revision: Int = 1, modules: JSONObject = obj()): String = obj("config_version" to 1, "catalog_version" to 1, "app_id" to options.appId, "environment" to "development", "revision" to revision, "expires_at_utc" to utc(clock.wall + 86_400_000), "modules" to modules, "settings" to obj("checkpoint_interval_ms" to 1000)).toString()
    @Test fun testNoIdentityOrNetworkBeforeConsent() {
        val c = client(); assertEquals(TrackResult.CONSENT_REQUIRED, c.action("tap").done())
        assertNull(c.snapshot().done().installationId); c.flush().done(); c.refreshConfig().done(); assertEquals(0, transport.calls)
    }
    @Test fun testSQLiteDurabilityAndNewSessionAfterReopen() {
        var c = client(); c.setConsent(Consent.GRANTED).done(); c.action("offline").done()
        val first = c.snapshot().done(); val payload = c.exportPendingEvents().done()
        c.shutdown().done(); clients.remove(c)
        c = client(); c.setConsent(Consent.GRANTED).done()
        val restored = c.snapshot().done(); assertEquals(first.installationId, restored.installationId); assertFalse(first.sessionId == restored.sessionId)
        assertEquals(payload, c.exportPendingEvents().done().take(payload.size))
    }
    @Test fun testScopeLockRejectsSecondWriter() {
        val a = client(); a.setConsent(Consent.GRANTED).done()
        val b = client(); assertEquals(TrackResult.STORAGE_ERROR, b.setConsent(Consent.GRANTED).done())
        assertNotNull(b.snapshot().done().storageError)
    }
    @Test fun testQueueLimitsRejectWithoutEviction() {
        val c = client(options.copy(maxEvents = 2)); c.setConsent(Consent.GRANTED).done()
        val saved = c.exportPendingEvents().done(); assertEquals(TrackResult.QUEUE_FULL, c.action("overflow").done())
        assertEquals(saved, c.exportPendingEvents().done()); assertEquals(1L, c.snapshot().done().rejectedWrites)
    }
    @Test fun testConsentRevocationPurgesQueueIdentityAndConfig() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); transport.config = config(); c.refreshConfig().done()
        val identity = c.snapshot().done().installationId
        assertEquals(TrackResult.ACCEPTED, c.setConsent(Consent.DENIED).done())
        val denied = c.snapshot().done(); assertNull(denied.installationId); assertEquals(0, denied.queuedEvents); assertEquals(0L, denied.configRevision)
        c.shutdown().done(); clients.remove(c)
        val reopened = client(); reopened.setConsent(Consent.GRANTED).done(); assertFalse(identity == reopened.snapshot().done().installationId); assertEquals(0L, reopened.snapshot().done().configRevision)
    }
    @Test fun testCompleteReceiptRemovesEventsDurably() {
        var c = client(); c.setConsent(Consent.GRANTED).done()
        assertEquals(2L, c.flush().done().acceptedEvents); assertEquals(0, c.snapshot().done().queuedEvents)
        c.shutdown().done(); clients.remove(c); c = client(); c.setConsent(Consent.GRANTED).done(); assertEquals(2, c.snapshot().done().queuedEvents)
    }
    @Test fun testMalformedReceiptKeepsBacklogAndBackoff() {
        val c = client(); c.setConsent(Consent.GRANTED).done()
        transport.mutate = { b -> obj("batch_id" to b.getString("batch_id"), "accepted_event_ids" to JSONArray(), "rejected_events" to JSONArray()).toString() }
        assertEquals("backoff", c.flush().done().status); assertEquals(2, c.snapshot().done().queuedEvents)
        val count = transport.calls; c.flush().done(); assertEquals(count, transport.calls)
        clock.advance(1000); transport.mutate = null; c.flush().done(); assertEquals(0, c.snapshot().done().queuedEvents)
    }
    @Test fun testAuthFailureBlocksUntilReconfigure() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); transport.status = 401
        assertEquals("blocked", c.flush().done().status); clock.advance(100_000); c.flush().done(); assertEquals(1, transport.calls)
        c.configureDelivery(DeliveryOptions("http://127.0.0.1:8765", "rotated-public-key")).done(); transport.status = 200; c.flush().done(); assertEquals(0, c.snapshot().done().queuedEvents)
    }
    @Test fun test413ShrinksBatchAndSingleEventBlocks() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); transport.status = 413
        assertEquals("backoff", c.flush().done().status); clock.advance(2000)
        assertEquals("blocked", c.flush().done().status); assertEquals(2, c.snapshot().done().queuedEvents)
    }
    @Test fun testRetryableAndTerminalReceipt() {
        val c = client(); c.setConsent(Consent.GRANTED).done()
        transport.mutate = { b -> val es = b.getJSONArray("events"); obj("batch_id" to b.getString("batch_id"), "accepted_event_ids" to JSONArray(), "rejected_events" to JSONArray(listOf(obj("event_id" to es.getJSONObject(0).getString("event_id"), "code" to "invalid_event", "retryable" to false), obj("event_id" to es.getJSONObject(1).getString("event_id"), "code" to "transient_store_failure", "retryable" to true)))).toString() }
        val r = c.flush().done(); assertEquals("backoff", r.status); assertEquals(1L, r.rejectedEvents); assertEquals(1, c.snapshot().done().queuedEvents)
    }
    @Test fun testUnsupportedSchemaRetainsEntireBatch() {
        val c = client(); c.setConsent(Consent.GRANTED).done()
        transport.mutate = { b -> val es = b.getJSONArray("events"); obj("batch_id" to b.getString("batch_id"), "accepted_event_ids" to JSONArray(listOf(es.getJSONObject(0).getString("event_id"))), "rejected_events" to JSONArray(listOf(obj("event_id" to es.getJSONObject(1).getString("event_id"), "code" to "unsupported_schema", "retryable" to false)))).toString() }
        assertEquals("blocked", c.flush().done().status); assertEquals(2, c.snapshot().done().queuedEvents)
    }
    @Test fun testLateAckCannotDeleteNewInstallation() {
        val c = client(); c.setConsent(Consent.GRANTED).done()
        transport.gate = CountDownLatch(1); val inFlight = c.flush(); assertTrue(transport.entered.await(5, TimeUnit.SECONDS))
        c.setConsent(Consent.DENIED).done(); c.setConsent(Consent.GRANTED).done()
        val next = c.snapshot().done(); transport.gate!!.countDown(); assertEquals("cancelled", inFlight.done().status)
        // Barrier: a second queued request finishes after the old network callback on its single state worker.
        c.action("new_install").done(); assertEquals(next.installationId, c.snapshot().done().installationId); assertEquals(3, c.snapshot().done().queuedEvents)
    }
    @Test fun testConcurrentRefreshSharesCommittedResult() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); transport.config = config(); transport.gate = CountDownLatch(1)
        val a = c.refreshConfig(); assertTrue(transport.entered.await(5, TimeUnit.SECONDS)); val b = c.refreshConfig()
        c.snapshot().done(); transport.gate!!.countDown(); assertEquals(a.done(), b.done()); assertEquals(1, transport.calls); assertEquals(1L, c.snapshot().done().configRevision)
    }
    @Test fun testConfigCacheColdStartExpiryAndLocalOptOut() {
        var c = client(options.copy(modules = mapOf(Feature.SCREENS to false))); c.setConsent(Consent.GRANTED).done()
        transport.config = config(modules = obj("screens" to true, "actions" to false)); assertEquals("ready", c.refreshConfig().done().status)
        assertEquals(TrackResult.MODULE_DISABLED, c.screenView("home").done()); c.shutdown().done(); clients.remove(c)
        c = client(); c.setConsent(Consent.GRANTED).done(); assertEquals("cache", c.snapshot().done().config.source); assertEquals(TrackResult.MODULE_DISABLED, c.action("tap").done())
        clock.advance(86_400_001); assertEquals(TrackResult.MODULE_DISABLED, c.screenView("home").done()); assertEquals(TrackResult.ACCEPTED, c.checkpoint().done())
    }
    @Test fun testConfigLateResponseCannotRecreatePurgedCache() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); transport.config = config(); transport.gate = CountDownLatch(1)
        val pending = c.refreshConfig(); assertTrue(transport.entered.await(5, TimeUnit.SECONDS))
        c.setConsent(Consent.DENIED).done(); transport.gate!!.countDown(); pending.done()
        c.setConsent(Consent.GRANTED).done(); assertEquals(0L, c.snapshot().done().configRevision)
    }
    @Test fun testSessionTimeoutAndForegroundArithmetic() {
        val c = client(options.copy(sessionTimeoutMs = 1000)); c.setForeground(true).done(); c.setConsent(Consent.GRANTED).done()
        val first = c.snapshot().done().sessionId
        c.setActivity(ActivityState.ACTIVE).done(); clock.advance(500); c.setForeground(false).done(); clock.advance(1500); c.setForeground(true).done()
        assertFalse(first == c.snapshot().done().sessionId)
        val end = c.exportPendingEvents().done().map(::JSONObject).single { it.getString("event_name") == "session_end" }.getJSONObject("properties").getJSONObject("usage")
        assertEquals(500L, end.getLong("active_ms")); assertEquals(2000L, end.getLong("elapsed_ms"))
    }
    @Test fun testInteractionBecomesIdleAtDeadlineEvenWithDelayedTick() {
        val c = client(); c.setForeground(true).done(); c.setConsent(Consent.GRANTED).done(); c.recordInteraction().done(); clock.advance(35_000)
        val usage = JSONObject(c.snapshot().done().usageJson!!)
        assertEquals(30_000L, usage.getLong("active_ms")); assertEquals(5000L, usage.getLong("idle_ms"))
    }
    @Test fun testOnboardingAndExposureOnlyAdvanceAfterCommit() {
        val c = client(options.copy(modules = mapOf(Feature.EXPERIMENTS to true))); c.setConsent(Consent.GRANTED).done()
        assertEquals(TrackResult.INVALID_STATE, c.completeOnboarding().done()); assertEquals(TrackResult.ACCEPTED, c.startOnboarding("flow").done())
        assertEquals(TrackResult.INVALID_STATE, c.completeOnboardingStep("step", 2).done()); assertEquals(TrackResult.ACCEPTED, c.completeOnboardingStep("step", 1).done()); c.completeOnboarding().done()
        assertEquals(TrackResult.ACCEPTED, c.experimentExposure("exp", "A", "1").done()); assertEquals(TrackResult.INVALID_STATE, c.experimentExposure("exp", "A", "1").done())
    }
    @Test fun testManagedPrivacyPersistencePurposesAndNewIdentity() {
        var c = client(options.copy(requirePrivacyDecision = true, requiredPrivacyNoticeVersion = "v1"))
        assertEquals(TrackResult.PRIVACY_REQUIRED, c.setConsent(Consent.GRANTED).done())
        val input = PrivacyDecisionInput("v1", 86_400_000, mapOf(Purpose.ANALYTICS to Consent.GRANTED))
        val update = c.updatePrivacy(input).done(); val old = c.snapshot().done().installationId
        assertNotNull(JSONObject(update.evidenceJson).get("installation_id")); assertEquals(TrackResult.PRIVACY_REQUIRED, c.handledError("network", "timeout").done())
        val context = c.capturePrivacyContext().done(); c.shutdown().done(); clients.remove(c)
        c = client(options.copy(requirePrivacyDecision = true, requiredPrivacyNoticeVersion = "v1")); assertEquals(old, c.snapshot().done().installationId)
        assertEquals(update.decisionJson, c.snapshot().done().privacyDecisionJson)
        c.updatePrivacy(input.copy(purposes = mapOf(Purpose.ANALYTICS to Consent.DENIED))).done(); assertNull(c.snapshot().done().installationId); assertEquals(0, c.snapshot().done().queuedEvents)
        assertFalse(c.isPrivacyContextCurrent(context).done()); assertEquals(TrackResult.PRIVACY_REQUIRED, c.setConsent(Consent.GRANTED).done())
        c.shutdown().done(); clients.remove(c); c = client(); assertNull(c.snapshot().done().installationId)
    }
    @Test fun testMetaAppEventsRequireCurrentAdvertisingPermission() {
        val c = client()
        val delivered = mutableListOf<Pair<String, Map<String, String>>>()
        var initialized = false
        val meta = MetaAppEvents(c, { initialized = true }) { name, parameters ->
            delivered.add(name to parameters)
        }
        assertFalse(meta.tryInitialize().done())
        assertFalse(meta.tutorialCompleted().done())
        val granted = PrivacyDecisionInput(
            "v1", 60_000, mapOf(
                Purpose.ANALYTICS to Consent.GRANTED,
                Purpose.ADVERTISING_MEASUREMENT to Consent.GRANTED,
                Purpose.CROSS_APP_TRACKING to Consent.GRANTED
            ), audience = Audience.ADULT, saleOrShareOptOut = false
        )
        c.updatePrivacy(granted).done()
        val prior = c.capturePrivacyContext().done()
        assertTrue(meta.tryInitialize(prior).done())
        assertTrue(initialized)
        assertTrue(meta.tutorialCompleted(prior).done())
        assertTrue(meta.levelAchieved(4, prior).done())
        assertFalse(meta.levelAchieved(0, prior).done())
        c.updatePrivacy(granted.copy(globalPrivacyControl = true)).done()
        assertFalse(meta.tutorialCompleted().done())
        c.updatePrivacy(granted).done()
        assertFalse(meta.tutorialCompleted(prior).done())
        assertEquals(listOf(
            "fb_mobile_tutorial_completion" to mapOf("fb_success" to "1"),
            "fb_mobile_level_achieved" to mapOf("fb_level" to "4")
        ), delivered)
    }

    @Test fun testPrivacyExpiryUsesMonotonicDeadlineAndRevokeTombstone() {
        var c = client(); c.updatePrivacy(PrivacyDecisionInput("v1", 60_000, mapOf(Purpose.ANALYTICS to Consent.GRANTED))).done()
        clock.mono += 60_001; clock.wall -= 1000; assertEquals(TrackResult.CONSENT_REQUIRED, c.action("late").done()); assertEquals(0, c.snapshot().done().queuedEvents)
        c.setConsent(Consent.DENIED).done(); c.shutdown().done(); clients.remove(c)
        c = client(); assertNull(c.snapshot().done().installationId); assertEquals(TrackResult.CONSENT_REQUIRED, c.action("stale").done()); assertEquals(TrackResult.PRIVACY_REQUIRED, c.setConsent(Consent.GRANTED).done())
    }
    @Test fun testAllMobileEventsEmitSharedSchema3() {
        options = options.copy(appId = "test-app")
        val c = client(options.copy(modules = Feature.entries.filter { it.available }.associateWith { true }))
        c.setConsent(Consent.DENIED).done(); c.setForeground(true).done(); c.setConsent(Consent.GRANTED).done(); c.screenView("home").done(); c.action("tap").done()
        c.startOnboarding("first").done(); c.completeOnboardingStep("welcome", 1).done(); c.completeOnboarding().done(); c.startOnboarding("second").done(); c.abandonOnboarding().done()
        c.track("search").done(); c.trackLoading("load", 250, true).done(); c.handledError("network", "timeout").done()
        c.reportPurchase("pro", "tx1", "9.99", "USD").done(); c.reportAdRevenue("max", "unit", "rewarded", "0.001", "USD").done()
        c.reportAttribution("adjust", "organic").done(); c.deepLinkOpened("product.detail").done(); c.experimentExposure("exp", "A", "1").done()
        clock.advance(1250); c.checkpoint().done(); c.endSession().done()
        val rows = c.exportPendingEvents().done().map(::JSONObject)
        assertEquals(18, rows.map { it.getString("event_name") }.toSet().size)
        assertTrue(rows.all { it.getString("sdk_name") == "android_kotlin" && it.getInt("schema_version") == 3 && it.getString("platform") == "Android" })
        val out = obj("protocol_version" to 1, "batch_id" to uuid(), "events" to JSONArray(rows)).toString()
        instrumentation.targetContext.getExternalFilesDir(null)!!.resolve("batch-kotlin.json").writeText(out)
    }
    @Test fun testSQLiteFullSyncAndPurgeIntentRecovery() {
        val scope = "${options.appId}|${options.environment.wire}"
        val dir = java.io.File(instrumentation.targetContext.noBackupFilesDir, "intent-test-${uuid()}")
        val store = SQLiteStore(dir, scope); store.open(); val first = store.identity()
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(java.io.File(dir,"telemetry.sqlite").path,null,0)
        db.rawQuery("PRAGMA journal_mode",null).use { it.moveToFirst(); assertEquals("wal",it.getString(0)) }
        // synchronous is per connection; assert the writer via a store-owned diagnostic below.
        assertEquals(2L,store.synchronousMode())
        db.execSQL("INSERT OR REPLACE INTO metadata(key,value) VALUES('purge_pending','1')"); db.close(); store.close()
        val reopened = SQLiteStore(dir,scope); reopened.open(); assertFalse(first==reopened.identity()); assertEquals(0,reopened.events().size); reopened.close()
    }
    @Test fun testCorruptPersistedEventFailsClosed() {
        val c = client(); c.setConsent(Consent.GRANTED).done(); c.shutdown().done(); clients.remove(c)
        val scope = "${options.appId}|${options.environment.wire}"
        val file = java.io.File(instrumentation.targetContext.noBackupFilesDir,"nordsai/${sha256(scope.toByteArray())}/telemetry.sqlite")
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(file.path,null,0)
        db.execSQL("UPDATE events SET checksum='tampered'");db.close()
        val reopened=client();assertEquals(TrackResult.STORAGE_ERROR,reopened.setConsent(Consent.GRANTED).done());assertNotNull(reopened.snapshot().done().storageError);assertEquals(0,transport.calls)
    }

    @Test fun testInteractionIdleDeadlineSurvivesSessionRotation() {
        val c=client(options.copy(maxSessionAgeMs=1000));c.setForeground(true).done();c.setConsent(Consent.GRANTED).done();c.recordInteraction().done()
        val previous=c.snapshot().done().sessionId;clock.advance(1000);c.tickForTest().done();assertFalse(previous==c.snapshot().done().sessionId)
        clock.advance(34_000);val usage=JSONObject(c.snapshot().done().usageJson!!)
        assertEquals(29_000L,usage.getLong("active_ms"));assertEquals(5000L,usage.getLong("idle_ms"))
    }

}
