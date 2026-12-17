package ai.nords.sample

import ai.nords.sdk.NordsClient

fun createMetaAppEvents(client: NordsClient, appId: String = "", token: String = "") =
    client.facebook(appId, token)
