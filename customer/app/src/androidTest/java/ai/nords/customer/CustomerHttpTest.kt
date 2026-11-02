package ai.nords.customer

import ai.nords.sdk.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class CustomerHttpTest {
    private fun <T> CompletableFuture<T>.done(): T = get(25,TimeUnit.SECONDS)
    private fun control(body: String) {
        val c=URL("http://127.0.0.1:8765/__control").openConnection() as HttpURLConnection
        c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json");c.outputStream.use{it.write(body.toByteArray())};check(c.responseCode==200);c.inputStream.close();c.disconnect()
    }
    @Test fun realHttpDeliveryConfigAuthRetryAndDedupFromMaven() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val c=(context.applicationContext as CustomerApplication).nords
        c.setConsent(Consent.DENIED).done();c.setConsent(Consent.GRANTED).done()
        c.configureDelivery(DeliveryOptions("http://127.0.0.1:8765","local-public-key")).done()
        control("{\"mode\":\"normal\",\"status\":200,\"config_status\":200,\"modules\":{\"actions\":true}}")
        assertEquals("ready",c.refreshConfig().done().status);assertEquals(TrackResult.ACCEPTED,c.action("http.action").done())
        val firstFlush=c.flush().done();assertEquals(firstFlush.toString(),"idle",firstFlush.status);assertEquals(0,c.snapshot().done().queuedEvents)
        // Simulate server commit followed by a lost/invalid ACK. Retry must reuse event IDs.
        c.action("http.dedup").done();control("{\"mode\":\"empty_ack\"}")
        assertEquals("backoff",c.flush().done().status);val pending=c.exportPendingEvents().done();assertTrue(pending.isNotEmpty())
        control("{\"mode\":\"normal\"}");Thread.sleep(1100);c.flush().done();assertEquals(0,c.snapshot().done().queuedEvents)
        c.action("http.auth").done();control("{\"status\":401}")
        assertEquals("blocked",c.flush().done().status);assertTrue(c.snapshot().done().queuedEvents>0)
        control("{\"status\":200}");c.configureDelivery(DeliveryOptions("http://127.0.0.1:8765","local-public-key")).done();c.flush().done()
        c.action("http.retry").done();control("{\"status\":429}")
        val backoff=c.flush().done();assertEquals("backoff",backoff.status);assertTrue(backoff.nextAttemptAtMs>0)
        control("{\"status\":200,\"modules\":{\"actions\":false}}")
        c.refreshConfig().done();assertEquals(TrackResult.MODULE_DISABLED,c.action("panel.off").done())
        Thread.sleep(1100);c.flush().done();assertEquals(0,c.snapshot().done().queuedEvents)
        c.setConsent(Consent.DENIED).done();assertNull(c.snapshot().done().installationId)
        control("{\"modules\":{\"actions\":true}}")
    }
}
