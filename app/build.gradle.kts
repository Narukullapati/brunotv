import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

// Optional release signing: drop a JKS at ./release.keystore and copy
// keystore.properties.template -> keystore.properties with real values.
// When absent, the release build falls back to the debug signing config so
// `assembleRelease` still emits an installable (debug-signed) APK.
val keystorePropsFile = rootProject.file("keystore.properties")
val releaseKeystoreFile = rootProject.file("release.keystore")
val releaseSigningAvailable = keystorePropsFile.exists() && releaseKeystoreFile.exists()
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use(::load)
}

android {
    namespace = "com.aarya.hisatv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aarya.hisatv"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use(::load)
        }
        // Free OpenSubtitles account for auto subtitle fetch — set
        // osdb.api.key + osdb.user + osdb.pass in local.properties.
        buildConfigField(
            "String", "OSDB_API_KEY",
            "\"${localProps.getProperty("osdb.api.key", "")}\"",
        )
        buildConfigField(
            "String", "OSDB_USER",
            "\"${localProps.getProperty("osdb.user", "")}\"",
        )
        buildConfigField(
            "String", "OSDB_PASS",
            "\"${localProps.getProperty("osdb.pass", "")}\"",
        )
        // Xtream Codes (IPTV) credentials for the "New Movies" row.
        buildConfigField(
            "String", "IPTV_SERVER",
            "\"${localProps.getProperty("iptv.server", "")}\"",
        )
        buildConfigField(
            "String", "IPTV_USER",
            "\"${localProps.getProperty("iptv.user", "")}\"",
        )
        buildConfigField(
            "String", "IPTV_PASS",
            "\"${localProps.getProperty("iptv.pass", "")}\"",
        )
        // TMDB v3 API key — enriches detail pages with cast photos/backdrops.
        buildConfigField(
            "String", "TMDB_API_KEY",
            "\"${localProps.getProperty("tmdb.api.key", "")}\"",
        )
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (releaseSigningAvailable) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.tv:tv-material:1.0.0")
    // Built-in Netflix-style player
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
}
