plugins { id("com.android.application") }
android {
    namespace = "ai.nords.sample"
    compileSdk = 37
    defaultConfig { applicationId = "ai.nords.sample"; minSdk = 26; targetSdk = 37; versionCode = 1; versionName = "1.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies { implementation(project(":sdk")) }
