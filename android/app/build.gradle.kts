plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ch.plum.re2recomp"
    compileSdk = 35
    ndkVersion = "27.3.13750724"
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "ch.plum.re2recomp"
        minSdk = 29
        targetSdk = 35
        versionCode = System.getenv("RE2_VERSION_CODE")?.toInt() ?: 25
        versionName = "0.3.18"
        ndk { abiFilters += "arm64-v8a" }
        val isLazy = System.getenv("RE2_LAZY_JIT") != "0"
        buildConfigField("boolean", "LAZY_JIT", isLazy.toString())
    }
    buildFeatures { buildConfig = true }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            /* Preserve patchelf-patched .dynstr PT_LOAD alignment on prebuilt Turnip;
             * AGP's llvm-strip shifts .dynstr offset and breaks dlopen on Android 15/16. */
            keepDebugSymbols += "**/libvulkan_turnip.so"
        }
    }
    packaging.resources.excludes += listOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES",
        "META-INF/INDEX.LIST", "META-INF/versions/**")
    androidResources {
        noCompress += "bin"
    }
    val ks = System.getenv("RE2_KEYSTORE")
    signingConfigs {
        if (ks != null) create("own") {
            storeFile = file(ks)
            storePassword = System.getenv("RE2_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RE2_KEY_ALIAS")
            keyPassword = System.getenv("RE2_KEY_PASSWORD")
        }
    }
    lint { checkReleaseBuilds = false }
    buildTypes {
        getByName("debug") { isDebuggable = true }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (ks != null) "own" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The performance HUD (ch.plum.re2recomp.hud) is Kotlin, ported from Orion Emu.
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // ZIP, RAR and RAR5 data packs (LGPL, with the unRAR restriction)
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")
    // .tar.zst runtime packs (BSD)
    implementation("com.github.luben:zstd-jni:1.5.6-9@aar")
}
