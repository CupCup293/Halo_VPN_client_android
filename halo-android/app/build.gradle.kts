plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val tvApk = providers.gradleProperty("haloTvApk").map { it == "true" }.orElse(false).get()
val universalApk = tvApk || providers.gradleProperty("haloUniversalAndroidApk").map { it == "true" }.orElse(false).get()
val unsignedRelease = providers.gradleProperty("haloUnsignedRelease").map { it == "true" }.orElse(false).get()

android {
    namespace = "app.halo.vpn"
    compileSdk = 37

    defaultConfig {
        applicationId = if (tvApk) "app.halo.vpn.tv" else "app.halo.vpn"
        minSdk = 29 // Android 10 â€” Galaxy Ñ One UI 2 Ð¸ Ð½Ð¾Ð²ÐµÐµ
        targetSdk = 35
        versionCode = providers.gradleProperty(if (tvApk) "haloTvVersionCode" else "haloAndroidVersionCode").get().toInt()
        val releaseVersion = providers.gradleProperty("haloReleaseVersion").get()
        versionName = if (tvApk) "$releaseVersion-tv" else releaseVersion
        manifestPlaceholders["haloAppLabel"] = if (tvApk) "Halo VPN TV" else "Halo VPN"
        if (universalApk) ndk.abiFilters += setOf("armeabi-v7a", "arm64-v8a", "x86_64")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Local/CI test APKs only. Public APKs are signed and verified by the release workflow.
            signingConfig = if (unsignedRelease) null else signingConfigs.getByName("debug")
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
            isEnable = !universalApk
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    // Ð“ÐµÐ¾-Ð±Ð°Ð·Ñ‹ Ð½Ðµ ÑÐ¶Ð¸Ð¼Ð°ÐµÐ¼: ÐºÐ¾Ð¿Ð¸Ñ€ÑƒÑŽÑ‚ÑÑ Ð½Ð° Ð´Ð¸ÑÐº ÐºÐ°Ðº ÐµÑÑ‚ÑŒ.
    androidResources { noCompress += "dat" }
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
    debugImplementation("androidx.compose.ui:ui-tooling")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
