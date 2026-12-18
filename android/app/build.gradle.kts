plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.transcriptrick"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.transcriptrick"
        minSdk = 26
        targetSdk = 35
        // Each GitHub build gets the next number, so the in-app updater knows it's newer.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 100 + run
        versionName = "1.0.$run"
    }

    // One permanent key for every build: Android only installs an update over an app signed with
    // the same key, so new versions update in place and keep your downloads and transcripts.
    // Until keystore/transcriptrick.jks and the TT_STORE_PASSWORD secret exist, builds use a temporary key.
    val storePw = System.getenv("TT_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (storePw != null && rootProject.file("keystore/transcriptrick.jks").exists()) {
            create("tt") {
                storeFile = rootProject.file("keystore/transcriptrick.jks")
                storePassword = storePw
                keyAlias = "transcriptrick"
                keyPassword = storePw
            }
        }
    }
    val tt = signingConfigs.findByName("tt")

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = tt ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses java.nio APIs that need desugaring below API 33
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.4")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.5")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    testImplementation("junit:junit:4.13.2")
}
