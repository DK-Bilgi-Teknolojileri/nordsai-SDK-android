plugins { id("com.android.library"); id("maven-publish") }
group = "ai.nords"
version = "0.1.0-alpha.0"
android {
    namespace = "ai.nords.sdk"
    compileSdk = 37
    defaultConfig { minSdk = 26; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    publishing { singleVariant("release") { withSourcesJar() } }
    lint { abortOnError = true }
}
dependencies { androidTestImplementation("junit:junit:4.13.2"); androidTestImplementation("androidx.test:runner:1.7.0"); implementation("com.squareup.okhttp3:okhttp:4.12.0"); testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20240303") }
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "nordsai-android"
                pom { name.set("NordsAI Android SDK"); description.set("Native Kotlin telemetry and shared feature policy client") }
            }
        }
        repositories { maven { name = "distribution"; url = uri(rootProject.layout.buildDirectory.dir("maven")) } }
    }
}
