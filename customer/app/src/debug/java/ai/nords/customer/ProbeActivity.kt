package ai.nords.customer

import android.app.Activity
import android.os.Bundle
import ai.nords.sdk.*
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Debug-only acceptance harness; absent from the release APK. */
class ProbeActivity : Activity() {
    private fun <T> CompletableFuture<T>.waitFor(): T = get(25, TimeUnit.SECONDS)
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val operation = intent.getStringExtra("operation") ?: "snapshot"
        val requestId = intent.getStringExtra("request_id") ?: "manual"
        Thread {
            val result = JSONObject().put("request_id", requestId).put("operation", operation)
            try {
                val c = (application as CustomerApplication).nords
                when (operation) {
                    "persist" -> { c.configureDelivery(DeliveryOptions("http://127.0.0.1:8765", "local-public-key", enabled = false)).waitFor(); c.setConsent(Consent.GRANTED).waitFor(); c.setForeground(true).waitFor(); c.recordInteraction().waitFor(); c.screenView("customer.home").waitFor(); c.action("persisted.action").waitFor(); c.checkpoint().waitFor() }
                    "restore" -> c.setConsent(Consent.GRANTED).waitFor()
                    "send" -> { c.setConsent(Consent.GRANTED).waitFor(); c.configureDelivery(DeliveryOptions("http://127.0.0.1:8765", "local-public-key")).waitFor(); result.put("flush", c.flush().waitFor().status) }
                    "config" -> { c.setConsent(Consent.GRANTED).waitFor(); result.put("refresh", c.refreshConfig().waitFor().status) }
                    "revoke" -> c.setConsent(Consent.DENIED).waitFor()
                    "privacy" -> {
                        val update = c.updatePrivacy(PrivacyDecisionInput("v1",86_400_000,mapOf(Purpose.ANALYTICS to Consent.GRANTED))).waitFor()
                        result.put("decision", JSONObject(update.decisionJson)).put("evidence", JSONObject(update.evidenceJson)).put("rights", JSONObject(c.makeDataRightsRequest("access").waitFor()))
                    }
                    "action" -> result.put("track", c.action("panel.action").waitFor().name)
                    "background" -> c.setForeground(false).waitFor()
                }
                val s = c.snapshot().waitFor()
                result.put("consent",s.consent.name).put("installation_id",s.installationId ?: JSONObject.NULL).put("session_id",s.sessionId ?: JSONObject.NULL)
                    .put("queue_count",s.queuedEvents).put("config_revision",s.configRevision).put("config_source",s.config.source).put("config_status",s.config.status)
                    .put("actions",s.modules[Feature.ACTIONS]).put("foreground",s.foreground).put("storage_error",s.storageError ?: JSONObject.NULL).put("delivery",s.delivery.status)
                    .put("decision_json",s.privacyDecisionJson ?: JSONObject.NULL)
                    .put("events",JSONArray(c.exportPendingEvents().waitFor().map { JSONObject(it) }))
                result.put("ok",true)
            } catch (e: Exception) { result.put("ok",false).put("error",e.toString()) }
            android.util.AtomicFile(filesDir.resolve("probe.json")).let { file -> val out = file.startWrite(); out.write(result.toString().toByteArray()); file.finishWrite(out) }
            runOnUiThread { setContentView(android.widget.TextView(this).apply { text = "Maven acceptance: $operation\n${result.toString(2)}" }) }
        }.start()
    }
}
