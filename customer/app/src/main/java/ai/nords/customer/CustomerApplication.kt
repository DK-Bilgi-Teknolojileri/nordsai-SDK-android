package ai.nords.customer

import android.app.Application
import ai.nords.sdk.*

class CustomerApplication : Application() {
    lateinit var nords: NordsClient
    override fun onCreate() {
        super.onCreate()
        nords = NordsClient.create(this,
            NordsOptions("test-app", Environment.DEVELOPMENT, "1.0", "1", configRefreshIntervalMs = 1000, checkpointIntervalMs = 1000, sessionTimeoutMs = 2000),
            DeliveryOptions("http://127.0.0.1:8765", "local-public-key", enabled = false))
        nords.attachLifecycle(this)
    }
}
