package ai.nords.sample

import ai.nords.sdk.MetaAppEvents
import ai.nords.sdk.NordsClient
import android.content.Context
import android.os.Bundle
import com.facebook.FacebookSdk
import com.facebook.appevents.AppEventsLogger

/** Copy into the app module that depends on the Meta SDK. */
@Suppress("DEPRECATION") // Explicit init replaces the manifest provider in this sample.
fun createMetaAppEvents(context: Context, client: NordsClient): MetaAppEvents {
    val appContext = context.applicationContext
    val logger by lazy { AppEventsLogger.newLogger(appContext) }

    return MetaAppEvents(
        client = client,
        initialize = {
            if (!FacebookSdk.isInitialized()) FacebookSdk.sdkInitialize(appContext)
            if (!FacebookSdk.isFullyInitialized()) FacebookSdk.fullyInitialize()
        },
        logEvent = { name, parameters ->
            check(FacebookSdk.isFullyInitialized()) { "Initialize Meta App Events before logging conversions." }
            val bundle = Bundle()
            parameters.forEach { (key, value) -> bundle.putString(key, value) }
            logger.logEvent(name, bundle)
        }
    )
}
