package ai.nords.sdk

import android.app.Application
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** One client per app/environment. All disk work is serialized off the UI thread; await returned futures for durability. */
class NordsClient internal constructor(
    context: Context, suppliedOptions: NordsOptions, deliveryOptions: DeliveryOptions?,
    private val clock: NordsClock, private val transport: Transport,
    private val automatic: Boolean
) {
    val options = suppliedOptions.copy(modules = suppliedOptions.modules.toMap())
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "NordsAI-state") }
    private val network = Executors.newFixedThreadPool(2) { r -> Thread(r, "NordsAI-network") }
    private val scope = "${options.appId}|${options.environment.wire}"
    private val applicationContext = context.applicationContext

    /** Keep the default empty for a Nords-only installation. */
    fun facebook(appId: String = "", clientToken: String = "") =
        FacebookEvents(this, applicationContext, appId.trim(), clientToken.trim())

    private val root = context.applicationContext.noBackupFilesDir
    private val store = SQLiteStore(File(root, "nordsai/${sha256(scope.toByteArray())}"), scope)
    private val privacyStorage = PrivacyStorage(File(root, "nordsai-preferences/${sha256(scope.toByteArray())}.json"))
    private val policy = FeaturePolicy(options)
    private var delivery = deliveryOptions
    private var deliveryState = DeliverySnapshot(status = if (deliveryOptions?.enabled == true) "waiting_for_consent" else "disabled")
    private var configState = ConfigSnapshot()
    private var consent = Consent.UNKNOWN
    private var decision: PrivacyDecision? = null
    private var privacyDeadline = Long.MAX_VALUE
    private var managedEver = options.requirePrivacyDecision
    private var identity: String? = null
    private var sessionId: String? = null
    private var tracker: UsageTracker? = null
    private var sequence = 0L
    private var foreground = false
    private var activity = ActivityState.IDLE
    private var activeUntil = 0L
    private var backgroundAt: Long? = null
    private var lastCheckpoint = 0L
    @Volatile private var generation = 0L
    @Volatile private var closed = false
    private var storageError: String? = null
    private var initialized = false
    private var rejectedWrites = 0L
    private var flow: String? = null
    private var step = 0L
    private val exposures = mutableSetOf<String>()
    private var batchLimit = 100
    private var flushing: CompletableFuture<DeliverySnapshot>? = null
    private var refreshing: CompletableFuture<ConfigSnapshot>? = null
    private var lifecycle: AndroidLifecycle? = null
    private var lastFlush = 0L

    init {
        options.validate(); deliveryOptions?.validate(options.environment)
        worker.execute { initialize() }
        if (automatic) worker.scheduleWithFixedDelay({ try { tick() } catch (_: Exception) { storageError = "worker_failure" } }, 1, 1, TimeUnit.SECONDS)
    }
    companion object {
        const val SDK_NAME = "android_kotlin"
        const val SDK_VERSION = "0.1.0-alpha.2"
        @JvmStatic fun create(context: Context, options: NordsOptions, delivery: DeliveryOptions? = null): NordsClient =
            NordsClient(context, options, delivery, SystemNordsClock, HttpTransport(), true)
    }
    /** Attach in Application.onCreate before the first Activity starts. No automatic screen names or touch interception. */
    fun attachLifecycle(application: Application) {
        synchronized(this) { check(lifecycle == null) { "lifecycle_already_attached" }; lifecycle = AndroidLifecycle(this, application).also { it.attach() } }
    }
    private fun initialize() {
        if (initialized) return
        initialized = true
        try {
            store.open()
            managedEver = managedEver || privacyStorage.hasManagedState()
            val saved = privacyStorage.read()
            if (saved != null) {
                try {
                    val restored = PrivacyDecision.parse(saved, options, clock.utcMs())
                    decision = restored; managedEver = true; privacyDeadline = clock.monotonicMs() + restored.expiry - clock.utcMs()
                    if (restored.allows(Purpose.ANALYTICS, clock.utcMs())) {
                        consent = Consent.GRANTED
                        identity = store.identity()
                        val backlog = store.events()
                        if (backlog.any { !eventMatchesDecision(JSONObject(it), restored) }) { store.purge(); identity = store.identity() }
                        restoreConfig(); startSessionInternal(); appOpen()
                    } else store.purge()
                } catch (_: Exception) { decision = null; consent = Consent.DENIED; privacyStorage.beginUpdate(); store.purge(); configState = ConfigSnapshot(lastError = "privacy_restore_failed") }
            } else if (managedEver) store.purge()
        } catch (_: Exception) { storageError = "storage_initialization_failed" }
    }
    private fun <T> submit(body: () -> T): CompletableFuture<T> {
        val future = CompletableFuture<T>()
        try { worker.execute { try { initialize(); expirePrivacy(); settleIdle(); future.complete(body()) } catch (e: Exception) { future.completeExceptionally(e) } } }
        catch (e: java.util.concurrent.RejectedExecutionException) { future.completeExceptionally(IllegalStateException("client_closed")) }
        return future
    }
    private fun settleIdle() {
        if (activity == ActivityState.ACTIVE && activeUntil != Long.MAX_VALUE && clock.monotonicMs() >= activeUntil) {
            tracker?.snapshot(); activity = ActivityState.IDLE
        }
    }
    private fun ready(): TrackResult? = when {
        closed -> TrackResult.CLOSED
        storageError != null -> TrackResult.STORAGE_ERROR
        consent != Consent.GRANTED -> if (options.requirePrivacyDecision && decision == null) TrackResult.PRIVACY_REQUIRED else TrackResult.CONSENT_REQUIRED
        else -> null
    }
    fun setConsent(value: Consent): CompletableFuture<TrackResult> = submit {
        if (closed) return@submit TrackResult.CLOSED
        if (value == Consent.GRANTED && managedEver) return@submit TrackResult.PRIVACY_REQUIRED
        if (value == Consent.GRANTED && consent == value) return@submit ready() ?: TrackResult.ACCEPTED
        if (value != Consent.GRANTED) {
            // Persist a tombstone before legacy emergency revoke so an old managed grant cannot restore.
            try { if (managedEver) privacyStorage.beginUpdate() } catch (_: Exception) { storageError = "privacy_write_failed" }
            consent = value; resetAndPurge(); decision = null
            return@submit if (storageError == null) TrackResult.ACCEPTED else TrackResult.STORAGE_ERROR
        }
        try {
            store.open(); identity = store.identity(); store.events() // verify persisted payload integrity before collecting
            consent = Consent.GRANTED; restoreConfig()
            val result = startSessionInternal(); appOpen()
            if (automatic) { startRefresh(false); startFlush() }
            result
        } catch (_: Exception) { storageError = "storage_restore_failed"; TrackResult.STORAGE_ERROR }
    }
    /** Persists preferences before new collection. Every decision change purges the old installation, queue and cache. */
    fun updatePrivacy(input: PrivacyDecisionInput): CompletableFuture<PrivacyUpdate> = updatePrivacyFrozen(input.copy(purposes = input.purposes.toMap()))
    private fun updatePrivacyFrozen(input: PrivacyDecisionInput): CompletableFuture<PrivacyUpdate> = submit {
        check(!closed)
        val next = PrivacyDecision.create(input, options, clock.utcMs())
        val previousDecision = decision?.id; val previousIdentity = identity
        try {
            privacyStorage.beginUpdate()
            consent = Consent.DENIED; resetAndPurge(); check(storageError == null)
            privacyStorage.commit(next)
            decision = next; managedEver = true; privacyDeadline = clock.monotonicMs() + next.expiry - clock.utcMs()
            val result = if (next.allows(Purpose.ANALYTICS, clock.utcMs())) {
                identity = store.identity(); consent = Consent.GRANTED
                val r = startSessionInternal(); appOpen(); r
            } else TrackResult.ACCEPTED
            val evidence = obj("evidence_version" to 1, "decision" to next.json, "installation_id" to identity, "supersedes_decision_id" to previousDecision, "previous_installation_id" to previousIdentity)
            PrivacyUpdate(next.json.toString(), evidence.toString(), result)
        } catch (e: Exception) { consent = Consent.DENIED; resetAndPurge(); decision = null; storageError = "privacy_write_failed"; throw IllegalStateException("privacy_update_failed", e) }
    }
    fun capturePrivacyContext(): CompletableFuture<PrivacyContext> = submit { PrivacyContext(this, generation) }
    fun isPrivacyContextCurrent(context: PrivacyContext): CompletableFuture<Boolean> = submit { ready() == null && context.owner === this && context.generation == generation }
    fun canInitializeAdvertisingProvider(requiresCrossAppTracking: Boolean): CompletableFuture<Boolean> = submit {
        allowsAdvertisingProvider(requiresCrossAppTracking)
    }

    private fun allowsAdvertisingProvider(requiresCrossAppTracking: Boolean): Boolean {
        val current = decision ?: return false
        val now = clock.utcMs()
        return ready() == null && current.allows(Purpose.ADVERTISING_MEASUREMENT, now) &&
            (!requiresCrossAppTracking || current.allows(Purpose.CROSS_APP_TRACKING, now))
    }

    internal fun dispatchMetaAppEvent(context: PrivacyContext?, operation: () -> Unit) =
        dispatchFacebook(context) { operation(); true }

    internal fun dispatchFacebook(context: PrivacyContext?, operation: () -> Boolean): CompletableFuture<Boolean> = submit {
        if (!allowsAdvertisingProvider(requiresCrossAppTracking = true) ||
            (context != null && (context.owner !== this || context.generation != generation))
        ) return@submit false

        operation()
    }
    /** Builds a request only. Submit through the host's authenticated backend, never the public SDK transport. */
    fun makeDataRightsRequest(kind: String): CompletableFuture<String> = submit {
        check(!closed && kind in setOf("access", "erase") && (identity != null || decision != null))
        obj("request_version" to 1, "request_id" to uuid(), "app_id" to options.appId, "environment" to options.environment.wire,
            "sdk_name" to SDK_NAME, "kind" to kind, "requested_at_utc" to utc(clock.utcMs()), "installation_id" to identity, "privacy_decision_id" to decision?.id).toString()
    }
    private fun expirePrivacy() {
        val d = decision ?: return
        if (consent == Consent.GRANTED && (clock.utcMs() >= d.expiry || clock.monotonicMs() >= privacyDeadline)) { consent = Consent.DENIED; resetAndPurge() }
    }
    private fun resetAndPurge() {
        generation++; transport.cancel()
        flushing?.complete(deliveryState.copy(status = "cancelled")); flushing = null
        refreshing?.complete(configState.copy(status = "cancelled")); refreshing = null
        identity = null; sessionId = null; tracker = null; sequence = 0; flow = null; step = 0; exposures.clear(); policy.clear()
        deliveryState = DeliverySnapshot(status = "waiting_for_consent"); configState = ConfigSnapshot(); batchLimit = 100
        try { store.purge() } catch (_: Exception) { storageError = "purge_failed" }
    }
    private fun eventMatchesDecision(e: JSONObject, d: PrivacyDecision): Boolean {
        val attrs = e.getJSONObject("properties").getJSONArray("attributes")
        val matches = (0 until attrs.length()).map { attrs.getJSONObject(it) }.any { it.optString("key") == "nords_privacy_id" && it.optString("value") == d.id }
        val purpose = eventPurpose(e.getString("event_name"))
        return matches && (purpose == null || d.allows(purpose, clock.utcMs()))
    }
    private fun eventPurpose(name: String): Purpose? = when (name) {
        "loading_summary", "handled_error" -> Purpose.DIAGNOSTICS
        "ad_revenue_reported", "attribution_reported" -> Purpose.ADVERTISING_MEASUREMENT
        else -> null
    }
    private fun emit(name: String, feature: Feature, properties: JSONObject = obj(), data: EventData = EventData()): TrackResult {
        ready()?.let { return it }
        if (!policy.enabled(feature, clock.utcMs())) return TrackResult.MODULE_DISABLED
        val purpose = eventPurpose(name)
        if (decision != null && purpose != null && !decision!!.allows(purpose, clock.utcMs())) return TrackResult.PRIVACY_REQUIRED
        val id = identity ?: return TrackResult.INVALID_STATE
        val session = sessionId ?: return TrackResult.INVALID_STATE
        return try {
            properties.put("attributes", data.json(decision?.id))
            val e = obj("event_id" to uuid(), "event_name" to name, "schema_version" to 3, "sdk_name" to SDK_NAME,
                "game_id" to options.appId, "environment" to options.environment.wire, "installation_id" to id, "session_id" to session,
                "sequence_number" to (sequence + 1), "occurred_at_utc" to utc(clock.utcMs()), "app_version" to options.appVersion,
                "build_number" to options.buildNumber, "sdk_version" to SDK_VERSION, "platform" to "Android", "analytics_consent" to "granted", "properties" to properties)
            if (store.append(e.toString(), id, options)) { sequence++; TrackResult.ACCEPTED } else { rejectedWrites++; TrackResult.QUEUE_FULL }
        } catch (_: IllegalArgumentException) { TrackResult.INVALID_EVENT }
        catch (_: Exception) { storageError = "queue_write_failed"; TrackResult.STORAGE_ERROR }
    }
    private fun startSessionInternal(): TrackResult {
        sessionId = uuid(); sequence = 0; tracker = UsageTracker(clock, foreground, activity).also { if (activity == ActivityState.ACTIVE && activeUntil != Long.MAX_VALUE) it.setIdleDeadline(activeUntil) }; lastCheckpoint = clock.monotonicMs(); flow = null; step = 0; exposures.clear()
        return emit("session_start", Feature.SESSIONS)
    }
    private fun appOpen() = emit("app_open", Feature.APP_LIFECYCLE)
    fun startSession(): CompletableFuture<TrackResult> = submit { ready() ?: if (sessionId != null) TrackResult.INVALID_STATE else startSessionInternal() }
    fun endSession(reason: String = "manual"): CompletableFuture<TrackResult> = submit { endSessionInternal(reason) }
    private fun endSessionInternal(reason: String): TrackResult {
        ready()?.let { return it }
        if (!validId(reason) || tracker == null) return TrackResult.INVALID_STATE
        val r = emit("session_end", Feature.SESSIONS, obj("usage" to tracker!!.snapshot(true)), EventData().string("reason", reason))
        sessionId = null; tracker = null; flow = null; exposures.clear(); return r
    }
    fun checkpoint(): CompletableFuture<TrackResult> = submit { checkpointInternal() }
    private fun checkpointInternal(): TrackResult {
        ready()?.let { return it }
        val usage = tracker ?: return TrackResult.INVALID_STATE
        lastCheckpoint = clock.monotonicMs()
        return emit("session_activity", Feature.SESSIONS, obj("usage" to usage.snapshot(true)))
    }
    fun setForeground(value: Boolean): CompletableFuture<TrackResult> = submit {
        if (closed) return@submit TrackResult.CLOSED
        if (foreground == value) return@submit TrackResult.ACCEPTED
        val now = clock.monotonicMs()
        if (value && ready() == null && (sessionId == null || backgroundAt?.let { now - it >= options.sessionTimeoutMs } == true || tracker?.let { now - it.startedAt >= options.maxSessionAgeMs } == true)) {
            if (tracker != null) endSessionInternal("timeout")
            foreground = true; activity = ActivityState.IDLE; startSessionInternal()
        } else { tracker?.setForeground(value); foreground = value }
        if (!value) {
            backgroundAt = now
            if (ready() == null) { checkpointInternal(); if (automatic) startFlush() }
        } else {
            backgroundAt = null
            if (automatic && ready() == null) { startRefresh(false); startFlush() }
        }
        TrackResult.ACCEPTED
    }
    fun setActivity(value: ActivityState): CompletableFuture<TrackResult> = submit { ready() ?: run { tracker?.setActivity(value); activity = value; activeUntil = Long.MAX_VALUE; TrackResult.ACCEPTED } }
    /** Call from host interaction handlers. Active time returns to idle after 30 seconds without an interaction. */
    fun recordInteraction(): CompletableFuture<TrackResult> = submit { ready() ?: run { tracker?.setActivity(ActivityState.ACTIVE); activity = ActivityState.ACTIVE; activeUntil = clock.monotonicMs() + 30_000; tracker?.setIdleDeadline(activeUntil); TrackResult.ACCEPTED } }
    fun screenView(name: String, data: EventData = EventData()) = event("screen_view", Feature.SCREENS, obj("screen_name" to name), listOf(name), data)
    fun action(name: String, data: EventData = EventData()) = event("action", Feature.ACTIONS, obj("action_name" to name), listOf(name), data)
    fun track(name: String, data: EventData = EventData()): CompletableFuture<TrackResult> = submit {
        if (!Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}").matches(name)) TrackResult.INVALID_EVENT
        else try { emit("custom_event", Feature.CUSTOM_EVENTS, data = data.string("custom_name", name)) } catch (_: IllegalArgumentException) { TrackResult.INVALID_EVENT }
    }
    fun trackLoading(operation: String, durationMs: Long, success: Boolean) = event("loading_summary", Feature.LOADING, obj("operation" to operation, "duration_ms" to durationMs, "success" to success), listOf(operation), valid = durationMs in 0..9_007_199_254_740_991L)
    fun handledError(domain: String, code: String) = event("handled_error", Feature.HANDLED_ERRORS, obj("error_domain" to domain, "error_code" to code), listOf(domain, code))
    fun reportPurchase(productId: String, transactionId: String, revenue: String, currency: String) = event("purchase_reported", Feature.PURCHASES, obj("product_id" to productId, "transaction_id" to transactionId, "revenue" to revenue, "currency" to currency, "verified" to false), listOf(productId, transactionId), valid = money(revenue, currency))
    fun reportAdRevenue(provider: String, adUnitId: String, adFormat: String, revenue: String, currency: String) = event("ad_revenue_reported", Feature.AD_REVENUE, obj("provider" to provider, "ad_unit_id" to adUnitId, "ad_format" to adFormat, "revenue" to revenue, "currency" to currency), listOf(provider, adUnitId, adFormat), valid = money(revenue, currency))
    fun reportAttribution(provider: String, source: String, campaign: String? = null) = event("attribution_reported", Feature.ATTRIBUTION, obj("provider" to provider, "source" to source).apply { if (campaign != null) put("campaign", campaign) }, listOfNotNull(provider, source, campaign))
    fun deepLinkOpened(route: String) = event("deep_link_opened", Feature.DEEP_LINKS, obj("link_route" to route), listOf(route))
    private fun money(v: String, currency: String) = Regex("(0|[1-9][0-9]*)(\\.[0-9]{1,28})?").matches(v) && EventData.validDecimal(v) && Regex("[A-Z]{3}").matches(currency)
    private fun event(name: String, feature: Feature, props: JSONObject, ids: List<String>, data: EventData = EventData(), valid: Boolean = true): CompletableFuture<TrackResult> = submit {
        if (!valid || !ids.all(::validId)) TrackResult.INVALID_EVENT else emit(name, feature, props, data)
    }
    fun startOnboarding(flowId: String): CompletableFuture<TrackResult> = submit {
        if (flow != null || !validId(flowId)) TrackResult.INVALID_STATE else emit("onboarding_start", Feature.ONBOARDING, obj("flow_id" to flowId)).also { if (it == TrackResult.ACCEPTED) { flow = flowId; step = 0 } }
    }
    fun completeOnboardingStep(stepId: String, index: Long): CompletableFuture<TrackResult> = submit {
        if (flow == null || !validId(stepId) || index != step + 1) TrackResult.INVALID_STATE
        else emit("onboarding_step_complete", Feature.ONBOARDING, obj("flow_id" to flow, "step_id" to stepId, "step_index" to index)).also { if (it == TrackResult.ACCEPTED) step = index }
    }
    fun completeOnboarding(): CompletableFuture<TrackResult> = finishOnboarding("onboarding_complete")
    fun abandonOnboarding(): CompletableFuture<TrackResult> = finishOnboarding("onboarding_abandon")
    private fun finishOnboarding(name: String): CompletableFuture<TrackResult> = submit {
        if (flow == null) TrackResult.INVALID_STATE else emit(name, Feature.ONBOARDING, obj("flow_id" to flow)).also { if (it == TrackResult.ACCEPTED) flow = null }
    }
    fun experimentExposure(experiment: String, variant: String, revision: String): CompletableFuture<TrackResult> = submit {
        val key = "$experiment|$variant|$revision"
        if (!listOf(experiment, variant, revision).all(::validId)) TrackResult.INVALID_EVENT
        else if (key in exposures || exposures.size >= 1024) TrackResult.INVALID_STATE
        else emit("experiment_exposure", Feature.EXPERIMENTS, obj("experiment_id" to experiment, "variant_id" to variant, "config_revision" to revision)).also { if (it == TrackResult.ACCEPTED) exposures.add(key) }
    }
    fun snapshot(): CompletableFuture<NordsSnapshot> = submit {
        NordsSnapshot(consent, identity, sessionId, if (closed || storageError != null) 0 else store.events().size, foreground, activity, tracker?.snapshot()?.toString(), deliveryState, configState, policy.revision, Feature.entries.associateWith { policy.enabled(it, clock.utcMs()) }, storageError, rejectedWrites, closed, decision?.json?.toString())
    }
    /** Diagnostic export. Contains pseudonymous analytics data; do not write it to production logs. */
    fun exportPendingEvents(): CompletableFuture<List<String>> = submit { check(!closed); store.events() }
    fun flush(): CompletableFuture<DeliverySnapshot> = submit { startFlush() }.thenCompose { it }
    private fun startFlush(): CompletableFuture<DeliverySnapshot> {
        flushing?.let { return it }
        val d = delivery
        if (ready() != null || d?.enabled != true) {
            deliveryState = deliveryState.copy(status = if (d?.enabled == true) "waiting_for_consent" else "disabled")
            return CompletableFuture.completedFuture(deliveryState)
        }
        if (deliveryState.status == "blocked" || clock.monotonicMs() < deliveryState.nextAttemptAtMs) return CompletableFuture.completedFuture(deliveryState)
        val backlog = try { store.events() } catch (_: Exception) { storageError = "queue_read_failed"; return CompletableFuture.completedFuture(deliveryState.copy(status = "blocked", lastError = "storage_error").also { deliveryState = it }) }
        if (backlog.isEmpty()) return CompletableFuture.completedFuture(deliveryState.copy(status = "idle").also { deliveryState = it })
        val batch = obj("protocol_version" to 1, "batch_id" to uuid(), "events" to JSONArray())
        val rows = batch.getJSONArray("events")
        for (text in backlog.take(batchLimit)) {
            rows.put(JSONObject(text))
            if (batch.toString().toByteArray().size > 262_144) { rows.remove(rows.length() - 1); break }
        }
        if (rows.length() == 0) return CompletableFuture.completedFuture(deliveryState.copy(status = "blocked", lastError = "event_too_large").also { deliveryState = it })
        val future = CompletableFuture<DeliverySnapshot>(); flushing = future
        val epoch = generation; val installation = identity!!
        deliveryState = deliveryState.copy(status = "sending", lastError = null)
        lastFlush = clock.monotonicMs()
        network.execute {
            if (epoch != generation || closed) return@execute
            val response = runCatching { transport.send(d.baseUrl.trimEnd('/') + "/v1/event-batches", d.publicKey, batch.toString()) }
            try { worker.execute {
                expirePrivacy()
                if (closed || epoch != generation) return@execute
                try {
                    val r = response.getOrThrow()
                    when {
                        r.status == 200 -> {
                            val receipt = Receipt.parse(r.body, batch)
                            if (receipt.unsupported) deliveryState = deliveryState.copy(status = "blocked", lastError = "unsupported_schema")
                            else {
                                store.acknowledge(receipt.remove, installation)
                                deliveryState = deliveryState.copy(status = "idle", lastError = null, attempts = 0, nextAttemptAtMs = 0, acceptedEvents = deliveryState.acceptedEvents + receipt.accepted, rejectedEvents = deliveryState.rejectedEvents + receipt.rejected)
                                if (receipt.retry) retryDelivery("transient_store_failure")
                            }
                        }
                        r.status == 413 -> {
                            if (rows.length() == 1) deliveryState = deliveryState.copy(status = "blocked", lastError = "single_event_413")
                            else { batchLimit = maxOf(1, rows.length() / 2); retryDelivery("http_413") }
                        }
                        r.status in setOf(408, 425, 429) || r.status in 500..599 -> retryDelivery("http_${r.status}", retryAfter(r, clock.utcMs()))
                        else -> deliveryState = deliveryState.copy(status = "blocked", lastError = "http_${r.status}")
                    }
                } catch (e: Exception) { retryDelivery("network_or_invalid_receipt:${e.javaClass.simpleName}") }
                flushing = null; future.complete(deliveryState)
            } } catch (_: java.util.concurrent.RejectedExecutionException) { future.complete(deliveryState.copy(status = "closed")) }
        }
        return future
    }
    private fun delay(attempt: Int, minimum: Long): Long = maxOf(minimum, (minOf(60_000L, 1000L shl minOf(attempt - 1, 6)) * (0.5 + Math.random() * 0.5)).toLong())
    private fun retryDelivery(error: String, minimum: Long = 0) {
        val n = deliveryState.attempts + 1
        deliveryState = deliveryState.copy(status = "backoff", lastError = error, attempts = n, nextAttemptAtMs = clock.monotonicMs() + delay(n, minimum))
    }
    fun refreshConfig(): CompletableFuture<ConfigSnapshot> = submit { startRefresh(true) }.thenCompose { it }
    private fun restoreConfig() {
        val d = delivery ?: return
        try {
            val text = store.readConfig(d.binding) ?: return
            val c = policy.prepare(text, clock.utcMs(), allowExpired = true); policy.commit(c)
            configState = ConfigSnapshot(status = if (parseUtc(c.getString("expires_at_utc")) > clock.utcMs()) "ready" else "expired", source = "cache", cacheStatus = "valid")
        } catch (_: Exception) { configState = configState.copy(cacheStatus = "invalid", lastError = "invalid_cache") }
    }
    private fun startRefresh(force: Boolean): CompletableFuture<ConfigSnapshot> {
        refreshing?.let { return it }
        val d = delivery
        if (ready() != null || d == null) return CompletableFuture.completedFuture(configState)
        if (configState.status == "blocked" || (clock.monotonicMs() < configState.nextRefreshAtMs && (!force || configState.attempts > 0))) return CompletableFuture.completedFuture(configState)
        val future = CompletableFuture<ConfigSnapshot>(); refreshing = future
        val epoch = generation; val installation = identity!!
        configState = configState.copy(status = "refreshing", lastError = null)
        fun encode(v: String) = URLEncoder.encode(v, "UTF-8")
        val url = d.baseUrl.trimEnd('/') + "/v1/sdk-config?app_id=${encode(options.appId)}&environment=${options.environment.wire}&sdk_name=$SDK_NAME&catalog_version=1"
        network.execute {
            if (epoch != generation || closed) return@execute
            val response = runCatching { transport.send(url, d.publicKey) }
            try { worker.execute {
                expirePrivacy()
                if (closed || epoch != generation) return@execute
                try {
                    val r = response.getOrThrow()
                    when {
                        r.status == 200 -> {
                            val c = policy.prepare(r.body, clock.utcMs())
                            store.writeConfig(d.binding, c.toString(), installation); policy.commit(c)
                            if (!policy.enabled(Feature.ONBOARDING, clock.utcMs())) { flow = null; step = 0 }
                            configState = ConfigSnapshot(status = "ready", source = "network", cacheStatus = "valid", nextRefreshAtMs = clock.monotonicMs() + options.configRefreshIntervalMs)
                        }
                        r.status in setOf(408, 425, 429) || r.status in 500..599 -> retryConfig("http_${r.status}", retryAfter(r, clock.utcMs()))
                        else -> configState = configState.copy(status = "blocked", lastError = "http_${r.status}")
                    }
                } catch (_: Exception) { retryConfig("network_or_invalid_config") }
                refreshing = null; future.complete(configState)
            } } catch (_: java.util.concurrent.RejectedExecutionException) { future.complete(configState.copy(status = "closed")) }
        }
        return future
    }
    private fun retryConfig(error: String, minimum: Long = 0) {
        val n = configState.attempts + 1
        configState = configState.copy(status = "backoff", lastError = error, attempts = n, nextRefreshAtMs = clock.monotonicMs() + delay(n, minimum))
    }
    /** Key rotation or enabling delivery after host evidence ACK. Cancels old work and reloads only the bound cache. */
    fun configureDelivery(value: DeliveryOptions?): CompletableFuture<Unit> {
        value?.validate(options.environment)
        return submit {
            check(!closed)
            generation++; transport.cancel()
            flushing?.complete(deliveryState.copy(status = "cancelled")); flushing = null
            refreshing?.complete(configState.copy(status = "cancelled")); refreshing = null
            delivery = value; policy.clear(); batchLimit = 100
            deliveryState = DeliverySnapshot(status = if (value?.enabled == true) "idle" else "disabled"); configState = ConfigSnapshot()
            if (ready() == null) restoreConfig()
        }
    }
    internal fun tickForTest(): CompletableFuture<Unit> = submit { tick() }
    private fun tick() {
        if (closed) return
        initialize(); expirePrivacy()
        if (ready() != null) return
        val now = clock.monotonicMs()
        if (activity == ActivityState.ACTIVE && activeUntil != Long.MAX_VALUE && now >= activeUntil) {
            tracker?.snapshot() // Accrues with the interaction deadline even when the scheduler was delayed.
            activity = ActivityState.IDLE
        }
        if (foreground && tracker != null && now - tracker!!.startedAt >= options.maxSessionAgeMs) { endSessionInternal("max_age"); startSessionInternal() }
        if (foreground && tracker != null && now - lastCheckpoint >= policy.interval) checkpointInternal()
        if (foreground && automatic) {
            startRefresh(false)
            if (now - lastFlush >= (delivery?.flushIntervalMs ?: 10_000) || deliveryState.status == "backoff") startFlush()
        }
    }
    /** Finishes state writes and releases the process lock. Android cannot guarantee a final callback on process death. */
    fun shutdown(): CompletableFuture<Unit> = submit {
        if (!closed) {
            generation++; closed = true; transport.cancel(); lifecycle?.detach()
            flushing?.complete(deliveryState.copy(status = "closed")); flushing = null
            refreshing?.complete(configState.copy(status = "closed")); refreshing = null
            store.close(); network.shutdownNow(); worker.shutdown()
        }
    }
}
