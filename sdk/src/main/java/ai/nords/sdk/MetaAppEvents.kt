package ai.nords.sdk

import java.util.concurrent.CompletableFuture

/** Optional Meta SDK callbacks. Supply short operations that enqueue work on Meta's SDK. */
class MetaAppEvents(
    private val client: NordsClient,
    private val initialize: () -> Unit,
    private val logEvent: (name: String, parameters: Map<String, String>) -> Unit
) {
    fun tryInitialize(context: PrivacyContext? = null): CompletableFuture<Boolean> =
        client.dispatchMetaAppEvent(context, initialize)

    fun tutorialCompleted(context: PrivacyContext? = null): CompletableFuture<Boolean> =
        client.dispatchMetaAppEvent(context) {
            logEvent("fb_mobile_tutorial_completion", mapOf("fb_success" to "1"))
        }

    fun levelAchieved(level: Int, context: PrivacyContext? = null): CompletableFuture<Boolean> {
        if (level <= 0) return CompletableFuture.completedFuture(false)
        return client.dispatchMetaAppEvent(context) {
            logEvent("fb_mobile_level_achieved", mapOf("fb_level" to level.toString()))
        }
    }
}
