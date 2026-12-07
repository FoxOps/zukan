plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing comes from the environment (CI secrets); without it, release builds are
// unsigned and debug builds use the local debug key.
val keystorePath: String? = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull

// CI passes -PversionName (prod: the release version); else the version being developed.
val appVersion: String = providers.gradleProperty("versionName").orNull ?: "0.22.0"
// Version code of "X.Y.Z": X * 10000 + Y * 100 + Z, as the prod workflow (scripts/ci/guard.sh).
val releaseCode: Int = appVersion.split('.').map { it.toIntOrNull() ?: 0 }.let { (it + 0 + 0 + 0).take(3) }
    .let { (x, y, z) -> x * 10000 + y * 100 + z }

android {
    namespace = "fr.zukan.app"
    // Compose 1.13 (BOM 2026.11) needs the 37.1+ APIs; targetSdk stays 37.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "fr.zukan.app"
        minSdk = 26
        targetSdk = 37
        // CI passes -PversionCode for prod (from the release version).
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt() ?: releaseCode
        versionName = appVersion
        resValue("string", "app_name", "Zukan")
        redirectScheme("fr.zukan.app")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // 64-bit ARM phones only: the text recognition libraries of each other ABI
            // add megabytes (x86 emulators some 23 MB, 32-bit ARM phones from before 2017
            // are left out since 0.17.0). Debug builds keep every ABI for emulators.
            ndk { abiFilters += listOf("arm64-v8a") }
        }
        // Dev builds update the installed app (same id, name and SSO redirect as releases):
        // signed with the release key in CI, version code just under the coming release
        // (0.22.0 dev: 2199), so a dev build replaces 0.21.0 (2100) and 0.22.0 (2200)
        // replaces the dev build. Dev builds of one version share their code. Their updater
        // (daily and from the settings) offers releases only: the release of their version
        // or a later one. Other dev builds are downloaded and installed by hand.
        debug {
            versionNameSuffix = providers.gradleProperty("versionNameSuffix").orNull ?: "-dev"
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    // English (default, res/values), French, German and Spanish (res/values-fr, -de, -es), as
    // the web interface. The generated locale config
    // lists them in the system's per-app language settings (Android 13+).
    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("en", "fr", "de", "es")
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    // License and version files of the libraries, unused at run time.
    packaging {
        resources.excludes += listOf(
            "META-INF/*.version",
            "META-INF/*.kotlin_module",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
        )
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // Bundled models: scanning works without Google Play services downloads.
    implementation(libs.mlkit.text.latin)
    implementation(libs.mlkit.text.japanese)
    implementation(libs.mlkit.text.chinese)
    implementation(libs.mlkit.text.korean)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.appauth)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.coil.svg)
    constraints {
        // CameraX brings Guava through media3; versions before 33.7.2 have GHSA-xxph-c9ww-hj94.
        implementation(libs.guava) { because("GHSA-xxph-c9ww-hj94 (CVE-2026-102554)") }
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}

// Dev builds: just under the coming release's version code (see the debug build type).
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        if (providers.gradleProperty("versionCode").orNull == null) {
            variant.outputs.forEach { it.versionCode.set(releaseCode - 1) }
        }
    }
}

/** SSO redirect `<scheme>:/oauth2redirect`: register it in your identity provider. */
fun com.android.build.api.dsl.VariantDimension.redirectScheme(scheme: String) {
    manifestPlaceholders["appAuthRedirectScheme"] = scheme
    buildConfigField("String", "REDIRECT_SCHEME", "\"$scheme\"")
}
