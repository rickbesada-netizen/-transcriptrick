pluginManagement {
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
        // NewPipeExtractor (reads YouTube channels, playlists, videos and captions)
        maven("https://jitpack.io")
    }
}

rootProject.name = "Transcriptrick"
include(":app")
