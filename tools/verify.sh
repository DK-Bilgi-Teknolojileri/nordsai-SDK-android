#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:=$HOME/Library/Android/sdk}"
export ANDROID_HOME
adb="$ANDROID_HOME/platform-tools/adb"
mkdir -p output verification
./gradlew :sdk:testDebugUnitTest :sdk:connectedDebugAndroidTest :sdk:lintRelease :sdk:publishReleasePublicationToDistributionRepository :sample:assembleDebug
# Extract actual Kotlin encoder output after connected tests have removed their test APK.
"$adb" install -r sdk/build/outputs/apk/androidTest/debug/sdk-debug-androidTest.apk
"$adb" shell am instrument -w -e class ai.nords.sdk.DeviceTest#testAllMobileEventsEmitSharedSchema3 ai.nords.sdk.test/androidx.test.runner.AndroidJUnitRunner > verification/wire-instrumentation.txt
"$adb" pull /sdcard/Android/data/ai.nords.sdk.test/files/batch-kotlin.json contracts/examples/batch-kotlin.json
# Start tools/collector.py in another terminal before this step. Port8765 must be available over loopback.
"$adb" reverse tcp:8765 tcp:8765
"$adb" shell pm clear ai.nords.customer > /dev/null || true
./gradlew -p customer :app:assembleDebug :app:assembleRelease :app:connectedDebugAndroidTest
.venv/bin/python tools/customer_acceptance.py
.venv/bin/python tools/validate_contracts.py
.venv/bin/python tools/test_collector.py
.venv/bin/python tools/release_smoke.py
.venv/bin/python tools/summarize_verification.py
.venv/bin/python tools/package_release.py
.venv/bin/python tools/verify_release.py
.venv/bin/python tools/summarize_verification.py
.venv/bin/python tools/package_release.py
