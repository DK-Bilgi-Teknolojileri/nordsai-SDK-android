package ai.nords.sample

import android.app.Activity
import android.os.Bundle
import android.widget.*
import ai.nords.sdk.*
import java.util.concurrent.CompletableFuture

class MainActivity : Activity() {
    private val client get() = (application as DemoApplication).nords
    private lateinit var status: TextView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 64, 32, 32) }
        setContentView(ScrollView(this).apply { addView(layout) })
        layout.addView(TextView(this).apply { text = "NordsAI · Native Kotlin"; textSize = 28f })
        layout.addView(TextView(this).apply { text = "Local demo. Privacy choices start off. Screen, action, and usage events use a local test server. Provide your app’s own notice and retention policy." })
        val analytics = CheckBox(this).apply { text = "Analytics" }; layout.addView(analytics)
        val diagnostics = CheckBox(this).apply { text = "Diagnostics" }; layout.addView(diagnostics)
        val ads = CheckBox(this).apply { text = "Advertising measurement" }; layout.addView(ads)
        status = TextView(this).apply { textSize = 14f }
        fun button(label: String, action: () -> CompletableFuture<*>) {
            layout.addView(Button(this).apply { text = label; setOnClickListener { action().whenComplete { _, error -> runOnUiThread { if (error != null) status.text = "Error: ${error.message}" else update() } } } })
        }
        fun decision(grant: Boolean) = client.updatePrivacy(PrivacyDecisionInput("demo-v1", 86_400_000,
            mapOf(Purpose.ANALYTICS to if (grant && analytics.isChecked) Consent.GRANTED else Consent.DENIED,
                Purpose.DIAGNOSTICS to if (grant && diagnostics.isChecked) Consent.GRANTED else Consent.DENIED,
                Purpose.ADVERTISING_MEASUREMENT to if (grant && ads.isChecked) Consent.GRANTED else Consent.DENIED)))
        button("Save privacy choices") { decision(true) }
        button("Reject all or withdraw consent") { analytics.isChecked = false; diagnostics.isChecked = false; ads.isChecked = false; decision(false) }
        button("Track screen and action") { client.recordInteraction(); client.screenView("demo.home"); client.action("demo.button") }
        button("Refresh feature config") { client.refreshConfig() }
        button("Flush the queue and check delivery") { client.checkpoint(); client.flush() }
        button("Show status") { client.snapshot() }
        layout.addView(status)
        client.snapshot().thenAccept { s ->
            val d = s.privacyDecisionJson?.let { org.json.JSONObject(it) }?.getJSONObject("purposes")
            runOnUiThread { analytics.isChecked = d?.optString("analytics") == "granted"; diagnostics.isChecked = d?.optString("diagnostics") == "granted"; ads.isChecked = d?.optString("advertising_measurement") == "granted"; update() }
        }
    }
    private fun update() { client.snapshot().thenAccept { s -> runOnUiThread { status.text = "Consent: ${s.consent}\nInstallation: ${s.installationId}\nSession: ${s.sessionId}\nQueue: ${s.queuedEvents}\nDelivery: ${s.delivery.status} / ${s.delivery.lastError}\nConfig: ${s.config.status} · revision ${s.configRevision}\nActions: ${s.modules[Feature.ACTIONS]}\nStorage: ${s.storageError ?: "OK"}" } } }
}
