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
        layout.addView(TextView(this).apply { text = "Yerel demo • İzinler başlangıçta kapalı. Bu örnekte ekran, aksiyon ve kullanım verileri yerel test sunucusuna gönderilir. Gerçek uygulamanızın bildirim metnini ve saklama politikasını kendiniz tanımlayın." })
        val analytics = CheckBox(this).apply { text = "Analitik" }; layout.addView(analytics)
        val diagnostics = CheckBox(this).apply { text = "Tanılama" }; layout.addView(diagnostics)
        val ads = CheckBox(this).apply { text = "Reklam ölçümü" }; layout.addView(ads)
        status = TextView(this).apply { textSize = 14f }
        fun button(label: String, action: () -> CompletableFuture<*>) {
            layout.addView(Button(this).apply { text = label; setOnClickListener { action().whenComplete { _, error -> runOnUiThread { if (error != null) status.text = "Hata: ${error.message}" else update() } } } })
        }
        fun decision(grant: Boolean) = client.updatePrivacy(PrivacyDecisionInput("demo-v1", 86_400_000,
            mapOf(Purpose.ANALYTICS to if (grant && analytics.isChecked) Consent.GRANTED else Consent.DENIED,
                Purpose.DIAGNOSTICS to if (grant && diagnostics.isChecked) Consent.GRANTED else Consent.DENIED,
                Purpose.ADVERTISING_MEASUREMENT to if (grant && ads.isChecked) Consent.GRANTED else Consent.DENIED)))
        button("Gizlilik tercihlerini kaydet") { decision(true) }
        button("Tümünü reddet / izni geri çek") { analytics.isChecked = false; diagnostics.isChecked = false; ads.isChecked = false; decision(false) }
        button("Ekran ve aksiyon kaydet") { client.recordInteraction(); client.screenView("demo.home"); client.action("demo.button") }
        button("Panel ayarını yenile") { client.refreshConfig() }
        button("Kuyruğu gönder / ACK doğrula") { client.checkpoint(); client.flush() }
        button("Durumu göster") { client.snapshot() }
        layout.addView(status)
        client.snapshot().thenAccept { s ->
            val d = s.privacyDecisionJson?.let { org.json.JSONObject(it) }?.getJSONObject("purposes")
            runOnUiThread { analytics.isChecked = d?.optString("analytics") == "granted"; diagnostics.isChecked = d?.optString("diagnostics") == "granted"; ads.isChecked = d?.optString("advertising_measurement") == "granted"; update() }
        }
    }
    private fun update() { client.snapshot().thenAccept { s -> runOnUiThread { status.text = "İzin: ${s.consent}\nKurulum: ${s.installationId}\nSession: ${s.sessionId}\nKuyruk: ${s.queuedEvents}\nGönderim: ${s.delivery.status} / ${s.delivery.lastError}\nConfig: ${s.config.status} · revision ${s.configRevision}\nActions: ${s.modules[Feature.ACTIONS]}\nDepo: ${s.storageError ?: "OK"}" } } }
}
