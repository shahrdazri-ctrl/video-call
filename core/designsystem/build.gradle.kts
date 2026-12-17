plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.compose)
}

android {
    namespace = "com.aether.core.designsystem"
}

dependencies {
    implementation(projects.core.common)
    implementation(libs.androidx.core.ktx)
    api(libs.haze)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.compose)
}
