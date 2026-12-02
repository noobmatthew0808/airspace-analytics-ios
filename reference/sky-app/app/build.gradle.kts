import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Release signing: from `keystore.properties` in the project root (local builds, not committed)
 * or from SKYAPP_* environment variables (GitHub Actions). Without either, the release APK is
 * built unsigned.
 */
val signing: Map<String, String> = run {
    val file = rootProject.file("keystore.properties")
    val props = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }
    fun get(key: String, env: String) = props.getProperty(key) ?: System.getenv(env)
    listOf(
        "storeFile" to get("storeFile", "SKYAPP_KEYSTORE_FILE"),
        "storePassword" to get("storePassword", "SKYAPP_KEYSTORE_PASSWORD"),
        "keyAlias" to get("keyAlias", "SKYAPP_KEY_ALIAS"),
        "keyPassword" to get("keyPassword", "SKYAPP_KEY_PASSWORD"),
    ).mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
}

android {
    // The rule-matching cases shared with the alert server: both run the same file.
    sourceSets.getByName("test").resources.srcDir("../server/internal/rules/testdata")
    namespace = "se.andynet.skyapp"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "se.andynet.skyapp"
        minSdk = 36
        targetSdk = 37
        // CI passes these from the git tag (v1.2.3) and the run number.
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("versionName") as String?) ?: "0.1.0"
        manifestPlaceholders["appLabel"] = "Sky App"
        // Android 16 phones are 64-bit ARM; x86_64 is for emulators and Chromebooks. Leaving out
        // the 32-bit ones roughly halves the APK (most of it is MapLibre's native code).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (signing.size == 4) create("release") {
            storeFile = rootProject.file(signing.getValue("storeFile"))
            storePassword = signing.getValue("storePassword")
            keyAlias = signing.getValue("keyAlias")
            keyPassword = signing.getValue("keyPassword")
        }
    }

    buildTypes {
        debug {
            // Its own app next to the release build, so both can be installed.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            manifestPlaceholders["appLabel"] = "Sky App dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            // -PreleaseIdSuffix=.rtest installs a release build next to the real app, for testing.
            (findProperty("releaseIdSuffix") as String?)?.let { applicationIdSuffix = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.lucide.icons)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.graphics.path) // pinned: older versions are not 16 KB page aligned
    implementation(libs.maplibre.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.unifiedpush.connector)
    debugImplementation(libs.androidx.ui.tooling)
    testImplementation(libs.junit)
}
