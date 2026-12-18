plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.baselineprofile)
    alias(libs.plugins.aether.quality)
}

/*
 * Phases 181-183: baseline/startup profile generation and macrobenchmarks against :app.
 *
 * The androidx.baselineprofile plugin creates the nonMinifiedRelease (profile generation) and benchmarkRelease
 * (measurement) variants. Benchmarks need a device, so they run in CI (.github/workflows/benchmark.yml) on an API 34
 * emulator; with -Paether.benchmark.gmd=true the Gradle-managed device below is used instead of a connected one.
 */
val useManagedDevice = providers.gradleProperty("aether.benchmark.gmd").map(String::toBoolean).getOrElse(false)

android {
    namespace = "com.aether.benchmark"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = 28
        targetSdk = libs.versions.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.managedDevices.localDevices.create("pixel6Api34") {
        device = "Pixel 6"
        apiLevel = 34
        systemImageSource = "aosp"
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

baselineProfile {
    useConnectedDevices = !useManagedDevice
    if (useManagedDevice) managedDevices += "pixel6Api34"
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.benchmark.macro)
}
