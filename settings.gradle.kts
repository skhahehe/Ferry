pluginManagement {
    buildscript {
        repositories { google() }
        // Newer R8 that understands Kotlin 2.5 metadata (AGP 8.13 bundles an older one).
        dependencies { classpath("com.android.tools:r8:9.6.3") }
    }
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Ferry"
include(":app")
