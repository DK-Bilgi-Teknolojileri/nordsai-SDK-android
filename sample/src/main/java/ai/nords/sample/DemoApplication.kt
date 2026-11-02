package ai.nords.sample

import android.app.Application
import ai.nords.sdk.*

class DemoApplication : Application() {
    lateinit var nords: NordsClient
    override fun onCreate() {
        super.onCreate()
        nords = NordsClient.create(this,
            NordsOptions("test-app", Environment.DEVELOPMENT, "1.0", "1", requirePrivacyDecision = true, requiredPrivacyNoticeVersion = "demo-v1"),
            DeliveryOptions("http://127.0.0.1:8765", "local-public-key"))
        nords.attachLifecycle(this)
    }
}
