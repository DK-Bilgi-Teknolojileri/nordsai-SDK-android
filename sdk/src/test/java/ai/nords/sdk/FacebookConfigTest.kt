package ai.nords.sdk

import org.junit.Assert.*
import org.junit.Test

class FacebookConfigTest {
    @Test fun missingOrInvalidCredentialsStayOff() {
        for (id in listOf("", " ", "fb123", "0", "nords-game")) {
            assertFalse(NativeFacebook.configured(id, "test"))
        }
        assertFalse(NativeFacebook.configured("123", ""))
        assertFalse(NativeFacebook.configured("123", "two words"))
        assertTrue(NativeFacebook.configured("123", "test"))
    }
}
