# Facebook App Events

In your app call val fb = nords.facebook(appId, clientToken). nords.facebook() is disabled. On Android check the merged manifest. FacebookInitProvider must be removed and AutoInitEnabled, AutoLogAppEventsEnabled, AdvertiserIDCollectionEnabled, AutoLogMetaDataEnabled and AutoLogProductImprovementEnabled must be false. Review ad permissions brought by the dependency.

After privacy approval call fb.tryInitialize(). Call fb.tutorialCompleted() and fb.levelAchieved(1) from successful actions. These are separate from Nords tracking. Use asynchronous results on Kotlin and React Native.

Use a numeric Meta App ID and its public Client Token only. Both are optional. Never use an App Secret or Marketing API token. Nords resolves native Facebook App Events at build time. Leave identifiers unset for Nords alone. Use one owner for Meta integration and remove duplicate manual initialization and logging. Review any existing Facebook Login integration before migration.

Forwarding requires analytics, advertising measurement and cross-app tracking permission under the current policy, an eligible adult audience, no applicable opt-out and authorized ATT on iOS. Reapply changes promptly. Revocation stops new Nords forwarding, not past events or another integration. Verify fb_mobile_tutorial_completion and fb_mobile_level_achieved in Events Manager on a device. A local return value cannot confirm remote delivery.
