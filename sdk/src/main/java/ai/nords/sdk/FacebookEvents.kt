package ai.nords.sdk

import android.content.Context
import java.util.concurrent.CompletableFuture

/** Results describe local dispatch, not delivery to Events Manager. */
class FacebookEvents internal constructor(
    private val client: NordsClient, private val application: Context,
    private val id: String, private val token: String
) {
    val configured get() = NativeFacebook.configured(id, token)

    fun tryInitialize(context: PrivacyContext? = null) = send(-1, context)
    fun tutorialCompleted(context: PrivacyContext? = null) = send(0, context)
    fun levelAchieved(level: Int, context: PrivacyContext? = null) =
        if (level > 0) send(level, context) else CompletableFuture.completedFuture(false)

    private fun send(level: Int, context: PrivacyContext?): CompletableFuture<Boolean> =
        if (!configured) CompletableFuture.completedFuture(false)
        else client.dispatchFacebook(context) {
            NativeFacebook.dispatch(application, id, token, level)
        }.exceptionally { false }
}
