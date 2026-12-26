plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.marea.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.marea.player"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "3.8"
    }

    // Optional default YouTube Data API key: it comes from the build environment and is never in the source code.
    defaultConfig {
        val youtubeKey = providers.environmentVariable("YOUTUBE_KEY").orNull.orEmpty().trim()
        require(Regex("[A-Za-z0-9_-]*").matches(youtubeKey)) { "YOUTUBE_KEY has an unexpected format" }
        buildConfigField("String", "YOUTUBE_KEY", "\"$youtubeKey\"")
    }

    // The official signing key is private. Without it, builds use the local debug key.
    val officialKey = file("marea.jks")
    val officialPassword = providers.gradleProperty("kordaKeyPassword").orNull
    val official = officialKey.exists() && officialPassword != null
    if (official) {
        signingConfigs {
            create("official") {
                storeFile = officialKey
                storePassword = officialPassword
                keyAlias = "marea"
                keyPassword = officialPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (official) "official" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs = freeCompilerArgs + listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi"
        )
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette:1.0.0")
}
