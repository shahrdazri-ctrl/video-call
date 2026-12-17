plugins {
    alias(libs.plugins.aether.android.application)
    alias(libs.plugins.aether.android.compose)
    alias(libs.plugins.aether.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aether.app"
    defaultConfig {
        applicationId = "com.aether.messenger"
        versionCode = 1
        versionName = "1.0.0-rc1"
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            proguardFiles("benchmark-rules.pro")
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
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
}
