package ai.nords.customer

import ai.nords.sdk.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class FacebookOffTest {
    @Test fun noMetaStartupWithoutConfigurationOrConsent() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CustomerApplication
        val sdk = app.nords
        val facebook = Class.forName("com.facebook.FacebookSdk")
        val initialized = facebook.getMethod("isInitialized")
        assertEquals(false, initialized.invoke(null))
        assertFalse(sdk.facebook("123", "test").tryInitialize().get(5, TimeUnit.SECONDS))
        sdk.setConsent(Consent.GRANTED).get(5, TimeUnit.SECONDS)
        assertFalse(sdk.facebook().tutorialCompleted().get(5, TimeUnit.SECONDS))
        assertFalse(sdk.facebook("123", "").levelAchieved(1).get(5, TimeUnit.SECONDS))
        assertEquals(TrackResult.ACCEPTED, sdk.track("integration_check").get(5, TimeUnit.SECONDS))
        assertEquals(false, initialized.invoke(null))
    }
}
