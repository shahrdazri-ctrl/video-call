plugins {
    alias(libs.plugins.aether.android.library)
    alias(libs.plugins.aether.android.hilt)
}

android {
    namespace = "com.aether.core.network"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.proto)
}
