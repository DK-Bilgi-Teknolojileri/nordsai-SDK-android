package ai.nords.customer

import android.app.Activity
import android.os.Bundle
import android.widget.*
import ai.nords.sdk.*

class MainActivity : Activity() {
    private val client get() = (application as CustomerApplication).nords
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(30, 70, 30, 20) }
        val status = TextView(this)
        layout.addView(TextView(this).apply { text = "Maven müşteri uygulaması"; textSize = 25f })
        fun show() { client.snapshot().thenAccept { s -> runOnUiThread { status.text = "Consent ${s.consent}\nQueue ${s.queuedEvents}\nDelivery ${s.delivery.status}\nConfig ${s.configRevision}\nSDK ${NordsClient.SDK_NAME}" } } }
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action(); show() } }) }
        button("Analitik izni ver") { client.setConsent(Consent.GRANTED) }
        button("Event kaydet") { client.recordInteraction(); client.screenView("customer.home"); client.action("customer.tap") }
        button("Bağlan ve gönder") { client.configureDelivery(DeliveryOptions("http://127.0.0.1:8765", "local-public-key")); client.refreshConfig(); client.flush().thenRun { show() } }
        button("İzni kaldır ve temizle") { client.setConsent(Consent.DENIED).thenRun { show() } }
        layout.addView(status); setContentView(layout); show()
    }
}
