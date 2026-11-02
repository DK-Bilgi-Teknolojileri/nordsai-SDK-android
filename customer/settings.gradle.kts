pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri(providers.gradleProperty("nordsRepository").orElse(if (rootDir.resolve("../maven").isDirectory) "../maven" else "../build/maven").get()) }
        google(); mavenCentral()
    }
}
rootProject.name = "NordsAI-Clean-Customer"
include(":app")
