plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val tvApk = providers.gradleProperty("haloTvApk").map { it == "true" }.orElse(false).get()
// Keep ABI-specific APKs opt-in. The normal assembleRelease build is a single installable APK.
val splitApks = !tvApk && providers.gradleProperty("haloSplitApks").map { it == "true" }.orElse(false).get()
val unsignedRelease = providers.gradleProperty("haloUnsignedRelease").map { it == "true" }.orElse(false).get()

android {
    namespace = "app.halo.vpn"
    compileSdk = 37

    defaultConfig {
        applicationId = if (tvApk) "app.halo.vpn.tv" else "app.halo.vpn"
        minSdk = 29 // Android 10
        targetSdk = 35
        versionCode = providers.gradleProperty(if (tvApk) "haloTvVersionCode" else "haloAndroidVersionCode").get().toInt()
        val releaseVersion = providers.gradleProperty("haloReleaseVersion").get()
        versionName = if (tvApk) "$releaseVersion-tv" else releaseVersion
        manifestPlaceholders["haloPhoneControls"] = (!tvApk).toString()
        manifestPlaceholders["haloAppLabel"] = if (tvApk) "Halo VPN TV" else "Halo VPN"
        if (!splitApks) ndk.abiFilters += setOf("armeabi-v7a", "arm64-v8a", "x86_64")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Developer builds use the debug key; tagged APKs are signed in an isolated CI job.
            if (!unsignedRelease) signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // ÐžÑ‚Ð´ÐµÐ»ÑŒÐ½Ñ‹Ð¹ APK Ð½Ð° Ð°Ñ€Ñ…Ð¸Ñ‚ÐµÐºÑ‚ÑƒÑ€Ñƒ: arm64-v8a â€” Ñ‚ÐµÐ»ÐµÑ„Ð¾Ð½Ñ‹ Galaxy, x86_64 â€” ÑÐ¼ÑƒÐ»ÑÑ‚Ð¾Ñ€ Ð½Ð° ÐºÐ¾Ð¼Ð¿ÑŒÑŽÑ‚ÐµÑ€Ðµ.
    splits {
        abi {
            isEnable = splitApks
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    // Ð“ÐµÐ¾-Ð±Ð°Ð·Ñ‹ Ð½Ðµ ÑÐ¶Ð¸Ð¼Ð°ÐµÐ¼: ÐºÐ¾Ð¿Ð¸Ñ€ÑƒÑŽÑ‚ÑÑ Ð½Ð° Ð´Ð¸ÑÐº ÐºÐ°Ðº ÐµÑÑ‚ÑŒ.
    androidResources { noCompress += "dat" }
    // Modern AGP stores native libraries uncompressed and aligns each to 16 KiB.
    // Compress native libraries for smaller universal downloads. Android extracts the
    // libraries, which still need 16 KiB ELF load segments on 16 KiB devices.
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
