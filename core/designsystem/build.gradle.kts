plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.compose)
    alias(libs.plugins.kotlin.serialization)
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
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.window)
    api(libs.androidx.datastore)
    implementation(libs.kotlinx.serialization.json)
}
