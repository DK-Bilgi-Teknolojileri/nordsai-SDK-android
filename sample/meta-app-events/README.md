# Optional Meta App Events for Android

Add Meta's App Events library to the **host app** and copy [MetaHostIntegration.kt](MetaHostIntegration.kt) into that app module. Use a pinned version of `com.facebook.android:facebook-core`. This example targets 19.0.1. [Meta Android releases](https://github.com/facebook/facebook-android-sdk/releases) · [App Events setup](https://developers.facebook.com/documentation/app-events/getting-started-app-events-android)

```kotlin
dependencies {
    implementation("com.facebook.android:facebook-core:19.0.1")
}
```

Set the Android package name in the Meta test app and define `facebook_app_id` (numeric ID as a string) and `facebook_client_token` using that app's values. Merge the following into the host manifest's `application` element. Declare `xmlns:tools="http://schemas.android.com/tools"` on `manifest`. The provider removal is for a host that starts Meta exclusively through the consent-controlled example.

```xml
<meta-data android:name="com.facebook.sdk.ApplicationId" android:value="@string/facebook_app_id"/>
<meta-data android:name="com.facebook.sdk.ClientToken" android:value="@string/facebook_client_token"/>
<meta-data android:name="com.facebook.sdk.AutoInitEnabled" android:value="false"/>
<meta-data android:name="com.facebook.sdk.AutoLogAppEventsEnabled" android:value="false"/>
<meta-data android:name="com.facebook.sdk.AdvertiserIDCollectionEnabled" android:value="false"/>
<meta-data android:name="com.facebook.sdk.AutoLogMetaDataEnabled" android:value="false"/>
<meta-data android:name="com.facebook.sdk.AutoLogProductImprovementEnabled" android:value="false"/>
<provider android:name="com.facebook.internal.FacebookInitProvider" tools:node="remove"/>
```

Create one binding for the initialized Nords client. After applying the real privacy choice, call `meta.tryInitialize()` and wait for the future to report success before using the two game callbacks. Call `meta.tutorialCompleted()` when the tutorial finishes successfully and `meta.levelAchieved(1)` when level 1 is won. The level number is one-based. The callbacks recheck current permission and complete with `false` when dispatch is denied. Handle exceptional futures as telemetry errors so gameplay can continue.

Check the final merged manifest and cold-launch network traffic before granting permission. In the Meta test app's Events Manager, expect one `fb_mobile_tutorial_completion` with `fb_success="1"` and one `fb_mobile_level_achieved` with `fb_level="1"`. Repeat after withdrawing permission and confirm subsequent callbacks produce no new conversions.
