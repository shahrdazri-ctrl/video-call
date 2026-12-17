plugins {
    alias(libs.plugins.aether.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.aether.feature.auth"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit)
}

roborazzi {
    outputDir.set(file("src/test/snapshots"))
}
