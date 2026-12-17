import org.gradle.plugins.signing.Sign

plugins { id("com.android.library"); id("maven-publish"); signing }
group = providers.gradleProperty("nordsMavenGroup").orElse("ai.nords").get()
version = "0.1.0-alpha.2"

// Ordinary local Maven/AAR builds never require a publishing identity or private key.
val centralRelease = providers.gradleProperty("nordsCentralRelease").orNull == "true"
val licenseName = providers.environmentVariable("NORDS_POM_LICENSE_NAME")
val licenseUrl = providers.environmentVariable("NORDS_POM_LICENSE_URL")
val developerName = providers.environmentVariable("NORDS_POM_DEVELOPER_NAME")
val developerEmail = providers.environmentVariable("NORDS_POM_DEVELOPER_EMAIL")
val repositoryUrl = "https://github.com/DK-Bilgi-Teknolojileri/nordsai-SDK-android"

val validateCentralMetadata by tasks.registering {
    group = "publishing"
    description = "Check the owner's publication metadata before creating a signed Central staging repository."
    doLast {
        listOf(
            "NORDS_POM_LICENSE_NAME" to licenseName.orNull,
            "NORDS_POM_LICENSE_URL" to licenseUrl.orNull,
            "NORDS_POM_DEVELOPER_NAME" to developerName.orNull,
            "NORDS_POM_DEVELOPER_EMAIL" to developerEmail.orNull,
            "NORDS_SIGNING_KEY" to providers.environmentVariable("NORDS_SIGNING_KEY").orNull,
            "NORDS_SIGNING_PASSWORD" to providers.environmentVariable("NORDS_SIGNING_PASSWORD").orNull
        ).forEach { (name, value) -> check(!value.isNullOrBlank()) { "Required publishing environment variable: $name" } }
        check(licenseUrl.get().startsWith("https://")) { "License URL must use HTTPS" }
        check(developerEmail.get().contains('@')) { "Developer email is required" }
        check(!version.toString().endsWith("-SNAPSHOT")) { "This release flow does not publish snapshots" }
    }
}

// Central's -javadoc.jar contains our actual customer/API guides, not an empty JAR.
// This is a documentation archive, not generated KDoc; Kotlin sources are attached separately.
val javadocJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
    from(rootProject.file("README.md"))
    from(rootProject.file("NOTICE"))
    from(rootProject.file("docs")) {
        include("*.md")
        into("docs")
    }
}
android {
    namespace = "ai.nords.sdk"
    compileSdk = 37
    defaultConfig { minSdk = 26; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    publishing { singleVariant("release") { withSourcesJar() } }
    lint { abortOnError = true }
}
dependencies {
    implementation("com.facebook.android:facebook-core:19.0.1")
    androidTestImplementation("junit:junit:4.13.2"); androidTestImplementation("androidx.test:runner:1.7.0"); implementation("com.squareup.okhttp3:okhttp:4.12.0"); testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20240303") }
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "nordsai-android"
                artifact(javadocJar)
                pom {
                    name.set("NordsSDK for Android")
                    description.set("Native Kotlin telemetry and shared feature policy client")
                    url.set(repositoryUrl)
                    if (centralRelease) {
                        licenses { license { name.set(licenseName); url.set(licenseUrl); distribution.set("repo") } }
                        developers { developer { name.set(developerName); email.set(developerEmail) } }
                    }
                    scm {
                        url.set(repositoryUrl)
                        connection.set("scm:git:$repositoryUrl.git")
                        developerConnection.set("scm:git:ssh://git@github.com/DK-Bilgi-Teknolojileri/nordsai-SDK-android.git")
                    }
                }
            }
        }
        repositories {
            maven { name = "distribution"; url = uri(rootProject.layout.buildDirectory.dir("maven")) }
            if (centralRelease) {
                maven { name = "centralStaging"; url = uri(rootProject.layout.buildDirectory.dir("central-staging")) }
            }
        }
    }
    if (centralRelease) {
        signing {
            useInMemoryPgpKeys(
                providers.environmentVariable("NORDS_SIGNING_KEY").orNull,
                providers.environmentVariable("NORDS_SIGNING_PASSWORD").orNull
            )
            sign(publishing.publications["release"])
        }
        tasks.withType<Sign>().configureEach { dependsOn(validateCentralMetadata) }
        tasks.named("publishReleasePublicationToCentralStagingRepository") { dependsOn(validateCentralMetadata) }
    }
}
