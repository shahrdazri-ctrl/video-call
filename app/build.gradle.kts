import com.android.build.api.variant.FilterConfiguration

plugins {
    alias(libs.plugins.aether.android.application)
    alias(libs.plugins.aether.android.compose)
    alias(libs.plugins.aether.android.hilt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.baselineprofile)
}

/*
 * Phase 191/194 release signing. The keystore never lives in the repository: CI decodes it from repository secrets
 * into a temporary file and exports AETHER_KEYSTORE_FILE, AETHER_KEYSTORE_PASSWORD, AETHER_KEY_ALIAS and
 * AETHER_KEY_PASSWORD. Without them (local builds, forks, pull requests) release falls back to the debug key so the
 * shrunk APK still installs for smoke tests; -Paether.requireReleaseSigning=true turns that fallback into an error.
 */
val releaseSigningEnv = listOf("AETHER_KEYSTORE_FILE", "AETHER_KEYSTORE_PASSWORD", "AETHER_KEY_ALIAS", "AETHER_KEY_PASSWORD")
    .associateWith { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }
val hasReleaseKeystore = releaseSigningEnv.values.all { it != null }
val requireReleaseSigning = providers.gradleProperty("aether.requireReleaseSigning").map(String::toBoolean).getOrElse(false)
if (requireReleaseSigning && !hasReleaseKeystore) {
    val missing = releaseSigningEnv.filterValues { it == null }.keys
    throw GradleException("aether.requireReleaseSigning=true but release signing variables are missing: $missing")
}

/*
 * Phase 192 — size. Only three ABIs ship (32-bit x86, MIPS and armeabi are dropped). The Play artifact is the App
 * Bundle, split by ABI and density; per-ABI APKs for sideloading are produced with -Paether.abiSplits=true
 * (AGP forbids combining ndk.abiFilters with APK ABI splits, so exactly one of the two is active).
 */
val abiVersionStride = 10
val shippedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val abiSplits = providers.gradleProperty("aether.abiSplits").map(String::toBoolean).getOrElse(false)
if (abiSplits && gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }) {
    // The bundle task cannot consume multiple APK split outputs; App Bundles are split by Play/bundletool instead.
    throw GradleException("-Paether.abiSplits=true is for per-ABI APKs only; build the App Bundle without it")
}

android {
    namespace = "com.aether.app"
    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseSigningEnv.getValue("AETHER_KEYSTORE_FILE")!!)
                storePassword = releaseSigningEnv.getValue("AETHER_KEYSTORE_PASSWORD")
                keyAlias = releaseSigningEnv.getValue("AETHER_KEY_ALIAS")
                keyPassword = releaseSigningEnv.getValue("AETHER_KEY_PASSWORD")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    defaultConfig {
        applicationId = "com.aether.messenger"
        versionCode = 1
        versionName = "1.0.0-rc1"

        // Deployment endpoints. Defaults target the backend docker-compose stack from the emulator (10.0.2.2 is the
        // host loopback); release pipelines pass -Paether.apiUrl=... / -Paether.rpId=... (see docs/HANDOFF.md).
        buildConfigField("String", "AETHER_API_URL", "\"${providers.gradleProperty("aether.apiUrl").get()}\"")
        buildConfigField("String", "AETHER_RP_ID", "\"${providers.gradleProperty("aether.rpId").get()}\"")
        // Verified App Links (Phase 179) live on the WebAuthn relying-party domain, which already serves assetlinks.json.
        manifestPlaceholders["appLinkHost"] = providers.gradleProperty("aether.rpId").get()
        buildConfigField("String", "AETHER_GIF_PROXY_URL", "\"${providers.gradleProperty("aether.gifProxyUrl").getOrElse("")}\"")
        if (!abiSplits) ndk { abiFilters += shippedAbis }
    }
    splits {
        abi {
            isEnable = abiSplits
            reset()
            include(*shippedAbis.toTypedArray())
            isUniversalApk = false
        }
    }
    // Native libraries (libwebrtc, Vosk, SQLCipher: ~26 MB per ABI) are stored compressed: the APK an arm64 phone
    // downloads over 2G stays under the 25 MB budget, at the cost of a one-time extraction on install.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
    // Library translations beyond the five shipped languages (must match res/xml/locales_config.xml) are stripped.
    androidResources {
        localeFilters += listOf("en", "es", "ar", "hi", "fr")
    }
    // Phase 194: the APK signing block would otherwise carry an encrypted (randomised) dependency report, which
    // makes two builds of the same commit differ byte-for-byte. Play still receives it inside the App Bundle.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }
    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        // The in-app language picker (phase 175) switches to any shipped language at runtime, so every language
        // must be installed with the base module.
        language { enableSplit = false }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    /*
     * Phase 181: the androidx.baselineprofile plugin adds two release-derived build types, nonMinifiedRelease (profile
     * generation) and benchmarkRelease (macrobenchmarks). Only those two get the benchmark fixture (a registered
     * account plus a deterministic chat corpus seeded by `am broadcast`); debug and release never contain it.
     */
    sourceSets {
        listOf("nonMinifiedRelease", "benchmarkRelease").forEach { name ->
            maybeCreate(name).apply {
                kotlin.srcDirs("src/benchmarkFixture/kotlin", "src/benchmarkCorpus/kotlin")
            }
        }
        // The plugin's build types have no unit-test variants, so the pure corpus planner is unit-tested with debug.
        getByName("testDebug").kotlin.srcDirs("src/benchmarkCorpus/kotlin", "src/testBenchmarkCorpus/kotlin")
    }
}

// Phase 181: baseline + startup profiles come from :benchmark (`./gradlew :app:generateBaselineProfile`, run in CI on
// an API 34 emulator) and are written to src/main/generated/baselineProfiles, which AGP compiles into every release.
baselineProfile {
    mergeIntoMain = true
    saveInSrc = true
    automaticGenerationDuringBuild = false
    dexLayoutOptimization = true
}

// The fixture's receiver is declared in an extra manifest that only the two benchmark build types merge.
androidComponents {
    onVariants { variant ->
        if (variant.buildType in setOf("nonMinifiedRelease", "benchmarkRelease")) {
            variant.sources.manifests.addStaticManifestFile("src/benchmarkFixture/AndroidManifest.xml")
        }
    }
}

// Per-ABI APKs get distinct version codes (base * 10 + ABI index) so they can coexist on a store or update server.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val index = shippedAbis.indexOf(abi)
            val base = output.versionCode.orNull
            if (index >= 0 && base != null) output.versionCode.set(base * abiVersionStride + index + 1)
        }
    }
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.proto)
    implementation(projects.core.designsystem)
    implementation(projects.core.database)
    implementation(projects.core.crypto)
    implementation(projects.core.network)
    implementation(projects.core.sync)
    implementation(projects.core.media)
    implementation(projects.core.webrtc)
    implementation(projects.feature.auth)
    implementation(projects.feature.home)
    implementation(projects.feature.chat)
    implementation(projects.feature.groups)
    implementation(projects.feature.calls)
    implementation(projects.feature.stories)
    implementation(projects.feature.settings)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.iconsCore)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.coil.compose)
    implementation(libs.playServices.cronet)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.androidx.compose.ui.test.junit4.accessibility)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(projects.benchmark)

    // Phase 185: leak detection in debug builds only; the release runtime classpath never sees LeakCanary.
    debugImplementation(libs.leakcanary)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.leakcanary.instrumentation)
}
